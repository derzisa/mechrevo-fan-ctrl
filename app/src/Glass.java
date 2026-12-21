import javax.swing.*;
import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;

/**
 * 玻璃质感组件库。
 *
 * 目标：Windows 11 / Apple 那种「液态玻璃」观感 —— 卡片明显亮于背景、
 * 顶部一道高光、底部渐隐、四周柔和投影、关键数字带辉光、走势曲线。
 * 全部 Swing 自绘，不依赖第三方库；窗口本体不透明，不产生实时合成开销。
 */
public final class Glass {

    private Glass() {}

    // ==================== 材质参数 ====================
    public static final Color CARD_TOP     = new Color(255, 255, 255, 34);
    public static final Color CARD_BOTTOM  = new Color(255, 255, 255, 12);
    public static final Color CARD_EDGE    = new Color(255, 255, 255, 40);
    public static final Color CARD_EDGE_HI = new Color(255, 255, 255, 150);
    public static final Color TEXT         = new Color(255, 255, 255, 240);
    public static final Color TEXT_DIM     = new Color(255, 255, 255, 155);
    public static final Color TEXT_FAINT   = new Color(255, 255, 255, 105);

    // ==================== 绘制工具 ====================

    /** 柔和投影：几层递减的半透明圆角矩形往下错开。 */
    public static void shadow(Graphics2D g2, Rectangle2D r, double radius, int spread) {
        for (int i = spread; i >= 1; i--) {
            g2.setColor(new Color(0, 0, 0, 7));
            g2.fill(new RoundRectangle2D.Double(
                    r.getX() - i * 0.4, r.getY() + i * 0.6, r.getWidth() + i * 0.8, r.getHeight() + i * 0.4,
                    radius + i, radius + i));
        }
    }

    /** 玻璃卡片：明显亮于背景 + 顶部高光 + 底部渐隐 + 细边。 */
    public static void paintCard(Graphics2D g2, Rectangle2D r, double radius) {
        RoundRectangle2D shape = new RoundRectangle2D.Double(
                r.getX(), r.getY(), r.getWidth(), r.getHeight(), radius, radius);

        g2.setPaint(new GradientPaint(
                (float) r.getX(), (float) r.getY(), CARD_TOP,
                (float) r.getX(), (float) (r.getY() + r.getHeight()), CARD_BOTTOM));
        g2.fill(shape);

        g2.setPaint(new GradientPaint(
                (float) r.getX(), (float) r.getY(), CARD_EDGE_HI,
                (float) r.getX(), (float) (r.getY() + r.getHeight() * 0.35f), new Color(255, 255, 255, 0)));
        g2.setStroke(new BasicStroke(1.2f));
        g2.draw(new Line2D.Double(r.getX() + radius * 0.5, r.getY() + 0.6,
                r.getMaxX() - radius * 0.5, r.getY() + 0.6));

        g2.setColor(CARD_EDGE);
        g2.setStroke(new BasicStroke(1f));
        g2.draw(shape);
    }

    /**
     * 渐变填充的文字 + 外发光。
     * 注意：drawString 带描边时只画轮廓（字是空心的），要做实心渐变字
     * 必须拿 GlyphVector 的 outline 来 fill。
     */
    public static void glowText(Graphics2D g2, String s, int x, int y, Paint paint, Color glowColor) {
        if (s == null || s.isEmpty()) return;
        java.awt.font.GlyphVector gv = g2.getFont().createGlyphVector(g2.getFontRenderContext(), s);
        Shape outline = gv.getOutline();
        Graphics2D g3 = (Graphics2D) g2.create();
        g3.translate(x, y);
        if (glowColor != null) {
            g3.setColor(new Color(glowColor.getRed(), glowColor.getGreen(), glowColor.getBlue(), 22));
            for (int i = 5; i >= 1; i--) {
                g3.translate(0, i * 0.8);
                g3.fill(outline);
                g3.translate(0, -i * 0.8);
            }
        }
        g3.setPaint(paint);
        g3.fill(outline);
        g3.dispose();
    }

