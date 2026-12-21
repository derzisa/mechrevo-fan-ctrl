import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 机械革命 · 风扇控制（极简版）
 *
 * 只保留一个功能：强冷开关（圆形按钮）。
 * 监控信息（转速 / 温度 / 占空比 / 模式）照常显示。
 * 可选项：按温度自动开关强冷。
 *
 * 纯 JDK 标准库（Swing + FFM），零第三方依赖，JDK 22+。
 */
public class FanControl extends JFrame {

    // ==================== 配色（深 / 浅两套，可运行时切换） ====================
    // 这些是「活」的字段：所有自绘部件都在绘制那一刻读取它们，
    // 所以换主题后只要重绘就整体生效，不需要逐个控件重新设色。
    static Color C_BG, C_PANEL, C_PANEL2, C_LINE, C_FG, C_DIM, C_SUBTLE, C_HOVER, C_HOT, C_HOT_D, C_OK;
    static boolean darkTheme = true;

    static void applyPalette(boolean dark) {
        darkTheme = dark;
        if (dark) {
            C_BG     = new Color(0x16161B);
            C_PANEL  = new Color(0x212129);
            C_PANEL2 = new Color(0x2B2B35);
            C_LINE   = new Color(0x34343F);
            C_FG     = new Color(0xECECF1);
            C_DIM    = new Color(0x90909C);
            C_SUBTLE = new Color(0x6C6C78);
            C_HOVER  = new Color(0x2E2E38);
            C_HOT    = new Color(0xFF6B5E);
            C_HOT_D  = new Color(0xC0392B);
            C_OK     = new Color(0x35C08E);
        } else {
            C_BG     = new Color(0xF1F2F6);
            C_PANEL  = new Color(0xFFFFFF);
            C_PANEL2 = new Color(0xECEEF3);
            C_LINE   = new Color(0xDCE0E8);
            C_FG     = new Color(0x1B1D23);
            C_DIM    = new Color(0x656973);
            C_SUBTLE = new Color(0x8B8F9A);
            C_HOVER  = new Color(0xE6E9EF);
            C_HOT    = new Color(0xE8503F);
            C_HOT_D  = new Color(0xC0392B);
            C_OK     = new Color(0x1B9E72);
        }
    }

    static final String UI = "Microsoft YaHei UI";
    static final Font F_TITLE = new Font(UI, Font.BOLD, 16);
    static final Font F_BODY  = new Font(UI, Font.PLAIN, 13);
    static final Font F_SMALL = new Font(UI, Font.PLAIN, 12);
    static final Font F_BOLD  = new Font(UI, Font.BOLD, 13);
    static final Font F_NUM   = new Font("Consolas", Font.BOLD, 26);
    static final Font F_DUTY  = new Font("Consolas", Font.BOLD, 34);   // 转速比：最大
    static final Font F_RPM   = new Font("Consolas", Font.BOLD, 21);   // 转速：次之
    static final Font F_TEMP  = new Font("Consolas", Font.BOLD, 17);   // 温度：再次
    static final Font F_MONO  = new Font("Consolas", Font.PLAIN, 12);

    // ==================== 状态 ====================
    private Ec ec;
    private boolean boosted = false;   // EC 当前是否处于强冷
    private boolean boostWanted = false; // 用户意图：想要强冷开着（用于被官方改回后自动重开）
    private int savedMode = 0x00;      // 开强冷前的 0x751 值，用于关闭时恢复
    private long lastReassertAt = 0;
    private int reassertCount = 0;
    private boolean busy = false;

    private JLabel lblConn, lblMode;
    private JLabel cpuRpm, cpuTemp, cpuDuty;
    private JLabel gpuRpm, gpuTemp, gpuDuty;
    private RoundToggle toggle;
    private JLabel lblBoostState;
    private JCheckBox chkAuto;
    private JCheckBox chkKeep;
    private JSpinner spOn, spOff;
    private JLabel lblHot;
    private LogPane logPane;
    private Timer timer;
    private ThemeToggle themeBtn;
    private String connState = "连接中…";
    private TrayIcon trayIcon;
    private JWindow trayGlass;      // 全屏透明玻璃窗，负责"点外部关闭"
    private TrayPopup trayPopup;
    private java.awt.Point trayPressPoint;   // 右键按下时的指针位置（用于识别拖拽）
    private long trayPressAt = 0;            // 右键按下时刻
    private boolean trayDismissedByPress = false; // 本次按压已用于关闭菜单，松开时不要重弹
    private javax.swing.Timer menuWatch;       // 菜单打开期间轮询鼠标键状态（兜底关闭）

    private PrintWriter logFile;

    // ==================== 组件 ====================

