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

    /** 两个颜色按比例混合（给渐变文字用）。 */
    public static Color mix(Color a, Color b, float t) {
        return new Color(
                (int) (a.getRed() + (b.getRed() - a.getRed()) * t),
                (int) (a.getGreen() + (b.getGreen() - a.getGreen()) * t),
                (int) (a.getBlue() + (b.getBlue() - a.getBlue()) * t));
    }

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
    public static void paintCard(Graphics2D g2, Rectangle2D r, double radius, Theme t) {
        RoundRectangle2D shape = new RoundRectangle2D.Double(
                r.getX(), r.getY(), r.getWidth(), r.getHeight(), radius, radius);

        // 表面是**不透明**的竖向渐变：不透明才谈得上「局部重绘不会拼出色块」，
        // 渐变本身没问题（上浅下深＝受光）。
        g2.setPaint(new GradientPaint(
                (float) r.getX(), (float) r.getY(), t.dark ? new Color(0x27, 0x27, 0x31) : new Color(0xFF, 0xFF, 0xFF),
                (float) r.getX(), (float) (r.getY() + r.getHeight()), t.dark ? new Color(0x1E, 0x1E, 0x27) : new Color(0xF5, 0xF8, 0xFD)));
        g2.fill(shape);

        g2.setStroke(new BasicStroke(1f));
        // 顶部内高光：光从上方来
        if (t.dark) {
            g2.setColor(new Color(0x36, 0x36, 0x44));
            g2.draw(new Line2D.Double(r.getX() + radius * 0.7, r.getY() + 1.2,
                    r.getMaxX() - radius * 0.7, r.getY() + 1.2));
        }
        // 底部内阴影：底边背光
        g2.setColor(t.dark ? new Color(0x14, 0x14, 0x1B) : new Color(0xE8, 0xEE, 0xF7));
        g2.draw(new Line2D.Double(r.getX() + radius * 0.7, r.getMaxY() - 1.2,
                r.getMaxX() - radius * 0.7, r.getMaxY() - 1.2));
        // 外描边
        g2.setColor(t.dark ? new Color(0x34, 0x34, 0x40) : new Color(0xE1, 0xE7, 0xF1));
        g2.draw(shape);
    }

    /**
     * 字形轮廓缓存（按「字体 + 字符串」）。
     *
     * 大数字每帧都要重算轮廓。建轮廓本身只要 0.005ms，不算贵；
     * 但**每次新分配的 Path2D 数组是冷的**，后面 5 次抗锯齿填充也跟着变慢
     * （实测填充 0.109ms -> 0.084ms）。
     *
     * 缓动时数字每帧都是新值（"45.2" -> "45.4" -> ...），所以缓存得留够位置
     * （128 条 LRU）—— 数值来回波动时会重复命中。
     *
     * 只缓存单位变换的情况：有缩放/旋转时轮廓会跟着变，不能复用。
     */
    private static final java.util.Map<String, Shape> OUTLINES =
            java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<String, Shape>(64, 0.75f, true) {
                @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, Shape> eldest) {
                    return size() > 128;
                }
            });

    /** 取字形轮廓（命中缓存就复用）。 */
    private static Shape outlineOf(Graphics2D g2, String s) {
        Font font = g2.getFont();
        java.awt.font.FontRenderContext frc = g2.getFontRenderContext();
        if (!frc.getTransform().isIdentity()) {
            return font.createGlyphVector(frc, s).getOutline();
        }
        String key = font.getFontName() + '|' + font.getStyle() + '|' + font.getSize()
                + '|' + (frc.isAntiAliased() ? 1 : 0) + '|' + s;
        Shape cached = OUTLINES.get(key);
        if (cached != null) return cached;
        Shape outline = font.createGlyphVector(frc, s).getOutline();
        OUTLINES.put(key, outline);
        return outline;
    }

    /**
     * 渐变填充的文字 + 外发光。
     * 注意：drawString 带描边时只画轮廓（字是空心的），要做实心渐变字
     * 必须拿 GlyphVector 的 outline 来 fill。
     */
    public static void glowText(Graphics2D g2, String s, int x, int y, Paint paint, Color glowColor, Theme t) {
        if (s == null || s.isEmpty()) return;
        Shape outline = outlineOf(g2, s);
        Graphics2D g3 = (Graphics2D) g2.create();
        g3.translate(x, y);
        if (glowColor != null) {
            int ga = t.dark ? 22 : 16;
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
    public static void paintDisc(Graphics2D g2, double cx, double cy, double radius, Color tint, boolean glow, Theme t) {
        if (glow) {
            g2.setStroke(new BasicStroke(2.2f));
            for (int i = 3; i >= 1; i--) {
                g2.setColor(alpha(tint, 18));
                double rr = radius + i * 5;
                g2.draw(new Ellipse2D.Double(cx - rr, cy - rr, rr * 2, rr * 2));
            }
        }
        Ellipse2D disc = new Ellipse2D.Double(cx - radius, cy - radius, radius * 2, radius * 2);
        if (t.dark) {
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
        private Theme theme = Theme.DARK;

        /**
         * 窗口样本数（80 × 1.5s = 120 秒）。
         *
         * 滚动速度是「窗口宽度 / 时间跨度」，所以跨度越大，滚得越慢。
         * 滚得慢有两个好处：
         *   - 曲线的台阶大小不变（还是 2 像素），但要的帧数减半
         *   - 于是它只要跟着呼吸辉光的帧走就行，唤醒次数也跟着减半
         *     （实测 6.1 次/秒 -> 3.2 次/秒，每次唤醒 0.39ms 的固定开销）
         */
        private static final int WINDOW = 80;
        private static final double INTERVAL_MS = 1500; // 采样间隔
        private static final double SPAN_MS = WINDOW * INTERVAL_MS;

        private final double[] xs = new double[512];
        private final double[] ys = new double[512];
        private int cnt = 0;            // 可见点数
        private long lastPaintMs;       // 上次重绘的时刻（用来算位移够不够）
        private boolean pendingNew;     // 有新样本要进来
        private int repaintCount;       // 请求重绘的次数（测试用来确认「没白重绘」）

        /**
         * 固定绘制的点数。
         *
         * 点数固定 = 路径结构固定 = 抗锯齿管线的内部循环次数固定。
         * 这一点比「画得快」值钱得多：原来点数忽多忽少、坐标还带小数，
         * 抗锯齿管线每秒被去优化再重新编译好几次，
         * 光编译就吃掉空闲进程 CPU 的 0.9 个百分点。
         */
        private static final int DRAW_N = 80;
        /** 位图左侧留的余量：曲线滚动时要往左挪，得有地方挪。 */
        private static final int IMG_PAD = 8;

        /** 曲线位图。形状只画一次，之后靠整张位图往左挪来滚动。 */
        private BufferedImage curveImg;
        private int imgW = -1, imgH = -1;
        private boolean imgDirty = true;

        /** 位图重建次数（测量用：重建才是真正要描边的时刻）。 */
        static int rebuildCount;
        /** 位图是「这一刻」的曲线，之后靠位移滚动。 */
        private long imgAtMs;

        public Sparkline(int cap) {
            buf = new float[cap];
            shown = new float[cap];
            ts = new long[cap];
            setOpaque(false);
        }

        public void setAccent(Color c, Theme t) {
            this.accent = c;
            this.theme = t;
            imgDirty = true;         // 配色变了，位图要重画
            repaint();
        }

        /** 强制下一帧重画（尺寸变了、主题变了都走这里）。 */
        private void markDirty() {
            pendingNew = true;
        }

        public void push(float v) {
            // **噪声不值得一整段动画。**
            //
            // 变化不到 0.5 个百分点时，屏幕上只差 0.22 个像素 —— 缓动前后
            // 看不出区别，却要为此把曲线重画十几次（每次重画都要重新描边
            // 32 条抗锯齿路径）。这类小抖动直接落到新值。
            boolean smooth = true;
            if (size > 0) {
                int prev = (head - 1 + buf.length) % buf.length;
                smooth = Math.abs(v - shown[prev]) >= EASE_MIN;
            }
            if (smooth) {
                if (size < buf.length) {
                    // 新槽位：直接给真值。若留 0，曲线会从最底下往上弹一下。
                    shown[head] = v;
                } else {
                    // 环形覆盖：从「上一个最新值」起跳，接缝处不会突跳
                    shown[head] = shown[(head - 1 + buf.length) % buf.length];
                }
            } else {
                shown[head] = v;           // 抖动：直接落到新值
            }
            buf[head] = v;
            ts[head] = System.currentTimeMillis();
            pendingNew = true;          // 有新样本，下一帧必须重画
            imgDirty = true;            // 形状变了，位图要重画
            head = (head + 1) % buf.length;
            if (size < buf.length) size++;
        }

        /** 小于这个幅度（0.005 = 0.5 个百分点）算抖动，不做缓动。 */
        private static final float EASE_MIN = 0.005f;

        /** 复制另一条曲线的历史（换主题重建界面时，历史不该丢）。 */
        public void copyHistory(Sparkline src) {
            System.arraycopy(src.buf, 0, buf, 0, buf.length);
            System.arraycopy(src.shown, 0, shown, 0, shown.length);
            System.arraycopy(src.ts, 0, ts, 0, ts.length);
            head = src.head;
            size = src.size;
            imgDirty = true;         // 历史换了，位图要重画
            repaint();
        }

        /**
         * 数值缓动 + 曲线重绘。
         *
         * <b>什么时候才需要重画？</b>
         * 曲线的横坐标是时间的函数（见 collect），所以它一直在极慢地左移：
         * 约 4.6 px/s。20fps 下一帧才挪 0.23 个像素 —— 绝大多数帧画出来的
         * 像素和上一帧完全一样，纯粹在烧 CPU。
         *
         * 所以改成「按实际位移决定」：
         *   - 位移不足半像素（画出来看不出区别）-> 不重画
         *   - 有新样本、或数值还在缓动 -> 立刻重画
         * 曲线因此在静止时完全不重绘，滚动时又足够跟手。
         */
        public boolean tick() {
            boolean easing = false;
            for (int i = 0; i < buf.length; i++) {
                if (shown[i] != buf[i]) {
                    shown[i] += (buf[i] - shown[i]) * 0.25f;
                    if (Math.abs(buf[i] - shown[i]) < 0.003f) shown[i] = buf[i];
                    easing = true;
                    imgDirty = true;      // 形状变了，位图要重画
                }
            }
            if (size == 0) return false;
            if (easing || movedEnough()) {
                repaint();
                repaintCount++;
                pendingNew = false;        // 立刻清掉：调度器问的是「还要不要下一帧」
                lastPaintMs = System.currentTimeMillis();   // 只在真重绘时更新
            }
            return true;
        }

        /**
         * 曲线这一帧挪了足够多的像素吗？
         *
         * 用「上次**真正重绘**的时刻」与当前时刻的差，换算成像素位移；
         * 不到两个像素就不重画。
         *
         * 阈值是权衡出来的：调小到半个像素，曲线就变成每次唤醒都画，
         * 实测绘制次数从 4.9 次/秒涨到 13.8 次/秒 —— 唤醒被拉快，
         * 而每次唤醒都要付线程唤醒的钱，不划算。
         *
         * 注意：`lastPaintMs` 只在真的重绘时更新。
         * 早先每次检查都更新它，累积位移就永远看不到 ——
         * 曲线只在有新采样时重绘（闲时 0.67 次/秒），
         * 可一旦机器忙起来、EDT 抖动变大，检查间隔超过阈值，
         * 曲线就变成每秒 10 次地白重绘。代价随机器负载浮动，不是设计。
         */
        private boolean movedEnough() {
            if (pendingNew) return true;
            int w = getWidth();
            if (w <= 0) return true;
            double ppm = (w - 4) / SPAN_MS;          // 每毫秒多少像素
            return (System.currentTimeMillis() - lastPaintMs) * ppm >= 2.0;
        }

        /**
         * 下一帧什么时候要。
         *
         * 动画调度器靠这个决定「还要不要醒」：
         *  - 没有数据：永远不要
         *  - 刚来了新样本：马上要
         *  - 否则：等位移满一个像素（那一刻才看得见变化）
         *
         * 看不见的时候（窗口藏进托盘）一律不要 —— 不申请没人看的帧。
         */
        public long nextFrameAt(long now) {
            if (!isShowing() || size == 0) return Long.MAX_VALUE;
            if (pendingNew) return now;
            int w = getWidth();
            if (w <= 0) return now;
            double ppm = (w - 4) / SPAN_MS;
            // 位移满两个像素要这么久，外加一点余量。
            //
            // 余量不是装饰：期限算得刚刚好时，唤醒常落在「位移 1.99 像素」上 ——
            // 差一点没到阈值，不重画，期限就变成「已过去」，
            // 调度器只好用最小间隔硬转（8ms），于是**一次重绘要两次唤醒**。
            // 唤醒是有固定开销的（实测每次 0.39ms），这一下就多出一半。
            long need = (long) (2.0 / ppm) + 40;
            return lastPaintMs + need;
        }

        /** 实际绘制次数（测试用：跟 repaintCount 一样，量「真的画了几次」而不是「申请了几次」）。 */
        static int paintCount;

        @Override protected void paintComponent(Graphics g) {
            paintCount++;
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) { g2.dispose(); return; }
            pendingNew = false;          // 这一帧画过了

            // 极淡的横向网格（25% / 50% / 75%），给图表一个纵向刻度的暗示
            g2.setStroke(new BasicStroke(1f));
            g2.setColor(theme.dark ? new Color(255, 255, 255, 12) : new Color(0xE6, 0xEB, 0xF4));
            for (int i = 1; i <= 3; i++) {
                double gy = Math.round(h - 6 - (i / 4.0) * (h - 12)) + 0.5;
                g2.draw(new Line2D.Double(0, gy, w, gy));
            }
            // 0% 基线
            g2.setColor(theme.dark ? new Color(255, 255, 255, 18) : new Color(0xDC, 0xE3, 0xEE));
            g2.draw(new Line2D.Double(0, Math.round(h - 6) + 0.5, w, Math.round(h - 6) + 0.5));
            // 曲线：位图缓存 + 位移滚动（见 ensureCurveImage 的说明）
            ensureCurveImage(w, h);
            if (curveImg != null) {
                g2.drawImage(curveImg, -IMG_PAD - scrollOffset(w), 0, null);
            }
            g2.dispose();
        }

        /**
         * 曲线位图。
         *
         * <b>为什么不再每帧重新描边：</b>
         * 曲线每帧要描 16 段 × 2 笔（柔光带 + 主线）= 32 条抗锯齿路径。
         * 抗锯齿的取整跟坐标的小数位有关，坐标每帧都带小数，于是抗锯齿管线
         * 的内部循环次数忽多忽少 —— JIT 被反复去优化再重新编译。
         * 实测这一项就吃掉空闲进程 CPU 的 0.9 个百分点
         * （每 25 秒 230 毫秒编译，全是抗锯齿管线的重编译）。
         *
         * <b>现在怎么做：</b>
         * 形状只在新数据到来时画一次，之后滚动靠整张位图往左挪。
         * 位图里的横坐标按样本序号等距摆，<b>每次重建的坐标完全一样</b>，
         * 抗锯齿管线于是不用再重新编译。
         */
        private void ensureCurveImage(int w, int h) {
            if (curveImg != null && imgW == w && imgH == h && !imgDirty) return;
            long at = System.currentTimeMillis();
            BufferedImage img = new BufferedImage(
                    Math.max(1, w + IMG_PAD), Math.max(1, h), BufferedImage.TYPE_INT_ARGB);
            Graphics2D gi = img.createGraphics();
            gi.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            gi.translate(IMG_PAD, 0);
            renderCurve(gi, w, h, at);
            gi.dispose();
            curveImg = img;
            imgW = w;
            imgH = h;
            imgAtMs = at;          // 位图里画的是「这一刻」的曲线
            imgDirty = false;
            rebuildCount++;
        }

        /** 把曲线画进画布（重建位图时调用）。 */
        private void renderCurve(Graphics2D g2, int w, int h, long now) {
            int n = collect(w, h, now);
            if (n < 1) return;
            // 分段描边：越靠左越淡，旧数据淡出而不是齐刷刷切断。
            // 不能用遮罩渐变做淡出 —— 卡片表面是竖向渐变，横向遮罩颜色对不上会留缝。
            // 分段之间用平头帽，接口严丝合缝。
            final int seg = 16;
            for (int s = 0; s < seg; s++) {
                int i0 = (int) Math.floor(n * s / (double) seg);
                int i1 = (int) Math.floor(n * (s + 1) / (double) seg);
                if (i1 > n - 1) i1 = n - 1;      // 末段不能越界，否则会画出一条指向原点的线
                if (i1 <= i0) continue;
                Path2D.Double sp = segment(i0, i1);
                double xc = (xs[i0] + xs[i1 - 1]) / 2.0;
                float a = (float) Math.min(1.0, Math.max(0.0, xc / (w * 0.55)));
                if (a <= 0.01f) continue;
                // 柔光带：沿着曲线的一条粗描边。
                // 不用「面积填充」——填充出来的区域是带直角的矩形，贴在卡片上像块补丁。
                g2.setStroke(new BasicStroke(9f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND));
                g2.setColor(alpha(accent, (int) (a * (theme.dark ? 34 : 26))));
                g2.draw(sp);
                g2.setStroke(new BasicStroke(2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND));
                g2.setColor(alpha(accent, (int) (a * 255)));
                g2.draw(sp);
            }

            // 最新采样点：外圈光晕 + 实心点
            double hx = xs[n - 1], hy = ys[n - 1];
            g2.setColor(alpha(accent, 45));
            g2.fill(new Ellipse2D.Double(hx - 5, hy - 5, 10, 10));
            g2.setColor(alpha(accent, 120));
            g2.fill(new Ellipse2D.Double(hx - 3, hy - 3, 6, 6));
            g2.setColor(accent);
            g2.fill(new Ellipse2D.Double(hx - 1.8, hy - 1.8, 3.6, 3.6));
        }

        /**
         * 曲线这会儿往左挪了多少像素（整像素）。
         *
         * 位图里画的是「新样本刚到那一刻」的曲线，之后整张往左挪就行 ——
         * 曲线的形状在两次采样之间是不变的，变的只是位置。
         */
        private int scrollOffset(int w) {
            if (size == 0 || imgAtMs == 0) return 0;
            long age = System.currentTimeMillis() - imgAtMs;
            if (age < 0) age = 0;
            double ppm = (w - 4) / SPAN_MS;                       // 每毫秒多少像素
            return (int) Math.floor(age * ppm);
        }

        /**
         * 把样本摊到横坐标上 —— <b>点数固定，横坐标按真实时间戳</b>。
         *
         * 点数固定 = 路径结构固定 = 抗锯齿管线的内部循环次数固定，
         * JIT 不用反复去优化重编译（原来每帧点数忽多忽少、坐标还带小数，
         * 每秒都在重新编译抗锯齿管线）。
         *
         * 横坐标仍按真实时间戳算，所以窗口还是「最近 120 秒」，
         * 采样间隔抖动时窗口不会跟着变长变短。
         * 样本还不够时，左边补最老那个样本的位置（不额外画线）。
         */
        private int collect(int w, int h, long now) {
            if (size == 0) { cnt = 0; return 0; }
            double right = w - 2;
            double ppm = (w - 4) / SPAN_MS;                // 每毫秒多少像素
            int real = Math.min(size, DRAW_N);
            int pad = DRAW_N - real;                       // 样本还不够时的补位数
            int n = 0;
            for (int j = 0; j < DRAW_N && n < xs.length; j++) {
                // 取**最新的** real 个样本（k 从 size-real 起），不是最老的
                int k = (j < pad) ? 0 : (size - real) + (j - pad);
                int idx = (head - size + k + buf.length * 2) % buf.length;
                long age = now - ts[idx];
                double x = right - age * ppm;
                double vv = Math.max(0, Math.min(1, shown[idx]));
                xs[n] = x;
                ys[n] = h - 6 - vv * (h - 12);
                n++;
            }
            cnt = n;
            return n;
        }

        /**
         * 取一段子路径（i0..i1），仍是 Catmull-Rom 平滑。
         * 分段是为了让每一段能单独设 alpha（左端淡出），
         * 相邻段共用端点 + 平头帽，接口不会开缝。
         */
        private Path2D.Double segment(int i0, int i1) {
            Path2D.Double p = new Path2D.Double();
            p.moveTo(xs[i0], ys[i0]);
            for (int i = i0; i < i1; i++) {
                int a = Math.max(0, i - 1), b = Math.min(cnt - 1, i + 2);
                double c1x = xs[i]     + (xs[i + 1] - xs[a]) / 6.0;
                double c1y = ys[i]     + (ys[i + 1] - ys[a]) / 6.0;
                double c2x = xs[i + 1] - (xs[b] - xs[i]) / 6.0;
                double c2y = ys[i + 1] - (ys[b] - ys[i]) / 6.0;
                p.curveTo(c1x, c1y, c2x, c2y, xs[i + 1], ys[i + 1]);
            }
            return p;
        }
    }

}
