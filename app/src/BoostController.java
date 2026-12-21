/**
 * 强冷控制 —— 本程序唯一的核心业务，独立于界面。
 *
 * 之前开关、看门狗补回、自动温控、模式恢复这些逻辑都塞在 FanControl 里，
 * 和界面代码混在一起：改 UI 可能碰坏风扇控制，反之亦然，而且没法单独测。
 *
 * 现在界面只做两件事：**显示状态** + **转发用户意图**；
 * 「怎么写 EC、什么时候补回、什么时候恢复」全在这里。
 */
public class BoostController {

    /** 状态回调（界面用）。 */
    public interface Listener {
        /** 强冷开关状态变了，界面刷新按钮/标签/托盘。 */
        void onBoostChanged(boolean on);
        /** 要写一条日志。 */
        void onLog(String level, String msg);
    }

    private final Ec ec;
    private final Listener listener;

    private boolean on = false;        // EC 当前是否处于强冷
    private boolean wanted = false;    // 用户意图：希望强冷开着
    private int savedMode = 0x00;      // 开强冷前的模式值
    private long lastReassertAt = 0;
    private int reassertCount = 0;
    private boolean busy = false;
    private long lastToggleAt = 0;     // 连点去抖

    public BoostController(Ec ec, Listener listener) {
        this.ec = ec;
        this.listener = listener;
    }

    // ==================== 状态 ====================

    public boolean isOn() { return on; }
    public boolean isBusy() { return busy; }
    public int reassertCount() { return reassertCount; }

    // ==================== 意图 ====================

    /** 手动 / 托盘触发的切换。 */
    public void toggle(String source) {
        if (ec == null) {
            listener.onLog("错误", "EC 未连接，无法操作");
            return;
        }
        if (busy) return;
        // 连点去抖：一次操作至少间隔 400ms，避免把 EC 和日志刷成刷屏
        long now = System.currentTimeMillis();
        if (now - lastToggleAt < 400) return;
        lastToggleAt = now;
        setBoost(!on, source);
    }

    /** 直接设置强冷开关。 */
    public void setBoost(boolean target, String source) {
        busy = true;
        try {
            if (target) {
                int old = ec.setBit(Ec.ADDR_FAN_MODE, Ec.BIT_BOOST);
                if (old < 0) {
                    listener.onLog("错误", "开启强冷失败：" + ec.lastError());
                    return;
                }
                savedMode = old & ~Ec.BIT_BOOST;
                ec.write(Ec.ADDR_BOOST_TRIGGER, 0x04);
                on = true;
                wanted = true;
                int after = ec.read(Ec.ADDR_FAN_MODE);
                if (after >= 0 && (after & Ec.BIT_BOOST) == 0) {
                    listener.onLog("警告", "强冷位写入后又被清除（0x751 读回 0x"
                            + String.format("%02X", after) + "），可能被官方服务覆盖");
                } else {
                    listener.onLog("动作", source + "开启强冷（0x751: 0x"
                            + String.format("%02X", old) + " → 0x"
                            + String.format("%02X", after < 0 ? -1 : after) + "）");
                }
            } else {
                restoreMode();
                wanted = false;
                listener.onLog("动作", source + "关闭强冷，已恢复模式 0x"
                        + String.format("%02X", savedMode) + "（" + Ec.describeMode(savedMode) + "）");
            }
            listener.onBoostChanged(on);
        } catch (Exception ex) {
            listener.onLog("错误", "操作失败：" + ex.getMessage());
        } finally {
            busy = false;
        }
    }

    /**
     * 每次读到 0x751 时调用。
     * 官方服务偶尔会把强冷位改回去 —— 按设置决定是否补回。
     */
    public void onModeRead(int mode, boolean keepEnabled) {
        if (mode < 0) return;
        boolean now = (mode & Ec.BIT_BOOST) != 0;
        if (now == on) return;
        if (!now && wanted && keepEnabled) {
            reassert(mode);
        } else {
            listener.onLog("警告", "检测到强冷状态被外部改变：" + Ec.describeMode(mode)
                    + "（可能与官方控制台冲突）");
            on = now;
            listener.onBoostChanged(on);
        }
    }

    /** 自动温控：按 CPU/GPU 较高温度自动开关强冷。 */
    public void autoLogic(int cpuTemp, int gpuTemp, int onThreshold, int offThreshold) {
        if (cpuTemp < 0 || gpuTemp < 0) return;
        int hot = Math.max(cpuTemp, gpuTemp);
        if (!on && hot >= onThreshold) setBoost(true, "自动");
        else if (on && hot <= offThreshold) setBoost(false, "自动");
    }

    /** 启动时从 EC 同步一次状态。 */
    public void syncFromEc(int mode) {
        if (mode < 0) return;
        savedMode = mode & ~Ec.BIT_BOOST;
        on = (mode & Ec.BIT_BOOST) != 0;
        wanted = on;
        listener.onBoostChanged(on);
    }

    /** 退出前把风扇恢复到原模式。 */
    public void restoreBeforeExit() {
        if (ec == null || !on) return;
        try {
            restoreMode();
        } catch (Exception ignored) {
        }
    }

    // ==================== 内部 ====================

    /** 被官方服务改回后自动补回强冷（5 秒内最多补一次，避免来回抖动）。 */
    private void reassert(int mode) {
        long now = System.currentTimeMillis();
        if (now - lastReassertAt < 5000) return;
        lastReassertAt = now;
        try {
            int old = ec.setBit(Ec.ADDR_FAN_MODE, Ec.BIT_BOOST);
            if (old < 0) {
                listener.onLog("错误", "自动重开强冷失败：" + ec.lastError());
                return;
            }
            ec.write(Ec.ADDR_BOOST_TRIGGER, 0x04);
            int after = ec.read(Ec.ADDR_FAN_MODE);
            reassertCount++;
            if (after >= 0 && (after & Ec.BIT_BOOST) != 0) {
                on = true;
                listener.onLog("自动", "官方服务把模式改回 " + Ec.describeMode(mode)
                        + "，已自动重新开启强冷（累计第 " + reassertCount + " 次）");
            } else {
                on = false;
                listener.onLog("警告", "自动重开失败，0x751 读回 0x"
                        + String.format("%02X", after) + "，可能被官方服务持续压制");
            }
            listener.onBoostChanged(on);
        } catch (Exception ex) {
            listener.onLog("错误", "自动重开异常：" + ex.getMessage());
        }
    }

    /** 写回开强冷之前的模式。 */
    private void restoreMode() {
        ec.write(Ec.ADDR_FAN_MODE, savedMode);
        on = (ec.read(Ec.ADDR_FAN_MODE) & Ec.BIT_BOOST) != 0;
    }
}
