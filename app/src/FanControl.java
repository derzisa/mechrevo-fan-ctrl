import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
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
 * 机械革命 · 风扇控制
 *
 * 视觉：Windows 11 液态玻璃风格 —— 自绘标题栏、半透明玻璃卡片、柔和阴影与高光。
 * 系统级 Acrylic 背景可用时用系统的（真毛玻璃），否则退回自绘的模糊底图。
 *
 * 功能：强冷开关（圆形玻璃按钮）+ 实时监控 + 可选的按温度自动开关强冷。
 *
 * 纯 JDK 标准库（Swing + FFM），零第三方依赖，JDK 25+。
 */
public class FanControl extends JFrame {

    // ==================== 配色（深 / 浅两套，可运行时切换） ====================
    // 自绘部件都在绘制那一刻读取它们，换主题后重绘即整体生效。
    /**
     * 当前主题（不可变对象）。
     * 以前是一堆 static 可变字段 + 全局 boolean，组件自己去读全局，
     * 换主题时新旧组件并存就会串色；现在显式持有、显式传下去。
     */
    private Theme theme;

    private void applyPalette(boolean dark) {
        theme = Theme.of(dark);
    }

    // 字体是设计令牌，统一放在 UiFonts（深浅主题共用同一套字体，只有颜色不同）
    static final String UI = UiFonts.UI;
    static final Font F_TITLE = UiFonts.TITLE;
    static final Font F_BODY  = UiFonts.BODY;
    static final Font F_SMALL = UiFonts.SMALL;
    static final Font F_BOLD  = UiFonts.BOLD;
    static final Font F_BIG   = UiFonts.BIG;
    static final Font F_MED   = UiFonts.MED;
    static final Font F_MINI  = UiFonts.MINI;
    static final Font F_UNIT  = UiFonts.UNIT;

    // ==================== 状态 ====================
    private Ec ec;
    private BoostController boost;        // 强冷业务（独立于界面）
    private FanMetrics metrics;            // 采样与指标模型
    private String connState = "连接中…";

    // ==================== 组件 ====================
    private JLabel lblConn, lblMode, lblBoostState, lblHot;
    private boolean isBoostOn() { return boost != null && boost.isOn(); }

    private MetricCard cpuCard, gpuCard;
    private Glass.Sparkline cpuSpark, gpuSpark;   // 换主题时用于搬运曲线历史
    private RoundToggle toggle;
    private Check chkAuto, chkKeep;
    private NumStepper spOn, spOff;
    private LogPane logPane;
    private JPanel logCard;
    private boolean logOpen = true;
    private Timer timer;
    private Timer anim;
    private ThemeToggle themeBtn;
    private BufferedImage fallbackBackdrop;
    private BufferedImage bgCache;

    private TrayIcon trayIcon;
    private JWindow trayGlass;
    private TrayPopup trayPopup;
    private java.awt.Point trayPressPoint;
    private long trayPressAt = 0;
    private boolean trayDismissedByPress = false;
    private Timer menuWatch;

