import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;

/**
 * 无边框窗口的手势：拖动 + 缩放。
 *
 * 无边框窗口没有系统自带的缩放边框，顶部也只有标题栏那一小块能拖 ——
 * 点在窗口最上沿或左右边缘都拖不动。这里自己实现：
 *   - 顶部一条带（以及标题栏空白处）可以拖动窗口
 *   - 四边与四角可以缩放窗口
 */
public class WindowGestures {

    private static final int EDGE = 6;      // 边缘感应宽度
    private static final int TOP_BAND = 22; // 顶部可拖动带的高度

    private enum Mode { NONE, DRAG, NW, NE, SE, SW, W, E, N, S }

    private final JFrame frame;
    private Mode mode = Mode.NONE;
    private java.awt.Point start;
    private Rectangle startBounds;

    public WindowGestures(JFrame frame) {
        this.frame = frame;
    }

    /** 装到某个组件上（组件自身的像素区域才归它管，按钮等子组件会先吃掉事件）。 */
    public void install(Component c) {
        c.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) {
                mode = zoneAt(e);
                if (mode == Mode.NONE) return;
                start = e.getLocationOnScreen();
                startBounds = frame.getBounds();
                c.setCursor(cursorFor(mode));
                e.consume();
            }
            @Override public void mouseExited(MouseEvent e) {
                if (mode == Mode.NONE) c.setCursor(Cursor.getDefaultCursor());
            }
        });
        c.addMouseMotionListener(new MouseMotionAdapter() {
            @Override public void mouseMoved(MouseEvent e) {
                if (mode != Mode.NONE) return;
                Mode z = zoneAt(e);
                c.setCursor(z == Mode.NONE ? Cursor.getDefaultCursor() : cursorFor(z));
            }
            @Override public void mouseDragged(MouseEvent e) {
                if (mode == Mode.NONE) return;
                int dx = e.getXOnScreen() - start.x;
                int dy = e.getYOnScreen() - start.y;
                apply(mode, dx, dy);
                e.consume();
            }
        });
    }

    /** 判断事件落在窗口的哪个区域（坐标换算到窗口自身）。 */
    private Mode zoneAt(MouseEvent e) {
        int x = e.getXOnScreen() - frame.getX();
        int y = e.getYOnScreen() - frame.getY();
        int w = frame.getWidth(), h = frame.getHeight();
        boolean left = x <= EDGE, right = x >= w - EDGE;
        boolean top = y <= EDGE, bottom = y >= h - EDGE;
        if (top && left) return Mode.NW;
        if (top && right) return Mode.NE;
        if (bottom && right) return Mode.SE;
        if (bottom && left) return Mode.SW;
        if (left) return Mode.W;
        if (right) return Mode.E;
        if (bottom) return Mode.S;
        if (y <= TOP_BAND) return Mode.DRAG;
        return Mode.NONE;
    }

    private void apply(Mode m, int dx, int dy) {
        Rectangle b = new Rectangle(startBounds);
        switch (m) {
            case DRAG: b.x += dx; b.y += dy; break;
            case NW: b.x += dx; b.y += dy; b.width -= dx; b.height -= dy; break;
            case NE: b.y += dy; b.width += dx; b.height -= dy; break;
            case SW: b.x += dx; b.width -= dx; b.height += dy; break;
            case SE: b.width += dx; b.height += dy; break;
            case W:  b.x += dx; b.width -= dx; break;
            case E:  b.width += dx; break;
            case N:  b.y += dy; b.height -= dy; break;
            case S:  b.height += dy; break;
            default: return;
        }
        // 不允许缩到比最小尺寸还小
        Dimension min = frame.getMinimumSize();
        if (b.width < min.width) {
            if (m == Mode.W || m == Mode.NW || m == Mode.SW) b.x -= (min.width - b.width);
            b.width = min.width;
        }
        if (b.height < min.height) {
            if (m == Mode.N || m == Mode.NW || m == Mode.NE) b.y -= (min.height - b.height);
            b.height = min.height;
        }
        frame.setBounds(b);
    }

    private static Cursor cursorFor(Mode m) {
        switch (m) {
            case NW: case SE: return Cursor.getPredefinedCursor(Cursor.NW_RESIZE_CURSOR);
            case NE: case SW: return Cursor.getPredefinedCursor(Cursor.NE_RESIZE_CURSOR);
            case W:  return Cursor.getPredefinedCursor(Cursor.W_RESIZE_CURSOR);
            case E:  return Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR);
            case N:  return Cursor.getPredefinedCursor(Cursor.N_RESIZE_CURSOR);
            case S:  return Cursor.getPredefinedCursor(Cursor.S_RESIZE_CURSOR);
            default: return Cursor.getDefaultCursor();
        }
    }
}
