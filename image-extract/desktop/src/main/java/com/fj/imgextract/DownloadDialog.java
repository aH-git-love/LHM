package com.fj.imgextract;

import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.io.File;
import java.net.URI;
import java.util.function.Consumer;

/** A small independent task window for the built-in HTTP(S) downloader. */
final class DownloadDialog extends JDialog {
    private final JTextField url = new JTextField(38);
    private final JTextField target = new JTextField(38);
    private final JTextField sha256 = new JTextField(38);
    private final JTextField referer = new JTextField(38);
    private final JPasswordField cookie = new JPasswordField(38);
    private final JSpinner connections = new JSpinner(new SpinnerNumberModel(4, 1, 8, 1));
    private final JSpinner limit = new JSpinner(new SpinnerNumberModel(0, 0, 1000000, 128));
    private final JCheckBox parseAfter = new JCheckBox("完成后解析下载文件", true);
    private final JProgressBar bar = new JProgressBar(0, 1000);
    private final JLabel status = new JLabel("填入 HTTP(S) 直链；同一路径再次开始可续传已完成分块。");
    private final JButton start = new JButton("开始 / 继续");
    private final JButton pause = new JButton("暂停");
    private final JButton browse = new JButton("保存到…");
    private final Consumer<File> onComplete;
    private volatile SegmentedDownloader downloader;
    private SwingWorker<Void, Void> worker;
    private boolean closeAfter;

