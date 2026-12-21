import javax.swing.*;
import java.awt.*;

/**
 * 大数字视图：渐变实心字 + 外发光。
 *
 * 独立成组件，数值缓动时只重绘这一小块，不牵动整张卡片。
 */
public class NumberView extends JComponent {

    private final Theme theme;
    private final Color accent;
    private double value = -1, target = -1;

    public NumberView(Theme theme, Color accent) {
        this.theme = theme;
        this.accent = accent;
        setFont(UiFonts.BIG);
    }

    public void setTarget(double v) {
        if (v < 0) { value = target = -1; repaint(); return; }
        if (target < 0) { value = target = v; repaint(); return; }
        target = v;
    }

    /** 缓动一步，返回是否还在动。 */
    public boolean tick() {
        if (value < 0 || target < 0) return false;
        double diff = target - value;
        if (Math.abs(diff) < 0.05) {
            if (value != target) { value = target; repaint(); }
            return false;
        }
        value += diff * 0.25;
        repaint();
        return true;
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
