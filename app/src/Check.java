import javax.swing.*;
import java.awt.*;
import java.awt.geom.Line2D;
import java.awt.geom.RoundRectangle2D;

/**
 * 自绘复选框：圆角方块 + 对勾。
 *
 * 系统原生方块在浅色底上又脏又方，两套主题下都不好看，所以自己画。
 */
public class Check extends JCheckBox {

    private final Theme theme;
    private final Color accent;

    public Check(Theme theme, String text, Color accent, boolean bold) {
        super(text);
        this.theme = theme;
        this.accent = accent;
        setOpaque(false);
        setFocusPainted(false);
        setFont(bold ? UiFonts.BOLD : UiFonts.SMALL);
        setForeground(bold ? theme.fg : theme.dim);
        setCursor(new Cursor(Cursor.HAND_CURSOR));
        setBackground(new Color(0, 0, 0, 0));
        FontMetrics fm = getFontMetrics(getFont());
        setPreferredSize(new Dimension(fm.stringWidth(text) + 26, 22));
    }

    @Override protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int s = 16, y = (getHeight() - s) / 2;
        RoundRectangle2D box = new RoundRectangle2D.Double(0.5, y + 0.5, s - 1, s - 1, 5, 5);
        if (isSelected()) {
            g2.setColor(accent);
            g2.fill(box);
            g2.setColor(Color.WHITE);
            g2.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.draw(new Line2D.Double(4, y + 8.2, 6.7, y + 11));
            g2.draw(new Line2D.Double(6.7, y + 11, 12, y + 5));
        } else {
            g2.setColor(theme.dark ? new Color(0x2C, 0x2C, 0x37) : new Color(255, 255, 255, 255));
            g2.fill(box);
            g2.setColor(theme.dark ? new Color(0x44, 0x44, 0x52) : new Color(0xC6, 0xD0, 0xE0));
            g2.setStroke(new BasicStroke(1.2f));
            g2.draw(box);
        }
        g2.setFont(getFont());
        g2.setColor(getForeground());
        FontMetrics fm = g2.getFontMetrics();
        g2.drawString(getText(), s + 8, (getHeight() + fm.getAscent()) / 2 - 1);
        g2.dispose();
    }
}
