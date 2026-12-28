import javax.swing.*;
import java.awt.*;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;

/**
 * 指标卡：整块自绘 —— 实心面板 + 渐变发光大数字 + 实时走势曲线。
 *
 * JLabel 做不到渐变文字和曲线，所以这块直接画。
 */
public class MetricCard extends JPanel {

    private final Theme theme;
    private final String title;
    private final Color accent;
    private String duty = "— %", rpm = "— RPM", temp = "—", load = "—";
    private final Glass.Sparkline spark;
    private final NumberView number;

    public MetricCard(Theme theme, String title, Color accent, Glass.Sparkline spark) {
        this.theme = theme;
        this.title = title;
        this.accent = accent;
        this.spark = spark;
        setOpaque(false);
        setPreferredSize(new Dimension(0, 186));
        add(spark);            // 曲线作为子组件，才能正常参与绘制
        spark.setAccent(accent, theme);
        number = new NumberView(theme, accent);
        add(number);
    }

    public void setValues(FanMetrics.Reading r) {
        String duty = r.duty >= 0 ? r.duty + " %" : "— %";
        String rpm = r.rpm >= 0 ? r.rpm + " RPM" : "— RPM";
        String temp = r.temp >= 0 ? r.temp + " °C" : "—";
        String load = r.usage >= 0 ? r.usage + " %" : "—";
        boolean changed = !duty.equals(this.duty) || !rpm.equals(this.rpm)
                || !temp.equals(this.temp) || !load.equals(this.load);
        this.duty = duty;
        this.rpm = rpm;
        this.temp = temp;
        this.load = load;
        number.setTarget(r.duty);
        // 值没变就别重画：一次卡片重绘会把曲线也连带重画一遍（脏区相交），
        // 白白多一次 264x56 的重绘。
        if (changed) repaint();
    }

    public void pushSample(double dutyPct) {
        if (dutyPct >= 0) spark.push((float) (dutyPct / 100.0));
    }

    @Override public void doLayout() {
        int w = getWidth(), h = getHeight();
        // 大数字靠左，右边 104px 让给「温度 / 占用」两行
        number.setBounds(16, 28, Math.max(40, w - 120), 52);
        // 曲线区：固定 0~100% 纵轴，贴顶是正常的，不要留一大片空白
        spark.setBounds(18, 112, Math.max(10, w - 36), 56);
    }

    /**
     * 下一帧什么时候要（数字与曲线里更早的那个）。
     *
     * 动画调度器靠它决定「还要不要醒」。
     */
    public long nextFrameAt(long now) {
        long a = number.nextFrameAt(now);
        long b = spark.nextFrameAt(now);
        return a < b ? a : b;
    }

    /** 一次动画推进：数字缓动 + 曲线缓动。返回是否还在动。 */
    public boolean tick() {
        boolean a = number.tick();
        boolean b = spark.tick();
        return a || b;
    }

    /** 实际绘制次数（测量用）。 */
    static int paintCount;

    /**
     * 静态图层：卡片的底面板。
     *
     * 底色是竖向渐变 + 圆角 + 三条描边，每次重绘都要重画一遍；
     * 而这张卡每秒要被重绘 3 次（曲线是它的子组件，曲线一动就带着它重画）。
     * 底色只在尺寸变或换主题时变 —— 缓存起来，每帧只贴一张图。
     */
    private BufferedImage baseLayer;
    private int baseW = -1, baseH = -1;

    private void ensureBase(int w, int h) {
        if (baseLayer != null && baseW == w && baseH == h) return;
        BufferedImage img = new BufferedImage(Math.max(1, w), Math.max(1, h), BufferedImage.TYPE_INT_ARGB);
        Graphics2D gb = img.createGraphics();
        gb.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        // 实心面板：局部重绘时被覆盖的永远是同一块底色，不会拼出色块
        Glass.paintCard(gb, new Rectangle2D.Double(1, 1, w - 2, h - 2), 20, theme);
        gb.dispose();
        baseLayer = img;
        baseW = w; baseH = h;
    }

    @Override protected void paintComponent(Graphics g) {
        paintCount++;
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        int w = getWidth(), h = getHeight();
        ensureBase(w, h);
        g2.drawImage(baseLayer, 0, 0, null);

        int x = 20;
        g2.setFont(UiFonts.SMALL);
        g2.setColor(theme.dim);
        g2.drawString(title, x, 26);

        g2.setFont(UiFonts.MED);
        g2.setColor(theme.dim);
        g2.drawString(rpm, x, 104);

        // 右上角：温度 / 占用。标签小、数字大，两行右对齐成一条竖线
        int rx = getWidth() - 20;
        final int gap = 8;
        g2.setFont(UiFonts.SMALL);
        FontMetrics fs = g2.getFontMetrics();
        g2.setFont(UiFonts.STAT);
        FontMetrics fv = g2.getFontMetrics();
        g2.setFont(UiFonts.SMALL);
        g2.setColor(theme.subtle);
        int lw = fs.stringWidth("温度");
        int vw = fv.stringWidth(temp);
        g2.drawString("温度", rx - vw - gap - lw, 62);
        g2.setFont(UiFonts.STAT);
        g2.setColor(tempColor());
        g2.drawString(temp, rx - vw, 62);

        g2.setFont(UiFonts.SMALL);
        g2.setColor(theme.subtle);
        lw = fs.stringWidth("占用");
        vw = fv.stringWidth(load);
        g2.drawString("占用", rx - vw - gap - lw, 94);
        g2.setFont(UiFonts.STAT);
        g2.setColor(theme.dim);
        g2.drawString(load, rx - vw, 94);

        g2.dispose();
    }

    /** 温度偏高时用暖色提醒。 */
    private Color tempColor() {
        try {
            int t = Integer.parseInt(temp.replaceAll("[^0-9]", ""));
            if (t >= 85) return new Color(0xFF6B5E);
            if (t >= 75) return new Color(0xE0A33E);
        } catch (Exception ignored) {}
        return theme.dim;
    }
}
