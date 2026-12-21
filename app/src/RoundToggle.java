import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Ellipse2D;
import java.awt.image.BufferedImage;

/**
 * 强冷开关：一个圆形玻璃按钮。
 *
 * 圆盘主体（渐变 + 图标 + 文字）缓存成位图，动画帧只 blit；
 * 开启时外圈有呼吸辉光。
 */
public class RoundToggle extends JButton {

    private final Theme theme;
    private boolean on = false;
    private boolean hover = false;
    private boolean pressed = false;
    private double phase = 0;
    private BufferedImage body;
    private int bodyW = 0, bodyH = 0;
    private boolean bodyOn = false, bodyHover = false, bodyPressed = false;

    public RoundToggle(Theme theme) {
        this.theme = theme;
        setText(null);
        setContentAreaFilled(false);
        setFocusPainted(false);
        setBorderPainted(false);
        setOpaque(false);
        setCursor(new Cursor(Cursor.HAND_CURSOR));
        setPreferredSize(new Dimension(158, 158));
        setMaximumSize(new Dimension(158, 158));
        // 不抢键盘焦点：焦点落在按钮上时按住空格会连续触发动作
        setFocusable(false);
        addMouseListener(new MouseAdapter() {
            @Override public void mouseEntered(MouseEvent e) { hover = true;  repaint(); }
            @Override public void mouseExited (MouseEvent e) { hover = false; repaint(); }
            @Override public void mousePressed(MouseEvent e) { pressed = true;  repaint(); }
            @Override public void mouseReleased(MouseEvent e){ pressed = false; repaint(); }
        });
    }

    public void setOn(boolean v) { this.on = v; repaint(); }

    /** 呼吸辉光：开启时辉光半径随时间起伏。 */
    public boolean tick() {
        if (!on) return false;
        phase += 0.06;
        if (phase > Math.PI * 2) phase -= Math.PI * 2;
        repaint();
        return true;
    }

    // 只画自己，不走 LAF 的按钮绘制（否则悬停时会留下一个方框残影）
    @Override public void paint(Graphics g) { paintComponent(g); }

    @Override protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int w = getWidth(), h = getHeight();
        int size = Math.min(w, h) - 10;
        double cx = w / 2.0, cy = h / 2.0;
        double r = size / 2.0;

        // 呼吸辉光：只画几圈描边，很便宜
        if (on) {
            double pulse = 1.0 + 0.05 * Math.sin(phase);
            g2.setStroke(new BasicStroke(2.4f));
            for (int i = 3; i >= 1; i--) {
                g2.setColor(new Color(theme.hot.getRed(), theme.hot.getGreen(), theme.hot.getBlue(), 22 - i * 5));
                double rr = (r + 6) * pulse + i * 4;
                g2.draw(new Ellipse2D.Double(cx - rr, cy - rr, rr * 2, rr * 2));
            }
        }

        // 主体（圆盘渐变 + 图标 + 文字）缓存成位图：动画帧只 blit
        ensureBody(w, h);
        if (body != null) g2.drawImage(body, 0, 0, null);
        g2.dispose();
    }

    /** 按钮主体位图缓存。状态或尺寸变了才重画。 */
    private void ensureBody(int w, int h) {
        if (body != null && bodyW == w && bodyH == h
                && bodyOn == on && bodyHover == hover && bodyPressed == pressed) return;
        BufferedImage img = new BufferedImage(
                Math.max(1, w), Math.max(1, h), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = img.createGraphics();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int size = Math.min(w, h) - 10;
        double cx = w / 2.0, cy = h / 2.0;
        double r = size / 2.0;

        if (on) {
            Glass.paintDisc(g2, cx, cy, r, theme.hot, false, theme);
            Paint p2 = new RadialGradientPaint(
                    (float) (cx - r * 0.25), (float) (cy - r * 0.3), (float) (r * 1.5),
                    new float[]{0f, 1f}, new Color[]{new Color(0xFF, 0x8A, 0x78), theme.hotDark});
            g2.setPaint(p2);
            g2.fill(new Ellipse2D.Double(cx - r, cy - r, r * 2, r * 2));
        } else {
            Glass.paintDisc(g2, cx, cy, r, new Color(255, 255, 255), false, theme);
            if (pressed || hover) {
                g2.setColor(new Color(255, 255, 255, pressed ? 26 : 16));
                g2.fill(new Ellipse2D.Double(cx - r, cy - r, r * 2, r * 2));
            }
        }

        int iconSize = 52;
        g2.drawImage(FanGlyph.fan(iconSize, on ? new Color(0xFF, 0xF0, 0xEC) : theme.fg, false),
                (int) (cx - iconSize / 2), (int) (cy - iconSize / 2 - 16), null);

        g2.setFont(new Font(UiFonts.UI, Font.BOLD, 22));
        g2.setColor(on ? Color.WHITE : theme.fg);
        FontMetrics fm = g2.getFontMetrics();
        g2.drawString("强冷", (int) (cx - fm.stringWidth("强冷") / 2f), (int) (cy + 22));

        g2.setFont(new Font(UiFonts.UI, Font.PLAIN, 12));
        g2.setColor(on ? new Color(255, 255, 255, 220) : theme.dim);
        String tip = on ? "运行中 · 点击关闭" : "点击开启";
        fm = g2.getFontMetrics();
        g2.drawString(tip, (int) (cx - fm.stringWidth(tip) / 2f), (int) (cy + 44));
        g2.dispose();

        body = img; bodyW = w; bodyH = h;
        bodyOn = on; bodyHover = hover; bodyPressed = pressed;
    }
}
