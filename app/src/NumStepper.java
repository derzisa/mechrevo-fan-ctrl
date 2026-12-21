import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;
import java.awt.geom.Line2D;
import java.awt.geom.RoundRectangle2D;

/**
 * 自绘数值步进器：圆角输入框 + 右侧上下小箭头。
 *
 * 原生 JSpinner 的外观在两套主题下都脏，所以自己画。
 */
public class NumStepper extends JComponent {

    private final Theme theme;
    private int value;
    private final int min, max, step;
    private boolean overUp, overDown;

    public NumStepper(Theme theme, int v, int min, int max, int step) {
        this.theme = theme;
        this.value = v; this.min = min; this.max = max; this.step = step;
        setPreferredSize(new Dimension(58, 28));
        setFont(UiFonts.BOLD);
        setCursor(new Cursor(Cursor.HAND_CURSOR));
        addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) {
                int z = zoneAt(e.getX(), e.getY());
                if (z == 1) setValue(value + step);
                else if (z == 2) setValue(value - step);
            }
            @Override public void mouseExited(MouseEvent e) {
                overUp = overDown = false; repaint();
            }
        });
        addMouseMotionListener(new MouseMotionAdapter() {
            @Override public void mouseMoved(MouseEvent e) {
                int z = zoneAt(e.getX(), e.getY());
                boolean up = z == 1, dn = z == 2;
                if (up != overUp || dn != overDown) { overUp = up; overDown = dn; repaint(); }
            }
        });
    }

    private int zoneAt(int x, int y) {
        if (x < getWidth() - 18) return 0;
        return y < getHeight() / 2 ? 1 : 2;
    }

    public int getValue() { return value; }

    public void setValue(int v) {
        int nv = Math.max(min, Math.min(max, v));
        if (nv != value) { value = nv; repaint(); }
    }

    private void chevron(Graphics2D g2, double cx, double cy, boolean up, boolean hot) {
        g2.setColor(hot ? theme.ctrl : theme.dim);
        g2.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        double d = up ? -1 : 1;
        g2.draw(new Line2D.Double(cx - 3.2, cy + d * 1.3, cx, cy - d * 1.3));
        g2.draw(new Line2D.Double(cx, cy - d * 1.3, cx + 3.2, cy + d * 1.3));
    }

    @Override protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int w = getWidth(), h = getHeight();
        RoundRectangle2D rr = new RoundRectangle2D.Double(0.5, 0.5, w - 1, h - 1, 8, 8);
        g2.setColor(theme.dark ? new Color(0x2C, 0x2C, 0x37) : new Color(255, 255, 255, 255));
        g2.fill(rr);
        g2.setColor(theme.dark ? new Color(0x44, 0x44, 0x52) : new Color(0xD5, 0xDD, 0xEB));
        g2.setStroke(new BasicStroke(1f));
        g2.draw(rr);
        g2.setFont(UiFonts.BOLD);
        g2.setColor(theme.fg);
        FontMetrics fm = g2.getFontMetrics();
        String s = String.valueOf(value);
        g2.drawString(s, Math.max(4, (w - 18 - fm.stringWidth(s)) / 2), (h + fm.getAscent()) / 2 - 1);
        chevron(g2, w - 9, h / 2.0 - 5.5, true, overUp);
        chevron(g2, w - 9, h / 2.0 + 5.5, false, overDown);
        g2.dispose();
    }
}
