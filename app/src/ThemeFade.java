import javax.swing.Timer;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

/**
 * 主题交叉淡入。
 *
 * <b>第一性原理：过渡期间，屏上每一个像素都必须是「进度」的确定函数。</b>
 *
 * 之前是「把旧主题截图半透明地盖在实时内容上」，盖的那层和下面的内容
 * 来自两次不同的绘制。内容里曲线这种组件会自己重绘一小块（每 100ms 一次），
 * 那次局部重绘只画了内容、没画截图 —— 这一块的截图被内容顶掉；
 * 下一次整窗重绘截图才回来。于是一块区域在两种状态之间来回跳，就是闪烁。
 *
 * 现在这样解决：
 * <ol>
 * <li>混合结果先算好，存成**一张不透明的图**。过渡期间只画这张图，
 *     实时内容不参与 —— 于是任何局部重绘画出来的都是同一张图，
 *     不可能出现「这一块比别处新一点/旧一点」。</li>
 * <li>这张图只在淡入定时器那一帧重算（算完立刻整窗同步重绘）。
 *     两次重算之间它是不变的，所以零星到来的局部重绘画出来的东西
 *     和屏幕上已有的像素完全一致。</li>
 * </ol>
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

    private void step() {
        if (progress() >= 1.0) {
            clear();
            if (repaintAll != null) repaintAll.run();   // 交还实时内容
            return;
        }
        updateBlend();
        if (repaintAll != null) repaintAll.run();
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

    /** 算混合结果：旧主题 × (1-p) + 新主题 × p，不透明。 */
    private void updateBlend() {
        if (oldImg == null || newImg == null) return;
        int w = newImg.getWidth(), h = newImg.getHeight();
        if (blendImg == null || blendImg.getWidth() != w || blendImg.getHeight() != h) {
            blendImg = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        }
        float p = progress();
        Graphics2D g = blendImg.createGraphics();
        g.drawImage(newImg, 0, 0, null);                       // 新主题打底
        if (p < 1f) {
            g.setComposite(java.awt.AlphaComposite.getInstance(
                    java.awt.AlphaComposite.SRC_OVER, 1f - p));
            g.drawImage(oldImg, 0, 0, null);                   // 旧主题盖上去
        }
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