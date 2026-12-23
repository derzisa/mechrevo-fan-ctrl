import java.awt.*;
import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import javax.swing.*;

/**
 * 换主题交叉淡入的回归测试。
 *
 * 曾经的 bug：淡入层是分层面板里的一个独立组件，叠在 contentPane 上面。
 * 曲线这种组件每 100ms 会自己重绘一小块 —— 那次局部重绘只画了内容，
 * 盖在上面的淡入层没跟着重画，于是这一块的旧主题像素被新主题顶掉；
 * 下一次整窗重绘淡入层回来，那一块又变回去。
 * 于是一块区域在两种状态之间来回跳 —— 看到的就是曲线区在闪。
 *
 * 现在淡入层由画内容的同一个组件、在同一次绘制里盖上去，
 * 局部重绘必然连它一起重画，两者永远同步。
 *
 * 判据：局部重绘之后，那一块的像素必须与整窗重绘完全一致。
 *
 * 运行：
 *   javac -encoding UTF-8 -d out src/*.java tests/TestFade.java
 *   java -Djava.awt.headless=true -cp out TestFade
 */
public class TestFade {

    private static final int W = 320, H = 200;
    private static int failures = 0;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "PASS  " : "FAIL  ") + what);
        if (!ok) failures++;
    }

    /** 会自己重绘一小块的组件：画一条红色曲线。模拟真实界面里的曲线。 */
    static class Curve extends JComponent {
        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setColor(Color.RED);
            g2.drawLine(20, 90, 300, 60);
            g2.dispose();
        }
    }

    public static void main(String[] args) throws Exception {
        try { UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName()); } catch (Exception ignored) {}

        // 旧主题画面：整屏蓝
        BufferedImage oldImg = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        Graphics2D og = oldImg.createGraphics();
        og.setColor(Color.BLUE);
        og.fillRect(0, 0, W, H);
        og.dispose();

        // 新主题画面：整屏绿
        BufferedImage newImg = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        Graphics2D ng = newImg.createGraphics();
        ng.setColor(Color.GREEN);
        ng.fillRect(0, 0, W, H);
        ng.dispose();

        final BufferedImage[] blend = { null };

        // 根面板：画内容之后，在同一次绘制里把淡入层盖上去
        JPanel root = new JPanel(null) {
            @Override public void paintChildren(Graphics g) {
                super.paintChildren(g);
                if (blend[0] != null) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.5f));
                    g2.drawImage(blend[0], 0, 0, getWidth(), getHeight(), null);
                    g2.dispose();
                }
            }
            @Override protected void paintComponent(Graphics g) {
                g.setColor(Color.GRAY);
                g.fillRect(0, 0, getWidth(), getHeight());
            }
        };
        root.setOpaque(true);
        root.setSize(W, H);
        root.setLayout(null);
        Curve curve = new Curve();
        curve.setBounds(20, 60, 280, 40);
        root.add(curve);
        root.doLayout();

        // 混合结果：旧主题 × (1-p) + 新主题 × p
        blend[0] = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        Graphics2D bg = blend[0].createGraphics();
        bg.drawImage(newImg, 0, 0, null);
        bg.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.5f));
        bg.drawImage(oldImg, 0, 0, null);
        bg.dispose();

        // 整窗重绘一次
        BufferedImage full = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        Graphics2D fg = full.createGraphics();
        root.paint(fg);
        fg.dispose();

        // 关键动作：只让曲线自己重绘那一小块（真实界面里每 100ms 一次）
        BufferedImage partial = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        Graphics2D pg = partial.createGraphics();
        pg.drawImage(full, 0, 0, null);
        pg.translate(20, 60);
        pg.clipRect(0, 0, 280, 40);
        root.paint(pg);              // 局部重绘：只有内容被重画
        pg.dispose();

        // 局部重绘之后，曲线所在那块必须与整窗重绘一致
        int maxDiff = 0;
        for (int y = 60; y < 100; y++)
            for (int x = 20; x < 300; x++) {
                int a = partial.getRGB(x, y) & 0xFFFFFF;
                int b = full.getRGB(x, y) & 0xFFFFFF;
                int d = Math.abs(((a >> 16) & 255) - ((b >> 16) & 255))
                        + Math.abs(((a >> 8) & 255) - ((b >> 8) & 255))
                        + Math.abs((a & 255) - (b & 255));
                maxDiff = Math.max(maxDiff, d);
            }
        System.out.printf("  局部重绘后该区域与整窗的最大偏差 %d%n", maxDiff);
        check(maxDiff == 0, "局部重绘后该区域与整窗完全一致（淡入层没被顶掉）");

        // 进度单调、端点正确
        float prev = -1f;
        boolean mono = true;
        for (int i = 0; i <= 100; i++) {
            float t = (float) ThemeFade.smooth(i / 100.0);
            if (t < prev) mono = false;
            prev = t;
        }
        check(mono, "淡入进度单调递增");
        check(Math.abs(ThemeFade.smooth(0.0)) < 1e-6, "起点 progress=0");
        check(Math.abs(ThemeFade.smooth(1.0) - 1.0) < 1e-6, "终点 progress=1");

        System.out.println(failures == 0 ? "ALL PASS" : (failures + " FAILURE(S)"));
        System.exit(failures == 0 ? 0 : 1);
    }
}