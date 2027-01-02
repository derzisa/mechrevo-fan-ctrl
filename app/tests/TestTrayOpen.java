import java.awt.*;
import java.awt.event.MouseEvent;
import javax.swing.JPanel;

/**
 * 托盘图标「打开主界面」手势的回归测试。
 *
 * 坑在这儿：AWT 的托盘双击**不可靠** —— 只挂 ActionListener 的话，
 * 在有的 Windows 上双击根本没有反应（实测就是双击打不开）。
 * 所以左键点击必须由鼠标事件自己认，不能指望 ActionListener。
 */
public class TestTrayOpen {

    private static int failures = 0;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "PASS  " : "FAIL  ") + what);
        if (!ok) failures++;
    }

    /** 造一个鼠标事件。 */
    private static MouseEvent ev(int clickCount, int button, boolean popup) {
        return new MouseEvent(new JPanel(), MouseEvent.MOUSE_CLICKED,
                System.currentTimeMillis(), 0, 5, 5, clickCount, popup, button);
    }

    public static void main(String[] args) {
        check(TrayMenu.isOpenGesture(ev(1, MouseEvent.BUTTON1, false)),
                "左键单击算「打开主界面」");
        check(TrayMenu.isOpenGesture(ev(2, MouseEvent.BUTTON1, false)),
                "左键双击算「打开主界面」");
        check(!TrayMenu.isOpenGesture(ev(1, MouseEvent.BUTTON3, false)),
                "右键单击不算（右键是弹菜单）");
        check(!TrayMenu.isOpenGesture(ev(2, MouseEvent.BUTTON3, false)),
                "右键双击不算");
        check(!TrayMenu.isOpenGesture(ev(1, MouseEvent.BUTTON2, false)),
                "中键不算");
        check(!TrayMenu.isOpenGesture(ev(2, MouseEvent.BUTTON1, true)),
                "弹出菜单触发的那一下不算");
        check(TrayMenu.isOpenGesture(new MouseEvent(new JPanel(), MouseEvent.MOUSE_CLICKED,
                        System.currentTimeMillis(), 0, 5, 5, 2, false, MouseEvent.NOBUTTON)),
                "按钮未知的双击也算（有些平台不填按钮号）");

        System.out.println(failures == 0 ? "ALL PASS" : (failures + " FAILURE(S)"));
        System.exit(failures == 0 ? 0 : 1);
    }
}
