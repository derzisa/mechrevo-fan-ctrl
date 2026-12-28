import java.awt.*;
import java.awt.image.BufferedImage;
import javax.swing.UIManager;

/**
 * 曲线「固定点数」后的回归测试。
 *
 * 固定点数之后有个坑：到底是取**最新**的 N 个样本，还是最老的 N 个。
 * 取错了画面不会报错，只会悄悄显示一段老历史 —— 必须盯住。
 *
 * 这里造一段样本：前 100 个值都是 0（贴底），最后 20 个是 1（贴顶）。
 * 于是右边必须看到「贴顶」的那一段，左边才是贴底的。
 */
public class TestSparkNewest {

    private static final int W = 280, H = 56;

    private static int failures = 0;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "PASS  " : "FAIL  ") + what);
        if (!ok) failures++;
    }

    /** x 附近最亮（最实心）的曲线像素的纵坐标。 */
    private static int curveYAt(BufferedImage img, int x) {
        int best = -1, bestA = 0;
        for (int y = 0; y < H; y++) {
            int argb = img.getRGB(x, y);
            int a = (argb >>> 24) & 255;
            if (a > bestA) { bestA = a; best = y; }
        }
        return best;
    }

    public static void main(String[] args) throws Exception {
        try { UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName()); } catch (Exception ignored) {}

        Glass.Sparkline sp = new Glass.Sparkline(120);
        sp.setAccent(new Color(0xFF6B5E), Theme.DARK);
        sp.setSize(W, H);
        // 前 100 个贴底，最后 20 个贴顶
        for (int i = 0; i < 100; i++) sp.push(0f);
        for (int i = 0; i < 20; i++) sp.push(1f);

        // 把时间戳摊开，模拟 120 秒历史
        java.lang.reflect.Field fts = Glass.Sparkline.class.getDeclaredField("ts");
        fts.setAccessible(true);
        long[] ts = (long[]) fts.get(sp);
        long now = System.currentTimeMillis();
        for (int i = 0; i < ts.length; i++) ts[i] = now - (long) (ts.length - 1 - i) * 1500L;

        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        sp.paintComponent(g);
        g.dispose();

        // 右边要贴顶（最新样本 = 1.0 -> y = H-6-(H-12) = 6）
        int yRight = curveYAt(img, W - 4);
        check(yRight >= 0 && yRight <= 12,
                String.format("右边是最新样本（贴顶），实测 y=%d（应在 0~12）", yRight));

        // 左边要贴底（老样本 = 0.0 -> y = H-6 = 50）
        int yLeft = curveYAt(img, 16);
        check(yLeft >= 44,
                String.format("左边是老样本（贴底），实测 y=%d（应在 44~55）", yLeft));

        System.out.println(failures == 0 ? "ALL PASS" : (failures + " FAILURE(S)"));
        System.exit(failures == 0 ? 0 : 1);
    }
}
