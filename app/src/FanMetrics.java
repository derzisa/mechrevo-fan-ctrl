import java.nio.charset.StandardCharsets;

/**
 * 风扇指标 —— 采样 + 模型。
 *
 * 界面不碰寄存器：这里统一采样（EC 寄存器 + CPU/GPU 占用率），
 * 结果放进 Reading，界面只负责把数据画出来。
 *
 * 顺带把 GPU 占用率的后台轮询也搬进来 —— 它是这个模型的**数据源**，
 * 放在界面类里属于放错地方。
 */
public class FanMetrics {

    /** 一个风扇的当前读数（-1 表示读不到）。 */
    public static final class Reading {
        public double duty = -1;   // 占空比 %（-1 表示读不到；正常值带一位小数）
        public int rpm = -1;     // 转速 RPM
        public int temp = -1;    // 温度 ℃
        public int usage = -1;   // 占用率 %
    }

    private final Ec ec;
    private GpuPoller gpuPoller = new GpuPoller();

    public final Reading cpu = new Reading();
    public final Reading gpu = new Reading();
    public int mode = -1;            // 0x751 当前值

    public FanMetrics(Ec ec) {
        this.ec = ec;
        gpuPoller.start();
    }

    /** 停止后台轮询。 */
    public void stop() {
        if (gpuPoller != null) {
            gpuPoller.shutdown();
            gpuPoller = null;
        }
    }

    /**
     * 采一轮：读寄存器 + 取占用率。
     *
     * `full` = false 表示「窗口看不见」：
     * 转速、占空比这些只有界面在显示，藏进托盘时没人看 —— 不读。
     * 温度和模式还是要的：自动温控和强冷看门狗靠它们。
     *
     * 少读 6 个寄存器，每次采样省 ~1.2ms。
     */
    public void sample(boolean full) {
        cpu.temp = ec.read(Ec.ADDR_CPU_TEMP);
        gpu.temp = ec.read(Ec.ADDR_GPU_TEMP);
        mode = ec.read(Ec.ADDR_FAN_MODE);
        if (!full) {
            cpu.usage = Ec.cpuUsagePercent();
            return;
        }
        cpu.rpm = ec.readWordBE(Ec.ADDR_CPU_FAN_RPM_HI, Ec.ADDR_CPU_FAN_RPM_LO);
        gpu.rpm = ec.readWordBE(Ec.ADDR_GPU_FAN_RPM_HI, Ec.ADDR_GPU_FAN_RPM_LO);

        int cRaw = ec.read(Ec.ADDR_FAN_L_DUTY);
        int gRaw = ec.read(Ec.ADDR_FAN_R_DUTY);
        cpu.duty = cRaw >= 0 ? Ec.rawToPct(cRaw) : -1;
        gpu.duty = gRaw >= 0 ? Ec.rawToPct(gRaw) : -1;   // rawToPct 返回 double

        cpu.usage = Ec.cpuUsagePercent();
        gpu.usage = gpuPoller != null ? gpuPoller.usage : -1;
    }

    /**
     * 窗口看不见时停掉 GPU 占用率轮询。
     *
     * 占用率只给界面显示，藏进托盘时没人看 —— 而常驻的 nvidia-smi
     * 每秒都在查 GPU，还占着一个驱动句柄。
     */
    public void setPollerActive(boolean active) {
        if (active) {
            if (gpuPoller == null || !gpuPoller.isAlive()) {
                gpuPoller = new GpuPoller();
                gpuPoller.start();
            }
        } else if (gpuPoller != null) {
            gpuPoller.shutdown();
            gpuPoller = null;
        }
    }

    /** CPU / GPU 温度的较高者（自动温控用）。 */
    public int hottest() {
        if (cpu.temp < 0 || gpu.temp < 0) return -1;
        return Math.max(cpu.temp, gpu.temp);
    }

    // ==================== GPU 占用率轮询 ====================

    /**
     * 后台跑 nvidia-smi 拿 GPU 占用率。
     * 独立线程，不阻塞 1.5 秒一次的采样。
     *
     * <b>为什么常驻而不是每次 fork：</b>
     * 每 fork 一次 nvidia-smi，实测要 ~60ms —— 它每次都要重新初始化
     * GPU 上下文，这 60ms 全花在别的进程里（Java 侧看不到）。
     * 每 3 秒 fork 一次 = 每小时 1200 次 = 每小时约 71 秒 CPU。
     *
     * 改成常驻一个 nvidia-smi -l 1：启动一次（约 70ms），
     * 之后每秒它自己输出一行，直接读它的 stdout 即可。
     * 每小时 CPU 从 71 秒降到 0.07 秒。
     */
    static class GpuPoller extends Thread {
        volatile int usage = -1;
        volatile boolean running = true;
        private Process proc;

        GpuPoller() {
            setDaemon(true);
            // 兜底：进程退出时把子进程带走。
            //
            // 正常退出走 exitApp() -> metrics.stop()，会杀掉它；
            // 但 System.exit、异常退出、Ctrl+C 这些路走不到那里，
            // 子进程 nvidia-smi 就会变成孤儿，一直每秒轮询一次 GPU 直到手动结束。
            // 钩子能兜住前三种（只有任务管理器强杀兜不住）。
            Runtime.getRuntime().addShutdownHook(new Thread(this::kill, "gpu-poller-shutdown"));
        }

        @Override public void run() {
            try {
                proc = new ProcessBuilder("nvidia-smi",
                        "--query-gpu=utilization.gpu", "--format=csv,noheader,nounits",
                        "-l", "1")
                        .redirectErrorStream(true)
                        .start();
                java.io.BufferedReader br = new java.io.BufferedReader(
                        new java.io.InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8));
                String line;
                while (running && (line = br.readLine()) != null) {
                    if (line.isBlank()) continue;
                    usage = parseUsage(line);
                }
            } catch (Exception e) {
                usage = -1;
            } finally {
                // nvidia-smi 退出（驱动重装、显卡切换等）：
                // 退回「单次查询」，但别立刻疯狂重启。
                kill();
                while (running) {
                    try { Thread.sleep(3000); } catch (InterruptedException e) { return; }
                    if (!running) return;
                    try {
                        usage = oneShot();
                        return;
                    } catch (Exception ignored) {
                        usage = -1;
                    }
                }
            }
        }

        /** 解析一行输出（形如 12 或 12, 34）。 */
        private static int parseUsage(String line) {
            java.util.regex.Matcher m =
                    java.util.regex.Pattern.compile("(\\d+)").matcher(line);
            return m.find() ? Integer.parseInt(m.group(1)) : -1;
        }

        /** 退回单次查询（常驻进程起不来时的兜底）。 */
        private int oneShot() throws Exception {
            Process p = new ProcessBuilder("nvidia-smi",
                    "--query-gpu=utilization.gpu", "--format=csv,noheader,nounits")
                    .redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            p.waitFor();
            return parseUsage(out);
        }

        private void kill() {
            Process p = proc;
            proc = null;
            if (p != null) p.destroy();
        }

        /** 停掉轮询（退出程序时调用）。 */
        void shutdown() {
            running = false;
            kill();
        }
    }
}