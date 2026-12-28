import java.awt.*;
import java.awt.font.GlyphVector;
import java.awt.image.BufferedImage;

/**
 * 回归测试：glowText 的字形轮廓缓存。
 *
 * 现在轮廓按「字体 + 字符串」缓存复用。必须保证：
 *   1) 画出来的像素跟直接算轮廓（老做法）**完全一致**
 *   2) 缓存不能串味：先画 A 再画 B，回头再画 A，A 还得是对的
 */
public class TestGlowOutline {

    /** 老做法：每次现算轮廓。 */
    static BufferedImage reference(Graphics2D g2, String s, int x, int y, Paint paint, Color glow, Theme t) {
        BufferedImage img = new BufferedImage(240, 60, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setFont(g2.getFont());
        GlyphVector gv = g.getFont().createGlyphVector(g.getFontRenderContext(), s);
        Shape outline = gv.getOutline();
        Graphics2D g3 = (Graphics2D) g.create();
        g3.translate(x, y);
        if (glow != null) {
            g3.setColor(new Color(glow.getRed(), glow.getGreen(), glow.getBlue(), t.dark ? 22 : 16));
            for (int i = 5; i >= 1; i--) {
                g3.translate(0, i * 0.8);
                g3.fill(outline);
                g3.translate(0, -i * 0.8);
            }
        }
        g3.setPaint(paint);
        g3.fill(outline);
        g3.dispose();
        g.dispose();
        return img;
    }

    static BufferedImage actual(Graphics2D g2, String s, int x, int y, Paint paint, Color glow, Theme t) {
        BufferedImage img = new BufferedImage(240, 60, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setFont(g2.getFont());
        Glass.glowText(g, s, x, y, paint, glow, t);
        g.dispose();
        return img;
    }

    public static void main(String[] args) {
        final Color accent = new Color(0xFF, 0x6B, 0x5E);
        final Paint grad = new GradientPaint(0, 0, accent, 200, 0, new Color(0xF2, 0xF2, 0xF6));
        String[] strings = {"100.0", "45.3", "7", "88.8", "0.0", "%", "12.5"};
        Font[] fonts = {UiFonts.BIG, UiFonts.UNIT, UiFonts.MED};

        BufferedImage probe = new BufferedImage(10, 10, BufferedImage.TYPE_INT_ARGB);
        Graphics2D pg = probe.createGraphics();
        pg.setFont(UiFonts.BIG);

        int checked = 0;
        for (Font f : fonts) {
            pg.setFont(f);
            for (String s : strings) {
                // 画两遍：第一遍进缓存，第二遍走缓存
                for (int pass = 0; pass < 2; pass++) {
                    BufferedImage want = reference(pg, s, 10, 40, grad, accent, Theme.DARK);
                    BufferedImage got = actual(pg, s, 10, 40, grad, accent, Theme.DARK);
                    for (int y = 0; y < 60; y++) {
                        for (int x = 0; x < 240; x++) {
                            int p = want.getRGB(x, y), q = got.getRGB(x, y);
                            check(p == q, String.format(
                                    "%s %s 第 %d 遍在 (%d,%d) 不一致: 参照=%08X 实际=%08X",
                                    f.getFontName() + f.getSize(), s, pass + 1, x, y, p, q));
                        }
                    }
                }
                checked++;
            }
        }
        pg.dispose();
        System.out.println("  已比对 " + checked + " 组文字（每组画两遍），像素完全一致");

        // 串味检查：画完别的字符串，回头再画原来的，必须还是对的
        BufferedImage first = actual(pg, "100.0", 10, 40, grad, accent, Theme.DARK);
        actual(pg, "77.7", 10, 40, grad, accent, Theme.DARK);
        actual(pg, "33.3", 10, 40, grad, accent, Theme.DARK);
        BufferedImage again = actual(pg, "100.0", 10, 40, grad, accent, Theme.DARK);
        for (int y = 0; y < 60; y++) {
            for (int x = 0; x < 240; x++) {
                check(first.getRGB(x, y) == again.getRGB(x, y),
                        "缓存串味：在 (" + x + "," + y + ") 处变了");
            }
        }
        System.out.println("TestGlowOutline 全部通过");
    }

    static void check(boolean ok, String msg) {
        if (!ok) {
            System.out.println("  失败：" + msg);
            System.exit(1);
        }
    }
}
