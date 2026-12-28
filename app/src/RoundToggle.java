import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Ellipse2D;
import java.awt.image.BufferedImage;

/**
 * 强冷开关：一个圆形玻璃按钮。
 *
 * 开与关之间是**过渡**而不是瞬切：anim 在 0（关）与 1（开）之间缓动，
 * 圆盘颜色、图标颜色、两行提示文字都按 anim 插值。
 *
 * 圆盘主体（渐变 + 图标 + 文字）缓存成位图，状态没变时只 blit。
 */
public class RoundToggle extends JButton {

    private final Theme theme;
    private boolean on = false;        // 目标状态
    private double anim = 0;          // 0=关 1=开，缓动插值
    private boolean hover = false;
    private boolean pressed = false;
    /**
     * 呼吸辉光的相位原点。
     *
     * 相位**直接由时钟算出来**，不靠每次 tick 累加。
     * 累加的话，一旦有一阵子没人调 tick（按需调度下很常见），
     * 相位就落后了 —— 后面算出的「下一帧时刻」也跟着错，
     * 呼吸会直接停住。
     */
    private long phaseBaseMs;
    private static final double PULSE_SPEED = 1.2;   // 弧度/秒（0.06/帧 @20fps）
    /**
     * 辉光半径的量化步长（像素）。
     *
     * 呼吸辉光每帧只挪动约 0.44 像素（半径每秒才变约 3 像素），
     * 画在屏幕上看不出区别，却要为此整块重画一次 —— 实测这一项就占掉
     * 空闲 EDT CPU 的 0.62 个百分点（一多半）。
     *
     * 所以半径量化到整像素：**跨过整像素才重画**。
     * 重画次数从每秒 9.2 次降到约 3 次，肉眼看不出差别。
     */
    private static final double GLOW_STEP = 1.0;
    /** 上一次**画在屏幕上**的辉光半径指纹；变了才需要重画。 */
    private int lastGlowKey = -1;
    private BufferedImage body;
    private int bodyW = 0, bodyH = 0;
    /**
     * 圆盘图层：形状固定（只随尺寸变），画一次就够。
     *
     * 过渡时每一帧都要重建按钮主体，原来每帧重画一遍圆盘 + 径向渐变，
     * 光这两项就 0.66ms（实测）。缓存成图层后每帧只是贴两张图。
     */
    private BufferedImage discLayer, gradLayer;
    private int layerW = -1, layerH = -1;
    /** 提示文字的字号是固定的，不用每帧 new Font。 */
    private static final Font F_LABEL = new Font(UiFonts.UI, Font.BOLD, 22);
    private static final Font F_TIP = new Font(UiFonts.UI, Font.PLAIN, 12);
    private boolean bodyOn = false, bodyHover = false, bodyPressed = false;
    private double bodyAnim = -1;

    public RoundToggle(Theme theme) {
        this.theme = theme;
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
        // 相位的原点：不给初值的话，第一个 tick 会把「距纪元多少秒」
        // 当成时间步长用，相位直接飙到 21 亿弧度。
        phaseBaseMs = System.currentTimeMillis();
        addMouseListener(new MouseAdapter() {
            @Override public void mouseEntered(MouseEvent e) { hover = true;  repaint(); }
            @Override public void mouseExited (MouseEvent e) { hover = false; repaint(); }
            @Override public void mousePressed(MouseEvent e) { pressed = true;  repaint(); }
            @Override public void mouseReleased(MouseEvent e){ pressed = false; repaint(); }
        });
    }

    public void setOn(boolean v) {
        if (v != on) { on = v; repaint(); }
    }

