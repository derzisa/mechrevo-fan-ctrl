import javax.swing.*;
import java.awt.*;

/**
 * 大数字视图：渐变实心字 + 外发光。
 *
 * 独立成组件，数值缓动时只重绘这一小块，不牵动整张卡片。
 *
 * <b>缓动按时间算，不按帧数算。</b>
 *
 * 原来每帧走 25% 的差值，看着像「一秒内收敛」，实际要 17~22 帧
 * （1.7~2.2 秒）才停 —— 比 1.5 秒一次的采样周期还长。
 * 于是数字永远在缓动、永远在重绘：实测占空比一波动，
 * 大数字每秒重绘 8.5 次，空闲 EDT CPU 从 0.62% 涨到 1.64%。
 *
 * 现在改成「按真实时间推进」：位移越大给的时间越多，封顶 1 秒，
 * 采样周期之内一定收敛完 —— 数字动完就停，下一次采样之前是静止的。
 */
public class NumberView extends JComponent {

    private final Theme theme;
    private final Color accent;
    private double value = -1, target = -1;
    private double from = 0;        // 本段动画的起点
    private long animStartMs;       // 本段动画的起点时刻
    private long animDurMs;         // 本段动画的时长

    /** 缓动时长的下限 / 上限（毫秒）。上限必须小于采样周期 1.5 秒。 */
    private static final long MIN_ANIM_MS = 300;
    private static final long MAX_ANIM_MS = 1000;
    /** 每个百分点给多少毫秒。 */
    private static final double MS_PER_POINT = 20;

    public NumberView(Theme theme, Color accent) {
        this.theme = theme;
        this.accent = accent;
        setFont(UiFonts.BIG);
    }

    public void setTarget(double v) {
        if (v < 0) { value = target = -1; repaint(); return; }
        if (target < 0) { value = target = v; repaint(); return; }
        if (v == target) return;                    // 没变就不动
        from = value;
        target = v;
        double dist = Math.abs(v - value);
        animDurMs = (long) Math.min(MAX_ANIM_MS, Math.max(MIN_ANIM_MS, dist * MS_PER_POINT));
        animStartMs = System.currentTimeMillis();
    }

    /**
     * 下一帧什么时候要。
     *
     * 缓动期间每 100ms 要一帧；缓动结束就永远不要了。
     * 看不见（窗口藏进托盘）时也不要 —— 不申请没人看的帧。
     */
    public long nextFrameAt(long now) {
        if (!isShowing() || target < 0 || value == target) return Long.MAX_VALUE;
        if (now >= animStartMs + animDurMs) return Long.MAX_VALUE;
        return now + 100;
    }

    /** 缓动一步，返回是否还在动。 */
    public boolean tick() {
        if (value < 0 || target < 0) return false;
        if (value == target) return false;
        long now = System.currentTimeMillis();
        double t = (now - animStartMs) / (double) animDurMs;
        if (t >= 1) {
            value = target;
            repaint();
            return false;
        }
        value = from + (target - from) * ease(t);
        repaint();
        return true;
    }

    /**
     * 缓动曲线：二次缓出 —— 起步快、收尾稳。
     *
     * 和原来的「每帧走 25%」观感接近（那也是前面快、后面慢），
     * 区别只是现在由时钟决定什么时候停，而不是由帧数决定。
     * 三次方太急（第一帧就走掉 70%），二次方刚好。
     */
    private static double ease(double t) {
        double u = 1 - t;
        return 1 - u * u;
    }

    @Override protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        // 数字和单位分字号、基线对齐：同字号同粗细会显得散，
        // 中间也不靠空格分隔 —— 空格在等宽字体里是一整格，视觉上更松。
        boolean hasValue = value >= 0;
        String num = hasValue ? String.valueOf(Math.round(value * 10.0) / 10.0) : "—";

        g2.setFont(UiFonts.BIG);
        FontMetrics fmBig = g2.getFontMetrics();
        int wNum = fmBig.stringWidth(num);
        int baseY = fmBig.getAscent();

        g2.setFont(UiFonts.UNIT);
        FontMetrics fmUnit = g2.getFontMetrics();
        String unit = hasValue ? "%" : "";
        int wUnit = fmUnit.stringWidth(unit);

        final int gap = 3;                 // 数字与单位的视觉间距
        int total = wNum + (hasValue ? gap + wUnit : 0);

        // 渐变横跨整个「数字 + 单位」，两部分读起来是一个整体
        Paint grad = new GradientPaint(0, 0, accent, Math.max(1, total), 0,
                Glass.mix(accent, theme.fg, theme.dark ? 0.5f : 0.28f));

        g2.setFont(UiFonts.BIG);
        Glass.glowText(g2, num, 0, baseY, grad, accent, theme);
        if (hasValue) {
            g2.setFont(UiFonts.UNIT);
            Glass.glowText(g2, unit, wNum + gap, baseY, grad, accent, theme);
        }
        g2.dispose();
    }
}
