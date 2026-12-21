import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;

/**
 * 风扇图形的唯一来源。
 *
 * 窗口/任务栏图标、托盘图标、.ico 安装图标全部从这里出，
 * 避免同一个图形在几处各画各的、越改越不像。
 *
 * 设计要点：三个绕轴心均分的叶片 + 中心轮毂 +（大尺寸时）外圈。
 * 小尺寸（16px 托盘）不画外圈 —— 16px 下外圈会糊成一团灰饼。
 */
public final class FanGlyph {

    private FanGlyph() {}

    /**
     * 画一个风扇图标。
     *
     * @param size  边长（像素）
     * @param color 叶片与轮毂颜色
     * @param ring  是否画外圈（小尺寸建议 false）
     */
    public static BufferedImage fan(int size, Color color, boolean ring) {
        BufferedImage img = compatibleImage(size);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        double c = size / 2.0;

        // 外圈（风扇罩）。粗一点：细环在小尺寸下会被缩放吃掉，看起来像断了一圈。
        if (ring) {
            g.setColor(color);
            g.setStroke(new BasicStroke(Math.max(1.2f, (float) (size * 0.090f))));
            double rd = size * 0.84;
            g.draw(new Ellipse2D.Double(c - rd / 2, c - rd / 2, rd, rd));
        }

        // 三个弯曲叶片（水滴形，尖端朝外）
        g.setColor(color);
        for (int i = 0; i < 3; i++) {
            double a0 = Math.toRadians(i * 120.0 + 10.0);
            double a1 = a0 + Math.toRadians(58.0);
            g.fill(blade(c, c, size * 0.08, size * 0.37, a0, a1));
        }

        // 轮毂
        double hub = size * 0.22;
        g.fill(new Ellipse2D.Double(c - hub / 2, c - hub / 2, hub, hub));
        g.dispose();
        return img;
    }

    /**
     * 按当前显示设备的 DPI 创建图像。
     *
     * 关键：Windows 会按图像自带的 DPI 决定它在通知区域里画多大。
     * new BufferedImage(...) 的 DPI 是默认的 96，在这台 150%（144 DPI）的屏幕上，
     * 系统会把 24px 的图当成「96 DPI 的小图」再放大成 36px —— 细环被拉断，
     * 托盘图标看着就是缺了一截。这里用 createCompatibleImage 带上真实 DPI，
     * 系统就能按 1:1 绘制。
     */
    public static BufferedImage compatibleImage(int size) {
        try {
            java.awt.GraphicsConfiguration gc = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment()
                    .getDefaultScreenDevice().getDefaultConfiguration();
            BufferedImage img = gc.createCompatibleImage(size, size);
            Graphics2D g2 = img.createGraphics();
            g2.setComposite(java.awt.AlphaComposite.Clear);
            g2.fillRect(0, 0, size, size);
            g2.dispose();
            return img;
        } catch (Throwable t) {
            return new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        }
    }

    /**
     * 一片弯曲的风扇叶：根部窄、尖端收拢，中间外凸。
     * 椭圆叶片在 16px 下会糊成圆点，水滴形才有扇叶的方向感。
     */
    private static Shape blade(double cx, double cy, double r0, double r1, double a0, double a1) {
        double mx = (a0 + a1) / 2;
        Path2D.Double p = new Path2D.Double();
        p.moveTo(cx + r0 * Math.cos(a0), cy + r0 * Math.sin(a0));
        p.curveTo(cx + r1 * 0.60 * Math.cos(a0 + 0.25), cy + r1 * 0.60 * Math.sin(a0 + 0.25),
                  cx + r1 * 0.95 * Math.cos(mx), cy + r1 * 0.95 * Math.sin(mx),
                  cx + r1 * Math.cos(a1), cy + r1 * Math.sin(a1));
        p.curveTo(cx + r0 * 1.25 * Math.cos(a1 - 0.45), cy + r0 * 1.25 * Math.sin(a1 - 0.45),
                  cx + r0 * 1.15 * Math.cos(a0 + 0.45), cy + r0 * 1.15 * Math.sin(a0 + 0.45),
                  cx + r0 * Math.cos(a0), cy + r0 * Math.sin(a0));
        p.closePath();
        return p;
    }

    /** 托盘图标：带外圈，16px 下也能认出是风扇。 */
    public static BufferedImage tray(int size, Color color) {
        return fan(size, color, true);
    }