    /** 呼吸辉光 + 开关过渡。返回是否还需要继续动。 */
    public boolean tick() {
        boolean moving = false;
        double target = on ? 1.0 : 0.0;
        if (Math.abs(anim - target) > 0.002) {
            anim += (target - anim) * 0.22;
            moving = true;
        } else if (anim != target) {
            anim = target;
            moving = true;
        }
        // 呼吸辉光只在「开着」时才走。
        // 关着的时候辉光根本不画（anim=0），却还在每帧推进相位并重绘 ——
        // 画出来的东西一模一样，纯属白烧 CPU。
        //
        // 相位按**真实时间**推进（不是按帧数），
        // 这样呼吸速度与定时器快慢无关：
        // 辉光半径 60px，强度每步只变 0.003 —— 20fps 下才动 0.18px，
        // 肉眼根本看不出来，却一直在占着 CPU。
        if (anim > 0.002) {
            // 只有半径在动，而且很慢。量化到整像素后，
            // 半径没跨过整像素就说明画出来一模一样 —— 不重画。
            int key = glowKey();
            if (key != lastGlowKey) moving = true;
        } else {
            lastGlowKey = -1;        // 复位：下次点亮时要重新画
        }
        if (moving) repaint();
        return moving;
    }

    // 只画自己，不走 LAF 的按钮绘制（否则悬停时会留下一个方框残影）
    @Override public void paint(Graphics g) { paintComponent(g); }

    /** 实际绘制次数（测量用）。 */
    static int paintCount;

    @Override protected void paintComponent(Graphics g) {
        paintCount++;
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int w = getWidth(), h = getHeight();
        int size = Math.min(w, h) - 10;
        double cx = w / 2.0, cy = h / 2.0;
        double r = size / 2.0;

        // 呼吸辉光：只画几圈描边；强度跟着开关过渡走，半径跟着呼吸相位走
        if (anim > 0.01) {
            double phase = phaseAt(System.currentTimeMillis());
            BufferedImage glow = glowImage(w, h, phase);
            if (glow != null) g2.drawImage(glow, 0, 0, null);
            lastGlowKey = glowKey();     // 记下屏幕上的样子
        }

        // 主体（圆盘渐变 + 图子 + 文字）缓存成位图
        ensureBody(w, h);
        if (body != null) g2.drawImage(body, 0, 0, null);
        g2.dispose();
    }

    /**
     * 第 i 圈辉光的半径（已量化到整像素）。
     *
     * 量化后相邻两次重画的半径最多差 1 像素：辉光是半透明的柔光圈，
     * 1 像素的台阶肉眼看不出来，但能把重画次数从每秒 9.2 次压到约 3 次。
     */
    private double glowRadius(int i) {
        return glowRadiusAt(phaseAt(System.currentTimeMillis()), i);
    }

    /** 指定相位下的第 i 圈半径（已量化到整像素）。 */
    private double glowRadiusAt(double ph, int i) {
        double r = (Math.min(getWidth(), getHeight()) - 10) / 2.0;
        double pulse = 1.0 + 0.05 * Math.sin(ph);
        double rr = (r + 6) * pulse + i * 4;
        return Math.round(rr / GLOW_STEP) * GLOW_STEP;
    }

    /**
     * 三圈半径的指纹。
     *
     * 三个半径都没变，就说明这一帧画出来的像素和上一帧完全一样 ——
     * 那就不该重画。
     */
    private int glowKey() {
        return glowKeyAt(phaseAt(System.currentTimeMillis()));
    }

    /** 当前相位（弧度）：由时钟直接算，始终在 [0, 2π)。 */
    private double phaseAt(long now) {
        return ((now - phaseBaseMs) * PULSE_SPEED / 1000.0) % (Math.PI * 2);
    }

    /** 指定相位下的辉光指纹。 */
    private int glowKeyAt(double ph) {
        int r1 = (int) Math.round(glowRadiusAt(ph, 1));
        int r2 = (int) Math.round(glowRadiusAt(ph, 2));
        int r3 = (int) Math.round(glowRadiusAt(ph, 3));
        return r1 + 100 * r2 + 10000 * r3;
    }

