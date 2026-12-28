import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;

/**
 * 机械革命 / Uniwill 平台 EC（嵌入式控制器）访问层 + 风扇协议。
 *
 * 实现方式：JDK 25 自带的 FFM API（java.lang.foreign），
 * 直接调用 Win32 的 CreateFileW / DeviceIoControl，无需 JNI、无需 JNA、无第三方依赖。
 *
 * 链路：本程序 → DeviceIoControl → UWACPIDriver.sys → ACPI EVAL(ECRR/ECRW) → EC RAM
 *
 * 协议依据（对官方 GCUService 的独立逆向，两个项目交叉验证）：
 *   · Open-Mechrevo-FanSlider   (github.com/nemoiwkryang/Open-Mechrevo-FanSlider)
 *   · jialong-control-protocol  (github.com/roxyyn0304/jialong-control-protocol)
 *
 * ⚠️ 安全红线：严禁向 IOCTL 传 40 字节 ACPI "AeiC" 结构 ——
 *    驱动会把前 4 字节当 EC 地址，读到非法高地址导致 BSOD 0xA5。本类只传 4/8 字节。
 */
public class Ec implements AutoCloseable {

    // ==================== IOCTL ====================
    private static final int GENERIC_READ = 0x80000000;
    private static final int GENERIC_WRITE = 0x40000000;
    private static final int FILE_SHARE_RW = 3;
    private static final int OPEN_EXISTING = 3;

    private static final int IOCTL_EC_READ = 0x9C40A488;   // 输入 4B 地址 → 输出 4B, 值在 [0]
    private static final int IOCTL_EC_WRITE = 0x9C40A48C;  // 输入 8B = [addr:4][value:4]

    // ==================== 风扇协议常量 ====================
    public static final int ADDR_FAN_MODE = 0x751;
    /** 旷世 G16 自定义曲线接管模式。必须先切到该模式，再打开曲线门控。 */
    public static final int MODE_CUSTOM = 0x80;
    public static final int ADDR_FAN_USER_SPEED = 0x787;
    public static final int ADDR_CUSTOM_FLAG = 0x726;
    public static final int ADDR_FAN_RESPECTIVE = 0x7C5;
    public static final int ADDR_FAN_TRIGGER = 0x7C6;
    public static final int ADDR_AP_EXIST = 0x741;
    public static final int ADDR_CUSTOMER_LIGHT = 0x727;
    public static final int ADDR_BOOST_TRIGGER = 0x768;
    public static final int ADDR_QKEY_MODE = 0x782;

    public static final int BIT_CUSTOM_FLAG = 0x80;
    public static final int BIT_RESPECTIVE = 0x80;
    public static final int BIT_TRIGGER = 0x04;
    public static final int BIT_AP_EXIST = 0x01;
    public static final int BIT_CUSTOMER_LIGHT = 0x40;
    public static final int BIT_BOOST = 0x40;

    // ---- 曲线表区（参考实现，GUI 当前不调用）----
    // ⚠️ 图形界面已移除「自定义转速」功能：EC 直写曲线会和官方 GCUService
    // 抢控制权，实测抢不过（官方会把曲线改回默认值）。下面这些地址以及
    // constantCurve() / arm() / writeCurve() 只作协议参考与实验使用
    // （见 python/exp_custom.py）。它们完整记录了协议细节：门控位、
    // 0x727 隐藏解锁位、以及「曲线首点必须为 0」这条硬性规则。
    public static final int ADDR_CPU_TBL_DUTY0 = 0xF20;
    public static final int ADDR_GPU_TBL_DUTY0 = 0xF50;
    public static final int TBL_POINTS = 16;
    public static final int DUTY_SCALE = 2;
    public static final int DUTY_MAX = 200;

    public static final int ADDR_CPU_FAN_RPM_HI = 0x464;
    public static final int ADDR_CPU_FAN_RPM_LO = 0x465;
    public static final int ADDR_GPU_FAN_RPM_HI = 0x46C;
    public static final int ADDR_GPU_FAN_RPM_LO = 0x46D;
    public static final int ADDR_FAN_L_DUTY = 0x75B;
    public static final int ADDR_FAN_R_DUTY = 0x75C;
    public static final int ADDR_CPU_TEMP = 0x44C;
    public static final int ADDR_GPU_TEMP = 0x44F;

