import java.awt.*;
import java.awt.image.BufferedImage;
import java.lang.reflect.Field;

/**
 * 走势曲线的回归测试。
 *
 * 曾经的 bug：环形缓冲的新槽位缓动值初值为 0，每来一个采样点曲线都会
 * 「从最底下往上弹一下」，看起来一弹一弹、还总停在 0。
 *
 * 运行：
 *   javac -encoding UTF-8 -d out src/Glass.java tests/TestSpark.java
 *   java -Djava.awt.headless=true -cp out TestSpark
 */
public class TestSpark {

    private static final int W = 420, H = 120;
    private static final Color ACCENT = new Color(0xFF6B5E);

    /** 在指定列找「实心」的强调色像素（忽略半透明辉光与填充）。 */
    private static int headY(BufferedImage img, int x, Color accent) {
        for (int y = 0; y < img.getHeight(); y++) {
            int argb = img.getRGB(x, y);
            int a = (argb >>> 24) & 255;
            int r = (argb >> 16) & 255, g = (argb >> 8) & 255, b = argb & 255;
            if (a > 200 && Math.abs(r - accent.getRed()) < 30
                    && Math.abs(g - accent.getGreen()) < 30 && Math.abs(b - accent.getBlue()) < 30) {
                return y;
            }
        }
        return -1;
    }

    private static float[] shown(Glass.Sparkline sp) throws Exception {
        Field f = Glass.Sparkline.class.getDeclaredField("shown");
        f.setAccessible(true);
        return (float[]) f.get(sp);
    }

    private static BufferedImage render(Glass.Sparkline sp) {
        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        sp.paint(g);
        g.dispose();
        return img;
    }

    private static Glass.Sparkline fresh() {
        Glass.Sparkline sp = new Glass.Sparkline(60);
        sp.setAccent(ACCENT, Theme.DARK);
        sp.setSize(W, H);
        return sp;
    }

    private static int failures = 0;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "PASS  " : "FAIL  ") + what);
        if (!ok) failures++;
    }

    public static void main(String[] args) throws Exception {
        // 1. 单点：新采样必须直接落在真实高度，不能从 0（曲线底部）起跳
        float[] series = {0.50f, 0.20f, 0.80f, 1.00f, 0.05f};
        for (float v : series) {
            Glass.Sparkline sp = fresh();
            sp.push(v);
            sp.tick();
            int y = headY(render(sp), W - 3, ACCENT);
            double expect = 6 + (1.0 - v) * (H - 12);
            check(y >= 0 && Math.abs(y - expect) < 8,
                    String.format("新采样点直接落在真实高度 push=%.2f y=%d 期望≈%.1f", v, y, expect));
        }

        // 2. 内部状态：新槽位的缓动值不能是 0
        Glass.Sparkline sp = fresh();
        sp.push(0.42f);
        sp.push(0.77f);
        float[] sh = shown(sp);
        check(Math.abs(sh[0] - 0.42f) < 1e-4 && Math.abs(sh[1] - 0.77f) < 1e-4,
                String.format("新槽位缓动值即真值 shown=[%.2f, %.2f]", sh[0], sh[1]));

        // 3. 环形覆盖：接缝处从上一个值接续，不能归零
        for (int i = 0; i < 60; i++) sp.push(0.7f);
        sp.push(0.9f);
        float[] sh2 = shown(sp);
        check(Math.abs(sh2[0] - 0.7f) < 1e-3,
                String.format("环形覆盖接缝不归零 shown[0]=%.3f 期望 0.700", sh2[0]));

        // 4. 按时间滚动：相隔 800ms 的两点，横坐标差应等于 800ms 对应的像素数
        Glass.Sparkline sp3 = fresh();
        sp3.push(0.15f);
        Thread.sleep(800);
        sp3.push(0.95f);
        BufferedImage img = render(sp3);
        double ppm = (W - 4) / 60000.0;
        int xOld = (int) Math.round((W - 2) - 800 * ppm);
        int minX = -1;
        for (int x = 0; x < W; x++) {
            if (headY(img, x, ACCENT) >= 0) { minX = x; break; }
        }
        int yNew = headY(img, W - 3, ACCENT);
        check(minX >= 0 && Math.abs(minX - xOld) <= 3,
                String.format("曲线按真实时间左移 最左实心x=%d 期望=%d", minX, xOld));
        check(yNew >= 0 && Math.abs(yNew - (6 + 0.05 * (H - 12))) < 9,
                String.format("最新点贴右端 y=%d", yNew));

        System.out.println(failures == 0 ? "ALL PASS" : (failures + " FAILURE(S)"));
        System.exit(failures == 0 ? 0 : 1);
    }
}