    /** 圆角面板 */
    static class RoundedPanel extends JPanel {
        private final Color fill;
        private final int radius;
        RoundedPanel(Color fill, int radius) {
            this.fill = fill;
            this.radius = radius;
            setOpaque(false);
        }
        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(fill);
            g2.fillRoundRect(0, 0, getWidth(), getHeight(), radius, radius);
            g2.setColor(C_LINE);
            g2.setStroke(new BasicStroke(1f));
            g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, radius, radius);
            g2.dispose();
            super.paintComponent(g);
        }
    }

    /** 风扇图标（画法见 FanGlyph：窗口图标 / 托盘图标 / .ico 共用一份）。 */
    static java.awt.Image fanIcon(int size, Color color) {
        return FanGlyph.fan(size, color, size >= 24);
    }

    /** 圆形强冷开关按钮 */
    class RoundToggle extends JButton {
        private boolean on = false;
        private boolean hover = false;
        private boolean pressed = false;

        RoundToggle() {
            setText(null);
            setContentAreaFilled(false);
            setFocusPainted(false);
            setBorderPainted(false);
            setOpaque(false);
            setCursor(new Cursor(Cursor.HAND_CURSOR));
            setPreferredSize(new Dimension(156, 156));
            addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { hover = true;  repaint(); }
                @Override public void mouseExited (MouseEvent e) { hover = false; repaint(); }
                @Override public void mousePressed(MouseEvent e) { pressed = true;  repaint(); }
                @Override public void mouseReleased(MouseEvent e){ pressed = false; repaint(); }
            });
        }

        void setOn(boolean v) { this.on = v; repaint(); }

        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth(), h = getHeight();
            int size = Math.min(w, h) - 8;
            int x = (w - size) / 2, y = (h - size) / 2;
            int cx = w / 2, cy = h / 2;

            if (on) {
                // 外圈光晕
                int glow = size + 22;
                int gx = (w - glow) / 2, gy = (h - glow) / 2;
                Paint glowPaint = new RadialGradientPaint(cx, cy, glow / 2f,
                        new float[]{0.55f, 1f},
                        new Color[]{new Color(255, 107, 94, 70), new Color(255, 107, 94, 0)});
                g2.setPaint(glowPaint);
                g2.fillOval(gx, gy, glow, glow);

                Paint body = new RadialGradientPaint(cx - size * 0.22f, cy - size * 0.25f, size * 0.85f,
                        new float[]{0f, 1f},
                        new Color[]{new Color(0xFF8A78), C_HOT_D});
                g2.setPaint(body);
                g2.fillOval(x, y, size, size);
            } else {
                Color fill = pressed ? C_PANEL2 : (hover ? C_HOVER : C_PANEL);
                g2.setColor(fill);
                g2.fillOval(x, y, size, size);
                g2.setColor(C_LINE);
                g2.setStroke(new BasicStroke(1.4f));
                g2.drawOval(x + 1, y + 1, size - 2, size - 2);
            }

            // 顶部小风扇图标
            int iconSize = 50;
            g2.drawImage(fanIcon(iconSize, on ? new Color(0xFFE9E4) : new Color(0xB4B4C0)),
                    cx - iconSize / 2, cy - 52, null);

            // 文案
            g2.setFont(new Font(UI, Font.BOLD, 23));
            g2.setColor(on ? Color.WHITE : C_FG);
            String big = "强冷";
            FontMetrics fm = g2.getFontMetrics();
            g2.drawString(big, cx - fm.stringWidth(big) / 2, cy + 8);

            g2.setFont(new Font(UI, Font.PLAIN, 12));
            g2.setColor(on ? new Color(0xFFE3DE) : C_DIM);
            String sub = on ? "运行中 · 点击关闭" : "已关闭 · 点击开启";
            fm = g2.getFontMetrics();
            g2.drawString(sub, cx - fm.stringWidth(sub) / 2, cy + 28);
            g2.dispose();
        }
    }

    /** 带级别的日志面板，同时写文件 */
    class LogPane extends JTextPane {
        private final DateTimeFormatter TS = DateTimeFormatter.ofPattern("HH:mm:ss");

        void append(String level, String msg) {
            Color c;
            switch (level) {
                case "动作": c = C_OK;      break;
                case "自动": c = new Color(0x5B9BD5); break;
                case "警告": c = new Color(0xE0A33E); break;
                case "错误": c = C_HOT;      break;
                default:    c = C_DIM;      break;
            }
            String line = LocalDateTime.now().format(TS) + "  [" + level + "] " + msg + "\n";
            javax.swing.text.SimpleAttributeSet as = new javax.swing.text.SimpleAttributeSet();
            javax.swing.text.StyleConstants.setForeground(as, c);
            javax.swing.text.StyleConstants.setFontFamily(as, UI);
            javax.swing.text.StyleConstants.setFontSize(as, 12);
            try {
                int len = getDocument().getLength();
                getDocument().insertString(len, line, as);
                setCaretPosition(len);
            } catch (javax.swing.text.BadLocationException ignored) {}
            writeFile(line);
        }

        private void writeFile(String line) {
            if (logFile == null) return;
            try {
                // line 自带 HH:mm:ss，这里只补日期，避免出现 "2026-12-22 00:49:24 00:49:24" 这种重复时间戳
                logFile.print(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd")) + " " + line);
                logFile.flush();
            } catch (Exception ignored) {}
        }
    }

    /** 自绘托盘菜单：仿 Win11 原生浅色菜单（圆角、悬停高亮、ESC / 点外部关闭）。 */
    static class TrayPopup extends JWindow {
        private static final Color P_BG    = new Color(0xF7, 0xF7, 0xFA);
        private static final Color P_LINE  = new Color(0xDD, 0xDD, 0xE5);
        private static final Color P_TEXT  = new Color(0x25, 0x25, 0x2C);
        private static final Color P_HOVER = new Color(0xEA, 0xEA, 0xF1);
        private static final Color P_SEP   = new Color(0xE4, 0xE4, 0xEA);
        private static final int ITEM_H = 32;
        private static final int W = 196;

        private final java.util.List<String> labels = new java.util.ArrayList<>();
        private final java.util.List<Runnable> acts = new java.util.ArrayList<>();
        private int hover = -1;
        Runnable onClose;

        TrayPopup(String[] items, Runnable[] actions) {
            for (int i = 0; i < items.length; i++) {
                labels.add(items[i]);
                acts.add(actions[i]);
            }
            setAlwaysOnTop(true);
            setBackground(new Color(0, 0, 0, 0));
            setFocusable(true);
            addMouseMotionListener(new java.awt.event.MouseMotionAdapter() {
                @Override public void mouseMoved(MouseEvent e) { hover = hit(e.getY()); repaint(); }
            });
            addMouseListener(new MouseAdapter() {
                @Override public void mouseExited(MouseEvent e) { hover = -1; repaint(); }
                @Override public void mousePressed(MouseEvent e) {
                    int i = hit(e.getY());
                    setVisible(false);
                    if (i >= 0 && acts.get(i) != null) acts.get(i).run();
                    if (onClose != null) onClose.run();
                }
            });
            addKeyListener(new java.awt.event.KeyAdapter() {
                @Override public void keyPressed(java.awt.event.KeyEvent e) {
                    if (e.getKeyCode() == java.awt.event.KeyEvent.VK_ESCAPE) {
                        setVisible(false);
                        if (onClose != null) onClose.run();
                    }
                }
            });
        }

        private int hit(int y) {
            int yy = 7;
            for (int i = 0; i < labels.size(); i++) {
                int h = "__SEP__".equals(labels.get(i)) ? 12 : ITEM_H;
                if (y >= yy && y < yy + h) return "__SEP__".equals(labels.get(i)) ? -1 : i;
                yy += h;
            }
            return -1;
        }

        void showAt(java.awt.Point p) {
            int h = 12;
            for (String s : labels) h += "__SEP__".equals(s) ? 10 : ITEM_H;
            java.awt.Rectangle max = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
            // 菜单落在指针的左上方（留 10px 间隙），而不是压在指针上。
            // 托盘图标在屏幕右下角，这样菜单就不会把图标盖住。
            int gap = 10;
            int x = p.x - W - gap;
            int y = p.y - h - gap;
            x = Math.max(max.x + 8, Math.min(x, max.x + max.width - W - 8));
            y = Math.max(max.y + 8, Math.min(y, max.y + max.height - h - 8));
            setBounds(x, y, W, h);
            setShape(new java.awt.geom.RoundRectangle2D.Double(0, 0, W, h, 10, 10));
            setVisible(true);
            requestFocusInWindow();
        }

        @Override public void paint(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth(), h = getHeight();
            g2.setColor(P_BG);
            g2.fillRoundRect(0, 0, w - 1, h - 1, 10, 10);
            g2.setColor(P_LINE);
            g2.drawRoundRect(0, 0, w - 1, h - 1, 10, 10);

            int y = 7;
            for (int i = 0; i < labels.size(); i++) {
                String label = labels.get(i);
                if ("__SEP__".equals(label)) {
                    g2.setColor(P_SEP);
                    g2.drawLine(13, y + 5, w - 13, y + 5);
                    y += 10;
                    continue;
                }
                if (i == hover) {
                    g2.setColor(P_HOVER);
                    g2.fillRoundRect(5, y + 1, w - 10, ITEM_H - 2, 7, 7);
                }
                g2.setColor(P_TEXT);
                g2.setFont(new Font(UI, Font.PLAIN, 13));
                g2.drawString(label, 15, y + ITEM_H / 2 + 5);
                y += ITEM_H;
            }
            g2.dispose();
        }
    }

    /** 主题切换按钮：深色显示月牙，浅色显示太阳。 */
    class ThemeToggle extends JButton {
        private boolean hover = false;
        ThemeToggle() {
            setPreferredSize(new Dimension(32, 32));
            setContentAreaFilled(false);
            setFocusPainted(false);
            setBorderPainted(false);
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
            int s = 18;
            int x = (getWidth() - s) / 2, y = (getHeight() - s) / 2;
            if (darkTheme) {
                java.awt.geom.Area a = new java.awt.geom.Area(
                        new java.awt.geom.Ellipse2D.Double(x, y, s, s));
                a.subtract(new java.awt.geom.Area(new java.awt.geom.Ellipse2D.Double(
                        x + s * 0.45, y - s * 0.20, s * 0.9, s * 0.9)));
                g2.setColor(hover ? C_FG : C_DIM);
                g2.fill(a);
            } else {
                g2.setColor(hover ? new Color(0xF2A93B) : new Color(0xE8A33D));
                g2.fill(new java.awt.geom.Ellipse2D.Double(x + 4.5, y + 4.5, s - 9, s - 9));
                g2.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                for (int i = 0; i < 8; i++) {
                    double a2 = Math.toRadians(i * 45.0);
                    double r1 = s * 0.46, r2 = s * 0.64;
                    g2.draw(new java.awt.geom.Line2D.Double(
                            x + s / 2.0 + r1 * Math.cos(a2), y + s / 2.0 + r1 * Math.sin(a2),
                            x + s / 2.0 + r2 * Math.cos(a2), y + s / 2.0 + r2 * Math.sin(a2)));
                }
            }
            g2.dispose();
        }
    }

    // ==================== 构造 ====================
    public FanControl() {
        applyPalette(true);
        loadTheme();
        setTitle("机械革命 · 风扇控制");
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        setSize(620, 850);
        setMinimumSize(new Dimension(540, 780));
        setLocationRelativeTo(null);
        setIconImages(java.util.Arrays.asList(
                FanGlyph.fan(16, new Color(0xFF6B5E), false),
                FanGlyph.fan(24, new Color(0xFF6B5E), false),
                FanGlyph.fan(32, new Color(0xFF6B5E), true),
                FanGlyph.fan(48, new Color(0xFF6B5E), true)));
        getContentPane().setBackground(C_BG);
        buildContent();

        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) { onCloseRequest(); }
        });

        setupTray();
        openLogFile();
        connect();
        startRefresh();
    }

    /**
     * 构建整个内容区。切主题时整体重建一遍，
     * 这样所有控件的颜色一定和新主题一致（自绘部件本来就会跟着变）。
     */
    private void buildContent() {
        // 重建前先记住需要延续的状态
        boolean autoOn = chkAuto != null && chkAuto.isSelected();
        boolean keepOn = chkKeep != null && chkKeep.isSelected();
        int onVal  = spOn  != null ? (Integer) spOn.getValue()  : 75;
        int offVal = spOff != null ? (Integer) spOff.getValue() : 60;

        // 注意：必须在 contentPane 上操作。
        // 直接 frame.removeAll() 会把根面板整个删掉，窗口就空了。
        Container cp = getContentPane();
        cp.removeAll();
        cp.setLayout(new BorderLayout());
        cp.add(buildHeader(), BorderLayout.NORTH);
        cp.add(buildCenter(), BorderLayout.CENTER);
        cp.add(buildLog(), BorderLayout.SOUTH);
        cp.revalidate();
        cp.repaint();

        if (chkAuto != null) chkAuto.setSelected(autoOn);
        if (chkKeep != null) chkKeep.setSelected(keepOn);
        if (spOn  != null) spOn.setValue(onVal);
        if (spOff != null) spOff.setValue(offVal);
        if (toggle != null) toggle.setOn(boosted);
        updateBoostStateLabel();
    }

    private void toggleTheme() {
        applyPalette(!darkTheme);
        saveTheme();
        buildContent();
        updateTrayIcon();
    }

    private Path settingsFile() {
        String base = System.getenv("LOCALAPPDATA");
        if (base == null) base = System.getProperty("java.io.tmpdir");
        return Paths.get(base, "MechrevoFanControl", "settings.txt");
    }

    private void loadTheme() {
        try {
            Path f = settingsFile();
            if (Files.exists(f)) {
                String s = new String(Files.readAllBytes(f), StandardCharsets.UTF_8).trim();
                if ("light".equalsIgnoreCase(s)) applyPalette(false);
            }
        } catch (IOException ignored) {}
    }

    private void saveTheme() {
        try {
            Path f = settingsFile();
            Files.createDirectories(f.getParent());
            Files.write(f, (darkTheme ? "dark" : "light").getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) {}
    }

    private JPanel buildHeader() {
        JPanel p = new JPanel(new BorderLayout());
        p.setBackground(C_BG);
        p.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, C_LINE),
                BorderFactory.createEmptyBorder(18, 24, 12, 24)));

        JLabel title = new JLabel("风扇控制");
        title.setFont(F_TITLE);
        title.setForeground(C_FG);
        p.add(title, BorderLayout.WEST);

        // 右侧：主题切换 + 连接状态
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        right.setBackground(C_BG);
        themeBtn = new ThemeToggle();
        themeBtn.addActionListener(e -> toggleTheme());
        right.add(themeBtn);

        lblConn = new JLabel(connState);
        lblConn.setFont(F_SMALL);
        lblConn.setForeground(connState.startsWith("已连接") ? C_OK : C_DIM);
        right.add(lblConn);
        p.add(right, BorderLayout.EAST);
        return p;
    }

    private JPanel buildCenter() {
        JPanel wrap = new JPanel(new BorderLayout());
        wrap.setBackground(C_BG);

        // ---- 顶部：监控卡片 + 模式条（BorderLayout 保证铺满宽度）----
        JPanel top = new JPanel(new BorderLayout());
        top.setOpaque(false);
        top.setBorder(BorderFactory.createEmptyBorder(6, 0, 0, 0));

        JPanel cards = new JPanel(new GridLayout(1, 2, 14, 0));
        cards.setOpaque(false);

        RoundedPanel cpuCard = fanCard("CPU 风扇");
        cpuRpm = (JLabel) cpuCard.getClientProperty("rpm");
        cpuTemp = (JLabel) cpuCard.getClientProperty("temp");
        cpuDuty = (JLabel) cpuCard.getClientProperty("duty");

        RoundedPanel gpuCard = fanCard("GPU 风扇");
        gpuRpm = (JLabel) gpuCard.getClientProperty("rpm");
        gpuTemp = (JLabel) gpuCard.getClientProperty("temp");
        gpuDuty = (JLabel) gpuCard.getClientProperty("duty");

        cards.add(cpuCard);
        cards.add(gpuCard);
        JPanel cardsWrap = new JPanel(new BorderLayout());
        cardsWrap.setOpaque(false);
        cardsWrap.setBorder(BorderFactory.createEmptyBorder(4, 24, 12, 24));
        cardsWrap.add(cards, BorderLayout.CENTER);
        top.add(cardsWrap, BorderLayout.NORTH);

        JPanel modeRow = new RoundedPanel(C_PANEL, 12);
        modeRow.setLayout(new BorderLayout());
        modeRow.setBorder(BorderFactory.createEmptyBorder(10, 14, 10, 14));
        JLabel ml = new JLabel("当前 EC 模式");
        ml.setFont(F_SMALL);
        ml.setForeground(C_DIM);
        lblMode = new JLabel("—");
        lblMode.setFont(F_BOLD);
        lblMode.setForeground(C_FG);
        lblMode.setHorizontalAlignment(SwingConstants.RIGHT);
        modeRow.add(ml, BorderLayout.WEST);
        modeRow.add(lblMode, BorderLayout.EAST);
        JPanel modeWrap = new JPanel(new BorderLayout());
        modeWrap.setOpaque(false);
        modeWrap.setBorder(BorderFactory.createEmptyBorder(0, 24, 16, 24));
        modeWrap.add(modeRow, BorderLayout.CENTER);
        top.add(modeWrap, BorderLayout.SOUTH);
        wrap.add(top, BorderLayout.NORTH);

        // ---- 中间：圆形按钮（垂直居中）----
        JPanel mid = new JPanel();
        mid.setOpaque(false);
        mid.setLayout(new BoxLayout(mid, BoxLayout.Y_AXIS));
        mid.add(Box.createVerticalGlue());

        toggle = new RoundToggle();
        toggle.addActionListener(e -> onToggleBoost());
        JPanel btnWrap = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 0));
        btnWrap.setOpaque(false);
        btnWrap.add(toggle);
        mid.add(btnWrap);
        mid.add(Box.createVerticalStrut(12));

        lblBoostState = new JLabel(" ", SwingConstants.CENTER);
        lblBoostState.setFont(F_SMALL);
        lblBoostState.setForeground(C_DIM);
        lblBoostState.setAlignmentX(Component.CENTER_ALIGNMENT);
        mid.add(lblBoostState);
        mid.add(Box.createVerticalStrut(16));
        mid.add(Box.createVerticalGlue());
        wrap.add(mid, BorderLayout.CENTER);

        // ---- 底部：自动温控 ----
        JPanel auto = new RoundedPanel(C_PANEL, 12);
        auto.setLayout(new BoxLayout(auto, BoxLayout.Y_AXIS));
        auto.setBorder(BorderFactory.createEmptyBorder(12, 16, 12, 16));

        JPanel row1 = new JPanel(new FlowLayout(FlowLayout.CENTER, 10, 0));
        row1.setOpaque(false);
        chkAuto = new JCheckBox("自动温控");
        chkAuto.setFont(F_BOLD);
        chkAuto.setForeground(C_FG);
        chkAuto.setOpaque(false);
        chkAuto.setFocusPainted(false);
        chkAuto.setCursor(new Cursor(Cursor.HAND_CURSOR));
        row1.add(chkAuto);
        row1.add(miniLabel("≥"));
        spOn = spinner(75);
        row1.add(spOn);
        row1.add(miniLabel("°C 开启"));
        row1.add(miniLabel("≤"));
        spOff = spinner(60);
        row1.add(spOff);
        row1.add(miniLabel("°C 关闭"));
        row1.setAlignmentX(Component.CENTER_ALIGNMENT);
        auto.add(row1);

        lblHot = new JLabel("取 CPU / GPU 较高温度 · 当前最高 — °C", SwingConstants.CENTER);
        lblHot.setFont(F_SMALL);
        lblHot.setForeground(C_DIM);
        lblHot.setAlignmentX(Component.CENTER_ALIGNMENT);
        lblHot.setBorder(BorderFactory.createEmptyBorder(7, 0, 0, 0));
        auto.add(lblHot);

        chkKeep = new JCheckBox("强冷被官方改回时自动重开");
        chkKeep.setFont(F_SMALL);
        chkKeep.setForeground(C_DIM);
        chkKeep.setOpaque(false);
        chkKeep.setFocusPainted(false);
        chkKeep.setSelected(true);
        chkKeep.setCursor(new Cursor(Cursor.HAND_CURSOR));
        chkKeep.setAlignmentX(Component.CENTER_ALIGNMENT);
        chkKeep.setBorder(BorderFactory.createEmptyBorder(6, 0, 0, 0));
        auto.add(chkKeep);

        JPanel autoWrap = new JPanel(new BorderLayout());
        autoWrap.setOpaque(false);
        autoWrap.setBorder(BorderFactory.createEmptyBorder(0, 24, 22, 24));
        autoWrap.add(auto, BorderLayout.CENTER);
        wrap.add(autoWrap, BorderLayout.SOUTH);

        return wrap;
    }

    private JLabel miniLabel(String s) {
        JLabel l = new JLabel(s);
        l.setFont(F_SMALL);
        l.setForeground(C_DIM);
        return l;
    }

    private RoundedPanel fanCard(String title) {
        RoundedPanel card = new RoundedPanel(C_PANEL, 12);
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBorder(BorderFactory.createEmptyBorder(14, 18, 14, 18));

        JLabel t = new JLabel(title);
        t.setFont(F_SMALL);
        t.setForeground(C_DIM);
        t.setAlignmentX(Component.LEFT_ALIGNMENT);

        // 第 1 行：转速比（最大最亮）
        JLabel duty = new JLabel("—");
        duty.setFont(F_DUTY);
        duty.setForeground(C_FG);
        duty.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel dutyUnit = new JLabel("  %");
        dutyUnit.setFont(F_SMALL);
        dutyUnit.setForeground(C_DIM);

        // 第 2 行：转速 RPM
        JLabel rpm = new JLabel("—");
        rpm.setFont(F_RPM);
        rpm.setForeground(C_FG);
        rpm.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel rpmUnit = new JLabel("  RPM");
        rpmUnit.setFont(F_SMALL);
        rpmUnit.setForeground(C_DIM);

        // 第 3 行：温度
        JLabel temp = new JLabel("—");
        temp.setFont(F_TEMP);
        temp.setForeground(C_DIM);
        temp.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel tempUnit = new JLabel("  °C");
        tempUnit.setFont(F_SMALL);
        tempUnit.setForeground(C_DIM);

        JPanel dutyRow = row(duty, dutyUnit);
        JPanel rpmRow = row(rpm, rpmUnit);
        JPanel tempRow = row(temp, tempUnit);

        card.add(t);
        card.add(Box.createVerticalStrut(5));
        card.add(dutyRow);
        card.add(Box.createVerticalStrut(7));
        card.add(rpmRow);
        card.add(Box.createVerticalStrut(4));
        card.add(tempRow);

        card.putClientProperty("rpm", rpm);
        card.putClientProperty("temp", temp);
        card.putClientProperty("duty", duty);
        return card;
    }

    /** 数字 + 单位 同一行，基线对齐 */
    private JPanel row(JLabel value, JLabel unit) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        p.setOpaque(false);
        p.add(value);
        p.add(unit);
        return p;
    }

    private JLabel label(JPanel p, String s) {
        JLabel l = new JLabel(s);
        l.setFont(F_SMALL);
        l.setForeground(C_DIM);
        return l;
    }

    private JSpinner spinner(int v) {
        JSpinner sp = new JSpinner(new SpinnerNumberModel(v, 30, 95, 5));
        sp.setFont(F_BODY);
        sp.setPreferredSize(new Dimension(58, 24));
        JComponent ed = sp.getEditor();
        JTextField tf = (ed instanceof JSpinner.DefaultEditor)
                ? ((JSpinner.DefaultEditor) ed).getTextField() : null;
        if (tf != null) {
            tf.setFont(F_BOLD);
            tf.setForeground(C_FG);
            tf.setBackground(C_PANEL2);
            tf.setHorizontalAlignment(JTextField.CENTER);
        }
        sp.setBackground(C_PANEL2);
        return sp;
    }

    private JPanel buildLog() {
        JPanel p = new JPanel(new BorderLayout(0, 4));
        p.setBackground(C_BG);
        p.setBorder(BorderFactory.createEmptyBorder(24, 24, 20, 24));

        JLabel l = new JLabel("运行日志");
        l.setFont(F_SMALL);
        l.setForeground(C_DIM);
        p.add(l, BorderLayout.NORTH);

        if (logPane == null) {
            logPane = new LogPane();
            logPane.setEditable(false);
        }
        logPane.setBackground(C_PANEL);
        logPane.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));

        JScrollPane sp = new JScrollPane(logPane);
        sp.setBorder(BorderFactory.createEmptyBorder());
        sp.getViewport().setBackground(C_PANEL);
        RoundedPanel logCard = new RoundedPanel(C_PANEL, 12);
        logCard.setLayout(new BorderLayout());
        logCard.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        logCard.setPreferredSize(new Dimension(0, 150));
        logCard.add(sp, BorderLayout.CENTER);
        p.add(logCard, BorderLayout.CENTER);
        return p;
    }

    // ==================== 日志文件 ====================
    private void openLogFile() {
        try {
            String base = System.getenv("LOCALAPPDATA");
            if (base == null) base = System.getProperty("java.io.tmpdir");
            Path dir = Paths.get(base, "MechrevoFanControl", "logs");
            Files.createDirectories(dir);
            Path f = dir.resolve(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd")) + ".log");
            logFile = new PrintWriter(Files.newBufferedWriter(f, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND));
        } catch (IOException e) {
            logFile = null;
        }
    }

    // ==================== 托盘 ====================

    private void setupTray() {
        if (!SystemTray.isSupported()) return;
        try {
            java.awt.Image img = FanGlyph.tray(trayIconPixels(), new Color(0xE2E2EA));

            trayIcon = new TrayIcon(img, "机械革命 · 风扇控制");
            // 必须开着自动缩放：关掉后 Java 会把位图原样丢给系统，
            // 系统按 16px 的格子画，细圆环会被压断（实测变成一段弧）。
            // 开着时 AWT 会用系统托盘的实际尺寸做高质量缩放，图形完整。
            trayIcon.setImageAutoSize(true);
            trayIcon.addActionListener(e -> {
                if (trayPopup != null && trayPopup.isVisible()) { hideTrayMenu(); return; }
                restoreWindow();
            });
            trayIcon.addMouseListener(new MouseAdapter() {
                @Override public void mousePressed(MouseEvent e) {
                    // 菜单已经开着时再按图标：先关菜单，并且这次松开不要再弹。
                    // （任务栏层级高于玻璃窗时，点击到的是图标而不是玻璃窗）
                    if (trayPopup != null && trayPopup.isVisible()) {
                        hideTrayMenu();
                        trayDismissedByPress = true;
                        return;
                    }
                    if (!isRight(e)) return;
                    // 只记录，不弹菜单：Windows 通知区域图标支持拖拽排序，
                    // 按下即弹菜单会和系统的拖拽手势打架（图标跟着光标走、菜单还盖在上面）。
                    trayPressPoint = java.awt.MouseInfo.getPointerInfo().getLocation();
                    trayPressAt = System.currentTimeMillis();
                }
                @Override public void mouseReleased(MouseEvent e) {
                    if (trayDismissedByPress) { trayDismissedByPress = false; return; }
                    if (!isRight(e)) return;
                    // 指针按下后明显移动 = 用户在拖拽图标（排序 / 拖进隐藏栏），不弹菜单
                    if (trayPressPoint != null) {
                        java.awt.Point now = java.awt.MouseInfo.getPointerInfo().getLocation();
                        if (now.distance(trayPressPoint) > 8) { trayPressPoint = null; return; }
                    }
                    // 长按也不算菜单点击
                    if (System.currentTimeMillis() - trayPressAt > 900) { trayPressPoint = null; return; }
                    trayPressPoint = null;
                    showTrayMenu();
                }
            });
            SystemTray.getSystemTray().add(trayIcon);
            updateTrayIcon();
        } catch (Exception e) {
            trayIcon = null;
        }
    }

    /**
     * 在鼠标指针处弹托盘菜单。关键点：
     *  1. 用 MouseInfo.getPointerInfo() 取真实光标位置 —— TrayIcon 的 MouseEvent
     *     坐标在 PerMonitorV2 + 托盘区并不可靠，会飘到屏幕角落。
     *  2. 全屏透明玻璃窗铺在所有屏幕上：点任何地方 = 菜单 + 玻璃一起收。
     *  3. 菜单只在右键"松开"时弹：按下后指针明显移动说明用户在拖拽托盘图标
     *     （Windows 自带的排序/拖进隐藏栏手势），此时不弹菜单，避免和系统抢手势。
     *     已显示时直接返回，否则重复触发会把吞咽窗重置，导致"必须点两下"。
     */
    /** 只有右键弹菜单；左键走 ActionListener 打开主窗口。 */
    private boolean isRight(MouseEvent e) {
        return e.getButton() == MouseEvent.BUTTON3 || e.isPopupTrigger();
    }

    private void showTrayMenu() {
        if (trayPopup != null && trayPopup.isVisible()) return;
        try {
            if (trayGlass == null) {
                trayGlass = new JWindow();
                trayGlass.setBackground(new Color(0, 0, 0, 0));
                trayGlass.setAlwaysOnTop(true);
                trayGlass.addMouseListener(new MouseAdapter() {
                    @Override public void mousePressed(MouseEvent e) { swallowOrClose(); }
                    @Override public void mouseClicked(MouseEvent e) { swallowOrClose(); }
                });
            }
            trayGlass.setBounds(GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds());
            trayGlass.setVisible(true);
            // 任务栏本身在 TOPMOST 层，光靠 setAlwaysOnTop 会被它盖住，
            // 导致点托盘/任务栏收不到菜单。提到最前并取得焦点。
            trayGlass.toFront();
            trayGlass.requestFocus();

            String boostLabel = boosted ? "一键关闭强冷" : "一键开启强冷";
            trayPopup = new TrayPopup(
                    new String[]{"打开主界面", boostLabel, "__SEP__", "退出"},
                    new Runnable[]{this::restoreWindow, this::toggleFromTray, null, this::exitApp});
            trayPopup.onClose = this::hideTrayMenu;
            trayPopup.showAt(java.awt.MouseInfo.getPointerInfo().getLocation());
            // 菜单要拿到键盘焦点，ESC 才能生效
            trayPopup.toFront();
            trayPopup.requestFocus();
            startMenuWatch();

            // 注意：这里绝不能再用 Robot 补一次合成点击。
            // 光标此刻正停在托盘图标上，合成左键会被系统当成"按住图标开始拖拽"，
            // 表现就是图标跟着鼠标跑、菜单也关不掉。
        } catch (Exception ignored) {}
    }

    /** 玻璃窗收到点击：收菜单。 */
    private void swallowOrClose() {
        hideTrayMenu();
    }

    private void hideTrayMenu() {
        stopMenuWatch();
        if (trayPopup != null) trayPopup.setVisible(false);
        if (trayGlass != null) trayGlass.setVisible(false);
    }

    /**
     * 菜单的兜底关闭器。
     * <p>玻璃窗只能收到落在自己身上的点击；而任务栏、其它程序的窗口在窗口层级上
     * 排在玻璃窗之前，点它们时点击会被吃掉，菜单就收不掉（这就是「点其它区域关不掉」）。
     * 这里改成直接读全局鼠标键状态：只要鼠标键在菜单之外被按下，就收起菜单，
     * 与点击最终落到哪个窗口无关。
     */
    private void startMenuWatch() {
        stopMenuWatch();
        menuWatch = new javax.swing.Timer(40, e -> {
            if (trayPopup == null || !trayPopup.isVisible()) { stopMenuWatch(); return; }
            try {
                java.awt.Point p = java.awt.MouseInfo.getPointerInfo().getLocation();
                java.awt.Rectangle r = trayPopup.getBounds();
                if (!r.contains(p) && Ec.anyMouseButtonDown()) hideTrayMenu();
            } catch (Exception ignored) {}
        });
        menuWatch.setRepeats(true);
        menuWatch.start();
    }

    private void stopMenuWatch() {
        if (menuWatch != null) { menuWatch.stop(); menuWatch = null; }
    }

    /** 托盘菜单里的"一键开关强冷"，不用打开主窗口。 */
    private void toggleFromTray() {
        if (ec == null) {
            restoreWindow();
            return;
        }
        setBoost(!boosted, "托盘");
    }

    private void restoreWindow() {
        setVisible(true);
        setExtendedState(JFrame.NORMAL);
        toFront();
    }

    private void onCloseRequest() {
        if (trayIcon != null) {
            setVisible(false);
            trayIcon.displayMessage("机械革命 · 风扇控制",
                    "程序已最小化到托盘，风扇状态不受影响。", TrayIcon.MessageType.INFO);
        } else {
            exitApp();
        }
    }

    private void exitApp() {
        // 退出前若强冷开着，恢复用户原本的模式，避免风扇一直 100%
        if (boosted && ec != null) {
            try {
                restoreMode();
            } catch (Exception ignored) {}
        }
        if (timer != null) timer.stop();
        if (trayIcon != null) SystemTray.getSystemTray().remove(trayIcon);
        if (ec != null) ec.close();
        if (logFile != null) logFile.close();
        dispose();
        System.exit(0);
    }

    // ==================== 连接 ====================
    private void connect() {
        try {
            ec = new Ec();
            connState = "已连接 " + ec.device();
            lblConn.setText(connState);
            lblConn.setForeground(C_OK);
            logPane.append("信息", "EC 连接成功：" + ec.device());
        } catch (Exception ex) {
            connState = "连接失败";
            lblConn.setText(connState);
            lblConn.setForeground(C_HOT);
            logPane.append("错误", "连接失败：" + ex.getMessage() + "（右键以管理员身份运行）");
        }
        // 读取初始模式：支持检测到"启动前强冷就已开着"
        if (ec != null) {
            int m = ec.read(Ec.ADDR_FAN_MODE);
            if (m >= 0) {
                savedMode = m & ~Ec.BIT_BOOST;
                boosted = (m & Ec.BIT_BOOST) != 0;
                boostWanted = boosted;   // 启动时若已在强冷，视为用户想要保持
                toggle.setOn(boosted);
                updateBoostStateLabel();
                logPane.append("信息", "当前模式 " + Ec.describeMode(m)
                        + (boosted ? "（强冷已开启）" : ""));
            }
        }
    }

    private void updateBoostStateLabel() {
        lblBoostState.setText(boosted ? "强冷开启中 · 两风扇 100%" : "强冷已关闭 · EC 自动控制");
        lblBoostState.setForeground(boosted ? C_HOT : C_DIM);
        toggle.setOn(boosted);
        updateTrayIcon();
    }

    /** 托盘图标跟随状态：强冷时变红，其余按主题取色。 */
    private void updateTrayIcon() {
        if (trayIcon == null) return;
        Color c = boosted ? C_HOT : (darkTheme ? new Color(0xE2E2EA) : new Color(0x4A4E58));
        trayIcon.setImage(FanGlyph.tray(trayIconPixels(), c));
    }

    /**
     * 托盘图标的物理像素尺寸。
     *
     * Java 的 getTrayIconSize() 返回的是逻辑像素（16），而 150% 缩放下托盘格子实际是
     * 24 物理像素 —— 直接给 16px 的图，Windows 会把它放大，图标就糊了。
     * 所以这里按系统缩放比换算成物理像素来画。
     */
    private static int trayIconPixels() {
        int base = 16;
        try {
            base = SystemTray.getSystemTray().getTrayIconSize().width;
        } catch (Throwable ignored) {}
        double scale = 1;
        try {
            java.awt.GraphicsConfiguration gc = GraphicsEnvironment.getLocalGraphicsEnvironment()
                    .getDefaultScreenDevice().getDefaultConfiguration();
            scale = gc.getDefaultTransform().getScaleX();
        } catch (Throwable ignored) {}
        return Math.max(16, (int) Math.round(base * scale));
    }

    // ==================== 刷新循环 ====================
    private void startRefresh() {
        timer = new Timer(1500, e -> refresh());
        timer.start();
    }

    private void refresh() {
        if (ec == null || busy) return;
        try {
            int cRpm = ec.readWordBE(Ec.ADDR_CPU_FAN_RPM_HI, Ec.ADDR_CPU_FAN_RPM_LO);
            int gRpm = ec.readWordBE(Ec.ADDR_GPU_FAN_RPM_HI, Ec.ADDR_GPU_FAN_RPM_LO);
            int cT = ec.read(Ec.ADDR_CPU_TEMP);
            int gT = ec.read(Ec.ADDR_GPU_TEMP);
            int cD = ec.read(Ec.ADDR_FAN_L_DUTY);
            int gD = ec.read(Ec.ADDR_FAN_R_DUTY);
            int mode = ec.read(Ec.ADDR_FAN_MODE);

            cpuRpm.setText(cRpm >= 0 ? String.valueOf(cRpm) : "—");
            gpuRpm.setText(gRpm >= 0 ? String.valueOf(gRpm) : "—");
            cpuTemp.setText(cT >= 0 ? String.valueOf(cT) : "—");
            gpuTemp.setText(gT >= 0 ? String.valueOf(gT) : "—");
            cpuDuty.setText(cD >= 0 ? Ec.rawToPct(cD) + "%" : "—");
            gpuDuty.setText(gD >= 0 ? Ec.rawToPct(gD) + "%" : "—");
            lblMode.setText(Ec.describeMode(mode));
            if (cT >= 0 && gT >= 0) {
                lblHot.setText("取 CPU / GPU 较高温度 · 当前最高 " + Math.max(cT, gT) + " °C");
            }

            if (mode >= 0) {
                boolean now = (mode & Ec.BIT_BOOST) != 0;
                if (now != boosted) {
                    if (!now && boostWanted && chkKeep.isSelected()) {
                        // 官方 GCUService 约每小时把 0x751 改回自己的模式，
                        // 只要用户想要强冷，就立刻补回。
                        reassertBoost(mode);
                    } else {
                        logPane.append("警告", "检测到强冷状态被外部改变：" + Ec.describeMode(mode)
                                + "（可能与官方控制台冲突）");
                        boosted = now;
                        updateBoostStateLabel();
                    }
                }
            }

            autoLogic(cT, gT);
        } catch (Exception ex) {
            logPane.append("错误", "刷新异常：" + ex.getMessage());
        }
    }

    // ==================== 强冷开关 ====================
    private void onToggleBoost() {
        if (ec == null) {
            logPane.append("错误", "EC 未连接，无法操作");
            return;
        }
        setBoost(!boosted, "手动");
    }

    /** 开/关强冷。source = "手动" 或 "自动"，用于日志。 */
    private void setBoost(boolean on, String source) {
        busy = true;
        try {
            if (on) {
                int old = ec.setBit(Ec.ADDR_FAN_MODE, Ec.BIT_BOOST);
                if (old < 0) {
                    logPane.append("错误", "开启强冷失败：" + ec.lastError());
                    busy = false;
                    return;
                }
                savedMode = old & ~Ec.BIT_BOOST;
                ec.write(Ec.ADDR_BOOST_TRIGGER, 0x04);
                boosted = true;
                boostWanted = true;
                int after = ec.read(Ec.ADDR_FAN_MODE);
                if (after >= 0 && (after & Ec.BIT_BOOST) == 0) {
                    logPane.append("警告", "强冷位写入后又被清除（0x751 读回 0x"
                            + String.format("%02X", after) + "），可能被官方服务覆盖");
                } else {
                    logPane.append("动作", source + "开启强冷（0x751: 0x"
                            + String.format("%02X", old) + " → 0x"
                            + String.format("%02X", after < 0 ? -1 : after) + "）");
                }
            } else {
                restoreMode();
                boostWanted = false;
                logPane.append("动作", source + "关闭强冷，已恢复模式 0x"
                        + String.format("%02X", savedMode) + "（" + Ec.describeMode(savedMode) + "）");
            }
            updateBoostStateLabel();
        } catch (Exception ex) {
            logPane.append("错误", "操作失败：" + ex.getMessage());
        } finally {
            busy = false;
        }
    }

    /**
     * 被官方服务改回后自动补回强冷。
     * 实测 GCUService 会在整点/约每 60 分钟把 0x751 重写成自己的模式（如 Turbo 0x10）。
     * 这里做一次带节流的重写：5 秒内最多补一次，避免和官方服务来回抖动。
     */
    private void reassertBoost(int mode) {
        long now = System.currentTimeMillis();
        if (now - lastReassertAt < 5000) return;
        lastReassertAt = now;
        try {
            int old = ec.setBit(Ec.ADDR_FAN_MODE, Ec.BIT_BOOST);
            if (old < 0) {
                logPane.append("错误", "自动重开强冷失败：" + ec.lastError());
                return;
            }
            ec.write(Ec.ADDR_BOOST_TRIGGER, 0x04);
            int after = ec.read(Ec.ADDR_FAN_MODE);
            reassertCount++;
            if (after >= 0 && (after & Ec.BIT_BOOST) != 0) {
                boosted = true;
                logPane.append("自动", "官方服务把模式改回 " + Ec.describeMode(mode)
                        + "，已自动重新开启强冷（累计第 " + reassertCount + " 次）");
            } else {
                boosted = false;
                logPane.append("警告", "自动重开失败，0x751 读回 0x"
                        + String.format("%02X", after) + "，可能被官方服务持续压制");
            }
            updateBoostStateLabel();
        } catch (Exception ex) {
            logPane.append("错误", "自动重开异常：" + ex.getMessage());
        }
    }

    private void restoreMode() {
        int target = savedMode & ~Ec.BIT_BOOST;
        ec.write(Ec.ADDR_FAN_MODE, target);
        int after = ec.read(Ec.ADDR_FAN_MODE);
        if (after >= 0 && (after & Ec.BIT_BOOST) != 0) {
            logPane.append("警告", "关闭强冷后 EC 仍保持强冷位（读回 0x"
                    + String.format("%02X", after) + "）");
        }
        boosted = false;
    }

    // ==================== 自动温控 ====================
    private void autoLogic(int cpuT, int gpuT) {
        if (!chkAuto.isSelected()) return;
        if (cpuT < 0 || gpuT < 0) return;
        int onTemp = (Integer) spOn.getValue();
        int offTemp = (Integer) spOff.getValue();
        if (offTemp > onTemp) offTemp = onTemp;   // 简单防呆

        int hot = Math.max(cpuT, gpuT);
        if (hot >= onTemp && !boosted) {
            setBoost(true, "自动");
        } else if (hot <= offTemp && boosted) {
            setBoost(false, "自动");
        }
    }

    // ==================== 入口 ====================
    public static void main(String[] args) {
        System.setProperty("awt.useSystemAAFontSettings", "on");
        System.setProperty("swing.aatext", "true");
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {}

        SwingUtilities.invokeLater(() -> {
            FanControl f = new FanControl();
            f.setVisible(true);
        });
    }
}