    /** 接管时要快照 + 武装的寄存器。 */
    public static final int[] SNAPSHOT_ADDRS = {
            ADDR_FAN_MODE, ADDR_CUSTOM_FLAG, ADDR_FAN_RESPECTIVE,
            ADDR_FAN_TRIGGER, ADDR_AP_EXIST, ADDR_CUSTOMER_LIGHT,
            ADDR_FAN_USER_SPEED, ADDR_QKEY_MODE
    };

    // ==================== 鼠标键状态 ====================
    public static final int VK_LBUTTON = 0x01;
    public static final int VK_RBUTTON = 0x02;
    public static final int VK_MBUTTON = 0x04;
    /** 任意鼠标键当前是否处于按下状态（全局，与焦点无关）。 */
    public static boolean anyMouseButtonDown() {
        return mouseButtonDown(VK_LBUTTON) || mouseButtonDown(VK_RBUTTON) || mouseButtonDown(VK_MBUTTON);
    }
    public static boolean mouseButtonDown(int vkey) {
        try {
            short s = (short) MF_ASYNC_KEY_STATE.invokeExact((int) vkey);
            return (s & 0x8000) != 0;
        } catch (Throwable t) {
            return false;
        }
    }

    // ==================== CPU 占用率 ====================
    private static long lastIdle, lastKernel, lastUser;

    /**
     * CPU 占用率（百分比，0~100）。首次调用没有基线，返回 -1。
     * 用 GetSystemTimes 读内核/用户/空闲时间，是 Windows 上最省的开销。
     */
    public static int cpuUsagePercent() {
        try (Arena a = Arena.ofConfined()) {
            var idle = a.allocate(8, 8);
            var kernel = a.allocate(8, 8);
            var user = a.allocate(8, 8);
            if ((int) MF_GET_SYSTEM_TIMES.invokeExact(idle, kernel, user) == 0) return -1;
            long i = ftValue(idle), k = ftValue(kernel), u = ftValue(user);
            if (lastIdle == 0 && lastKernel == 0 && lastUser == 0) {
                lastIdle = i; lastKernel = k; lastUser = u;
                return -1;
            }
            long dIdle = i - lastIdle;
            long dTotal = (k - lastKernel) + (u - lastUser);
            lastIdle = i; lastKernel = k; lastUser = u;
            if (dTotal <= 0) return -1;
            long pct = Math.round(100.0 * (dTotal - dIdle) / dTotal);
            return (int) Math.max(0, Math.min(100, pct));
        } catch (Throwable t) {
            return -1;
        }
    }

    /** FILETIME 是两个 DWORD，拼成 100ns 单位的计数。 */
    private static long ftValue(MemorySegment seg) {
        long lo = seg.get(ValueLayout.JAVA_INT, 0) & 0xFFFFFFFFL;
        long hi = seg.get(ValueLayout.JAVA_INT, 4) & 0xFFFFFFFFL;
        return (hi << 32) | lo;
    }

    // ==================== 窗口特效（DWM） ====================
    /**
     * 按窗口标题找句柄。DWM 特效需要 HWND，Java 没有公开 API，这里走 Win32。
     * 注意 FindWindowW 的参数顺序：先类名（NULL 表示任意），后窗口标题。
     */
    public static long findWindowByTitle(String title) {
        try (Arena a = Arena.ofConfined()) {
            byte[] bytes = title.getBytes(java.nio.charset.StandardCharsets.UTF_16LE);
            var seg = a.allocate(bytes.length + 2, 2);
            MemorySegment.copy(bytes, 0, seg, ValueLayout.JAVA_BYTE, 0, bytes.length);
            seg.set(ValueLayout.JAVA_CHAR, bytes.length / 2, (char) 0);   // 结尾 null
            return (long) MF_FIND_WINDOW.invokeExact(MemorySegment.NULL, seg);
        } catch (Throwable t) {
            return 0;
        }
    }

