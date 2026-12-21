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
 *
 * 深色主题：半透明白玻璃叠在深底上。
 * 浅色主题：不透明白瓷卡面 + 冷调柔影 + 左上柔光（浅底上「叠白」只会糊成灰块，
 * 必须换成实心白面 + 边界线才有质感）。
 */
public final class Glass {

    private Glass() {}

    /** 当前主题。深色 = 半透明白玻璃，浅色 = 不透明白瓷。 */
    public static boolean dark = true;

    public static void setTheme(boolean d) { dark = d; }

    private static Color alpha(Color c, int a) {
        return new Color(c.getRed(), c.getGreen(), c.getBlue(), a);
    }

    // ==================== 绘制工具 ====================

    /**
     * 卡片：**一块不透明的圆角面板** + 一条细边。
     *
     * 刻意不做「半透明玻璃 + 投影 + 缓存位图」：
     * 半透明的表面叠在已画好的像素上，局部重绘时就会拼出一块块矩形，
     * 换主题时旧像素还会从底下透出来。实心面板最省心也最干净。
     */
    public static void paintCard(Graphics2D g2, Rectangle2D r, double radius) {
        RoundRectangle2D shape = new RoundRectangle2D.Double(
                r.getX(), r.getY(), r.getWidth(), r.getHeight(), radius, radius);

        // 表面是**不透明**的竖向渐变：不透明才谈得上「局部重绘不会拼出色块」，
        // 渐变本身没问题（上浅下深＝受光）。
        g2.setPaint(new GradientPaint(
                (float) r.getX(), (float) r.getY(), dark ? new Color(0x27, 0x27, 0x31) : new Color(0xFF, 0xFF, 0xFF),
                (float) r.getX(), (float) (r.getY() + r.getHeight()), dark ? new Color(0x1E, 0x1E, 0x27) : new Color(0xF5, 0xF8, 0xFD)));
        g2.fill(shape);

        g2.setStroke(new BasicStroke(1f));
        // 顶部内高光：光从上方来
        if (dark) {
            g2.setColor(new Color(0x36, 0x36, 0x44));
            g2.draw(new Line2D.Double(r.getX() + radius * 0.7, r.getY() + 1.2,
                    r.getMaxX() - radius * 0.7, r.getY() + 1.2));
        }
        // 底部内阴影：底边背光
        g2.setColor(dark ? new Color(0x14, 0x14, 0x1B) : new Color(0xE8, 0xEE, 0xF7));
        g2.draw(new Line2D.Double(r.getX() + radius * 0.7, r.getMaxY() - 1.2,
                r.getMaxX() - radius * 0.7, r.getMaxY() - 1.2));
        // 外描边
        g2.setColor(dark ? new Color(0x34, 0x34, 0x40) : new Color(0xE1, 0xE7, 0xF1));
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
            int ga = dark ? 22 : 16;
            g3.setColor(alpha(glowColor, ga));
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
                g2.setColor(alpha(tint, 18));
                double rr = radius + i * 5;
                g2.draw(new Ellipse2D.Double(cx - rr, cy - rr, rr * 2, rr * 2));
            }
        }
        Ellipse2D disc = new Ellipse2D.Double(cx - radius, cy - radius, radius * 2, radius * 2);
        if (dark) {
            g2.setPaint(new GradientPaint(
                    (float) (cx - radius * 0.5), (float) (cy - radius * 0.7), new Color(255, 255, 255, 52),
                    (float) cx, (float) (cy + radius), new Color(255, 255, 255, 14)));
            g2.fill(disc);
            g2.setColor(new Color(255, 255, 255, 85));
            g2.setStroke(new BasicStroke(1.4f));
            g2.draw(disc);
            g2.setPaint(new GradientPaint(
                    (float) (cx - radius), (float) (cy - radius), new Color(255, 255, 255, 150),
                    (float) (cx - radius), (float) cy, new Color(255, 255, 255, 0)));
            g2.setStroke(new BasicStroke(2f));
            g2.draw(new Arc2D.Double(cx - radius + 1, cy - radius + 1, radius * 2 - 2, radius * 2 - 2,
                    200, 140, Arc2D.OPEN));
        } else {
            // 浅色：白瓷圆面 + 冷灰描边，靠阴影和描边把圆从浅底上「抬」起来
            g2.setPaint(new GradientPaint(
                    (float) (cx - radius * 0.45), (float) (cy - radius * 0.7), new Color(255, 255, 255, 255),
                    (float) cx, (float) (cy + radius), new Color(0xE7, 0xEC, 0xF5, 255)));
            g2.fill(disc);
            g2.setColor(new Color(0xD5, 0xDD, 0xEB));
            g2.setStroke(new BasicStroke(1.4f));
            g2.draw(disc);
        }
    }

    /**
     * 迷你走势曲线 —— 仪表盘「科技感」的关键元素。
     *
     * 横坐标按「真实时间」定位：每个样本记下自己的时间戳，绘制时按
     * 「距今多久」换算成像素，于是整条曲线以恒定速度连续左移，新数据
     * 从右边流入 —— 不会一格一格地跳。
     *
     * 缓动值（shown）在写入新样本时必须初始化：否则新槽位从 0 起跳，
     * 曲线每来一个采样就「从最底下弹上来」一下。
     */
    public static class Sparkline extends JPanel {
        private final float[] buf;      // 目标值（环形缓冲）
        private final float[] shown;    // 缓动后的显示值
        private final long[] ts;        // 每个样本的时间戳
        private int head = 0, size = 0;
        private Color accent = new Color(0xFF6B5E);
        private boolean dark = true;

        private static final int WINDOW = 40;            // 窗口样本数（40 × 1.5s = 60 秒）
        private static final double INTERVAL_MS = 1500; // 采样间隔
        private static final double SPAN_MS = WINDOW * INTERVAL_MS;

        private final double[] xs = new double[512];
        private final double[] ys = new double[512];
        private int frame = 0;

        public Sparkline(int cap) {
            buf = new float[cap];
            shown = new float[cap];
            ts = new long[cap];
            setOpaque(false);
        }

        public void setAccent(Color c, boolean isDark) {
            this.accent = c;
            this.dark = isDark;
            repaint();
        }

        public void push(float v) {
            if (size < buf.length) {
                // 新槽位：直接给真值。若留 0，曲线会从最底下往上弹一下。
                shown[head] = v;
            } else {
                // 环形覆盖：从「上一个最新值」起跳，接缝处不会突跳
                shown[head] = shown[(head - 1 + buf.length) % buf.length];
            }
            buf[head] = v;
            ts[head] = System.currentTimeMillis();
            head = (head + 1) % buf.length;
            if (size < buf.length) size++;
        }

        /** 复制另一条曲线的历史（换主题重建界面时，历史不该丢）。 */
        public void copyHistory(Sparkline src) {
            System.arraycopy(src.buf, 0, buf, 0, buf.length);
            System.arraycopy(src.shown, 0, shown, 0, shown.length);
            System.arraycopy(src.ts, 0, ts, 0, ts.length);
            head = src.head;
            size = src.size;
            repaint();
        }

        /**
         * 数值缓动 + 曲线重绘。
         *
         * 曲线是整块区域里最贵的一块（渐变面积 + 抗锯齿描边），但它滚动得很慢
         * （约 4.6 px/s，20fps 下每帧才 0.23px），所以每两帧重绘一次完全看不出来，
         * 代价却能砍掉一半。
         */
        public boolean tick() {
            for (int i = 0; i < buf.length; i++) {
                if (shown[i] != buf[i]) {
                    shown[i] += (buf[i] - shown[i]) * 0.25f;
                    if (Math.abs(buf[i] - shown[i]) < 0.003f) shown[i] = buf[i];
                }
            }
            if (size > 0 && (++frame % 2) == 0) repaint();
            return size > 0;
        }

        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) { g2.dispose(); return; }

            // 基线
            g2.setStroke(new BasicStroke(1f));
            g2.setColor(dark ? new Color(255, 255, 255, 14) : new Color(0xE6, 0xEB, 0xF3));
            g2.draw(new Line2D.Double(0, h - 1.5, w, h - 1.5));
            int n = collect(g2, w, h);
            if (n >= 1) {
                Path2D.Double line = smoothPath(n);
                // 柔光带：沿着曲线的一条粗描边。
                // 不用「面积填充」——填充出来的区域是带直角的矩形，贴在卡片上像块补丁。
                if (n >= 2) {
                    g2.setStroke(new BasicStroke(9f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    g2.setColor(alpha(accent, dark ? 34 : 26));
                    g2.draw(line);
                }
                g2.setColor(accent);
                g2.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g2.draw(line);

                // 最新采样点：外圈光晕 + 实心点
                double hx = xs[n - 1], hy = ys[n - 1];
                g2.setColor(alpha(accent, 45));
                g2.fill(new Ellipse2D.Double(hx - 5, hy - 5, 10, 10));
                g2.setColor(alpha(accent, 120));
                g2.fill(new Ellipse2D.Double(hx - 3, hy - 3, 6, 6));
                g2.setColor(accent);
                g2.fill(new Ellipse2D.Double(hx - 1.8, hy - 1.8, 3.6, 3.6));
            }
            g2.dispose();
        }

        /** 按时间把样本摊到横坐标上，返回可见点数。 */
        private int collect(Graphics2D g2, int w, int h) {
            long now = System.currentTimeMillis();
            double right = w - 2;
            double ppm = (w - 4) / SPAN_MS;      // 每毫秒多少像素
            int n = 0;
            for (int j = 0; j < size && n < xs.length; j++) {
                int idx = (head - size + j + buf.length * 2) % buf.length;
                long age = now - ts[idx];
                if (age < 0 || age > SPAN_MS) continue;   // 太旧，已经滑出窗口
                double x = right - age * ppm;
                if (x < -1) continue;
                double vv = Math.max(0, Math.min(1, shown[idx]));
                xs[n] = x;
                ys[n] = h - 6 - vv * (h - 12);
                n++;
            }
            return n;
        }

        /** Catmull-Rom 平滑：折线转三次贝塞尔，曲线不再是尖角。 */
        private Path2D.Double smoothPath(int n) {
            Path2D.Double p = new Path2D.Double();
            p.moveTo(xs[0], ys[0]);
            for (int i = 0; i < n - 1; i++) {
                int i0 = Math.max(0, i - 1), i3 = Math.min(n - 1, i + 2);
                double c1x = xs[i]  + (xs[i + 1] - xs[i0]) / 6.0;
                double c1y = ys[i]  + (ys[i + 1] - ys[i0]) / 6.0;
                double c2x = xs[i + 1] - (xs[i3] - xs[i]) / 6.0;
                double c2y = ys[i + 1] - (ys[i3] - ys[i]) / 6.0;
                p.curveTo(c1x, c1y, c2x, c2y, xs[i + 1], ys[i + 1]);
            }
            return p;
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