    /**
     * 打包成多尺寸 ICO。
     *
     * 条目用传统 BMP/DIB（BITMAPINFOHEADER + BGRA 像素 + AND 掩码），
     * 不用 PNG 压缩条目 —— jpackage 会重写 ico，它解析不了 PNG 条目。
     */
    public static byte[] ico(int[] sizes, Color color) throws IOException {
        List<byte[]> images = new ArrayList<>();
        for (int s : sizes) {
            images.add(bmpEntry(fan(s, color, s >= 24)));
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        w16(out, 0);                      // reserved
        w16(out, 1);                      // type = icon
        w16(out, images.size());          // count
        int offset = 6 + 16 * images.size();
        for (int i = 0; i < sizes.length; i++) {
            int s = sizes[i];
            out.write(s >= 256 ? 0 : s);  // width，0 表示 256
            out.write(s >= 256 ? 0 : s);  // height
            out.write(0);                 // 调色板数
            out.write(0);                 // reserved
            w16(out, 1);                  // color planes
            w16(out, 32);                 // bits per pixel
            w32(out, images.get(i).length);
            w32(out, offset);
            offset += images.get(i).length;
        }
        for (byte[] img : images) out.write(img, 0, img.length);
        return out.toByteArray();
    }

    // ICO / DIB 都是 Windows 结构，一律小端。
    // （DataOutputStream 是大端，用它写出来的文件头会被解析成 type=256、count 乱七八糟）
    private static void w16(ByteArrayOutputStream o, int v) {
        o.write(v & 0xFF);
        o.write((v >> 8) & 0xFF);
    }

    private static void w32(ByteArrayOutputStream o, int v) {
        o.write(v & 0xFF);
        o.write((v >> 8) & 0xFF);
        o.write((v >> 16) & 0xFF);
        o.write((v >>> 24) & 0xFF);
    }

    /** 单个 ICO 条目：BITMAPINFOHEADER + 自底向上的 BGRA 像素 + 1bpp AND 掩码。 */
    private static byte[] bmpEntry(BufferedImage img) {
        int w = img.getWidth(), h = img.getHeight();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        w32(bo, 40);              // biSize
        w32(bo, w);               // biWidth
        w32(bo, h * 2);           // biHeight：XOR 图 + AND 掩码
        w16(bo, 1);               // biPlanes
        w16(bo, 32);              // biBitCount
        w32(bo, 0);               // biCompression = BI_RGB
        w32(bo, w * h * 4);       // biSizeImage
        w32(bo, 0);               // biXPelsPerMeter
        w32(bo, 0);               // biYPelsPerMeter
        w32(bo, 0);               // biClrUsed
        w32(bo, 0);               // biClrImportant
        // 像素：自底向上，每像素 BGRA
        int[] row = new int[w];
        for (int y = h - 1; y >= 0; y--) {
            img.getRGB(0, y, w, 1, row, 0, w);
            for (int x = 0; x < w; x++) {
                int p = row[x];
                bo.write(p & 0xFF);          // B
                bo.write((p >> 8) & 0xFF);   // G
                bo.write((p >> 16) & 0xFF);  // R
                bo.write((p >>> 24) & 0xFF); // A
            }
        }
        // AND 掩码：每行 4 字节对齐，1 表示透明
        int stride = ((w + 31) / 32) * 4;
        byte[] mask = new byte[stride * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int a = (img.getRGB(x, y) >>> 24) & 0xFF;
                if (a == 0) {
                    int yy = h - 1 - y;
                    mask[yy * stride + (x / 8)] |= (byte) (0x80 >> (x % 8));
                }
            }
        }
        bo.write(mask, 0, mask.length);
        return bo.toByteArray();
    }

    /** 生成 ico 并写入文件，父目录不存在则创建。 */
    public static void writeIco(Path file, int[] sizes, Color color) throws IOException {
        byte[] data = ico(sizes, color);
        if (file.getParent() != null) Files.createDirectories(file.getParent());
        Files.write(file, data);
        System.out.println("图标已生成: " + file.toAbsolutePath() + " (" + data.length + " 字节)");
    }

    /** 供托盘/窗口图标使用的 16px 小图（带透明底）。 */
    public static java.awt.Image fanImage(int size, Color color, boolean ring) {
        return fan(size, color, ring);
    }

    /** 未使用的占位，保持 Area 导入被使用时的兼容性检查通过。 */
    static java.awt.Shape crescent(int size) {
        Area a = new Area(new Ellipse2D.Double(0, 0, size, size));
        a.subtract(new Area(new Ellipse2D.Double(size * 0.35, -size * 0.15, size * 0.9, size * 0.9)));
        return a;
    }
}
