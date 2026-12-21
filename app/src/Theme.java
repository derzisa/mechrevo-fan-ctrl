import java.awt.Color;

/**
 * 一套配色 —— **不可变对象**。
 *
 * 以前配色是 FanControl 上的一堆 static 可变字段，外加一个全局 boolean
 * （Glass.dark），组件自己去读全局。后果：
 * - 组件不知道自己依赖哪套主题，只知道「当前全局是哪个」；
 * - 换主题时新旧组件会短暂并存，谁读到哪个值取决于时序，于是串色。
 *
 * 现在配色是一个对象，显式传下去 —— 组件只依赖传进来的东西。
 */
public final class Theme {

    public final boolean dark;

    public final Color bg;        // 窗口底色（渐变上端）
    public final Color bgTop;     // 背景渐变 · 上
    public final Color bgBot;     // 背景渐变 · 下
    public final Color panel;     // 面板底（日志区等实心面）
    public final Color line;      // 细边
    public final Color card;      // 卡片底色（与面板同族）
    public final Color fg;        // 主文字
    public final Color dim;       // 次文字
    public final Color subtle;    // 更弱的文字
    public final Color hot;       // 强调 / 强冷
    public final Color hotDark;   // 强调色的深色端
    public final Color ok;        // 成功
    public final Color warn;      // 警告
    public final Color info;      // 信息
    public final Color ctrl;      // 控件（复选框等）
    public final Color scroll;    // 滚动条底

    private Theme(boolean dark,
                  Color bgTop, Color bgBot, Color panel, Color line, Color card,
                  Color fg, Color dim, Color subtle,
                  Color hot, Color hotDark, Color ok, Color warn, Color info,
                  Color ctrl, Color scroll) {
        this.dark = dark;
        this.bgTop = bgTop;
        this.bgBot = bgBot;
        this.bg = bgTop;
        this.panel = panel;
        this.line = line;
        this.card = card;
        this.fg = fg;
        this.dim = dim;
        this.subtle = subtle;
        this.hot = hot;
        this.hotDark = hotDark;
        this.ok = ok;
        this.warn = warn;
        this.info = info;
        this.ctrl = ctrl;
        this.scroll = scroll;
    }

    public static final Theme DARK = new Theme(true,
            new Color(0x17, 0x17, 0x1E), new Color(0x0A, 0x0A, 0x0E),
            new Color(0x1A, 0x1A, 0x20), new Color(0x33, 0x33, 0x3D),
            new Color(0x1E, 0x1E, 0x27),
            new Color(0xF2, 0xF2, 0xF6), new Color(0x9B, 0x9B, 0xA8),
            new Color(0x6E, 0x6E, 0x7A),
            new Color(0xFF, 0x6B, 0x5E), new Color(0xC0, 0x39, 0x2B),
            new Color(0x35, 0xC0, 0x8E), new Color(0xE0, 0xA3, 0x3E),
            new Color(0x5B, 0x9B, 0xD5), new Color(0x7B, 0x8C, 0xFF),
            new Color(0x18, 0x18, 0x1E));

    public static final Theme LIGHT = new Theme(false,
            new Color(0xF1, 0xF4, 0xFA), new Color(0xDD, 0xE3, 0xEF),
            new Color(0xFF, 0xFF, 0xFF), new Color(0xE1, 0xE7, 0xF1),
            new Color(0xF5, 0xF8, 0xFD),
            new Color(0x14, 0x17, 0x1F), new Color(0x5C, 0x64, 0x74),
            new Color(0x97, 0x9F, 0xAF),
            new Color(0xE8, 0x45, 0x3F), new Color(0xC2, 0x34, 0x2C),
            new Color(0x11, 0x8C, 0x63), new Color(0xB8, 0x7A, 0x12),
            new Color(0x2C, 0x7B, 0xE5), new Color(0x3B, 0x5B, 0xD9),
            new Color(0xEF, 0xF2, 0xF8));

    public static Theme of(boolean dark) {
        return dark ? DARK : LIGHT;
    }
}
