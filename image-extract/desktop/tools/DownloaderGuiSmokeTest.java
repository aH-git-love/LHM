package com.fj.imgextract;

import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;

/** Renders only this application's windows; performs no network request. */
public final class DownloaderGuiSmokeTest {
    static JButton button(java.awt.Container root, String label) {
        for (Component c : root.getComponents()) {
            if (c instanceof JButton && ((JButton)c).getText().equals(label)) return (JButton)c;
            if (c instanceof java.awt.Container) { JButton found = button((java.awt.Container)c, label); if (found != null) return found; }
        }
        return null;
    }
    static void render(Window window, String path) throws Exception {
        BufferedImage image = new BufferedImage(window.getWidth(), window.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics(); window.paintAll(graphics); graphics.dispose();
        ImageIO.write(image, "png", new File(path));
    }
    public static void main(String[] args) throws Exception {
        final File temp = new File(System.getProperty("java.io.tmpdir"));
        System.setProperty("imgextract.home", temp.getAbsolutePath());
        DesktopGui.main(new String[0]);
        try {
            SwingUtilities.invokeAndWait(() -> {
                try {
                    JFrame main = null;
                    for (Frame f : Frame.getFrames()) if (f instanceof JFrame && f.isVisible()) main = (JFrame)f;
                    if (main == null) throw new AssertionError("main window absent");
                    JButton download = button(main, "下载"), advice = button(main, "包诊断");
                    if (download == null || advice == null) throw new AssertionError("new actions absent");
                    render(main, new File(temp, "v114-main.png").getAbsolutePath());
                    download.doClick();
                    JDialog task = null;
                    for (Window w : main.getOwnedWindows())
                        if (w instanceof JDialog && w.isVisible() && ((JDialog)w).getTitle().contains("下载")) task = (JDialog)w;
                    if (task == null || button(task, "开始 / 继续") == null || button(task, "暂停") == null)
                        throw new AssertionError("download controls absent");
                    render(task, new File(temp, "v114-download.png").getAbsolutePath());
                    System.out.println("DOWNLOADERGUISMOKE: actions visible, download dialog controls present; two screenshots rendered");
                } catch (Exception ex) { throw new RuntimeException(ex); }
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> { for (Window w : Window.getWindows()) w.dispose(); });
        }
    }
}
