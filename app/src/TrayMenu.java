import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/**
 * 托盘图标 + 右键菜单。
 *
 * 之前这部分（图标、菜单窗口、点击兜底监听、菜单收起用的大屏透明窗）
 * 全部塞在界面类里。现在独立成一个类：界面只提供三个动作回调，
 * 托盘自己管图标状态、菜单弹出与收起。
 */
public class TrayMenu {

    /** 界面要托盘去做的事。 */
    public interface Actions {
        void openMainWindow();
        void toggleBoost();
        void exitApp();
    }

    private final Actions actions;
    private Theme theme;
    private boolean boostOn;

    private TrayIcon trayIcon;
    private JWindow glass;          // 铺满屏幕的透明窗，用来接住「点外面关菜单」
    private TrayPopup popup;
    private Timer menuWatch;         // 兜底：鼠标在菜单外按下就收起
    private java.awt.Point pressPoint;
    private long pressAt;
    private boolean dismissedByPress;
    /** 菜单开着时按图标：这次点击只用来关菜单，别顺手把主窗口也打开了。 */
    private boolean suppressOpen;

    public TrayMenu(Theme theme, Actions actions) {
        this.theme = theme;
        this.actions = actions;
        setup();
    }

    // ==================== 对外 ====================

    /** 强冷状态变了 → 托盘图标变红。 */
    public void setBoostOn(boolean on) {
        this.boostOn = on;
        updateIcon();
    }

    /** 换主题 → 图标取色跟着变。 */
    public void setTheme(Theme t) {
        this.theme = t;
        updateIcon();
    }

    /** 弹一个系统气泡（退到托盘时用）。 */
    public void notify(String title, String msg) {
        if (trayIcon != null) {
            trayIcon.displayMessage(title, msg, TrayIcon.MessageType.INFO);
        }
    }

    /** 退出：摘掉托盘图标。 */
    public void dispose() {
        hideMenu();
        if (trayIcon != null) {
            try { SystemTray.getSystemTray().remove(trayIcon); } catch (Exception ignored) {}
            trayIcon = null;
        }
    }

    // ==================== 图标 ====================

    private void setup() {
        if (!SystemTray.isSupported()) return;
        try {
            trayIcon = new TrayIcon(FanGlyph.tray(trayIconPixels(), new Color(0xE2, 0xE2, 0xEA)),
                    "机械革命 · 风扇控制");
            // 必须开着自动缩放：关掉后 Java 把位图原样丢给系统，
            // 系统按 16px 格子画，细圆环会被压断（看起来像缺了一截的弧）。
            trayIcon.setImageAutoSize(true);
            // 双击打开主界面。
            //
            // **只挂 ActionListener 是不够的**：Windows 上双击对应的是这个事件，
            // 但它在各平台/各 Windows 版本上并不可靠（有的平台单击就派发，
            // 有的干脆不派发）。实测就是它失灵 —— 双击图标毫无反应。
            //
            // 所以两条路都留：ActionListener 照旧挂上，鼠标事件里再自己数一次点击次数。
            trayIcon.addActionListener(e -> openFromTray());
            trayIcon.addMouseListener(new MouseAdapter() {
                @Override public void mousePressed(MouseEvent e) {
                    // 菜单开着时再按图标：先关菜单，且这次松开不要再弹
                    if (popup != null && popup.isVisible()) {
                        hideMenu();
                        dismissedByPress = true;
                        suppressOpen = true;   // 这次点击只用来关菜单
                        return;
                    }
                    if (!isRight(e)) return;
                    pressPoint = java.awt.MouseInfo.getPointerInfo().getLocation();
                    pressAt = System.currentTimeMillis();
                }
                @Override public void mouseReleased(MouseEvent e) {
                    if (dismissedByPress) { dismissedByPress = false; return; }
                    if (!isRight(e)) return;
                    // 按下后指针明显移动 = 用户在拖拽托盘图标（排序 / 拖进隐藏栏），不弹菜单
                    if (pressPoint != null) {
                        java.awt.Point now = java.awt.MouseInfo.getPointerInfo().getLocation();
                        if (now.distance(pressPoint) > 8) { pressPoint = null; return; }
                    }
                    if (System.currentTimeMillis() - pressAt > 900) { pressPoint = null; return; }
                    pressPoint = null;
                    showMenu();
                }
                @Override public void mouseClicked(MouseEvent e) {
                    if (suppressOpen) { suppressOpen = false; return; }
                    if (!isOpenGesture(e)) return;
                    openFromTray();
                }
            });
            SystemTray.getSystemTray().add(trayIcon);
            updateIcon();
        } catch (Exception e) {
            trayIcon = null;
        }
    }

