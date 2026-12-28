import java.awt.*;
import java.awt.image.BufferedImage;
import javax.swing.UIManager;

/**
 * 曲线「按位移重绘」的回归测试。
 *
 * 优化后：曲线不再每帧都重绘，而是位移够了才重绘。
 * 这里验证两件事：
 *   1. 位移不够时确实不重绘（省下来的就是这部分）
 *   2. 曲线该动的时候还是动 —— 不会为了省 CPU 把动画弄没了
 */
public class TestSparkPaint {

    private static final int W = 280, H = 56;

    private static int failures = 0;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "PASS  " : "FAIL  ") + what);
        if (!ok) failures++;
    }

    /** 找出曲线最右端那个实心点（最新采样点）的横坐标。 */
    private static int headX(Glass.Sparkline sp) {
        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        sp.paintComponent(g);
        g.dispose();
        for (int x = W - 1; x >= 0; x--)
            for (int y = 0; y < H; y++) {
                int argb = img.getRGB(x, y);
                int a = (argb >>> 24) & 255;
                int r = (argb >> 16) & 255, gg = (argb >> 8) & 255, b = argb & 255;
                if (a > 200 && Math.abs(r - 0xFF) < 40
                        && Math.abs(gg - 0x6B) < 40 && Math.abs(b - 0x5E) < 40) return x;
            }
        return -1;
    }

    public static void main(String[] args) throws Exception {
        try { UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName()); } catch (Exception ignored) {}

        Glass.Sparkline sp = new Glass.Sparkline(120);
        sp.setAccent(new Color(0xFF6B5E), Theme.DARK);
        sp.setSize(W, H);
        for (int i = 0; i < 60; i++) sp.push(0.5f);

        // 1. 立刻重绘一次（有新样本，必须画）
        int x0 = headX(sp);
        check(x0 > 0, "有数据时能画出曲线 最新点 x=" + x0);

        // 2. 连续快速 tick（位移很小）—— 不该反复重绘
        int before = repaintCount(sp);
        for (int i = 0; i < 5; i++) sp.tick();
        int after = repaintCount(sp);
        check(after - before <= 1,
                String.format("位移不够时不重绘（5 次 tick 只重绘 %d 次）", after - before));

        // 3. 等足够久（位移够了）—— 必须重绘
        //    曲线的时间窗口是 120 秒，滚动 264px/120s = 2.2px/s，
        //    要攒够 2 像素得等约 1 秒（窗口 60 秒时只要 0.5 秒）。
        Thread.sleep(1000);
        sp.tick();
        check(repaintCount(sp) > after, "位移够了会重绘");

        // 4. 曲线确实随时间左移
        int p1 = headX(sp);
        Thread.sleep(1000);
        sp.tick();
        int p2 = headX(sp);
        check(p2 < p1, String.format("曲线随时间左移 %d -> %d", p1, p2));
        check(p1 - p2 >= 1 && p1 - p2 <= 4,
                String.format("滚动速度约 2.2 像素/秒（1 秒 2~3 像素），实测 %d 像素", p1 - p2));

        System.out.println(failures == 0 ? "ALL PASS" : (failures + " FAILURE(S)"));
        System.exit(failures == 0 ? 0 : 1);
    }

    /** 数一数这个 Sparkline 请求了多少次重绘。 */
    private static int repaintCount(Glass.Sparkline sp) {
        try {
            java.lang.reflect.Field f = Glass.Sparkline.class.getDeclaredField("repaintCount");
            f.setAccessible(true);
            return f.getInt(sp);
        } catch (Exception e) {
            return -1;
        }
    }
}