import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * 单实例：桌面快捷方式被双击时不再多开一个进程。
 *
 * 判断「是不是已经有实例在跑」用**锁文件**：可靠，不受端口占用影响
 * （万一端口被别的程序占了，也不该让本程序起不来）。
 *
 * 已经在跑的话，通过本机回环端口把第二个实例的意图传过去，
 * 让已有窗口弹到前台，然后第二个实例自己退出。
 */
public class SingleInstance {

    private static FileChannel lockChannel;
    private static FileLock lock;

    /**
     * 尝试成为唯一实例。
     *
     * @param lockFile  锁文件路径
     * @param port      回环端口，用于通知已有实例
     * @param onActivate 已有实例被通知时要做的事（通常是把窗口叫到前台）
     * @return true = 我是唯一实例，继续启动；false = 已有实例在跑，已通知它了
     */
    public static boolean becomePrimary(Path lockFile, int port, Runnable onActivate) {
        FileChannel ch = null;
        FileLock lk = null;
        try {
            if (lockFile.getParent() != null) Files.createDirectories(lockFile.getParent());
            ch = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            lk = ch.tryLock();
        } catch (Exception e) {
            // 锁文件用不了：宁可多开一个，也不要让程序起不来
            try { if (ch != null) ch.close(); } catch (IOException ignored) {}
            return true;
        }
        if (lk == null) {
            try { ch.close(); } catch (IOException ignored) {}
            notifyExisting(port);
            return false;
        }
        lockChannel = ch;      // 持有引用，锁就不会被回收
        lock = lk;
        startWatcher(port, onActivate);
        return true;
    }

    /** 监听回环端口：有人来敲门就把窗口叫出来。 */
    private static void startWatcher(int port, Runnable onActivate) {
        Thread t = new Thread(() -> {
            try (ServerSocket server = new ServerSocket(port, 1, InetAddress.getLoopbackAddress())) {
                while (true) {
                    try (Socket s = server.accept()) {
                        s.getInputStream().read();      // 等对方发一个字节
                        onActivate.run();
                    } catch (IOException ignored) {
                        // 单个连接失败不影响继续监听
                    }
                }
            } catch (IOException ignored) {
                // 端口被别的程序占用：只是不能「把窗口叫出来」，单实例照样生效
            }
        }, "single-instance-watcher");
        t.setDaemon(true);
        t.start();
    }

    /** 通知已在跑的实例：把它的窗口叫到前台。 */
    private static void notifyExisting(int port) {
        try (Socket s = new Socket(InetAddress.getLoopbackAddress(), port)) {
            s.getOutputStream().write(1);
            s.getOutputStream().flush();
        } catch (IOException ignored) {
            // 通知不到就算了：已有实例照常运行，第二个实例安静退出
        }
    }
}
