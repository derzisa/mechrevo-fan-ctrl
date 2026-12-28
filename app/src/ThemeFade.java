import javax.swing.Timer;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;

/**
 * 主题交叉淡入。
 *
 * <b>第一性原理：过渡期间，屏上每一个像素都必须只由同一个进度值决定。</b>
 *
 * 之前的做法是「把旧主题截图盖在实时内容上」，而盖的那层和下面的内容
 * 来自两次不同的绘制。内容里曲线这种组件会自己重绘一小块（每 100ms 一次），
 * 那次局部重绘只画了内容、没画截图 —— 这一块的旧主题像素被新主题顶掉；
 * 下一次整窗重绘截图才回来。于是一块区域在两种状态之间来回跳，就是闪烁。
 *
 * 现在过渡期间画的是**两张静态图的混合**，而且是**不透明**的：
 *   屏幕 = 旧主题 × (1-p) + 新主题 × p
 * 混合结果不透明，底下的实时内容画不画都看不见；
 * p 由时钟直接算出，任何时刻重画都是同一个 p，不会深浅不一。
 *
 * <b>混合为什么手写逐像素：</b>
 * Java2D 带 alpha 的 drawImage 走软件逐像素合成路径，
 * 实测 660×842 的窗口要 3.3ms/帧（而不透明拷贝只要 0.14ms，慢 24 倍），
 * 60fps 下光混合就吃掉每秒 200ms CPU —— 换主题那 0.5 秒 CPU 能飙到 20%。
 * 自己按 int[] 算只要 0.86ms，快 4 倍。
 */
public final class ThemeFade {

    private static final long DEFAULT_DURATION_MS = 320;
    private static final int TICK_MS = 16;      // 约 60fps，步进够细才不跳

    private final long durationMs;
    private final Timer timer;
    private final Runnable repaintAll;
    private BufferedImage oldImg;      // 切换主题前的整屏
    private BufferedImage newImg;      // 切换主题后的整屏
    private BufferedImage blendImg;    // 算好的混合结果（不透明）
    private long startMs;

    public ThemeFade(Runnable repaintAll) {
        this(DEFAULT_DURATION_MS, repaintAll);
    }

    public ThemeFade(long durationMs, Runnable repaintAll) {
        this.durationMs = durationMs;
        this.repaintAll = repaintAll;
        this.timer = new Timer(TICK_MS, e -> step());
        this.timer.setRepeats(true);
    }

    /** 开始淡入：oldImg 是切换前、newImg 是切换后的整屏。 */
    public void begin(BufferedImage oldImg, BufferedImage newImg) {
        this.oldImg = oldImg;
        this.newImg = newImg;
        if (oldImg == null || newImg == null) { clear(); return; }
        startMs = System.currentTimeMillis();
        updateBlend();
        timer.start();
        if (repaintAll != null) repaintAll.run();
    }

    /** 结束淡入并释放画面。 */
    public void clear() {
        timer.stop();
        oldImg = null;
        newImg = null;
        blendImg = null;
    }

    public boolean active() {
        return blendImg != null;
    }

    /** 帧计数（测试用：确认淡入在各种管线下的实际帧数）。 */
    static int frames;

    private void step() {
        frames++;
        if (progress() >= 1.0) {
            clear();
            if (repaintAll != null) repaintAll.run();   // 交还实时内容
        } else {
            updateBlend();
            if (repaintAll != null) repaintAll.run();
        }
    }

    /** 当前进度（0 = 全旧，1 = 全新）。 */
    public float progress() {
        if (oldImg == null || newImg == null) return 1f;
        double t = (System.currentTimeMillis() - startMs) / (double) durationMs;
        return (float) smooth(t);
    }

    /** smoothstep：两头慢中间快，比线性自然。 */
    public static double smooth(double t) {
        if (t <= 0) return 0;
        if (t >= 1) return 1;
        return t * t * (3 - 2 * t);
    }

    /**
     * 算混合结果：旧主题 × (1-p) + 新主题 × p，不透明。
     * 手写逐像素 —— 见类注释里 Java2D 慢 24 倍的说明。
     */
    private void updateBlend() {
        if (oldImg == null || newImg == null) return;
        int w = newImg.getWidth(), h = newImg.getHeight();
        if (blendImg == null || blendImg.getWidth() != w || blendImg.getHeight() != h) {
            blendImg = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        }
        float p = progress();
        float k = 1f - p;                       // 旧主题的占比
        if (k <= 0f) {                          // 已是新主题，直接拷过去（快 24 倍）
            copyInto(newImg, blendImg);
            return;
        }
        if (oldImg.getWidth() != w || oldImg.getHeight() != h) {
            // 窗口中途被改过尺寸：交给 Java2D 处理（这种情况极少）
            mixWithGraphics2D(k);
            return;
        }
        int[] a = pixels(oldImg);
        int[] b = pixels(newImg);
        int[] o = pixels(blendImg);
        // 与 Java2D 的舍入保持一致（+0.5 后截断），避免两条路径出来的颜色有细微差别
        int fk = (int) (k * 255f + 0.5f);
        for (int i = 0; i < o.length; i++) {
            int av = a[i], bv = b[i];
            int ar = (av >> 16) & 255, ag = (av >> 8) & 255, ab = av & 255;
            int br = (bv >> 16) & 255, bg = (bv >> 8) & 255, bb = bv & 255;
            int r = (br * 255 + (ar - br) * fk) / 255 & 255;
            int g = (bg * 255 + (ag - bg) * fk) / 255 & 255;
            int bl = (bb * 255 + (ab - bb) * fk) / 255 & 255;
            o[i] = (r << 16) | (g << 8) | bl;
        }
    }

    /** 取整型像素数组（TYPE_INT_RGB + DataBufferInt 时是直接可用的 int[]）。 */
    private static int[] pixels(BufferedImage img) {
        return ((DataBufferInt) img.getRaster().getDataBuffer()).getData();
    }

    /** 不透明拷贝。 */
    private static void copyInto(BufferedImage src, BufferedImage dst) {
        int[] s = pixels(src);
        int[] d = pixels(dst);
        System.arraycopy(s, 0, d, 0, s.length);
    }

    /** 尺寸对不上时的兜底：走 Java2D（慢一点，但这种情况极少）。 */
    private void mixWithGraphics2D(float k) {
        Graphics2D g = blendImg.createGraphics();
        g.drawImage(newImg, 0, 0, null);
        g.setComposite(java.awt.AlphaComposite.getInstance(
                java.awt.AlphaComposite.SRC_OVER, k));
        g.drawImage(oldImg, 0, 0, null);
        g.dispose();
    }

    /**
     * 画混合好的整屏画面。
     * 由根面板在画内容时调用 —— 画的是不透明结果，底下的内容不用管。
     */
    public void paint(Graphics g, int w, int h) {
        if (blendImg == null || w <= 0 || h <= 0) return;
        Graphics2D g2 = (Graphics2D) g.create();
        g2.drawImage(blendImg, 0, 0, w, h, null);
        g2.dispose();
    }
}