    /**
     * 打开 Windows 11 的系统级毛玻璃背景。
     * acrylic=true → Acrylic（更透，适合浮层）；false → Mica（更沉稳，适合主窗口）。
     * 返回是否成功（Win10 或不支持时返回 false，调用方自行降级）。
     */
    public static boolean enableSystemBackdrop(long hwnd, boolean acrylic) {
        if (hwnd == 0) return false;
        try (Arena a = Arena.ofConfined()) {
            var v = a.allocate(ValueLayout.JAVA_INT);
            v.set(ValueLayout.JAVA_INT, 0, acrylic ? 3 : 2);
            int hr = (int) MF_DWM_SET_ATTR.invokeExact(hwnd, 38, v, 4);   // DWMWA_SYSTEMBACKDROP_TYPE
            var c = a.allocate(ValueLayout.JAVA_INT);
            c.set(ValueLayout.JAVA_INT, 0, 2);                            // DWMWCP_ROUND
            MF_DWM_SET_ATTR.invokeExact(hwnd, 33, c, 4);                  // DWMWA_WINDOW_CORNER_PREFERENCE
            return hr == 0;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 提前把原生库和方法句柄准备好。
     *
     * 加载 kernel32 / user32 / dwmapi 并建立 downcallHandle 全在类的静态初始化里，
     * 实测要 ~100ms。原来它发生在 EDT 上（第一次 new Ec() 时），
     * 窗口因此晚 100ms 才出现。
     *
     * 静态初始化与线程无关，放到后台线程上先跑，UI 就能边建边等。
     * 注意：这只是**加载**，不碰 EC 设备 —— 设备的打开和读写仍在 EDT 上，
     * 风扇控制的时序一点没变。
     */
    public static void warmUp() {
        // 调用本方法本身就触发了类的静态初始化（原生库和方法句柄都在那里）。
        // 这里再确认一下初始化确实完成了。
        if (K32 == null) throw new IllegalStateException("FFM 初始化失败");
    }

    // ==================== FFM 绑定 ====================
    private static final Linker LINKER = Linker.nativeLinker();
    private static final SymbolLookup K32 =
            SymbolLookup.libraryLookup("kernel32.dll", Arena.global());
    /** GetAsyncKeyState 属于 user32，不在 kernel32。 */
    private static final SymbolLookup U32 =
            SymbolLookup.libraryLookup("user32.dll", Arena.global());

    private static final MethodHandle MF_CREATE;
    private static final MethodHandle MF_IOCTL;
    private static final MethodHandle MF_CLOSE;
    private static final MethodHandle MF_LASTERR;
    private static final MethodHandle MF_ASYNC_KEY_STATE;
    private static final MethodHandle MF_GET_SYSTEM_TIMES;
    private static final MethodHandle MF_FIND_WINDOW;
    private static final MethodHandle MF_DWM_SET_ATTR;

    static {
        try {
            MF_CREATE = LINKER.downcallHandle(K32.find("CreateFileW").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_LONG,
                            ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                            ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                            ValueLayout.ADDRESS));
            MF_IOCTL = LINKER.downcallHandle(K32.find("DeviceIoControl").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT,
                            ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT,
                            ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                            ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                            ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            MF_CLOSE = LINKER.downcallHandle(K32.find("CloseHandle").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG));
            MF_LASTERR = LINKER.downcallHandle(K32.find("GetLastError").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT));
            // GetAsyncKeyState：读全局按键状态，与焦点无关。
            // 托盘菜单要用它判断「用户在菜单外按了鼠标键」——那种点击会落到
            // 任务栏或别的程序窗口上，我们的玻璃窗收不到事件。
            MF_ASYNC_KEY_STATE = LINKER.downcallHandle(U32.find("GetAsyncKeyState").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_SHORT,
                            ValueLayout.JAVA_INT));
            // CPU 占用率：GetSystemTimes 在 kernel32
            MF_GET_SYSTEM_TIMES = LINKER.downcallHandle(K32.find("GetSystemTimes").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT,
                            ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            // 找窗口：FindWindowW 在 user32，参数是 (类名, 窗口标题)
            MF_FIND_WINDOW = LINKER.downcallHandle(U32.find("FindWindowW").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_LONG,
                            ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            // DWM 背景特效：dwmapi.dll
            SymbolLookup dwm = SymbolLookup.libraryLookup("dwmapi.dll", Arena.global());
            MF_DWM_SET_ATTR = LINKER.downcallHandle(dwm.find("DwmSetWindowAttribute").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT,
                            ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT,
                            ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
        } catch (Throwable t) {
            throw new ExceptionInInitializerError(t);
        }
    }

    private final long handle;
    private final String device;
    private String lastError;

    public Ec() throws Exception {
        String[] candidates = {"\\\\.\\ACPIDriver", "\\\\.\\UWACPIDriver"};
        long h = -1L;
        String used = null;
        int lastErr = 0;

        for (String path : candidates) {
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment dev = arena.allocateFrom(path, StandardCharsets.UTF_16LE);
                h = (long) MF_CREATE.invokeExact(dev,
                        GENERIC_READ | GENERIC_WRITE, FILE_SHARE_RW,
                        MemorySegment.NULL, OPEN_EXISTING, 0, MemorySegment.NULL);
                if (h != -1L) {
                    used = path;
                    break;
                }
                lastErr = (int) MF_LASTERR.invokeExact();
            } catch (Throwable t) {
                lastErr = -2;
            }
        }

        if (h == -1L) {
            throw new Exception("无法打开 EC 驱动设备（WinError " + lastErr + "）。\n"
                    + "常见原因：① 未以管理员身份运行  ② 未安装官方控制中心");
        }
        this.handle = h;
        this.device = used;
    }

    public String device() {
        return device;
    }

    public String lastError() {
        return lastError;
    }

    /**
     * 读 1 字节 EC RAM。失败返回 -1。
     *
     * 注：IOCTL 的输出缓冲是 4 字节，但驱动只填第 1 个字节（实测其余三个恒为 0），
     * 所以「一次读回相邻地址」的办法走不通 —— 相邻的两个值仍得读两次。
     */
    public int read(int addr) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment in = arena.allocate(4);
            in.set(ValueLayout.JAVA_INT, 0, addr);
            MemorySegment out = arena.allocate(4);
            MemorySegment ret = arena.allocate(4);

            int ok = (int) MF_IOCTL.invokeExact(handle, IOCTL_EC_READ,
                    in, 4, out, 4, ret, MemorySegment.NULL);
            if (ok == 0) {
                lastError = String.format("ECREAD 0x%03X 失败", addr);
                return -1;
            }
            return out.get(ValueLayout.JAVA_BYTE, 0) & 0xFF;
        } catch (Throwable t) {
            lastError = t.getMessage();
            return -1;
        }
    }

    /** 写 1 字节 EC RAM。 */
    public boolean write(int addr, int value) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment in = arena.allocate(8);
            in.set(ValueLayout.JAVA_INT, 0, addr);
            in.set(ValueLayout.JAVA_INT, 4, value & 0xFF);
            MemorySegment out = arena.allocate(4);
            MemorySegment ret = arena.allocate(4);

            int ok = (int) MF_IOCTL.invokeExact(handle, IOCTL_EC_WRITE,
                    in, 8, out, 4, ret, MemorySegment.NULL);
            if (ok == 0) {
                lastError = String.format("ECWRITE 0x%03X 失败", addr);
                return false;
            }
            return true;
        } catch (Throwable t) {
            lastError = t.getMessage();
            return false;
        }
    }

    /** 读-改-写：置位。返回原值；写入失败或被固件立即清除时返回 -1。 */
    public int setBit(int addr, int mask) {
        int cur = read(addr);
        if (cur < 0) return -1;
        int next = cur | mask;
        if (next != cur && (!write(addr, next) || (read(addr) & mask) != mask)) {
            lastError = String.format("0x%03X 的 bit 0x%02X 未生效", addr, mask);
            return -1;
        }
        return cur;
    }

    /** 读-改-写：清位。返回原值；写入失败时返回 -1。 */
    public int clearBit(int addr, int mask) {
        int cur = read(addr);
        if (cur < 0) return -1;
        int next = cur & (~mask & 0xFF);
        if (next != cur && (!write(addr, next) || (read(addr) & mask) != 0)) {
            lastError = String.format("0x%03X 的 bit 0x%02X 未清除", addr, mask);
            return -1;
        }
        return cur;
    }

    /** 写入后立即回读，防止把"驱动接受请求"误判为"EC 已生效"。 */
    private void writeVerified(int addr, int value) {
        if (!write(addr, value)) {
            throw new RuntimeException(String.format("写入失败 @0x%03X", addr));
        }
        int got = read(addr);
        if (got != value) {
            throw new RuntimeException(String.format(
                    "写入未生效 @0x%03X：期望 0x%02X，回读 0x%02X",
                    addr, value, got));
        }
    }

    /** 大端 16 位读（风扇 RPM）。 */
    public int readWordBE(int hiAddr, int loAddr) {
        int hi = read(hiAddr);
        int lo = read(loAddr);
        if (hi < 0 || lo < 0) return -1;
        return (hi << 8) | lo;
    }

    // ==================== 协议辅助 ====================
    public static int pctToRaw(int pct) {
        return Math.max(0, Math.min(DUTY_MAX, Math.round(pct * (float) DUTY_SCALE)));
    }

    public static double rawToPct(int raw) {
        return raw < 0 ? -1 : Math.round(raw / (double) DUTY_SCALE * 10) / 10.0;
    }

    /** 定速曲线：所有点同值，首点强制 0（固件要求，否则整表被拒）。 */
    public static int[] constantCurve(int pct) {
        int[] c = new int[TBL_POINTS];
        java.util.Arrays.fill(c, pct);
        c[0] = 0;
        return c;
    }

    public static String describeMode(int v) {
        if (v < 0) return "读取失败";
        switch (v) {
            case 0x00: return "Normal（EC 自动）";
            case 0x10: return "Turbo（狂暴）";
            case 0x40: return "FanBoost（强冷）";
            case 0x80: return "Custom（自定义）";
            case 0xA0: return "Custom + Turbo";
            case 0xE0: return "Custom + 强冷";
            default:
                if ((v & BIT_BOOST) != 0) return "强冷位 + 其它";
                if ((v & 0x80) != 0) return "Custom（自定义）";
                return String.format("0x%02X", v);
        }
    }

    // ==================== 控制序列 ====================
    // 以下 arm() / writeCurve() 属于「自定义曲线」参考实现，GUI 当前不调用。
    /**
     * 武装门控并解锁曲线写入。
     * 关键：0x727 bit6 是隐藏解锁位。冷启动后为 0，
     * 不置位则写入的曲线不生效（这是网上另一个逆向项目失败的根因）。
     */
    public void arm() {
        // 必须先进入自定义模式，再打开 RAM 曲线门控；Turbo/强冷下改表会被固件覆盖。
        writeVerified(ADDR_FAN_MODE, MODE_CUSTOM);
        sleep(1500); // 官方控制台切换自定义模式后约 1.5 秒才完成固件合并

        // 关键时序：先把提交门清零，最后再置 1 产生一次提交沿。
        if (clearBit(ADDR_FAN_TRIGGER, BIT_TRIGGER) < 0) {
            throw new RuntimeException("清除曲线提交门失败：" + lastError);
        }

        int[][] steps = {
                {ADDR_CUSTOM_FLAG, BIT_CUSTOM_FLAG},
                {ADDR_FAN_RESPECTIVE, BIT_RESPECTIVE},
                {ADDR_AP_EXIST, BIT_AP_EXIST},
                {ADDR_CUSTOMER_LIGHT, BIT_CUSTOMER_LIGHT},
        };
        for (int[] s : steps) {
            if (setBit(s[0], s[1]) < 0) {
                throw new RuntimeException(String.format(
                        "武装失败：0x%03X（%s）", s[0], lastError));
            }
        }
    }

    /** 写入曲线并逐点回读校验，然后用 0x7C6 bit2 的上升沿提交。 */
    public void writeCurve(int[] cpu, int[] gpu) {
        if (cpu.length != TBL_POINTS || gpu.length != TBL_POINTS) {
            throw new IllegalArgumentException("CPU/GPU 曲线必须各有 16 个点");
        }
        if (cpu[0] != 0 || gpu[0] != 0) {
            throw new IllegalArgumentException("曲线首点必须为 0");
        }
        writeTable(ADDR_CPU_TBL_DUTY0, cpu, "CPU");
        writeTable(ADDR_GPU_TBL_DUTY0, gpu, "GPU");
        writeVerified(ADDR_FAN_TRIGGER, BIT_TRIGGER);
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("等待 EC 模式切换时被中断", e);
        }
    }

    private void writeTable(int base, int[] curve, String name) {
        for (int i = 0; i < curve.length; i++) {
            int raw = pctToRaw(curve[i]);
            writeVerified(base + i, raw);
            int got = read(base + i);
            if (got != raw) {
                throw new RuntimeException(String.format(
                        "%s 曲线第 %d 点校验失败：期望 %d，回读 %d",
                        name, i, raw, got));
            }
        }
    }

    /** 交还 EC 自动控制。 */
    public void release() {
        clearBit(ADDR_CUSTOMER_LIGHT, BIT_CUSTOMER_LIGHT);
        clearBit(ADDR_FAN_RESPECTIVE, BIT_RESPECTIVE);
        clearBit(ADDR_FAN_TRIGGER, BIT_TRIGGER);
        clearBit(ADDR_CUSTOM_FLAG, BIT_CUSTOM_FLAG);
        clearBit(ADDR_AP_EXIST, BIT_AP_EXIST);
        write(ADDR_FAN_MODE, 0x00);
    }

    @Override
    public void close() {
        try {
            MF_CLOSE.invokeExact(handle);
        } catch (Throwable ignored) {
        }
    }
}
