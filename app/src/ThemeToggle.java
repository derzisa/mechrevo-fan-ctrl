import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;

/** 标题栏的主题切换按钮：深色画月亮，浅色画太阳。 */
public class ThemeToggle extends JButton {

    private final Theme theme;
    private boolean hover = false;

    public ThemeToggle(Theme theme) {
        this.theme = theme;
        setPreferredSize(new Dimension(30, 26));
        setContentAreaFilled(false);
        setBorderPainted(false);
        setFocusPainted(false);
        setOpaque(false);
        setCursor(new Cursor(Cursor.HAND_CURSOR));
        setToolTipText("切换深色 / 浅色主题");
        addMouseListener(new MouseAdapter() {
            @Override public void mouseEntered(MouseEvent e) { hover = true;  repaint(); }
            @Override public void mouseExited (MouseEvent e) { hover = false; repaint(); }
        });
    }

    @Override protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int s = 15, x = (getWidth() - s) / 2, y = (getHeight() - s) / 2;
        if (theme.dark) {
            Area a = new Area(new Ellipse2D.Double(x, y, s, s));
            a.subtract(new Area(new Ellipse2D.Double(x + s * 0.45, y - s * 0.2, s * 0.9, s * 0.9)));
            g2.setColor(hover ? theme.fg : theme.dim);
            g2.fill(a);
        } else {
            g2.setColor(hover ? new Color(0xF2, 0xA9, 0x3B) : new Color(0xE8, 0xA3, 0x3D));
            g2.fill(new Ellipse2D.Double(x + 3.5, y + 3.5, s - 7, s - 7));
            g2.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            for (int i = 0; i < 8; i++) {
                double a2 = Math.toRadians(i * 45.0);
                double r1 = s * 0.44, r2 = s * 0.62;
                g2.draw(new java.awt.geom.Line2D.Double(
                        x + s / 2.0 + r1 * Math.cos(a2), y + s / 2.0 + r1 * Math.sin(a2),
                        x + s / 2.0 + r2 * Math.cos(a2), y + s / 2.0 + r2 * Math.sin(a2)));
            }
        }
        g2.dispose();
    }
}