    /** 圆形玻璃按钮：外圈高光 + 中心柔光。 */
    public static void paintDisc(Graphics2D g2, double cx, double cy, double radius, Color tint, boolean glow) {
        if (glow) {
            g2.setStroke(new BasicStroke(2.2f));
            for (int i = 3; i >= 1; i--) {
                g2.setColor(new Color(tint.getRed(), tint.getGreen(), tint.getBlue(), 18));
                double rr = radius + i * 5;
                g2.draw(new Ellipse2D.Double(cx - rr, cy - rr, rr * 2, rr * 2));
            }
        }
        g2.setPaint(new GradientPaint(
                (float) (cx - radius * 0.5), (float) (cy - radius * 0.7), new Color(255, 255, 255, 52),
                (float) cx, (float) (cy + radius), new Color(255, 255, 255, 14)));
        g2.fill(new Ellipse2D.Double(cx - radius, cy - radius, radius * 2, radius * 2));
        g2.setColor(new Color(255, 255, 255, 85));
        g2.setStroke(new BasicStroke(1.4f));
        g2.draw(new Ellipse2D.Double(cx - radius, cy - radius, radius * 2, radius * 2));
        g2.setPaint(new GradientPaint(
                (float) (cx - radius), (float) (cy - radius), new Color(255, 255, 255, 150),
                (float) (cx - radius), (float) cy, new Color(255, 255, 255, 0)));
        g2.setStroke(new BasicStroke(2f));
        g2.draw(new Arc2D.Double(cx - radius + 1, cy - radius + 1, radius * 2 - 2, radius * 2 - 2,
                200, 140, Arc2D.OPEN));
    }

    /**
     * 迷你走势曲线 —— 仪表盘「科技感」的关键元素。
     * 环形缓冲存最近 N 个采样，画一条带渐变填充的曲线 + 末点光标。
     */
    public static class Sparkline extends JPanel {
        private final float[] buf;      // 目标值
        private final float[] shown;    // 当前显示值（缓动追目标）
        private int head = 0, size = 0;
        private boolean seeded = false;
        private Color accent = new Color(0xFF6B5E);
        private boolean dark = true;

        public Sparkline(int cap) {
            buf = new float[cap];
            shown = new float[cap];
            setOpaque(false);
        }

        /** 缓动一步：显示值向目标值靠近。返回是否还在动。 */
        public boolean tick() {
            boolean moving = false;
            for (int i = 0; i < buf.length; i++) {
                if (shown[i] != buf[i]) {
                    shown[i] += (buf[i] - shown[i]) * 0.22f;
                    if (Math.abs(buf[i] - shown[i]) < 0.003f) shown[i] = buf[i];
                    else moving = true;
                }
            }
            if (moving) repaint();
            return moving;
        }

        public void setAccent(Color c, boolean isDark) {
            this.accent = c;
            this.dark = isDark;
            repaint();
        }

        public void push(float v) {
            buf[head] = v;
            head = (head + 1) % buf.length;
            if (size < buf.length) size++;
            repaint();
        }

        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) { g2.dispose(); return; }

            g2.setColor(new Color(255, 255, 255, dark ? 22 : 40));
            g2.setStroke(new BasicStroke(1f));
            g2.draw(new Line2D.Double(0, h - 1.5, w, h - 1.5));

            if (size >= 2) {
                Path2D line = new Path2D.Double();
                Path2D area = new Path2D.Double();
                boolean first = true;
                for (int i = 0; i < size; i++) {
                    float v = shown[(head - size + i + buf.length * 2) % buf.length];
                    // 最新采样在右端，左边留空（跟监控面板一致）
                    double x = w - 3 - (double) (size - 1 - i) / (buf.length - 1) * (w - 3);
                    double y = h - 3 - Math.max(0, Math.min(1, v)) * (h - 7);
                    if (first) { line.moveTo(x, y); area.moveTo(x, h); area.lineTo(x, y); first = false; }
                    else { line.lineTo(x, y); area.lineTo(x, y); }
                }
                area.lineTo(w - 1.5, h);
                area.closePath();
                g2.setPaint(new GradientPaint(0, 0, new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 70),
                        0, h, new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 0)));
                g2.fill(area);
                g2.setColor(accent);
                g2.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g2.draw(line);
                float last = shown[(head - 1 + buf.length) % buf.length];
                double lx = w - 1.5, ly = h - 3 - Math.max(0, Math.min(1, last)) * (h - 7);
                g2.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 90));
                g2.fill(new Ellipse2D.Double(lx - 4, ly - 4, 8, 8));
                g2.setColor(accent);
                g2.fill(new Ellipse2D.Double(lx - 2, ly - 2, 4, 4));
            }
            g2.dispose();
        }
    }

    /** 抓取窗口背后的桌面并模糊（备用方案）。 */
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
