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
    private final GpuPoller gpuPoller = new GpuPoller();

    public final Reading cpu = new Reading();
    public final Reading gpu = new Reading();
    public int mode = -1;            // 0x751 当前值

    public FanMetrics(Ec ec) {
        this.ec = ec;
        gpuPoller.start();
    }

    /** 停止后台轮询。 */
    public void stop() {
        gpuPoller.running = false;
    }

    /** 采一轮：读寄存器 + 取占用率。 */
    public void sample() {
        cpu.rpm = ec.readWordBE(Ec.ADDR_CPU_FAN_RPM_HI, Ec.ADDR_CPU_FAN_RPM_LO);
        gpu.rpm = ec.readWordBE(Ec.ADDR_GPU_FAN_RPM_HI, Ec.ADDR_GPU_FAN_RPM_LO);
        cpu.temp = ec.read(Ec.ADDR_CPU_TEMP);
        gpu.temp = ec.read(Ec.ADDR_GPU_TEMP);

        int cRaw = ec.read(Ec.ADDR_FAN_L_DUTY);
        int gRaw = ec.read(Ec.ADDR_FAN_R_DUTY);
        cpu.duty = cRaw >= 0 ? Ec.rawToPct(cRaw) : -1;
        gpu.duty = gRaw >= 0 ? Ec.rawToPct(gRaw) : -1;   // rawToPct 返回 double

        cpu.usage = Ec.cpuUsagePercent();
        gpu.usage = gpuPoller.usage;

        mode = ec.read(Ec.ADDR_FAN_MODE);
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
     */
    static class GpuPoller extends Thread {
        volatile int usage = -1;
        volatile boolean running = true;

        GpuPoller() { setDaemon(true); }

        @Override public void run() {
            while (running) {
                try {
                    Process p = new ProcessBuilder("nvidia-smi",
                            "--query-gpu=utilization.gpu", "--format=csv,noheader,nounits")
                            .redirectErrorStream(true).start();
                    String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                    p.waitFor();
                    java.util.regex.Matcher m =
                            java.util.regex.Pattern.compile("(\\d+)").matcher(out);
                    usage = m.find() ? Integer.parseInt(m.group(1)) : -1;
                } catch (Exception e) {
                    usage = -1;
                }
                try { Thread.sleep(3000); } catch (InterruptedException e) { return; }
            }
        }
    }
}
