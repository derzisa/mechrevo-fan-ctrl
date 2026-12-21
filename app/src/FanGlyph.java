import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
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
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        double c = size / 2.0;

        // 三个叶片：长轴沿半径方向的椭圆，绕中心均分 120°
        // 小尺寸（托盘 16px）用更粗的比例：细叶片在小格子里会糊成一团
        boolean bold = size <= 24;
        double bladeW = size * (bold ? 0.215 : 0.175);   // 切向宽度
        double bladeH = size * (bold ? 0.300 : 0.285);   // 径向长度
        double bladeR = size * (bold ? 0.175 : 0.185);   // 叶片中心到轴心的距离
        g.setColor(color);
        for (int i = 0; i < 3; i++) {
            // 用独立变换旋转，不能直接 g.rotate —— 那样会累积，第二、三个叶片会叠到第一个上
            java.awt.geom.AffineTransform t = new java.awt.geom.AffineTransform();
            t.rotate(Math.toRadians(i * 120.0), c, c);
            Shape b = t.createTransformedShape(
                    new Ellipse2D.Double(c - bladeW / 2, c - bladeR - bladeH / 2, bladeW, bladeH));
            g.fill(b);
        }

        // 轮毂
        double hub = size * (bold ? 0.170 : 0.150);
        g.fill(new Ellipse2D.Double(c - hub / 2, c - hub / 2, hub, hub));

        // 外圈：只在较大尺寸画
        if (ring) {
            double ringD = size * 0.98;
            g.setStroke(new BasicStroke(Math.max(1f, (float) (size * 0.040))));
            g.draw(new Ellipse2D.Double(c - ringD / 2, c - ringD / 2, ringD, ringD));
        }
        g.dispose();
        return img;
    }

    /** 托盘用的小尺寸图标：16px 下不画外圈。 */
    public static BufferedImage tray(int size, Color color) {
        return fan(size, color, false);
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
