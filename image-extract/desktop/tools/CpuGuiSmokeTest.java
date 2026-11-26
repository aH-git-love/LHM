package com.fj.imgextract;

import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.io.File;

public final class CpuGuiSmokeTest {
    static JComboBox<?> find(java.awt.Container parent) {
        for (Component c : parent.getComponents()) {
            if (c instanceof JComboBox && c instanceof JComponent && ((JComponent)c).getToolTipText() != null
                    && ((JComponent)c).getToolTipText().contains("CPU/")) return (JComboBox<?>)c;
            if (c instanceof java.awt.Container) { JComboBox<?> found = find((java.awt.Container)c); if (found != null) return found; }
        }
        return null;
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
                    JComboBox<?> threads = find(main);
                    if (threads == null || threads.getItemCount() != 5 || !threads.getSelectedItem().equals("自动"))
                        throw new AssertionError("CPU controls absent");
                    if (!threads.isShowing() || threads.getWidth() < 30) throw new AssertionError("CPU control clipped");
                    BufferedImage image = new BufferedImage(main.getWidth(),main.getHeight(),BufferedImage.TYPE_INT_RGB);
                    Graphics2D graphics = image.createGraphics();main.paintAll(graphics);graphics.dispose();
                    ImageIO.write(image,"png",new File(temp, "v115-cpu-ui.png"));
                    System.out.println("CPUGUI: auto/1/2/4/8 selector visible, default auto, screenshot rendered");
                } catch(Exception ex) { throw new RuntimeException(ex); }
            });
        } finally { SwingUtilities.invokeAndWait(() -> { for(Window w : Window.getWindows()) w.dispose(); }); }
    }
}
