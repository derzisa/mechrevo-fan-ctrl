import java.awt.Font;

/**
 * 界面字体（设计令牌）。
 *
 * 深浅两套主题共用同一套字体，只有颜色不同 —— 所以字体不属于 Theme，
 * 单独放在这里，各个自绘控件直接引用。
 */
public final class UiFonts {

    private UiFonts() {}

    public static final String UI = "Microsoft YaHei UI";
    public static final Font TITLE = new Font(UI, Font.BOLD, 15);
    public static final Font BODY  = new Font(UI, Font.PLAIN, 13);
    public static final Font SMALL = new Font(UI, Font.PLAIN, 12);
    public static final Font BOLD  = new Font(UI, Font.BOLD, 13);
    /** 大数字用等宽，数字变化时不会左右跳。 */
    public static final Font BIG   = new Font("Consolas", Font.BOLD, 36);
    public static final Font MED   = new Font("Consolas", Font.BOLD, 20);
    public static final Font MINI  = new Font("Consolas", Font.PLAIN, 13);
    /** 百分号等单位：比大数字低一级，与数字基线对齐。 */
    public static final Font UNIT  = new Font("Consolas", Font.BOLD, 20);
    /** 指标数字（温度 / 占用）：比正文大一号，含 ° 和中文时不缺字形。 */
    public static final Font STAT  = new Font(UI, Font.BOLD, 19);
    /** 说明行（比正文略大）。 */
    public static final Font MEDIUM = new Font(UI, Font.PLAIN, 15);
}
