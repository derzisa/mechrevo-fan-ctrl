import java.lang.reflect.Field;

/**
 * 回归测试：大数字的缓动。
 *
 * 老问题：每帧走 25% 的差值，看着像「一秒内收敛」，实际要 17~22 帧
 * （1.7~2.2 秒）才停 —— 比 1.5 秒一次的采样周期还长，
 * 于是数字永远在缓动、永远在重绘。
 *
 * 现在缓动按真实时间推进，必须保证：
 *   1) 时长有上限（不超过采样周期）
 *   2) 位移越大给的时间越多，但封顶
 *   3) 时长到了就真的停 —— 不再无限缓动
 */
public class TestNumberEase {

    static Field fValue, fDur;
    static NumberView nv;

    public static void main(String[] args) throws Exception {
        nv = new NumberView(Theme.DARK, new java.awt.Color(0xFF6B5E));
        fValue = NumberView.class.getDeclaredField("value");
        fDur = NumberView.class.getDeclaredField("animDurMs");
        fValue.setAccessible(true);
        fDur.setAccessible(true);

        // ---- 1) 位移越大，时长越长，但封顶 ----
        nv.setTarget(45);
        nv.tick();
        check(value() == 45.0, "首次赋值应直接到位");

        nv.setTarget(55);            // +10 点
        check(dur() == 300, "10 点的位移应给 300ms，实际 " + dur());
        nv.setTarget(45);
        nv.tick();
        nv.setTarget(150);           // +105 点
        check(dur() == 1000, "105 点的位移应封顶 1000ms，实际 " + dur());
        nv.setTarget(45);
        nv.tick();
        nv.setTarget(45.2);          // +0.2 点
        check(dur() == 300, "0.2 点的位移也应给下限 300ms，实际 " + dur());

        // ---- 2) 时长到了就停，不再无限缓动 ----
        nv.setTarget(45);
        nv.tick();
        nv.setTarget(60);            // +15 点 -> 300ms
        check(dur() == 300, "15 点的位移应给 300ms，实际 " + dur());

        // 模拟「时间到了」：直接推进 animStartMs
        Field fStart = NumberView.class.getDeclaredField("animStartMs");
        fStart.setAccessible(true);
        fStart.setLong(nv, System.currentTimeMillis() - dur() - 50);
        nv.tick();
        check(value() == 60.0, "过了时长就该到位，实际 " + value());

        // ---- 3) 到位之后不再自己动 ----
        double before = value();
        for (int i = 0; i < 20; i++) nv.tick();
        check(value() == before, "到位后不该再变，实际 " + value() + " -> " + value());

        // ---- 4) 目标没变就不该重新起一段动画 ----
        long d0 = dur();
        nv.setTarget(60);
        check(dur() == d0, "目标没变时不该重置时长");

        System.out.println("TestNumberEase 全部通过");
    }

    static double value() throws Exception { return fValue.getDouble(nv); }
    static long dur() throws Exception { return fDur.getLong(nv); }

    static void check(boolean ok, String msg) {
        if (!ok) {
            System.out.println("  失败：" + msg);
            System.exit(1);
        }
    }
}
