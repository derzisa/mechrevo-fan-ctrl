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
    static Color C_BG, C_BG_TOP, C_BG_BOT, C_PANEL, C_LINE, C_FG, C_DIM, C_SUBTLE;
    static Color C_HOT, C_HOT_D, C_OK, C_SCROLL, C_CTRL, C_WARN, C_INFO;
    static boolean darkTheme = true;

    static void applyPalette(boolean dark) {
        darkTheme = dark;
        Glass.setTheme(dark);
        if (dark) {
            C_BG_TOP = new Color(0x17, 0x17, 0x1E);
            C_BG_BOT = new Color(0x0A, 0x0A, 0x0E);
            C_BG     = C_BG_TOP;
            C_PANEL  = new Color(0x1A, 0x1A, 0x20);
            C_LINE   = new Color(0x33, 0x33, 0x3D);
            C_FG     = new Color(0xF2, 0xF2, 0xF6);
            C_DIM    = new Color(0x9B, 0x9B, 0xA8);
            C_SUBTLE = new Color(0x6E, 0x6E, 0x7A);
            C_HOT    = new Color(0xFF, 0x6B, 0x5E);
            C_HOT_D  = new Color(0xC0, 0x39, 0x2B);
            C_OK     = new Color(0x35, 0xC0, 0x8E);
            C_SCROLL = new Color(0x18, 0x18, 0x1E);
            C_CTRL   = new Color(0x7B, 0x8C, 0xFF);
            C_WARN   = new Color(0xE0, 0xA3, 0x3E);
            C_INFO   = new Color(0x5B, 0x9B, 0xD5);
        } else {
            // 浅色：底是冷调灰蓝，卡片是纯白 —— 白叠在白上会糊成一片，
            // 必须靠「略暗的底 + 细边 + 柔影」把层次拉开。
            C_BG_TOP = new Color(0xF9, 0xFA, 0xFD);
            C_BG_BOT = new Color(0xE4, 0xE9, 0xF3);
            C_BG     = C_BG_TOP;
            C_PANEL  = new Color(0xFF, 0xFF, 0xFF);
            C_LINE   = new Color(0xE1, 0xE7, 0xF1);
            C_FG     = new Color(0x14, 0x17, 0x1F);
            C_DIM    = new Color(0x5C, 0x64, 0x74);
            C_SUBTLE = new Color(0x97, 0x9F, 0xAF);
            C_HOT    = new Color(0xE8, 0x45, 0x3F);
            C_HOT_D  = new Color(0xC2, 0x34, 0x2C);
            C_OK     = new Color(0x11, 0x8C, 0x63);
            C_SCROLL = new Color(0xEF, 0xF2, 0xF8);
            C_CTRL   = new Color(0x3B, 0x5B, 0xD9);
            C_WARN   = new Color(0xB8, 0x7A, 0x12);
            C_INFO   = new Color(0x2C, 0x7B, 0xE5);
        }
    }

    static final String UI = "Microsoft YaHei UI";
    static final Font F_TITLE = new Font(UI, Font.BOLD, 15);
    static final Font F_BODY  = new Font(UI, Font.PLAIN, 13);
    static final Font F_SMALL = new Font(UI, Font.PLAIN, 12);
    static final Font F_BOLD  = new Font(UI, Font.BOLD, 13);
    static final Font F_BIG   = new Font("Consolas", Font.BOLD, 36);
    static final Font F_MED   = new Font("Consolas", Font.BOLD, 20);
    static final Font F_MINI  = new Font("Consolas", Font.PLAIN, 13);

    // ==================== 状态 ====================
    private Ec ec;
    private boolean boosted = false;      // EC 当前是否处于强冷
    private boolean boostWanted = false;  // 用户意图：想要强冷开着
    private int savedMode = 0x00;         // 开强冷前的 0x751 值
    private long lastReassertAt = 0;
    private int reassertCount = 0;
    private boolean busy = false;
    private int cpuUsage = -1;
    private int gpuUsage = -1;
    private String connState = "连接中…";
    private GpuPoller gpuPoller;

    // ==================== 组件 ====================
    private JLabel lblConn, lblMode, lblBoostState, lblHot;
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
        setSize(660, 874);
        setMinimumSize(new Dimension(600, 812));
        // 窗口本体不透明：透明窗会让系统每帧做实时合成，既费性能又压不住背景内容。
        // 玻璃质感由下面各张卡片自己画（渐变 + 高光 + 柔和阴影）。
        setBackground(C_BG);
        getRootPane().setOpaque(true);
        getContentPane().setBackground(C_BG);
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
        gpuPoller = new GpuPoller();
        gpuPoller.start();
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
        root.setBackground(C_BG);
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
        if (toggle != null) toggle.setOn(boosted);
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
            b.setPaint(new GradientPaint(0, 0, C_BG_TOP, 0, h, C_BG_BOT));
            b.fillRect(0, 0, w, h);
            // 右上角冷光
            b.setPaint(new RadialGradientPaint(
                    w * 0.88f, h * 0.04f, Math.max(w, h) * 0.72f, new float[]{0f, 1f},
                    new Color[]{new Color(C_CTRL.getRed(), C_CTRL.getGreen(), C_CTRL.getBlue(),
                            darkTheme ? 30 : 42), new Color(C_CTRL.getRed(), C_CTRL.getGreen(), C_CTRL.getBlue(), 0)}));
            b.fillRect(0, 0, w, h);
            // 左下角暖光
            b.setPaint(new RadialGradientPaint(
                    w * 0.06f, h * 0.94f, Math.max(w, h) * 0.62f, new float[]{0f, 1f},
                    new Color[]{new Color(C_HOT.getRed(), C_HOT.getGreen(), C_HOT.getBlue(),
                            darkTheme ? 26 : 34), new Color(C_HOT.getRed(), C_HOT.getGreen(), C_HOT.getBlue(), 0)}));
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
        icon.setIcon(new ImageIcon(FanGlyph.fan(18, C_HOT, false)));
        left.add(icon);
        JLabel title = new JLabel("风扇控制");
        title.setFont(F_TITLE);
        title.setForeground(C_FG);
        left.add(title);
        bar.add(left, BorderLayout.WEST);

        JPanel center = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 0));
        center.setOpaque(false);
        lblConn = new JLabel(connState);
        lblConn.setFont(F_SMALL);
        lblConn.setForeground(connState.startsWith("已连接") ? C_OK : C_DIM);
        center.add(lblConn);
        bar.add(center, BorderLayout.CENTER);

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
        right.setOpaque(false);
        themeBtn = new ThemeToggle();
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
                g2.setColor(getModel().isRollover() ? C_FG : C_DIM);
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
        cards.setPreferredSize(new Dimension(0, 220));
        // 换主题会重建界面，但曲线历史不该被清空
        Glass.Sparkline ns1 = new Glass.Sparkline(60);
        if (cpuSpark != null) ns1.copyHistory(cpuSpark);
        cpuSpark = ns1;
        Glass.Sparkline ns2 = new Glass.Sparkline(60);
        if (gpuSpark != null) ns2.copyHistory(gpuSpark);
        gpuSpark = ns2;
        cpuCard = new MetricCard("CPU 风扇", new Color(0xFF6B5E), cpuSpark);
        gpuCard = new MetricCard("GPU 风扇", new Color(0x56C7FF), gpuSpark);
        cards.add(cpuCard);
        cards.add(gpuCard);
        gbc.gridx = 0; gbc.gridy = 0;
        body.add(cards, gbc);

        // ---- 模式条 ----
        JPanel modeRow = new JPanel(new BorderLayout()) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                Glass.paintCard(g2, new Rectangle2D.Double(0, 0, getWidth(), getHeight()), 14);
                g2.dispose();
                super.paintComponent(g);
            }
        };
        modeRow.setOpaque(false);
        modeRow.setBorder(BorderFactory.createEmptyBorder(11, 16, 11, 16));
        modeRow.setPreferredSize(new Dimension(0, 44));
        JLabel ml = new JLabel("当前 EC 模式");
        ml.setFont(F_SMALL);
        ml.setForeground(C_DIM);
        lblMode = new JLabel("—");
        lblMode.setFont(F_BOLD);
        lblMode.setForeground(C_FG);
        lblMode.setHorizontalAlignment(SwingConstants.RIGHT);
        modeRow.add(ml, BorderLayout.WEST);
        modeRow.add(lblMode, BorderLayout.EAST);
        gbc.gridx = 0; gbc.gridy = 1; gbc.insets = new Insets(10, 0, 0, 0);
        body.add(modeRow, gbc);

        // ---- 强冷按钮 ----
        toggle = new RoundToggle();
        toggle.addActionListener(e -> onToggleBoost());
        JPanel btnWrap = new JPanel(new GridBagLayout());
        btnWrap.setOpaque(false);
        btnWrap.add(toggle);
        gbc.gridx = 0; gbc.gridy = 2; gbc.insets = new Insets(12, 0, 0, 0);
        body.add(btnWrap, gbc);

        lblBoostState = new JLabel(" ", SwingConstants.CENTER);
        lblBoostState.setFont(F_SMALL);
        lblBoostState.setForeground(C_DIM);
        gbc.gridx = 0; gbc.gridy = 3; gbc.insets = new Insets(4, 0, 0, 0);
        body.add(lblBoostState, gbc);

        // ---- 自动温控 ----
        JPanel auto = new JPanel() {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                Glass.paintCard(g2, new Rectangle2D.Double(0, 0, getWidth(), getHeight()), 16);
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
        chkAuto = new Check("自动温控", C_CTRL, true);
        row1.add(chkAuto);
        row1.add(miniLabel("≥"));
        spOn = new NumStepper(75, 30, 95, 5);
        row1.add(spOn);
        row1.add(miniLabel("\u00B0C 开启"));
        row1.add(miniLabel("≤"));
        spOff = new NumStepper(60, 30, 95, 5);
        row1.add(spOff);
        row1.add(miniLabel("\u00B0C 关闭"));
        auto.add(row1);

        lblHot = new JLabel("取 CPU / GPU 较高温度 · 当前最高 — °C", SwingConstants.CENTER);
        lblHot.setFont(F_SMALL);
        lblHot.setForeground(C_DIM);
        lblHot.setAlignmentX(Component.CENTER_ALIGNMENT);
        lblHot.setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 0));
        auto.add(lblHot);

        chkKeep = new Check("强冷被官方改回时自动重开", C_HOT, false);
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
        logTitle.setForeground(C_DIM);
        logHead.add(logTitle, BorderLayout.WEST);
        final JLabel arrow = new JLabel(logOpen ? "收起" : "展开");
        arrow.setFont(F_SMALL);
        arrow.setForeground(C_SUBTLE);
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
                // 日志区用实底：半透明会把屏幕上的旧像素透出来（窗口覆盖旧窗口时会看到重影）
                g2.setColor(C_PANEL);
                g2.fill(new RoundRectangle2D.Double(0, 0, getWidth(), getHeight(), 16, 16));
                g2.setColor(C_LINE);
                g2.setStroke(new BasicStroke(1f));
                g2.draw(new RoundRectangle2D.Double(0, 0, getWidth(), getHeight(), 16, 16));
                // 顶部一条内高光，卡片才有厚度
                g2.setPaint(new GradientPaint(0, 0,
                        new Color(255, 255, 255, darkTheme ? 22 : 200),
                        0, 26, new Color(255, 255, 255, 0)));
                g2.fill(new RoundRectangle2D.Double(1, 1, getWidth() - 2, 26, 15, 15));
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
        logPane.setBackground(C_PANEL);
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

    /** 自绘复选框：圆角方块 + 对勾。系统原生方块在浅色底上又脏又方。 */
    class Check extends JCheckBox {
        private final Color accent;
        Check(String text, Color accent, boolean bold) {
            super(text);
            this.accent = accent;
            setOpaque(false);
            setFocusPainted(false);
            setFont(bold ? F_BOLD : F_SMALL);
            setForeground(bold ? C_FG : C_DIM);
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
                g2.setColor(darkTheme ? new Color(255, 255, 255, 16) : new Color(255, 255, 255, 255));
                g2.fill(box);
                g2.setColor(darkTheme ? new Color(255, 255, 255, 58) : new Color(0xC6, 0xD0, 0xE0));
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

    /** 自绘数值步进器：圆角输入框 + 右侧上下小箭头（原生 Spinner 外观太脏）。 */
    class NumStepper extends JComponent {
        private int value;
        private final int min, max, step;
        private boolean overUp, overDown;

        NumStepper(int v, int min, int max, int step) {
            this.value = v; this.min = min; this.max = max; this.step = step;
            setPreferredSize(new Dimension(58, 28));
            setFont(F_BOLD);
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

        int getValue() { return value; }

        void setValue(int v) {
            int nv = Math.max(min, Math.min(max, v));
            if (nv != value) { value = nv; repaint(); }
        }

        private void chevron(Graphics2D g2, double cx, double cy, boolean up, boolean hot) {
            g2.setColor(hot ? C_CTRL : C_DIM);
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
            g2.setColor(darkTheme ? new Color(255, 255, 255, 16) : new Color(255, 255, 255, 255));
            g2.fill(rr);
            g2.setColor(darkTheme ? new Color(255, 255, 255, 36) : new Color(0xD5, 0xDD, 0xEB));
            g2.setStroke(new BasicStroke(1f));
            g2.draw(rr);
            g2.setFont(F_BOLD);
            g2.setColor(C_FG);
            FontMetrics fm = g2.getFontMetrics();
            String s = String.valueOf(value);
            g2.drawString(s, Math.max(4, (w - 18 - fm.stringWidth(s)) / 2), (h + fm.getAscent()) / 2 - 1);
            chevron(g2, w - 9, h / 2.0 - 5.5, true, overUp);
            chevron(g2, w - 9, h / 2.0 + 5.5, false, overDown);
            g2.dispose();
        }
    }

    private JLabel miniLabel(String s) {
        JLabel l = new JLabel(s);
        l.setFont(F_SMALL);
        l.setForeground(C_DIM);
        return l;
    }

    // ==================== 指标卡 ====================
    /**
     * 指标卡：整块自绘 —— 玻璃底 + 顶部高光 + 柔和投影 + 渐变发光大数字 + 实时走势曲线。
     * 用 JLabel 做不到渐变文字和曲线，所以这块直接画。
     */
    class MetricCard extends JPanel {
        private final String title;
        private final Color accent;
        private String duty = "— %", rpm = "— RPM", temp = "—", load = "—";
        private final Glass.Sparkline spark;
        private final NumberView number;
        private java.awt.image.BufferedImage cardBg;
        private int bgW = 0, bgH = 0;
        private static final int PAD = 10;   // 投影留边

        MetricCard(String title, Color accent, Glass.Sparkline spark) {
            this.title = title;
            this.accent = accent;
            this.spark = spark;
            setOpaque(false);
            setPreferredSize(new Dimension(0, 220));
            add(spark);            // 曲线作为子组件，才能正常参与绘制
            spark.setAccent(accent, darkTheme);
            number = new NumberView(accent);
            add(number);
        }

        void setValues(String duty, String rpm, String temp, String load) {
            this.duty = duty; this.rpm = rpm; this.temp = temp; this.load = load;
            try {
                number.setTarget(Double.parseDouble(duty.replaceAll("[^0-9.]", "")));
            } catch (Exception ignored) {
                number.setTarget(-1);
            }
            repaint();
        }

        void pushSample(float v) { spark.push(v); }

        /** 生成/复用卡片底图（玻璃渐变 + 柔和投影）。 */
        private void ensureCardBg(int w, int h) {
            if (cardBg != null && bgW == w && bgH == h) return;
            // 投影会往外扩一圈，位图要留边，否则柔影会被裁掉
            int pw = Math.max(1, w + PAD * 2), ph = Math.max(1, h + PAD * 2);
            java.awt.image.BufferedImage img =
                    new java.awt.image.BufferedImage(pw, ph,
                            java.awt.image.BufferedImage.TYPE_INT_ARGB);
            Graphics2D bg = img.createGraphics();
            bg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            Rectangle2D r = new Rectangle2D.Double(PAD + 1, PAD + 1,
                    Math.max(1, w - 2), Math.max(1, h - 2));
            Glass.shadow(bg, r, 20, 6);
            Glass.paintCard(bg, r, 20);
            bg.dispose();
            cardBg = img;
            bgW = w; bgH = h;
        }

        @Override public void doLayout() {
            int w = getWidth(), h = getHeight();
            // 大数字靠左，右边 104px 让给「温度 / 占用」两行
            number.setBounds(16, 28, Math.max(40, w - 120), 52);
            // 曲线占卡片下半部分：之前只有 32px 高，被压成一条扁带
            spark.setBounds(18, 112, Math.max(10, w - 36), Math.max(10, h - 112 - 14));
        }

        /** 一次动画推进：数字缓动 + 曲线缓动。返回是否还在动。 */
        boolean tick() {
            boolean a = number.tick();
            boolean b = spark.tick();
            return a || b;
        }

        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int w = getWidth(), h = getHeight();
            int inset = 1;
            Rectangle2D r = new Rectangle2D.Double(inset, inset, w - inset * 2, h - inset * 2);

            // 玻璃底 + 投影很贵（渐变 + 6 层阴影），缓存成位图，动画帧只 blit
            ensureCardBg(w, h);
            if (cardBg != null) {
                Rectangle clip = g2.getClipBounds();
                if (clip == null) {
                    g2.drawImage(cardBg, -PAD, -PAD, null);
                } else {
                    g2.drawImage(cardBg,
                            clip.x + PAD, clip.y + PAD, clip.width, clip.height,
                            clip.x, clip.y, clip.width, clip.height, null);
                }
            }

            int x = 20;
            g2.setFont(F_SMALL);
            g2.setColor(C_DIM);
            g2.drawString(title, x, 26);

            g2.setFont(F_MED);
            g2.setColor(C_DIM);
            g2.drawString(rpm, x, 104);

            // 右上角：温度 / 占用，数值右对齐
            int rx = getWidth() - 20;
            g2.setFont(F_SMALL);
            FontMetrics fs = g2.getFontMetrics();
            g2.setColor(C_SUBTLE);
            int lw = fs.stringWidth("温度");
            int vw = fs.stringWidth(temp);
            g2.drawString("温度", rx - vw - 10 - lw, 58);
            g2.setFont(F_BOLD);
            g2.setColor(tempColor());
            g2.drawString(temp, rx - g2.getFontMetrics().stringWidth(temp), 58);

            g2.setFont(F_SMALL);
            g2.setColor(C_SUBTLE);
            lw = fs.stringWidth("占用");
            vw = fs.stringWidth(load);
            g2.drawString("占用", rx - vw - 10 - lw, 82);
            g2.setFont(F_BOLD);
            g2.setColor(C_DIM);
            g2.drawString(load, rx - g2.getFontMetrics().stringWidth(load), 82);

            g2.dispose();
        }

        /** 温度偏高时用暖色提醒。 */
        private Color tempColor() {
            try {
                int t = Integer.parseInt(temp.replaceAll("[^0-9]", ""));
                if (t >= 85) return new Color(0xFF6B5E);
                if (t >= 75) return new Color(0xE0A33E);
            } catch (Exception ignored) {}
            return C_DIM;
        }

    }

    /** 两个颜色按比例混合（给渐变文字用）。 */
    static Color mix(Color a, Color b, float t) {
        return new Color(
                (int) (a.getRed() + (b.getRed() - a.getRed()) * t),
                (int) (a.getGreen() + (b.getGreen() - a.getGreen()) * t),
                (int) (a.getBlue() + (b.getBlue() - a.getBlue()) * t));
    }

    static Color blend(Color a, Color b, float t) {
        return mix(a, b, t);
    }

    /**
     * 大数字视图：渐变实心字 + 外发光。
     * 独立成组件，数值缓动时只重绘这一小块，不牵动整张卡片。
     */
    class NumberView extends JComponent {
        private final Color accent;
        private double value = -1, target = -1;

        NumberView(Color accent) {
            this.accent = accent;
            setFont(F_BIG);
        }

        void setTarget(double v) {
            if (v < 0) { value = target = -1; repaint(); return; }
            if (target < 0) { value = target = v; repaint(); return; }
            target = v;
        }

        /** 缓动一步，返回是否还在动。 */
        boolean tick() {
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
            g2.setFont(F_BIG);
            String s = value < 0 ? "— %" : (Math.round(value * 10.0) / 10.0) + " %";
            FontMetrics fm = g2.getFontMetrics();
            int w = fm.stringWidth(s);
            Paint grad = new GradientPaint(0, 0, accent, w, 0,
                    mix(accent, C_FG, darkTheme ? 0.5f : 0.28f));
            Glass.glowText(g2, s, 0, fm.getAscent(), grad, accent);
            g2.dispose();
        }
    }
    // ==================== 主题按钮 ====================
    class ThemeToggle extends JButton {
        private boolean hover = false;
        ThemeToggle() {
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
            if (darkTheme) {
                java.awt.geom.Area a = new java.awt.geom.Area(new Ellipse2D.Double(x, y, s, s));
                a.subtract(new java.awt.geom.Area(new Ellipse2D.Double(x + s * 0.45, y - s * 0.2, s * 0.9, s * 0.9)));
                g2.setColor(hover ? C_FG : C_DIM);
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

    // ==================== 强冷开关 ====================
    class RoundToggle extends JButton {
        private boolean on = false;
        private boolean hover = false;
        private boolean pressed = false;
        private double phase = 0;
        private java.awt.image.BufferedImage body;
        private int bodyW = 0, bodyH = 0;
        private boolean bodyOn = false, bodyHover = false, bodyPressed = false;

        RoundToggle() {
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

        void setOn(boolean v) { this.on = v; repaint(); }

        /** 呼吸辉光：开启时辉光半径随时间起伏。 */
        boolean tick() {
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
                    g2.setColor(new Color(C_HOT.getRed(), C_HOT.getGreen(), C_HOT.getBlue(), 22 - i * 5));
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
            java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(
                    Math.max(1, w), Math.max(1, h), java.awt.image.BufferedImage.TYPE_INT_ARGB);
            Graphics2D g2 = img.createGraphics();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int size = Math.min(w, h) - 10;
            double cx = w / 2.0, cy = h / 2.0;
            double r = size / 2.0;

            if (on) {
                Glass.paintDisc(g2, cx, cy, r, C_HOT, false);
                Paint p2 = new java.awt.RadialGradientPaint(
                        (float) (cx - r * 0.25), (float) (cy - r * 0.3), (float) (r * 1.5),
                        new float[]{0f, 1f}, new Color[]{new Color(0xFF, 0x8A, 0x78), C_HOT_D});
                g2.setPaint(p2);
                g2.fill(new Ellipse2D.Double(cx - r, cy - r, r * 2, r * 2));
            } else {
                Glass.paintDisc(g2, cx, cy, r, new Color(255, 255, 255), false);
                if (pressed || hover) {
                    g2.setColor(new Color(255, 255, 255, pressed ? 26 : 16));
                    g2.fill(new Ellipse2D.Double(cx - r, cy - r, r * 2, r * 2));
                }
            }

            int iconSize = 52;
            g2.drawImage(FanGlyph.fan(iconSize, on ? new Color(0xFF, 0xF0, 0xEC) : C_FG, false),
                    (int) (cx - iconSize / 2), (int) (cy - iconSize / 2 - 16), null);

            g2.setFont(new Font(UI, Font.BOLD, 22));
            g2.setColor(on ? Color.WHITE : C_FG);
            FontMetrics fm = g2.getFontMetrics();
            g2.drawString("强冷", (int) (cx - fm.stringWidth("强冷") / 2f), (int) (cy + 22));

            g2.setFont(new Font(UI, Font.PLAIN, 12));
            g2.setColor(on ? new Color(255, 255, 255, 220) : C_DIM);
            String tip = on ? "运行中 · 点击关闭" : "点击开启";
            fm = g2.getFontMetrics();
            g2.drawString(tip, (int) (cx - fm.stringWidth(tip) / 2f), (int) (cy + 44));
            g2.dispose();

            body = img; bodyW = w; bodyH = h;
            bodyOn = on; bodyHover = hover; bodyPressed = pressed;
        }
    }

    // ==================== 日志 ====================
    class LogPane extends JTextPane {
        private final DateTimeFormatter TS = DateTimeFormatter.ofPattern("HH:mm:ss");

        void append(String level, String msg) {
            Color c;
            switch (level) {
                case "动作": c = C_OK;    break;
                case "自动": c = C_INFO;  break;
                case "警告": c = C_WARN;  break;
                case "错误": c = C_HOT;    break;
                default:    c = C_DIM;    break;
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
        Color c = boosted ? C_HOT : (darkTheme ? new Color(0xE2, 0xE2, 0xEA) : new Color(0x4A, 0x4E, 0x58));
        trayIcon.setImage(FanGlyph.tray(trayIconPixels(), c));
    }

    private void toggleFromTray() {
        if (ec == null) { restoreWindow(); return; }
        setBoost(!boosted, "托盘");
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
        if (boosted && ec != null) {
            try { restoreMode(); } catch (Exception ignored) {}
        }
        if (timer != null) timer.stop();
        if (menuWatch != null) menuWatch.stop();
        if (gpuPoller != null) gpuPoller.running = false;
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
            connState = "已连接 " + ec.device();
            if (lblConn != null) { lblConn.setText(connState); lblConn.setForeground(C_OK); }
            logPane.append("信息", "EC 连接成功：" + ec.device());
        } catch (Exception ex) {
            connState = "连接失败";
            if (lblConn != null) { lblConn.setText(connState); lblConn.setForeground(C_HOT); }
            logPane.append("错误", "连接失败：" + ex.getMessage() + "（右键以管理员身份运行）");
        }
        if (ec != null) {
            int m = ec.read(Ec.ADDR_FAN_MODE);
            if (m >= 0) {
                savedMode = m & ~Ec.BIT_BOOST;
                boosted = (m & Ec.BIT_BOOST) != 0;
                boostWanted = boosted;
                if (toggle != null) toggle.setOn(boosted);
                updateBoostStateLabel();
                logPane.append("信息", "当前模式 " + Ec.describeMode(m)
                        + (boosted ? "（强冷已开启）" : ""));
            }
        }
    }

    private void updateBoostStateLabel() {
        if (lblBoostState == null) return;
        lblBoostState.setText(boosted ? "强冷开启中 · 两风扇 100%" : "强冷已关闭 · EC 自动控制");
        lblBoostState.setForeground(boosted ? C_HOT : C_DIM);
        if (toggle != null) toggle.setOn(boosted);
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
        if (ec == null || busy) return;
        try {
            int cRpm = ec.readWordBE(Ec.ADDR_CPU_FAN_RPM_HI, Ec.ADDR_CPU_FAN_RPM_LO);
            int gRpm = ec.readWordBE(Ec.ADDR_GPU_FAN_RPM_HI, Ec.ADDR_GPU_FAN_RPM_LO);
            int cT = ec.read(Ec.ADDR_CPU_TEMP);
            int gT = ec.read(Ec.ADDR_GPU_TEMP);
            int cD = ec.read(Ec.ADDR_FAN_L_DUTY);
            int gD = ec.read(Ec.ADDR_FAN_R_DUTY);
            int mode = ec.read(Ec.ADDR_FAN_MODE);

            cpuUsage = Ec.cpuUsagePercent();
            int gU = gpuPoller != null ? gpuPoller.usage : -1;
            gpuUsage = gU;

            if (cpuCard != null) {
                cpuCard.setValues(cD >= 0 ? Ec.rawToPct(cD) + " %" : "— %",
                        cRpm >= 0 ? cRpm + " RPM" : "— RPM",
                        cT >= 0 ? cT + " °C" : "—",
                        cpuUsage >= 0 ? cpuUsage + " %" : "—");
                if (cD >= 0) cpuCard.pushSample((float) (Ec.rawToPct(cD) / 100.0));
            }
            if (gpuCard != null) {
                gpuCard.setValues(gD >= 0 ? Ec.rawToPct(gD) + " %" : "— %",
                        gRpm >= 0 ? gRpm + " RPM" : "— RPM",
                        gT >= 0 ? gT + " °C" : "—",
                        gpuUsage >= 0 ? gpuUsage + " %" : "—");
                if (gD >= 0) gpuCard.pushSample((float) (Ec.rawToPct(gD) / 100.0));
            }
            if (lblMode != null) lblMode.setText(Ec.describeMode(mode));
            if (lblHot != null && cT >= 0 && gT >= 0) {
                lblHot.setText("取 CPU / GPU 较高温度 · 当前最高 " + Math.max(cT, gT) + " °C");
            }

            if (mode >= 0) {
                boolean now = (mode & Ec.BIT_BOOST) != 0;
                if (now != boosted) {
                    if (!now && boostWanted && chkKeep != null && chkKeep.isSelected()) {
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
    private long lastManualToggleAt = 0;

    private void onToggleBoost() {
        if (ec == null) {
            logPane.append("错误", "EC 未连接，无法操作");
            return;
        }
        if (busy) return;
        // 连点去抖：一次操作至少间隔 400ms，防止把 EC 和日志刷成刷屏
        long now = System.currentTimeMillis();
        if (now - lastManualToggleAt < 400) return;
        lastManualToggleAt = now;
        setBoost(!boosted, "手动");
    }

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

    /** 被官方服务改回后自动补回强冷（5 秒内最多补一次，避免来回抖动）。 */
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
        if (ec == null) return;
        ec.write(Ec.ADDR_FAN_MODE, savedMode);
        boosted = (ec.read(Ec.ADDR_FAN_MODE) & Ec.BIT_BOOST) != 0;
    }

    private void autoLogic(int cT, int gT) {
        if (chkAuto == null || !chkAuto.isSelected()) return;
        if (cT < 0 || gT < 0) return;
        int hot = Math.max(cT, gT);
        int on = spOn.getValue();
        int off = spOff.getValue();
        if (!boosted && hot >= on) {
            setBoost(true, "自动");
        } else if (boosted && hot <= off) {
            setBoost(false, "自动");
        }
    }

    // ==================== 主题 ====================
    private void toggleTheme() {
        applyPalette(!darkTheme);
        bgCache = null;          // 背景位图带配色，换主题必须重画
        setBackground(C_BG);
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
            Files.write(f, (darkTheme ? "dark" : "light").getBytes(StandardCharsets.UTF_8));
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

    // ==================== GPU 占用率轮询 ====================
    class GpuPoller extends Thread {
        volatile int usage = -1;
        volatile boolean running = true;
        GpuPoller() { setDaemon(true); }
        @Override public void run() {
            while (running) {
                try {
                    Process p = new ProcessBuilder("nvidia-smi",
                            "--query-gpu=utilization.gpu", "--format=csv,noheader,nounits")
                            .redirectErrorStream(true).start();
                    String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                    p.waitFor();
                    java.util.regex.Matcher m =
                            java.util.regex.Pattern.compile("(\\d+)").matcher(out);
                    usage = m.find() ? Integer.parseInt(m.group(1)) : -1;
                } catch (Exception e) {
                    usage = -1;
                }
                try { Thread.sleep(3000); } catch (InterruptedException e) { return; }
            }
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