    /**
     * 下一帧什么时候要。
     *
     * 呼吸辉光的半径一直在慢慢挪，挪够一个像素才值得重画
     * （不然画出来和上一帧一模一样）。所以下一帧的时刻 =
     * 「半径下一次跨过整像素」的时刻。
     *
     * 没法解方程，就往前扫相位找 —— 相位步长 0.01 弧度（8.3ms），
     * 一般扫几十步就找到了。
     */
    public long nextFrameAt(long now) {
        if (!isShowing()) return Long.MAX_VALUE;
        double target = on ? 1.0 : 0.0;
        // 开关过渡进行中：得连续给帧，anim 才会推进。
        // 每帧走 22%，20 帧走完 —— 50ms 一帧，整段约 1 秒。
        if (anim != target) return now + 50;
        if (anim <= 0.002) return Long.MAX_VALUE;   // 完全关着：不呼吸，不要帧
        // 下一个「半径跨过整像素」的**绝对时刻**。
        //
        // 必须算绝对时刻：相对估计（"还有 333ms"）每帧都重算，
        // 永远落在将来，唤醒就永远等不到它 —— 呼吸会直接停住。
        double elapsed = (now - phaseBaseMs) * PULSE_SPEED / 1000.0;   // 绝对相位（未取模）
        double a = elapsed % (Math.PI * 2);       // 本周期内的相位
        double cycle = elapsed - a;              // 本周期起点（绝对相位）
        int key0 = glowKeyAt(a);
        // 扫描时不取模：sin 是周期函数，超出一个周期也照样算得对，
        // 而取模会在周期边界上差一整个周期 —— 算出来的时刻落到过去，
        // 调度器就会以最小间隔自旋（实测唤醒 125 次/秒，比原来还费）。
        for (int i = 1; i <= 630; i++) {          // 一个周期足够
            double p = a + i * 0.01;
            if (glowKeyAt(p) != key0) {
                double absPhase = cycle + p;
                return phaseBaseMs + (long) (absPhase * 1000.0 / PULSE_SPEED);
            }
        }
        return now + 300;
    }

