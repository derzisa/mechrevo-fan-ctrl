import javax.swing.*;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import java.awt.Color;
import java.awt.Font;
import java.io.PrintWriter;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 运行日志面板：既显示在界面上，也按日期写入日志文件。
 *
 * 日志级别用「动作 / 自动 / 警告 / 错误」四种，对应不同的颜色。
 */
public class LogPane extends JTextPane {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private Theme theme;
    private PrintWriter logFile;

    public LogPane(Theme theme) {
        this.theme = theme;
    }

    /** 换主题：已有行要按新配色重画，否则浅色主题下旧行会看不清。 */
    public void setTheme(Theme t) {
        this.theme = t;
        restyle();
        repaint();
    }

    public void setLogFile(PrintWriter w) {
        this.logFile = w;
    }

    private Color colorOf(String level) {
        switch (level) {
            case "动作": return theme.ok;
            case "自动": return theme.info;
            case "警告": return theme.warn;
            case "错误": return theme.hot;
            default:    return theme.dim;
        }
    }

    public void append(String level, String msg) {
        String line = LocalDateTime.now().format(TS) + "  [" + level + "] " + msg + "\n";
        SimpleAttributeSet as = new SimpleAttributeSet();
        StyleConstants.setForeground(as, colorOf(level));
        StyleConstants.setFontFamily(as, UiFonts.UI);
        StyleConstants.setFontSize(as, 12);
        try {
            int len = getDocument().getLength();
            getDocument().insertString(len, line, as);
            setCaretPosition(len);
        } catch (javax.swing.text.BadLocationException ignored) {}
        writeFile(line);
    }

    /** 按当前主题重画所有已有行的颜色。 */
    private void restyle() {
        var doc = (javax.swing.text.StyledDocument) getDocument();
        int n = doc.getDefaultRootElement().getElementCount();
        for (int i = 0; i < n; i++) {
            var el = doc.getDefaultRootElement().getElement(i);
            int start = el.getStartOffset();
            int len = el.getEndOffset() - start;
            String text;
            try {
                text = doc.getText(start, len).trim();
            } catch (javax.swing.text.BadLocationException ex) {
                continue;
            }
            int b = text.indexOf('['), e = text.indexOf(']');
            String level = (b >= 0 && e > b) ? text.substring(b + 1, e) : "";
            SimpleAttributeSet as = new SimpleAttributeSet();
            StyleConstants.setForeground(as, colorOf(level));
            StyleConstants.setFontFamily(as, UiFonts.UI);
            StyleConstants.setFontSize(as, 12);
            doc.setCharacterAttributes(start, len, as, false);
        }
    }

    private void writeFile(String line) {
        if (logFile == null) return;
        try {
            // line 自带 HH:mm:ss，这里只补日期，避免时间戳重复
            logFile.print(LocalDateTime.now().format(DAY) + " " + line);
            logFile.flush();
        } catch (Exception ignored) {}
    }
}