    // ==================== 构造 ====================
    public FanControl() {
        applyPalette(true);
        loadTheme();
        setTitle("机械革命 · 风扇控制");
        setUndecorated(true);                       // 自绘标题栏
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        setSize(660, 842);
        setMinimumSize(new Dimension(600, 782));
        // 窗口本体不透明：透明窗会让系统每帧做实时合成，既费性能又压不住背景内容。
        // 玻璃质感由下面各张卡片自己画（渐变 + 高光 + 柔和阴影）。
        setBackground(theme.bg);
        getRootPane().setOpaque(true);
        getContentPane().setBackground(theme.bg);
                setIconImages(java.util.Arrays.asList(
                FanGlyph.fan(16, new Color(0xFF6B5E), false),
                FanGlyph.fan(24, new Color(0xFF6B5E), false),
                FanGlyph.fan(32, new Color(0xFF6B5E), true),
                FanGlyph.fan(48, new Color(0xFF6B5E), true)));

        buildContent();
        // 圆角窗口（未装饰窗口可用 setShape 裁剪）
        addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override public void componentResized(java.awt.event.ComponentEvent e) {
                setShape(new RoundRectangle2D.Double(0, 0, getWidth(), getHeight(), 24, 24));
            }
        });

        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) { hideToTray(); }
        });

        setupTray();
        openLogFile();
        connect();
        startRefresh();
    }

    /** 构建/重建整个界面。切主题时整体重来一遍，保证配色一致。 */
    private void buildContent() {
        boolean autoOn = chkAuto != null && chkAuto.isSelected();
        // 首次构建时 chkKeep 还不存在，默认按「勾上」处理，
        // 否则下面回填会把 buildBody 里刚设好的 true 又覆盖成 false
        boolean keepOn = chkKeep != null ? chkKeep.isSelected() : true;
        int onVal  = spOn  != null ? spOn.getValue()  : 75;
        int offVal = spOff != null ? spOff.getValue() : 60;

        JPanel root = new JPanel(new BorderLayout()) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                paintBackdrop(g2, getWidth(), getHeight());
                g2.dispose();
                super.paintComponent(g);
            }
        };
        // 根面板必须是不透明的！
        // 半透明卡片 / 按钮是叠在「已经画好的像素」上的，如果根面板不透明，
        // Swing 不会先铺一层实底 —— 换主题后旧主题的白色像素会从底下透出来，
        // 曲线区和强冷按钮周围就会出现一块死白。
        root.setOpaque(true);
        root.setBackground(theme.bg);
        root.setLayout(new BorderLayout());
        root.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 0));

        JPanel inner = new JPanel(new BorderLayout());
        inner.setOpaque(false);
        inner.setBorder(BorderFactory.createEmptyBorder(16, 20, 18, 20));
        inner.add(buildTitleBar(), BorderLayout.NORTH);
        inner.add(buildBody(), BorderLayout.CENTER);
        root.add(inner, BorderLayout.CENTER);

        setContentPane(root);
        revalidate();
        repaint();

        if (chkAuto != null) chkAuto.setSelected(autoOn);
        if (chkKeep != null) chkKeep.setSelected(keepOn);
        if (spOn  != null) spOn.setValue(onVal);
        if (spOff != null) spOff.setValue(offVal);
        if (toggle != null) toggle.setOn(isBoostOn());
        updateBoostStateLabel();
        // 重建后立刻刷一次数值，别让指标空着等下一个 1.5 秒周期
        try { refresh(); } catch (Exception ignored) {}
    }

    /**
     * 窗口背景：竖向渐变 + 右上冷光 + 左下暖光。
     * 径向渐变很贵，缓存成位图，尺寸或主题变了才重画。
     */
    private void paintBackdrop(Graphics2D g2, int w, int h) {
        if (w <= 0 || h <= 0) return;
        if (bgCache == null || bgCache.getWidth() != w || bgCache.getHeight() != h) {
            BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            Graphics2D b = img.createGraphics();
            b.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            b.setPaint(new GradientPaint(0, 0, theme.bgTop, 0, h, theme.bgBot));
            b.fillRect(0, 0, w, h);
            // 右上角冷光
            b.setPaint(new RadialGradientPaint(
                    w * 0.88f, h * 0.04f, Math.max(w, h) * 0.72f, new float[]{0f, 1f},
                    new Color[]{new Color(theme.ctrl.getRed(), theme.ctrl.getGreen(), theme.ctrl.getBlue(),
                            theme.dark ? 30 : 42), new Color(theme.ctrl.getRed(), theme.ctrl.getGreen(), theme.ctrl.getBlue(), 0)}));
            b.fillRect(0, 0, w, h);
            // 左下角暖光
            b.setPaint(new RadialGradientPaint(
                    w * 0.06f, h * 0.94f, Math.max(w, h) * 0.62f, new float[]{0f, 1f},
                    new Color[]{new Color(theme.hot.getRed(), theme.hot.getGreen(), theme.hot.getBlue(),
                            theme.dark ? 26 : 34), new Color(theme.hot.getRed(), theme.hot.getGreen(), theme.hot.getBlue(), 0)}));
            b.fillRect(0, 0, w, h);
            b.dispose();
            bgCache = img;
        }
        // 只贴脏区：整窗位图逐帧整块贴会白烧 CPU
        Rectangle clip = g2.getClipBounds();
        if (clip == null) {
            g2.drawImage(bgCache, 0, 0, null);
        } else {
            g2.drawImage(bgCache,
                    clip.x, clip.y, clip.width, clip.height,
                    clip.x, clip.y, clip.width, clip.height, null);
        }
    }

    // ==================== 标题栏 ====================
    private JPanel buildTitleBar() {
        JPanel bar = new JPanel(new BorderLayout());
        bar.setOpaque(false);
        bar.setBorder(BorderFactory.createEmptyBorder(16, 20, 10, 14));

        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 9, 0));
        left.setOpaque(false);
        JLabel icon = new JLabel();
        icon.setIcon(new ImageIcon(FanGlyph.fan(18, theme.hot, false)));
        left.add(icon);
        JLabel title = new JLabel("风扇控制");
        title.setFont(F_TITLE);
        title.setForeground(theme.fg);
        left.add(title);
        bar.add(left, BorderLayout.WEST);

        JPanel center = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 0));
        center.setOpaque(false);
        lblConn = new JLabel(connState);
        lblConn.setFont(F_SMALL);
        lblConn.setForeground(connState.startsWith("已连接") ? theme.ok : theme.dim);
        center.add(lblConn);
        bar.add(center, BorderLayout.CENTER);

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
        right.setOpaque(false);
        themeBtn = new ThemeToggle(theme);
        themeBtn.addActionListener(e -> toggleTheme());
        right.add(themeBtn);
        right.add(windowButton("min", this::hideToTray));
        right.add(windowButton("close", this::hideToTray));
        bar.add(right, BorderLayout.EAST);

        enableDrag(bar);
        return bar;
    }

    /**
     * 自绘的窗口小按钮（最小化 / 关闭）。
     * 图形直接画，不用字符 —— 字体缺字形会显示成方框。
     */
    private JButton windowButton(String kind, Runnable action) {
        JButton b = new JButton() {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                if (getModel().isPressed() || getModel().isRollover()) {
                    g2.setColor(new Color(255, 255, 255, 26));
                    g2.fill(new RoundRectangle2D.Double(0, 0, getWidth(), getHeight(), 9, 9));
                }
                g2.setColor(getModel().isRollover() ? theme.fg : theme.dim);
                g2.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                int cx = getWidth() / 2, cy = getHeight() / 2, s = 5;
                if ("min".equals(kind)) {
                    g2.draw(new java.awt.geom.Line2D.Double(cx - s, cy, cx + s, cy));
                } else {
                    g2.draw(new java.awt.geom.Line2D.Double(cx - s, cy - s, cx + s, cy + s));
                    g2.draw(new java.awt.geom.Line2D.Double(cx - s, cy + s, cx + s, cy - s));
                }
                g2.dispose();
            }
        };
        b.setPreferredSize(new Dimension(30, 26));
        b.setContentAreaFilled(false);
        b.setBorderPainted(false);
        b.setFocusPainted(false);
        b.setOpaque(false);
        b.setCursor(new Cursor(Cursor.HAND_CURSOR));
        b.setFont(new Font(UI, Font.PLAIN, 13));
        b.addActionListener(e -> action.run());
        return b;
    }

    /** 按住标题栏拖动窗口。 */
    private void enableDrag(Component c) {
        final java.awt.Point[] anchor = {null};
        c.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) {
                java.awt.Point p = e.getLocationOnScreen();
                anchor[0] = new java.awt.Point(p.x - getX(), p.y - getY());
            }
            @Override public void mouseReleased(MouseEvent e) { anchor[0] = null; }
        });
        c.addMouseMotionListener(new MouseMotionAdapter() {
            @Override public void mouseDragged(MouseEvent e) {
                if (anchor[0] == null) return;
                java.awt.Point p = e.getLocationOnScreen();
                setLocation(p.x - anchor[0].x, p.y - anchor[0].y);
            }
        });
    }

    // ==================== 主体 ====================
    private JPanel buildBody() {
        // 用 GridBagLayout 而不是 BoxLayout：
        // BoxLayout 的 X 轴规则在子组件 maxWidth 都为 MAX_VALUE 时会退回用首选宽度，
        // 结果卡片被压成窄条、模式条铺不满。
        JPanel body = new JPanel(new GridBagLayout());
        body.setOpaque(false);
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.anchor = GridBagConstraints.NORTH;
        gbc.weightx = 1;
        gbc.weighty = 0;

        // ---- 指标卡 ----
        JPanel cards = new JPanel(new GridLayout(1, 2, 14, 0));
        cards.setOpaque(false);
        cards.setPreferredSize(new Dimension(0, 186));
        // 换主题会重建界面，但曲线历史不该被清空
        Glass.Sparkline ns1 = new Glass.Sparkline(60);
        if (cpuSpark != null) ns1.copyHistory(cpuSpark);
        cpuSpark = ns1;
        Glass.Sparkline ns2 = new Glass.Sparkline(60);
        if (gpuSpark != null) ns2.copyHistory(gpuSpark);
        gpuSpark = ns2;
        cpuCard = new MetricCard(theme, "CPU 风扇", new Color(0xFF6B5E), cpuSpark);
        gpuCard = new MetricCard(theme, "GPU 风扇", new Color(0x56C7FF), gpuSpark);
        cards.add(cpuCard);
        cards.add(gpuCard);
        gbc.gridx = 0; gbc.gridy = 0;
        body.add(cards, gbc);

        // ---- 模式条 ----
        JPanel modeRow = new JPanel(new BorderLayout()) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                Glass.paintCard(g2, new Rectangle2D.Double(0, 0, getWidth(), getHeight()), 14, theme);
                g2.dispose();
                super.paintComponent(g);
            }
        };
        modeRow.setOpaque(false);
        modeRow.setBorder(BorderFactory.createEmptyBorder(11, 16, 11, 16));
        modeRow.setPreferredSize(new Dimension(0, 44));
        JLabel ml = new JLabel("当前 EC 模式");
        ml.setFont(F_SMALL);
        ml.setForeground(theme.dim);
        lblMode = new JLabel("—");
        lblMode.setFont(F_BOLD);
        lblMode.setForeground(theme.fg);
        lblMode.setHorizontalAlignment(SwingConstants.RIGHT);
        modeRow.add(ml, BorderLayout.WEST);
        modeRow.add(lblMode, BorderLayout.EAST);
        gbc.gridx = 0; gbc.gridy = 1; gbc.insets = new Insets(10, 0, 0, 0);
        body.add(modeRow, gbc);

        // ---- 强冷按钮 ----
        toggle = new RoundToggle(theme);
        toggle.addActionListener(e -> onToggleBoost());
        JPanel btnWrap = new JPanel(new GridBagLayout());
        btnWrap.setOpaque(false);
        btnWrap.add(toggle);
        gbc.gridx = 0; gbc.gridy = 2; gbc.insets = new Insets(12, 0, 0, 0);
        body.add(btnWrap, gbc);

        lblBoostState = new JLabel(" ", SwingConstants.CENTER);
        lblBoostState.setFont(F_SMALL);
        lblBoostState.setForeground(theme.dim);
        gbc.gridx = 0; gbc.gridy = 3; gbc.insets = new Insets(4, 0, 0, 0);
        body.add(lblBoostState, gbc);

        // ---- 自动温控 ----
        JPanel auto = new JPanel() {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                Glass.paintCard(g2, new Rectangle2D.Double(0, 0, getWidth(), getHeight()), 16, theme);
                g2.dispose();
                super.paintComponent(g);
            }
        };
        auto.setOpaque(false);
        auto.setLayout(new BoxLayout(auto, BoxLayout.Y_AXIS));
        auto.setBorder(BorderFactory.createEmptyBorder(13, 16, 13, 16));
        auto.setPreferredSize(new Dimension(0, 104));

        JPanel row1 = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 0));
        row1.setOpaque(false);
        chkAuto = new Check(theme, "自动温控", theme.ctrl, true);
        row1.add(chkAuto);
        row1.add(miniLabel("≥"));
        spOn = new NumStepper(theme, 75, 30, 95, 5);
        row1.add(spOn);
        row1.add(miniLabel("\u00B0C 开启"));
        row1.add(miniLabel("≤"));
        spOff = new NumStepper(theme, 60, 30, 95, 5);
        row1.add(spOff);
        row1.add(miniLabel("\u00B0C 关闭"));
        auto.add(row1);

        lblHot = new JLabel("取 CPU / GPU 较高温度 · 当前最高 — °C", SwingConstants.CENTER);
        lblHot.setFont(F_SMALL);
        lblHot.setForeground(theme.dim);
        lblHot.setAlignmentX(Component.CENTER_ALIGNMENT);
        lblHot.setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 0));
        auto.add(lblHot);

        chkKeep = new Check(theme, "强冷被官方改回时自动重开", theme.hot, false);
        chkKeep.setSelected(true);
        chkKeep.setAlignmentX(Component.CENTER_ALIGNMENT);
        chkKeep.setBorder(BorderFactory.createEmptyBorder(6, 0, 0, 0));
        auto.add(chkKeep);
        gbc.gridx = 0; gbc.gridy = 4; gbc.insets = new Insets(12, 0, 0, 0);
        body.add(auto, gbc);

        // ---- 日志（可折叠）----
        JPanel logHead = new JPanel(new BorderLayout());
        logHead.setOpaque(false);
        logHead.setBorder(BorderFactory.createEmptyBorder(0, 4, 6, 4));
        JLabel logTitle = new JLabel("运行日志");
        logTitle.setFont(F_SMALL);
        logTitle.setForeground(theme.dim);
        logHead.add(logTitle, BorderLayout.WEST);
        final JLabel arrow = new JLabel(logOpen ? "收起" : "展开");
        arrow.setFont(F_SMALL);
        arrow.setForeground(theme.subtle);
        logHead.add(arrow, BorderLayout.EAST);
        logHead.setCursor(new Cursor(Cursor.HAND_CURSOR));
        logHead.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                logOpen = !logOpen;
                if (logCard != null) { logCard.setVisible(logOpen); revalidate(); repaint(); }
                arrow.setText(logOpen ? "收起" : "展开");
            }
        });
        gbc.gridx = 0; gbc.gridy = 5; gbc.insets = new Insets(14, 0, 6, 0);
        body.add(logHead, gbc);

        logCard = new JPanel(new BorderLayout()) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                // 日志区必须是不透明的，否则窗口覆盖旧窗口时会看到重影
                g2.setColor(theme.card);
                g2.fill(new RoundRectangle2D.Double(1, 1, getWidth() - 2, getHeight() - 2, 15, 15));
                g2.setColor(theme.line);
                g2.setStroke(new BasicStroke(1f));
                g2.draw(new RoundRectangle2D.Double(1, 1, getWidth() - 2, getHeight() - 2, 15, 15));
                g2.dispose();
                super.paintComponent(g);
            }
        };
        logCard.setOpaque(false);
        logCard.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
        logCard.setPreferredSize(new Dimension(0, 150));
        if (logPane == null) {
            logPane = new LogPane();
            logPane.setEditable(false);
        }
        logPane.setBackground(theme.card);
        logPane.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));
        logPane.setPreferredSize(new Dimension(0, 120));
        JScrollPane sp = new JScrollPane(logPane);
        sp.setBorder(BorderFactory.createEmptyBorder());
        sp.setOpaque(false);
        sp.getViewport().setOpaque(false);
        sp.getVerticalScrollBar().setOpaque(false);
        sp.getVerticalScrollBar().setPreferredSize(new Dimension(6, 0));
        logCard.add(sp, BorderLayout.CENTER);
        logCard.setVisible(logOpen);
        gbc.gridx = 0; gbc.gridy = 6; gbc.weighty = 1; gbc.insets = new Insets(0, 0, 0, 0);
        body.add(logCard, gbc);

        return body;
    }

    private JLabel miniLabel(String s) {
        JLabel l = new JLabel(s);
        l.setFont(F_SMALL);
        l.setForeground(theme.dim);
        return l;
    }

    // ==================== 日志 ====================
    class LogPane extends JTextPane {
        private final DateTimeFormatter TS = DateTimeFormatter.ofPattern("HH:mm:ss");

        void append(String level, String msg) {
            Color c;
            switch (level) {
                case "动作": c = theme.ok;    break;
                case "自动": c = theme.info;  break;
                case "警告": c = theme.warn;  break;
                case "错误": c = theme.hot;    break;
                default:    c = theme.dim;    break;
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
                // line 自带 HH:mm:ss，这里只补日期，避免时间戳重复
                logFile.print(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd")) + " " + line);
                logFile.flush();
            } catch (Exception ignored) {}
        }
    }

    // ==================== 托盘菜单 ====================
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
                int h = "__SEP__".equals(labels.get(i)) ? 10 : ITEM_H;
                if (y >= yy && y < yy + h) return "__SEP__".equals(labels.get(i)) ? -1 : i;
                yy += h;
            }
            return -1;
        }

        void showAt(java.awt.Point p) {
            int h = 12;
            for (String s : labels) h += "__SEP__".equals(s) ? 10 : ITEM_H;
            java.awt.Rectangle max = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
            // 菜单落在指针的左上方（留 10px 间隙），不会压住托盘图标
            int gap = 10;
            int x = p.x - W - gap;
            int y = p.y - h - gap;
            x = Math.max(max.x + 8, Math.min(x, max.x + max.width - W - 8));
            y = Math.max(max.y + 8, Math.min(y, max.y + max.height - h - 8));
            setBounds(x, y, W, h);
            setShape(new java.awt.geom.RoundRectangle2D.Double(0, 0, W, h, 12, 12));
            setVisible(true);
            requestFocusInWindow();
        }

        @Override public void paint(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth(), h = getHeight();
            g2.setColor(P_BG);
            g2.fillRoundRect(0, 0, w - 1, h - 1, 12, 12);
            g2.setColor(P_LINE);
            g2.drawRoundRect(0, 0, w - 1, h - 1, 12, 12);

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

    // ==================== 托盘 ====================
    private void setupTray() {
        if (!SystemTray.isSupported()) return;
        try {
            java.awt.Image img = FanGlyph.tray(trayIconPixels(), new Color(0xE2, 0xE2, 0xEA));
            trayIcon = new TrayIcon(img, "机械革命 · 风扇控制");
            // 必须开着自动缩放：关掉后 Java 把位图原样丢给系统，
            // 系统按 16px 格子画，细圆环会被压断（看起来像缺了一截的弧）。
            trayIcon.setImageAutoSize(true);
            trayIcon.addActionListener(e -> {
                if (trayPopup != null && trayPopup.isVisible()) { hideTrayMenu(); return; }
                restoreWindow();
            });
            trayIcon.addMouseListener(new MouseAdapter() {
                @Override public void mousePressed(MouseEvent e) {
                    // 菜单开着时再按图标：先关菜单，且这次松开不要再弹
                    if (trayPopup != null && trayPopup.isVisible()) {
                        hideTrayMenu();
                        trayDismissedByPress = true;
                        return;
                    }
                    if (!isRight(e)) return;
                    trayPressPoint = java.awt.MouseInfo.getPointerInfo().getLocation();
                    trayPressAt = System.currentTimeMillis();
                }
                @Override public void mouseReleased(MouseEvent e) {
                    if (trayDismissedByPress) { trayDismissedByPress = false; return; }
                    if (!isRight(e)) return;
                    // 按下后指针明显移动 = 用户在拖拽托盘图标（排序 / 拖进隐藏栏），不弹菜单
                    if (trayPressPoint != null) {
                        java.awt.Point now = java.awt.MouseInfo.getPointerInfo().getLocation();
                        if (now.distance(trayPressPoint) > 8) { trayPressPoint = null; return; }
                    }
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

            String boostLabel = isBoostOn() ? "一键关闭强冷" : "一键开启强冷";
            trayPopup = new TrayPopup(
                    new String[]{"打开主界面", boostLabel, "__SEP__", "退出"},
                    new Runnable[]{this::restoreWindow, this::toggleFromTray, null, this::exitApp});
            trayPopup.onClose = this::hideTrayMenu;
            trayPopup.showAt(java.awt.MouseInfo.getPointerInfo().getLocation());
            // 菜单要拿到键盘焦点，ESC 才能生效
            trayPopup.toFront();
            trayPopup.requestFocus();
            startMenuWatch();
        } catch (Exception ignored) {}
    }

    /**
     * 菜单的兜底关闭器。
     * 玻璃窗只能收到落在自己身上的点击；而任务栏、其它程序的窗口在窗口层级上
     * 排在玻璃窗之前，点它们时点击被吃掉，菜单就收不掉。
     * 这里直接读全局鼠标键状态：只要鼠标键在菜单之外被按下，就收起菜单。
     */
    private void startMenuWatch() {
        stopMenuWatch();
        menuWatch = new Timer(40, e -> {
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

    private void swallowOrClose() {
        hideTrayMenu();
    }

    private void hideTrayMenu() {
        stopMenuWatch();
        if (trayPopup != null) trayPopup.setVisible(false);
        if (trayGlass != null) trayGlass.setVisible(false);
    }

    /** 托盘图标的物理像素尺寸（考虑系统缩放），避免 Windows 把 16px 图放大导致模糊。 */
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

    /** 托盘图标跟随状态：强冷时变红，其余按主题取色。 */
    private void updateTrayIcon() {
        if (trayIcon == null) return;
        Color c = isBoostOn() ? theme.hot : (theme.dark ? new Color(0xE2, 0xE2, 0xEA) : new Color(0x4A, 0x4E, 0x58));
        trayIcon.setImage(FanGlyph.tray(trayIconPixels(), c));
    }

    private void toggleFromTray() {
        if (ec == null) { restoreWindow(); return; }
        if (boost != null) boost.toggle("托盘");
    }

    private void restoreWindow() {
        setVisible(true);
        setState(java.awt.Frame.NORMAL);
        toFront();
        requestFocus();
    }

    private void hideToTray() {
        setVisible(false);
        if (trayIcon != null) {
            trayIcon.displayMessage("机械革命 · 风扇控制",
                    "已最小化到托盘，风扇状态不受影响。", TrayIcon.MessageType.INFO);
        }
    }

    private void exitApp() {
        if (boost != null) boost.restoreBeforeExit();
        if (timer != null) timer.stop();
        if (menuWatch != null) menuWatch.stop();
        if (metrics != null) metrics.stop();
        if (trayIcon != null) SystemTray.getSystemTray().remove(trayIcon);
        if (ec != null) ec.close();
        if (logFile != null) logFile.close();
        dispose();
        System.exit(0);
    }

    // ==================== 连接与刷新 ====================
    private void connect() {
        try {
            ec = new Ec();
            metrics = new FanMetrics(ec);
            boost = new BoostController(ec, new BoostController.Listener() {
                @Override public void onBoostChanged(boolean on) { updateBoostStateLabel(); }
                @Override public void onLog(String level, String msg) {
                    if (logPane != null) logPane.append(level, msg);
                }
            });
            connState = "已连接 " + ec.device();
            if (lblConn != null) { lblConn.setText(connState); lblConn.setForeground(theme.ok); }
            logPane.append("信息", "EC 连接成功：" + ec.device());
        } catch (Exception ex) {
            connState = "连接失败";
            if (lblConn != null) { lblConn.setText(connState); lblConn.setForeground(theme.hot); }
            logPane.append("错误", "连接失败：" + ex.getMessage() + "（右键以管理员身份运行）");
        }
        if (ec != null) {
            int m = ec.read(Ec.ADDR_FAN_MODE);
            if (m >= 0) {
                boost.syncFromEc(m);
                logPane.append("信息", "当前模式 " + Ec.describeMode(m)
                        + (isBoostOn() ? "（强冷已开启）" : ""));
            }
        }
    }

    private void updateBoostStateLabel() {
        if (lblBoostState == null) return;
        lblBoostState.setText(isBoostOn() ? "强冷开启中 · 两风扇 100%" : "强冷已关闭 · EC 自动控制");
        lblBoostState.setForeground(isBoostOn() ? theme.hot : theme.dim);
        if (toggle != null) toggle.setOn(isBoostOn());
        updateTrayIcon();
    }

    private void startRefresh() {
        timer = new Timer(1500, e -> refresh());
        timer.start();
        // 动画定时器：30fps 驱动数字缓动、曲线缓动、强冷按钮呼吸。
        // 只在真的有东西在动的时候才产生重绘，空闲时几乎不耗 CPU。
        anim = new Timer(50, e -> {
            if (cpuCard != null) cpuCard.tick();
            if (gpuCard != null) gpuCard.tick();
            if (toggle != null) toggle.tick();
        });
        anim.setRepeats(true);
        anim.start();
    }

    private void refresh() {
        if (ec == null || (boost != null && boost.isBusy())) return;
        try {
            metrics.sample();

            if (cpuCard != null) {
                cpuCard.setValues(metrics.cpu);
                cpuCard.pushSample(metrics.cpu.duty);
            }
            if (gpuCard != null) {
                gpuCard.setValues(metrics.gpu);
                gpuCard.pushSample(metrics.gpu.duty);
            }
            if (lblMode != null) lblMode.setText(Ec.describeMode(metrics.mode));
            if (lblHot != null && metrics.hottest() >= 0) {
                lblHot.setText("取 CPU / GPU 较高温度 · 当前最高 " + metrics.hottest() + " °C");
            }

            if (metrics.mode >= 0 && boost != null) {
                boost.onModeRead(metrics.mode, chkKeep != null && chkKeep.isSelected());
            }

            autoLogic(metrics.cpu.temp, metrics.gpu.temp);
        } catch (Exception ex) {
            logPane.append("错误", "刷新异常：" + ex.getMessage());
        }
    }

    // ==================== 强冷开关 ====================
    /**
     * 界面唯一的强冷入口：只转发意图。
     * 「怎么写 EC、什么时候补回、什么时候恢复原模式」全在 BoostController 里，
     * 界面不碰寄存器。
     */
    private void onToggleBoost() {
        if (boost == null) {
            logPane.append("错误", "EC 未连接，无法操作");
            return;
        }
        boost.toggle("手动");
    }

    /** 自动温控：勾选状态和阈值来自界面控件，判断交给控制器。 */
    private void autoLogic(int cT, int gT) {
        if (chkAuto == null || !chkAuto.isSelected()) return;
        if (boost == null) return;
        boost.autoLogic(cT, gT, spOn.getValue(), spOff.getValue());
    }

    // ==================== 主题 ====================
    private void toggleTheme() {
        applyPalette(!theme.dark);
        bgCache = null;          // 背景位图带配色，换主题必须重画
        setBackground(theme.bg);
        saveTheme();
        buildContent();
        updateTrayIcon();
        // 整窗同步重画一次：换主题后旧主题的残像素必须立刻盖掉
        try {
            getRootPane().paintImmediately(0, 0, getWidth(), getHeight());
        } catch (Throwable ignored) {}
        repaint();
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
            Files.write(f, (theme.dark ? "dark" : "light").getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) {}
    }

    // ==================== 日志文件 ====================
    private PrintWriter logFile;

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

    // ==================== main ====================
    public static void main(String[] args) {
        try {
            javax.swing.UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName());
        } catch (Exception ignored) {}
        SwingUtilities.invokeLater(() -> {
            FanControl f = new FanControl();
            f.setLocationRelativeTo(null);
            f.setVisible(true);
            // 窗口映射时可能只重绘「损坏区域」，旧窗口的残像素会留着；
            // 显示后强制整窗重画一次。
            f.getRootPane().paintImmediately(0, 0, f.getWidth(), f.getHeight());
            f.repaint();
        });
    }
}