    /**
     * 辉光环的位图缓存。
     *
     * 三圈抗锯齿描边是按钮绘制里最贵的一步（0.29ms，占 81%）。
     * 而半径是量化到整像素的 —— 一个呼吸周期里就那么十来个取值，
     * 强度在稳态下也是固定的。所以画一次缓存起来，之后只是贴图。
     *
     * 稳态（不切换开关）命中率极高；切换时强度也变，缓存会多存几份。
     */
    private final java.util.Map<Long, BufferedImage> glowCache = new java.util.LinkedHashMap<>(
            16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<Long, BufferedImage> eldest) {
            return size() > 16;
        }
    };

    /** 按当前相位取辉光位图（缓存命中就直接贴）。 */
    private BufferedImage glowImage(int w, int h, double phase) {
        int r1 = (int) Math.round(glowRadiusAt(phase, 1));
        int r2 = (int) Math.round(glowRadiusAt(phase, 2));
        int r3 = (int) Math.round(glowRadiusAt(phase, 3));
        int a1 = (int) ((22 - 5) * anim);
        int a2 = (int) ((22 - 10) * anim);
        int a3 = (int) ((22 - 15) * anim);
        long key = ((long) r1 << 40) | ((long) r2 << 30) | ((long) r3 << 20)
                | ((long) a1 << 10) | a2;
        BufferedImage img = glowCache.get(key);
        if (img != null && img.getWidth() == w && img.getHeight() == h) return img;

        img = new BufferedImage(Math.max(1, w), Math.max(1, h), BufferedImage.TYPE_INT_ARGB);
        Graphics2D gi = img.createGraphics();
        gi.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        gi.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        gi.setStroke(new BasicStroke(2.4f));
        double cx = w / 2.0, cy = h / 2.0;
        int[] radii = {r1, r2, r3};
        int[] alphas = {a1, a2, a3};
        for (int i = 0; i < 3; i++) {
            if (alphas[i] <= 0) continue;
            gi.setColor(new Color(theme.hot.getRed(), theme.hot.getGreen(), theme.hot.getBlue(), alphas[i]));
            double rr = radii[i];
            gi.draw(new Ellipse2D.Double(cx - rr, cy - rr, rr * 2, rr * 2));
        }
        gi.dispose();
        glowCache.put(key, img);
        return img;
    }

    /**
     * 圆盘与径向渐变两个静态图层。
     *
     * 这两样东西的形状只跟按钮尺寸有关，跟主题无关（每个按钮实例一个），
     * 所以画一次就够，之后每帧只是贴图。
     */
    private void ensureLayers(int w, int h) {
        if (discLayer != null && layerW == w && layerH == h) return;
        double cx = w / 2.0, cy = h / 2.0;
        double r = (Math.min(w, h) - 10) / 2.0;

        BufferedImage d = new BufferedImage(Math.max(1, w), Math.max(1, h), BufferedImage.TYPE_INT_ARGB);
        Graphics2D gd = d.createGraphics();
        gd.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        Glass.paintDisc(gd, cx, cy, r, new Color(255, 255, 255), false, theme);
        gd.dispose();
        discLayer = d;

        BufferedImage gr = new BufferedImage(Math.max(1, w), Math.max(1, h), BufferedImage.TYPE_INT_ARGB);
        Graphics2D gg = gr.createGraphics();
        gg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        gg.setPaint(new RadialGradientPaint(
                (float) (cx - r * 0.25), (float) (cy - r * 0.3), (float) (r * 1.5),
                new float[]{0f, 1f}, new Color[]{new Color(0xFF, 0x8A, 0x78), theme.hotDark}));
        gg.fill(new Ellipse2D.Double(cx - r, cy - r, r * 2, r * 2));
        gg.dispose();
        gradLayer = gr;

        layerW = w; layerH = h;
    }

    /** 按钮主体位图缓存。状态、悬停、过渡进度或尺寸变了才重画。 */
    private void ensureBody(int w, int h) {
        if (body != null && bodyW == w && bodyH == h
                && bodyOn == on && bodyHover == hover && bodyPressed == pressed
                && Math.abs(bodyAnim - anim) < 0.002) return;
        ensureLayers(w, h);
        BufferedImage img = new BufferedImage(
                Math.max(1, w), Math.max(1, h), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = img.createGraphics();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int size = Math.min(w, h) - 10;
        double cx = w / 2.0, cy = h / 2.0;
        double r = size / 2.0;

        // 1)「关」的圆盘（静态图层，直接贴）
        g2.drawImage(discLayer, 0, 0, null);
        if (pressed || hover) {
            g2.setColor(new Color(255, 255, 255, pressed ? 26 : 16));
            g2.fill(new Ellipse2D.Double(cx - r, cy - r, r * 2, r * 2));
        }

        // 2)「开」的圆盘按过渡进度叠上去，颜色自然插值
        //    （同一个圆盘再来一遍 + 径向渐变，两张都是缓存好的图层）
        if (anim > 0.002) {
            Graphics2D g3 = (Graphics2D) g2.create();
            g3.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) anim));
            g3.drawImage(discLayer, 0, 0, null);
            g3.drawImage(gradLayer, 0, 0, null);
            g3.dispose();
        }

        // 3) 图标颜色也跟着过渡
        int iconSize = 52;
        Color iconColor = Glass.mix(theme.fg, new Color(0xFF, 0xF0, 0xEC), (float) anim);
        g2.drawImage(FanGlyph.fan(iconSize, iconColor, false),
                (int) (cx - iconSize / 2), (int) (cy - iconSize / 2 - 16), null);

        // 4) 两行提示文字交叉淡入
        g2.setFont(F_LABEL);
        g2.setColor(Glass.mix(theme.fg, Color.WHITE, (float) anim));
        FontMetrics fm = g2.getFontMetrics();
        g2.drawString("强冷", (int) (cx - fm.stringWidth("强冷") / 2f), (int) (cy + 22));

        g2.setFont(F_TIP);
        String tipOff = "点击开启";
        String tipOn = "运行中 · 点击关闭";
        fm = g2.getFontMetrics();
        int wOff = fm.stringWidth(tipOff);
        int wOn = fm.stringWidth(tipOn);
        g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) (1 - anim)));
        g2.setColor(theme.dim);
        g2.drawString(tipOff, (int) (cx - wOff / 2f), (int) (cy + 44));
        g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) anim));
        g2.setColor(new Color(255, 255, 255, 220));
        g2.drawString(tipOn, (int) (cx - wOn / 2f), (int) (cy + 44));
        g2.setComposite(AlphaComposite.SrcOver);
        g2.dispose();

        body = img; bodyW = w; bodyH = h;
        bodyOn = on; bodyHover = hover; bodyPressed = pressed; bodyAnim = anim;
    }
}
