import java.awt.*;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;

/**
 * 回归测试：风扇图标的遮罩缓存。
 *
 * 现在图标是「白色遮罩 + 按颜色重新着色」，比直接画一遍快得多。
 * 要求：
 *   1) 形状（覆盖度）完全一致 —— 图形不能变形
 *   2) 合成到卡片底色之后，像素差 ≤ 4 级（肉眼无差别）
 *      注意：不能直接比非预乘的 RGB —— alpha 极低的边缘像素，
 *      Java2D 还原出来的 RGB 本来就是随机的（alpha=2 时可能是 (255,128,128)），
 *      有意义的是合成之后的结果。
 *   3) 换颜色不能串味（遮罩缓存别把上一个颜色带过来）
 */
public class TestFanIcon {

    /** 直接画一遍（改之前的老做法），当参照。 */
    static BufferedImage direct(int size, Color color, boolean ring) {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        double c = size / 2.0;
        g.setColor(color);
        if (ring) {
            g.setStroke(new BasicStroke(Math.max(1.2f, (float) (size * 0.090f))));
            double rd = size * 0.84;
            g.draw(new Ellipse2D.Double(c - rd / 2, c - rd / 2, rd, rd));
        }
        for (int i = 0; i < 3; i++) {
            double a0 = Math.toRadians(i * 120.0 + 10.0);
            g.fill(blade(c, c, size * 0.08, size * 0.37, a0, a0 + Math.toRadians(58.0)));
        }
        double hub = size * 0.22;
        g.fill(new Ellipse2D.Double(c - hub / 2, c - hub / 2, hub, hub));
        g.dispose();
        return img;
    }

    static Path2D.Double blade(double cx, double cy, double r0, double r1, double a0, double a1) {
        double mx = (a0 + a1) / 2;
        Path2D.Double p = new Path2D.Double();
        p.moveTo(cx + r0 * Math.cos(a0), cy + r0 * Math.sin(a0));
        p.curveTo(cx + r1 * 0.60 * Math.cos(a0 + 0.25), cy + r1 * 0.60 * Math.sin(a0 + 0.25),
                  cx + r1 * 0.95 * Math.cos(mx), cy + r1 * 0.95 * Math.sin(mx),
                  cx + r1 * Math.cos(a1), cy + r1 * Math.sin(a1));
        p.curveTo(cx + r0 * 1.25 * Math.cos(a1 - 0.45), cy + r0 * 1.25 * Math.sin(a1 - 0.45),
                  cx + r0 * 1.15 * Math.cos(a0 + 0.45), cy + r0 * 1.15 * Math.sin(a0 + 0.45),
                  cx + r0 * Math.cos(a0), cy + r0 * Math.sin(a0));
        p.closePath();
        return p;
    }

    /** 半透明像素合成到底色上（卡片底色）。 */
    static int over(int src, int bg) {
        int sa = (src >>> 24), sr = (src >> 16) & 255, sg = (src >> 8) & 255, sb = src & 255;
        int dr = (bg >> 16) & 255, dg = (bg >> 8) & 255, db = bg & 255;
        int r = (sr * sa + dr * (255 - sa)) / 255;
        int g = (sg * sa + dg * (255 - sa)) / 255;
        int b = (sb * sa + db * (255 - sa)) / 255;
        return (r << 16) | (g << 8) | b;
    }

    public static void main(String[] args) {
        int[] sizes = {16, 18, 24, 32, 48, 52};
        Color[] colors = {
            new Color(0xFF, 0x6B, 0x5E), new Color(0xFF, 0xF0, 0xEC),
            new Color(0x56, 0xC7, 0xFF), new Color(0xF2, 0xF2, 0xF6),
            new Color(0, 0, 0), new Color(255, 255, 255)
        };
        final int bg = new Color(0x1E, 0x1E, 0x27).getRGB();
        int checked = 0, worst = 0;
        for (int size : sizes) {
            for (boolean ring : new boolean[]{false, true}) {
                for (Color color : colors) {
                    BufferedImage want = direct(size, color, ring);
                    BufferedImage got = FanGlyph.fan(size, color, ring);
                    for (int y = 0; y < size; y++) {
                        for (int x = 0; x < size; x++) {
                            int p = want.getRGB(x, y), q = got.getRGB(x, y);
                            check((p >>> 24) == (q >>> 24), String.format(
                                    "%dpx ring=%s 在 (%d,%d) 的覆盖度变了: 老=%d 新=%d",
                                    size, ring, x, y, p >>> 24, q >>> 24));
                            int pa = over(p, bg), qa = over(q, bg);
                            for (int shift : new int[]{16, 8, 0}) {
                                int d = Math.abs(((pa >> shift) & 255) - ((qa >> shift) & 255));
                                if (d > worst) worst = d;
                                check(d <= 4, String.format(
                                        "%dpx ring=%s %s 在 (%d,%d) 合成后差 %d 级: 老=%08X 新=%08X",
                                        size, ring, String.format("%06X", color.getRGB() & 0xFFFFFF),
                                        x, y, d, pa, qa));
                            }
                        }
                    }
                    checked++;
                }
            }
        }
        System.out.printf("  已比对 %d 组图标，覆盖度完全一致，合成后最大差 %d 级%n", checked, worst);

        // 换颜色不能串味：同一尺寸先画红的再画蓝的，蓝的不能带红
        FanGlyph.fan(52, new Color(0xFF, 0x00, 0x00), false);
        BufferedImage blue = FanGlyph.fan(52, new Color(0x00, 0x00, 0xFF), false);
        boolean sawBlue = false;
        for (int y = 0; y < 52; y++) {
            for (int x = 0; x < 52; x++) {
                int p = blue.getRGB(x, y);
                if ((p >>> 24) == 0) continue;
                sawBlue = true;
                check(((p >> 16) & 255) == 0, "蓝色图标里混进了红色通道");
                check((p & 255) == 0xFF, "蓝色图标里混进了别的颜色");
            }
        }
        check(sawBlue, "蓝色图标是空的");
        System.out.println("TestFanIcon 全部通过");
    }

    static void check(boolean ok, String msg) {
        if (!ok) {
            System.out.println("  失败：" + msg);
            System.exit(1);
        }
    }
}
