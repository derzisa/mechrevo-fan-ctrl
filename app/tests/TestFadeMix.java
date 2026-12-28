import java.awt.*;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import javax.swing.UIManager;

/**
 * 淡入混合的回归测试。
 *
 * ThemeFade 为了绕开 Java2D 带 alpha 的 drawImage（软件逐像素合成，慢 24 倍），
 * 自己按 int[] 手写混合。代价是两条代码路径可能算出不一样的颜色 ——
 * 这里保证它们一致（只允许 1 级取整误差）。
 */
public class TestFadeMix {

    private static final int W = 320, H = 200;

    private static int failures = 0;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "PASS  " : "FAIL  ") + what);
        if (!ok) failures++;
    }

    private static int[] pixels(BufferedImage img) {
        return ((DataBufferInt) img.getRaster().getDataBuffer()).getData();
    }

    public static void main(String[] args) throws Exception {
        try { UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName()); } catch (Exception ignored) {}

        int worstAll = 0;
        for (int round = 0; round < 20; round++) {
            BufferedImage oldImg = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
            BufferedImage newImg = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
            int r = (round * 37) & 255, g = (round * 91) & 255, b = (round * 53) & 255;
            Graphics2D go = oldImg.createGraphics();
            go.setColor(new Color(r, g, b)); go.fillRect(0, 0, W, H); go.dispose();
            Graphics2D gn = newImg.createGraphics();
            gn.setColor(new Color(255 - r, 255 - g, (b + 90) & 255)); gn.fillRect(0, 0, W, H); gn.dispose();

            float k = (round % 7) / 7f;          // 旧主题的占比

            // Java2D 的结果
            BufferedImage viaG = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
            Graphics2D gg = viaG.createGraphics();
            gg.drawImage(newImg, 0, 0, null);
            gg.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, k));
            gg.drawImage(oldImg, 0, 0, null);
            gg.dispose();

            // 手写的结果（和 ThemeFade.updateBlend 同样的公式）
            BufferedImage viaM = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
            int[] a = pixels(oldImg), b2 = pixels(newImg), o = pixels(viaM);
            int fk = (int) (k * 255f + 0.5f);
            for (int i = 0; i < o.length; i++) {
                int av = a[i], bv = b2[i];
                int ar = (av >> 16) & 255, ag = (av >> 8) & 255, ab = av & 255;
                int br = (bv >> 16) & 255, bg = (bv >> 8) & 255, bb = bv & 255;
                int rr = (br * 255 + (ar - br) * fk) / 255 & 255;
                int gg2 = (bg * 255 + (ag - bg) * fk) / 255 & 255;
                int bl = (bb * 255 + (ab - bb) * fk) / 255 & 255;
                o[i] = (rr << 16) | (gg2 << 8) | bl;
            }

            int[] gArr = pixels(viaG);
            for (int i = 0; i < o.length; i++)
                for (int c = 0; c < 3; c++) {
                    int sh = 16 - c * 8;
                    int x = (gArr[i] >> sh) & 255, y = (o[i] >> sh) & 255;
                    worstAll = Math.max(worstAll, Math.abs(x - y));
                }
        }
        check(worstAll <= 1, "手写混合与 Java2D 一致（20 轮最大偏差 " + worstAll + "，允许 1 级取整误差）");

        System.out.println(failures == 0 ? "ALL PASS" : (failures + " FAILURE(S)"));
        System.exit(failures == 0 ? 0 : 1);
    }
}