    private boolean isRight(MouseEvent e) {
        return e.getButton() == MouseEvent.BUTTON3 || e.isPopupTrigger();
    }

    /**
     * 托盘图标上的哪种手势算「打开主界面」。
     *
     * 左键单击或双击都算：托盘图标是窗口藏起来之后**唯一**能把它叫回来的入口，
     * 少认一种手势就等于少一条回来的路。右键一律不算（右键是弹菜单）。
     *
     * 注意别只认 `getButton() == BUTTON1`：有些平台派发出来的点击事件里
     * 按钮是「未知」(0)，只认 BUTTON1 的话双击照样落空 —— 那正是要修的毛病。
     */
    static boolean isOpenGesture(MouseEvent e) {
        if (e.isPopupTrigger()) return false;           // 右键：弹菜单
        int b = e.getButton();
        if (b == MouseEvent.BUTTON2 || b == MouseEvent.BUTTON3) return false;
        return true;                                    // 左键（含按钮未知的点击）
    }

    /** 打开主界面（菜单开着时先关菜单）。 */
    private void openFromTray() {
        if (popup != null && popup.isVisible()) { hideMenu(); return; }
        actions.openMainWindow();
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
    private void updateIcon() {
        if (trayIcon == null) return;
        Color c = boostOn ? theme.hot
                : (theme.dark ? new Color(0xE2, 0xE2, 0xEA) : new Color(0x4A, 0x4E, 0x58));
        trayIcon.setImage(FanGlyph.tray(trayIconPixels(), c));
    }

    // ==================== 菜单 ====================

    private void showMenu() {
        if (popup != null && popup.isVisible()) return;
        try {
            if (glass == null) {
                glass = new JWindow();
                glass.setBackground(new Color(0, 0, 0, 0));
                glass.setAlwaysOnTop(true);
                glass.addMouseListener(new MouseAdapter() {
                    @Override public void mousePressed(MouseEvent e) { hideMenu(); }
                    @Override public void mouseClicked(MouseEvent e) { hideMenu(); }
                });
            }
            glass.setBounds(GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds());
            glass.setVisible(true);
            // 任务栏本身在 TOPMOST 层，光靠 setAlwaysOnTop 会被它盖住，
            // 导致点托盘/任务栏收不到菜单。提到最前并取得焦点。
            glass.toFront();
            glass.requestFocus();

            String boostLabel = boostOn ? "一键关闭强冷" : "一键开启强冷";
            popup = new TrayPopup(
                    new String[]{"打开主界面", boostLabel, "__SEP__", "退出"},
                    new Runnable[]{actions::openMainWindow, actions::toggleBoost, null, actions::exitApp});
            popup.onClose = this::hideMenu;
            popup.showAt(java.awt.MouseInfo.getPointerInfo().getLocation());
            // 菜单要拿到键盘焦点，ESC 才能生效
            popup.toFront();
            popup.requestFocus();
            startWatch();
        } catch (Exception ignored) {}
    }

    /**
     * 菜单的兜底关闭器。
     * 玻璃窗只能收到落在自己身上的点击；而任务栏、其它程序的窗口在窗口层级上
     * 排在玻璃窗之前，点它们时点击被吃掉，菜单就收不掉。
     * 这里直接读全局鼠标键状态：只要鼠标键在菜单之外被按下，就收起菜单。
     */
    private void startWatch() {
        stopWatch();
        menuWatch = new Timer(40, e -> {
            if (popup == null || !popup.isVisible()) { stopWatch(); return; }
            try {
                java.awt.Point p = java.awt.MouseInfo.getPointerInfo().getLocation();
                java.awt.Rectangle r = popup.getBounds();
                if (!r.contains(p) && Ec.anyMouseButtonDown()) hideMenu();
            } catch (Exception ignored) {}
        });
        menuWatch.setRepeats(true);
        menuWatch.start();
    }

    private void stopWatch() {
        if (menuWatch != null) { menuWatch.stop(); menuWatch = null; }
    }

    private void hideMenu() {
        stopWatch();
        if (popup != null) popup.setVisible(false);
        if (glass != null) glass.setVisible(false);
    }

    // ==================== 菜单窗口 ====================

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
                g2.setFont(new Font(UiFonts.UI, Font.PLAIN, 13));
                g2.drawString(label, 15, y + ITEM_H / 2 + 5);
                y += ITEM_H;
            }
            g2.dispose();
        }
    }
}
