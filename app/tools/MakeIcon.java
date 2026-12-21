import java.awt.Color;
import java.nio.file.Paths;

/**
 * 生成 jpackage 用的应用图标 .ico。
 *
 * 用法：java app/tools/MakeIcon.java app/packaging/MechrevoFanControl.ico
 */
public class MakeIcon {
    public static void main(String[] args) throws Exception {
        String out = args.length > 0 ? args[0] : "app/packaging/MechrevoFanControl.ico";
        // 品牌红 + 中性灰外圈：深色浅色任务栏上都能看清
        FanGlyph.writeIco(Paths.get(out), new int[]{16, 24, 32, 48, 64, 128, 256}, new Color(0xFF6B5E));
    }
}
