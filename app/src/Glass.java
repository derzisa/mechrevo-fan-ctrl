import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;

/**
 * 玻璃质感组件库。
 *
 * 目标：Windows 11 那种「液态玻璃」观感 —— 半透明层、细腻高光、柔和阴影、
 * 圆角与克制的排版。全部用 Swing 自绘，不依赖第三方库。
 */
public final class Glass {

    private Glass() {}

    // ==================== 颜色 ====================
    /** 卡片填充：上亮下暗一点点，模拟玻璃受光 */
    public static final Color CARD_TOP     = new Color(255, 255, 255, 26);
    public static final Color CARD_BOTTOM  = new Color(255, 255, 255, 10);
    public static final Color CARD_EDGE    = new Color(255, 255, 255, 46);
    public static final Color CARD_EDGE_HI = new Color(255, 255, 255, 96);
    public static final Color TEXT         = new Color(255, 255, 255, 235);
    public static final Color TEXT_DIM     = new Color(255, 255, 255, 150);
    public static final Color TEXT_FAINT   = new Color(255, 255, 255, 105);

    // ==================== 绘制工具 ====================

    /** 圆角矩形的软阴影：叠若干层递减的半透明描边。 */
    public static void shadow(Graphics2D g2, Rectangle2D r, double radius, int spread) {
        for (int i = spread; i >= 1; i--) {
            g2.setColor(new Color(0, 0, 0, 7));
            g2.fill(new RoundRectangle2D.Double(
                    r.getX() - i, r.getY() - i + 2, r.getWidth() + i * 2.0, r.getHeight() + i * 2.0,
                    radius + i, radius + i));
        }
    }

    /** 玻璃卡片本体：渐变填充 + 顶部高光边 + 整体细边。 */
    public static void paintCard(Graphics2D g2, Rectangle2D r, double radius) {
        RoundRectangle2D shape = new RoundRectangle2D.Double(
                r.getX(), r.getY(), r.getWidth(), r.getHeight(), radius, radius);
        g2.setPaint(new GradientPaint(
                (float) r.getX(), (float) r.getY(), CARD_TOP,
                (float) r.getX(), (float) (r.getY() + r.getHeight()), CARD_BOTTOM));
        g2.fill(shape);

        // 上边缘高光：一条从上到下渐隐的白线
        g2.setPaint(new GradientPaint(
                (float) r.getX(), (float) r.getY(), CARD_EDGE_HI,
                (float) r.getX(), (float) (r.getY() + r.getHeight() * 0.45f), new Color(255, 255, 255, 0)));
        g2.setStroke(new BasicStroke(1.1f));
        g2.draw(new Line2D.Double(r.getX() + radius * 0.6, r.getY() + 0.6,
                r.getMaxX() - radius * 0.6, r.getY() + 0.6));

        // 整体描边
        g2.setColor(CARD_EDGE);
        g2.setStroke(new BasicStroke(1f));
        g2.draw(shape);
    }

    /** 药丸标签（状态用）。 */
    public static void paintPill(Graphics2D g2, Rectangle2D r, Color tint) {
        double radius = r.getHeight() / 2;
        g2.setColor(tint);
        g2.fill(new RoundRectangle2D.Double(r.getX(), r.getY(), r.getWidth(), r.getHeight(), radius, radius));
        g2.setColor(new Color(tint.getRed(), tint.getGreen(), tint.getBlue(), 90));
        g2.setStroke(new BasicStroke(1f));
        g2.draw(new RoundRectangle2D.Double(r.getX(), r.getY(), r.getWidth(), r.getHeight(), radius, radius));
    }

    /** 圆形玻璃按钮：外圈高光 + 中心柔光。 */
    public static void paintDisc(Graphics2D g2, double cx, double cy, double radius, Color tint, boolean glow) {
        if (glow) {
            // 用细圆环描边做辉光。之前用大实心圆叠加，边界被裁剪后会看成一块方斑。
            g2.setStroke(new BasicStroke(2.2f));
            for (int i = 3; i >= 1; i--) {
                g2.setColor(new Color(tint.getRed(), tint.getGreen(), tint.getBlue(), 16));
                double rr = radius + i * 4;
                g2.draw(new Ellipse2D.Double(cx - rr, cy - rr, rr * 2, rr * 2));
            }
        }
        // 主体：斜向高光渐变
        g2.setPaint(new GradientPaint(
                (float) (cx - radius * 0.5), (float) (cy - radius * 0.7), new Color(255, 255, 255, 46),
                (float) cx, (float) (cy + radius), new Color(255, 255, 255, 12)));
        g2.fill(new Ellipse2D.Double(cx - radius, cy - radius, radius * 2, radius * 2));
        g2.setColor(new Color(255, 255, 255, 70));
        g2.setStroke(new BasicStroke(1.2f));
        g2.draw(new Ellipse2D.Double(cx - radius, cy - radius, radius * 2, radius * 2));
        // 顶部弧形高光
        g2.setPaint(new GradientPaint(
                (float) (cx - radius), (float) (cy - radius), new Color(255, 255, 255, 120),
                (float) (cx - radius), (float) (cy), new Color(255, 255, 255, 0)));
        g2.setStroke(new BasicStroke(2f));
        g2.draw(new Arc2D.Double(cx - radius + 1, cy - radius + 1, radius * 2 - 2, radius * 2 - 2,
                200, 140, Arc2D.OPEN));
    }

    /**
     * 抓取窗口背后的桌面并模糊，作为「没有系统 Acrylic 时的兜底毛玻璃」。
     * 做法：先缩到 1/8 再放大 —— 等效于一次高质量模糊，快得能实时做。
     */
    public static BufferedImage blurredBackdrop(Rectangle screenRect) {
        try {
            Robot robot = new Robot();
            BufferedImage full = robot.createScreenCapture(screenRect);
            int w = full.getWidth(), h = full.getHeight();
            int sw = Math.max(1, w / 8), sh = Math.max(1, h / 8);
            BufferedImage small = new BufferedImage(sw, sh, BufferedImage.TYPE_INT_RGB);
            Graphics2D g1 = small.createGraphics();
            g1.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g1.drawImage(full, 0, 0, sw, sh, null);
            g1.dispose();
            BufferedImage big = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            Graphics2D g2 = big.createGraphics();
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g2.drawImage(small, 0, 0, w, h, null);
            g2.dispose();
            return big;
        } catch (Throwable t) {
            return null;
        }
    }
}
