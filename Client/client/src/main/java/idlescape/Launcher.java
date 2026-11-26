package idlescape;

import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JWindow;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Toolkit;
import java.io.File;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.concurrent.TimeUnit;

/**
 * One-click launcher: starts the game server in the background (no console window), shows a small splash while it
 * boots, then opens the game client in this same process. When the game window is closed the server is told to
 * save everything and stop. If a server is already running on this PC it is reused.
 *
 * Expected layout (working directory = Client/client):   ../../Server/server.jar
 */
public final class Launcher {
    private static final int PORT = 43595;

    public static void main(String[] args) throws Exception {
        File cwd = new File(System.getProperty("user.dir")).getCanonicalFile();
        File home = cwd.getParentFile().getParentFile();
        File serverDir = new File(home, "Server");
        File serverJar = new File(serverDir, "server.jar");

        JWindow splash = showSplash("Starting Idle Scape ...");
        Process server = null;
        try {
            if (!portOpen()) {
                if (!serverJar.exists()) {
                    fail(splash, "The game server was not found:\n" + serverJar);
                    return;
                }
                if (!new File(serverDir, "data/cache/main_file_cache.dat2").exists()) {
                    fail(splash, "The game files (Server/data/cache) are missing.\nCopy them in, then start again.");
                    return;
                }
                String exe = System.getProperty("os.name", "").toLowerCase().contains("win") ? "javaw.exe" : "java";
                File javaw = new File(new File(System.getProperty("java.home"), "bin"), exe);
                File logs = new File(serverDir, "logs");
                logs.mkdirs();
                ProcessBuilder pb = new ProcessBuilder(javaw.getPath(), "-XX:MaxRAMPercentage=60", "-Xms256m", "-jar", serverJar.getPath());
                pb.directory(serverDir);
                pb.redirectErrorStream(true);
                pb.redirectOutput(ProcessBuilder.Redirect.appendTo(new File(logs, "console.log")));
                server = pb.start();
                final Process sp = server;
                Runtime.getRuntime().addShutdownHook(new Thread(() -> stopServer(sp)));

                long end = System.currentTimeMillis() + 240_000;
                while (!portOpen()) {
                    if (!sp.isAlive()) { fail(splash, "The game server stopped while starting.\nSee Server/logs/console.log"); return; }
                    if (System.currentTimeMillis() > end) { fail(splash, "The game server took too long to start.\nSee Server/logs/console.log"); return; }
                    Thread.sleep(400);
                }
            }
        } catch (Exception e) {
            fail(splash, "Could not start the game server:\n" + e);
            return;
        }
        SwingUtilities.invokeLater(splash::dispose);
        rt4.client.main(new String[]{"1", "live", "english", "game0"});
    }

    private static boolean portOpen() {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", PORT), 300);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Ask the server to save everyone and quit (same as typing "stop" in its console); force-kill if it hangs. */
    private static void stopServer(Process p) {
        try {
            OutputStream o = p.getOutputStream();
            o.write("stop\n".getBytes());
            o.flush();
            if (!p.waitFor(25, TimeUnit.SECONDS)) p.destroy();
        } catch (Exception e) {
            p.destroy();
        }
    }

    private static JWindow showSplash(String text) {
        final JWindow[] w = new JWindow[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                JWindow win = new JWindow();
                JLabel l = new JLabel(text, SwingConstants.CENTER);
                l.setFont(new Font("Serif", Font.BOLD, 22));
                l.setForeground(new Color(0xFFD24A));
                l.setBorder(new EmptyBorder(26, 48, 26, 48));
                win.getContentPane().setBackground(new Color(0x2B2118));
                win.getContentPane().add(l);
                win.pack();
                Dimension s = Toolkit.getDefaultToolkit().getScreenSize();
                win.setLocation((s.width - win.getWidth()) / 2, (s.height - win.getHeight()) / 2);
                win.setAlwaysOnTop(true);
                win.setVisible(true);
                w[0] = win;
            });
        } catch (Exception ignored) { }
        return w[0];
    }

    private static void fail(JWindow splash, String message) {
        if (splash != null) splash.dispose();
        JOptionPane.showMessageDialog(null, message, "Idle Scape", JOptionPane.ERROR_MESSAGE);
        System.exit(1);
    }
}
