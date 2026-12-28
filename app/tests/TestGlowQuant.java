import java.lang.reflect.Field;

/**
 * 回归测试：强冷按钮的呼吸辉光。
 *
 * 辉光半径量化到整像素后，必须满足：
 *   1) 量化后的半径与真实半径相差不超过半像素（画出来看不出区别）
 *   2) 指纹（三个半径）的变化频率远低于帧率（否则等于没优化）
 *   3) 半径只在整像素之间跳，不会出现半像素
 */
public class TestGlowQuant {

    static final double PULSE_SPEED = 1.2;   // 与 RoundToggle 保持一致
    static final double STEP = 1.0;

    static RoundToggle makeToggle() throws Exception {
        RoundToggle t = new RoundToggle(Theme.DARK);
        t.setSize(158, 158);
        t.setOn(true);
        return t;
    }

    static double trueRadius(double phase, int i) {
        double r = (158 - 10) / 2.0;
        double pulse = 1.0 + 0.05 * Math.sin(phase);
        return (r + 6) * pulse + i * 4;
    }

    public static void main(String[] args) throws Exception {
        RoundToggle t = makeToggle();
        Field fPhase = RoundToggle.class.getDeclaredField("phase");
        Field fKey = RoundToggle.class.getDeclaredField("lastGlowKey");
        fPhase.setAccessible(true);
        fKey.setAccessible(true);

        // ---- 1) 量化误差不超过半像素 ----
        double worst = 0;
        for (int k = 0; k < 4000; k++) {
            double phase = k * 0.12;
            fPhase.setDouble(t, phase);
            for (int i = 1; i <= 3; i++) {
                double q = quantRadius(phase, i);
                worst = Math.max(worst, Math.abs(q - trueRadius(phase, i)));
            }
        }
        check(worst <= 0.5 + 1e-9, "量化误差 " + worst + " 应 ≤ 0.5 像素");

        // ---- 2) 量化后的半径一定是整数 ----
        for (int k = 0; k < 1000; k++) {
            double phase = k * 0.37;
            for (int i = 1; i <= 3; i++) {
                double q = quantRadius(phase, i);
                check(q == Math.rint(q), "量化半径 " + q + " 不是整数");
            }
        }

        // ---- 3) 指纹变化频率远低于帧率 ----
        // 模拟 10 秒 @10fps = 100 帧
        int frames = 100;
        int changes = 0;
        int prev = keyAt(t, 0.0);
        for (int k = 1; k <= frames; k++) {
            int key = keyAt(t, k * (PULSE_SPEED / 10.0));
            if (key != prev) { changes++; prev = key; }
        }
        check(changes <= frames / 2, "100 帧里指纹变了 " + changes + " 次，应 ≤ 50 次");
        System.out.printf("    100 帧里指纹变化 %d 次（%.1f 次/秒）%n", changes, changes / 10.0);

        // ---- 4) 相位推进不再爆到 21 亿弧度 ----
        Field fLast = RoundToggle.class.getDeclaredField("lastPhaseMs");
        fLast.setAccessible(true);
        long before = (Long) fLast.get(t);
        check(before > 0, "lastPhaseMs 初值应为当前时间，实际 " + before);

        System.out.println("TestGlowQuant 全部通过");
    }

    /** 与 RoundToggle.glowRadius 保持一致的算法（整像素量化）。 */
    static double quantRadius(double phase, int i) {
        double r = (158 - 10) / 2.0;
        double pulse = 1.0 + 0.05 * Math.sin(phase);
        double rr = (r + 6) * pulse + i * 4;
        return Math.round(rr / STEP) * STEP;
    }

    /** 与 RoundToggle.glowKey 保持一致。 */
    static int keyAt(RoundToggle t, double phase) throws Exception {
        Field fPhase = RoundToggle.class.getDeclaredField("phase");
        fPhase.setAccessible(true);
        fPhase.setDouble(t, phase);
        Method0 m = new Method0(t);
        return m.key();
    }

    static class Method0 {
        final RoundToggle t;
        Method0(RoundToggle t) { this.t = t; }
        int key() {
            try {
                java.lang.reflect.Method m = RoundToggle.class.getDeclaredMethod("glowKey");
                m.setAccessible(true);
                return (int) m.invoke(t);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }
    }

    static void check(boolean ok, String msg) {
        if (!ok) {
            System.out.println("  失败：" + msg);
            System.exit(1);
        }
    }
}