    DownloadDialog(JFrame owner, String initialUrl, File outputDirectory, Consumer<File> onComplete) {
        super(owner, "内置多连接下载", false);
        this.onComplete = onComplete;
        url.setText(initialUrl != null && initialUrl.matches("(?i)^https?://.*") ? initialUrl : "");
        target.setText(new File(new File(outputDirectory, "downloads"), suggestedName(url.getText())).getAbsolutePath());
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 5, 4, 5); c.fill = GridBagConstraints.HORIZONTAL;
        row(form, c, 0, "下载直链", url);
        JPanel destination = new JPanel(new BorderLayout(5, 0)); destination.add(target); destination.add(browse, BorderLayout.EAST);
        row(form, c, 1, "目标文件", destination);
        JPanel options = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        options.add(new JLabel("连接数")); options.add(connections);
        options.add(new JLabel("限速 KiB/s（0=不限）")); options.add(limit);
        row(form, c, 2, "下载参数", options);
        row(form, c, 3, "SHA-256（选填）", sha256);
        row(form, c, 4, "Referer（选填）", referer);
        row(form, c, 5, "Cookie（选填）", cookie);
        row(form, c, 6, "完成动作", parseAfter);
        bar.setStringPainted(true); bar.setString("等待开始");
        JPanel feedback = new JPanel(new GridLayout(0, 1, 0, 5));
        feedback.add(bar); feedback.add(status);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT)); buttons.add(pause); buttons.add(start);
        JPanel content = new JPanel(new BorderLayout(0, 8));
        content.setBorder(BorderFactory.createEmptyBorder(12, 12, 10, 12));
        content.add(form, BorderLayout.NORTH); content.add(feedback, BorderLayout.CENTER); content.add(buttons, BorderLayout.SOUTH);
        setContentPane(content);
        M3.primary(start); M3.outlined(pause); M3.outlined(browse);
        pause.setEnabled(false);
        browse.addActionListener(e -> {
            JFileChooser chooser = new JFileChooser(new File(target.getText()).getParentFile());
            chooser.setSelectedFile(new File(target.getText()));
            if (chooser.showSaveDialog(this) == JFileChooser.APPROVE_OPTION)
                target.setText(chooser.getSelectedFile().getAbsolutePath());
        });
        start.addActionListener(e -> begin());
        pause.addActionListener(e -> pauseDownload());
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) {
                if (worker != null && !worker.isDone()) {
                    closeAfter = true;
                    pauseDownload();
                } else dispose();
            }
        });
        pack(); setMinimumSize(new Dimension(710, getHeight())); setLocationRelativeTo(owner);
    }

    private static void row(JPanel panel, GridBagConstraints c, int y, String label, Component value) {
        c.gridy = y; c.gridx = 0; c.weightx = 0; panel.add(new JLabel(label), c);
        c.gridx = 1; c.weightx = 1; panel.add(value, c);
    }

    static String suggestedName(String text) {
        String name = "firmware.bin";
        try {
            String path = URI.create(text).getPath();
            if (path != null && !path.endsWith("/")) name = path.substring(path.lastIndexOf('/') + 1);
        } catch (IllegalArgumentException ignored) { }
        name = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").replaceAll("[. ]+$", "");
        if (name.isEmpty() || name.equals(".") || name.equals("..")) name = "firmware.bin";
        if (name.matches("(?i)^(con|prn|aux|nul|com[1-9]|lpt[1-9])(\\..*)?$")) name = "_" + name;
        return name.length() <= 160 ? name : name.substring(name.length() - 160);
    }

    private static String stateLabel(String state) {
        switch (state) {
            case "pending": return "等待开始";
            case "probing": return "探测来源";
            case "downloading": return "下载中";
            case "verifying": return "校验中";
            case "completed": return "已完成";
            case "cancelled": return "已暂停";
            case "failed": return "失败";
            default: return state;
        }
    }

    private void begin() {
        if (worker != null && !worker.isDone()) return;
        try { connections.commitEdit(); limit.commitEdit(); }
        catch (java.text.ParseException ex) { status.setText("请检查连接数和限速数值。"); return; }
        final File output = new File(target.getText().trim()).getAbsoluteFile();
        if (url.getText().trim().isEmpty() || target.getText().trim().isEmpty()) {
            status.setText("请填写直链和目标文件。"); return;
        }
        if (output.exists()) { status.setText("目标文件已存在，请选择新的文件名。"); return; }
        SegmentedDownloader.Options options = new SegmentedDownloader.Options();
        options.connections = ((Number) connections.getValue()).intValue();
        options.bytesPerSecond = ((Number) limit.getValue()).longValue() * 1024L;
        options.expectedSha256 = sha256.getText().trim();
        options.referer = referer.getText().trim();
        char[] secret = cookie.getPassword();
        options.cookie = new String(secret); java.util.Arrays.fill(secret, '\0');
        final String source = url.getText().trim();
        final boolean parse = parseAfter.isSelected();
        closeAfter = false;
        try {
            downloader = new SegmentedDownloader(source, output, options, (done, total, speed, state) ->
                SwingUtilities.invokeLater(() -> {
                    if (closeAfter) return;
                    bar.setIndeterminate(total <= 0);
                    if (total > 0) bar.setValue((int) Math.min(1000, 1000.0 * done / total));
                    bar.setString(total > 0 ? String.format(java.util.Locale.ROOT, "%.1f%%", 100.0 * done / total) : "读取中");
                    String bytes = RangeClient.humanSize(done) + (total > 0 ? "/" + RangeClient.humanSize(total) : "");
                    status.setText(stateLabel(state) + "  " + bytes + "  " + RangeClient.humanSize(Math.max(0, speed)) + "/s");
                }));
        } catch (RuntimeException ex) { status.setText("参数错误: " + ex.getMessage()); return; }
        setRunning(true);
        status.setText("正在连接…");
        worker = new SwingWorker<Void, Void>() {
            private Exception failure;
            @Override protected Void doInBackground() {
                try { downloader.download(); } catch (Exception ex) { failure = ex; }
                return null;
            }
            @Override protected void done() {
                setRunning(false); bar.setIndeterminate(false);
                if (closeAfter) { dispose(); return; }
                if (failure != null) {
                    status.setText("已停止: " + failure.getMessage() + "（分块记录保留，可再次继续）");
                } else {
                    bar.setValue(1000); bar.setString("100%");
                    status.setText("下载完成: " + output.getName());
                    if (parse && onComplete != null) onComplete.accept(output);
                }
            }
        };
        worker.execute();
    }

    private void pauseDownload() {
        SegmentedDownloader active = downloader;
        if (active != null) active.cancel();
        pause.setEnabled(false);
        status.setText("正在暂停，等待下载线程保存记录并退出…");
    }

    private void setRunning(boolean running) {
        start.setEnabled(!running); pause.setEnabled(running); browse.setEnabled(!running);
        for (JComponent component : new JComponent[]{url, target, sha256, referer, cookie, connections, limit, parseAfter})
            component.setEnabled(!running);
    }
}
