package com.fj.imgextract;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.TableRowSorter;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Material 3 配色，与手机端 app/src/main/res/values/colors.xml 完全一致。
 * 桌面端原生 Swing 没有 colorPrimary 的概念，这里手工映射到 UIManager 和组件。
 */
final class M3 {
    // 主色
    static final Color PRIMARY = Color.decode("#3563E9");
    static final Color ON_PRIMARY = Color.decode("#FFFFFF");
    static final Color PRIMARY_CONTAINER = Color.decode("#DCE3FF");
    static final Color ON_PRIMARY_CONTAINER = Color.decode("#00174B");
    // 表面
    static final Color SURFACE = Color.decode("#FBF8FD");
    static final Color SURFACE_CONTAINER_LOW = Color.decode("#F5F3FA");
    static final Color SURFACE_CONTAINER = Color.decode("#EFEDF4");
    static final Color SURFACE_CONTAINER_HIGH = Color.decode("#E9E7EF");
    static final Color SURFACE_CONTAINER_HIGHEST = Color.decode("#E3E1EA");
    // 文字
    static final Color ON_SURFACE = Color.decode("#1A1B21");
    static final Color ON_SURFACE_VARIANT = Color.decode("#44474F");
    // 线
    static final Color OUTLINE = Color.decode("#74777F");
    static final Color OUTLINE_VARIANT = Color.decode("#C4C6D0");
    // 语义
    static final Color ERROR = Color.decode("#BA1A1A");
    static final Color SUCCESS = Color.decode("#2E7D32");
    static final Color WARNING = Color.decode("#B26A00");

    private M3() { }

    /** 是否深色环境（macOS/Linux 的 dark mode）。 */
    static boolean dark() {
        try {
            return Toolkit.getDefaultToolkit().getSystemEventQueue() != null
                    && System.getProperty("awt.toolkit", "").contains("LWCToolkit") == false
                    && Boolean.getBoolean("apple.awt.application.appearance.hide");
        } catch (Exception e) {
            return false;
        }
    }

    static void apply() {
        try {
            // Nimbus 的总开关，必须先设，否则下面的细项会被它盖回默认灰
            UIManager.put("nimbusBase", PRIMARY);
            UIManager.put("nimbusBlueGrey", SURFACE_CONTAINER);
            UIManager.put("nimbusLightBackground", SURFACE);
            UIManager.put("nimbusSelectionBackground", PRIMARY_CONTAINER);
            UIManager.put("nimbusSelectedText", ON_PRIMARY_CONTAINER);
            UIManager.put("nimbusFocus", PRIMARY);
            UIManager.put("control", SURFACE);
            UIManager.put("info", SURFACE_CONTAINER_LOW);
            UIManager.put("text", ON_SURFACE);
            UIManager.put("nimbusBorder", OUTLINE_VARIANT);

            UIManager.put("Panel.background", SURFACE);
            UIManager.put("Label.foreground", ON_SURFACE);
            UIManager.put("Label.disabledForeground", ON_SURFACE_VARIANT);

            UIManager.put("Button.background", SURFACE_CONTAINER_HIGH);
            UIManager.put("Button.foreground", ON_SURFACE);
            UIManager.put("Button.select", PRIMARY_CONTAINER);
            UIManager.put("Button.border", BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(OUTLINE_VARIANT, 1),
                    BorderFactory.createEmptyBorder(5, 14, 5, 14)));
            UIManager.put("Button.font", M3.font(13f, false));

            UIManager.put("TextField.background", SURFACE);
            UIManager.put("TextField.foreground", ON_SURFACE);
            UIManager.put("TextField.caretForeground", PRIMARY);
            UIManager.put("TextField.border", BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(OUTLINE_VARIANT, 1),
                    BorderFactory.createEmptyBorder(5, 9, 5, 9)));
            UIManager.put("TextField.font", M3.font(13f, false));

            UIManager.put("ComboBox.background", SURFACE);
            UIManager.put("ComboBox.foreground", ON_SURFACE);
            UIManager.put("ComboBox.selectionBackground", PRIMARY_CONTAINER);
            UIManager.put("ComboBox.selectionForeground", ON_PRIMARY_CONTAINER);

            UIManager.put("Table.background", SURFACE);
            UIManager.put("Table.foreground", ON_SURFACE);
            UIManager.put("Table.selectionBackground", PRIMARY_CONTAINER);
            UIManager.put("Table.selectionForeground", ON_PRIMARY_CONTAINER);
            UIManager.put("Table.gridColor", OUTLINE_VARIANT);
            UIManager.put("Table.font", M3.font(13f, false));
            UIManager.put("TableHeader.background", SURFACE_CONTAINER_HIGH);
            UIManager.put("TableHeader.foreground", ON_SURFACE);
            UIManager.put("TableHeader.font", M3.font(13f, true));

            UIManager.put("TextArea.background", SURFACE_CONTAINER_LOW);
            UIManager.put("TextArea.foreground", ON_SURFACE);
            UIManager.put("TextArea.caretForeground", PRIMARY);
            UIManager.put("TextArea.font", M3.font(12.5f, false));

            UIManager.put("ProgressBar.foreground", PRIMARY);
            UIManager.put("ProgressBar.background", SURFACE_CONTAINER_HIGH);

            UIManager.put("TabbedPane.background", SURFACE);
            UIManager.put("TabbedPane.foreground", ON_SURFACE);
            UIManager.put("TabbedPane.selected", PRIMARY_CONTAINER);
            UIManager.put("TabbedPane.highlight", PRIMARY);
            UIManager.put("TabbedPane.light", SURFACE_CONTAINER);
            UIManager.put("TabbedPane.contentAreaColor", SURFACE);
            UIManager.put("TabbedPane.font", M3.font(13f, false));

            UIManager.put("TitledBorder.titleColor", PRIMARY);
            UIManager.put("TitledBorder.font", M3.font(12.5f, true));

            UIManager.put("ScrollPane.background", SURFACE);
            UIManager.put("Viewport.background", SURFACE);
            UIManager.put("ToolTip.background", ON_SURFACE);
            UIManager.put("ToolTip.foreground", SURFACE);
        } catch (Exception ignored) {
        }
    }

    /** Material 用的字体栈：苹方/微软雅黑/Noto，找不到就回落系统默认。 */
    static Font font(float size, boolean bold) {
        String[] stack = {"Microsoft YaHei UI", "PingFang SC", "Noto Sans CJK SC",
                          "Source Han Sans SC", "WenQuanYi Micro Hei"};
        java.awt.GraphicsEnvironment ge = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment();
        java.util.Set<String> avail = new java.util.HashSet<>();
        for (String n : ge.getAvailableFontFamilyNames()) avail.add(n.toLowerCase());
        for (String n : stack) {
            if (avail.contains(n.toLowerCase())) {
                return new Font(n, bold ? Font.BOLD : Font.PLAIN, Math.round(size));
            }
        }
        Font base = UIManager.getFont("Label.font");
        if (base == null) base = new Font(Font.SANS_SERIF, bold ? Font.BOLD : Font.PLAIN, Math.round(size));
        return base.deriveFont(bold ? Font.BOLD : Font.PLAIN, size);
    }

    /** 主按钮（MaterialButton 的 filled 变体）。 */
    static void primary(JButton b) {
        b.setBackground(PRIMARY);
        b.setForeground(ON_PRIMARY);
        b.setFont(font(13f, false));
        b.setFocusPainted(false);
        b.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(PRIMARY, 1),
                BorderFactory.createEmptyBorder(6, 16, 6, 16)));
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.setOpaque(true);
    }

    /** 次按钮（OutlinedButton）。 */
    static void outlined(JButton b) {
        b.setBackground(SURFACE);
        b.setForeground(PRIMARY);
        b.setFont(font(13f, false));
        b.setFocusPainted(false);
        b.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(OUTLINE, 1),
                BorderFactory.createEmptyBorder(6, 14, 6, 14)));
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.setOpaque(true);
    }

    /** 文字按钮（TextButton）。 */
    static void text(JButton b) {
        b.setBackground(new Color(0, 0, 0, 0));
        b.setForeground(PRIMARY);
        b.setFont(font(13f, false));
        b.setFocusPainted(false);
        b.setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 10));
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.setOpaque(false);
    }

    /** 小芯片（过滤快捷词）。 */
    static void chip(JButton b) {
        b.setBackground(SURFACE_CONTAINER_HIGH);
        b.setForeground(ON_SURFACE_VARIANT);
        b.setFont(font(12f, false));
        b.setFocusPainted(false);
        b.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(OUTLINE_VARIANT, 1),
                BorderFactory.createEmptyBorder(3, 10, 3, 10)));
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.setOpaque(true);
    }

    static void danger(JButton b) {
        b.setBackground(new Color(0, 0, 0, 0));
        b.setForeground(ERROR);
        b.setFont(font(13f, false));
        b.setFocusPainted(false);
        b.setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 10));
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.setOpaque(false);
    }
}

/**
 * 桌面图形界面: 与手机端同一套内核, 多了真正的搜索和多选批量提取。
 */
public class DesktopGui {

    private JFrame frame;
    private final JTextField urlField = new JTextField();
    private final JTextField filterField = new JTextField();
    private final JTextArea logArea = new JTextArea();
    private final JLabel statusLabel = new JLabel("就绪");
    private final JProgressBar progress = new JProgressBar();
    private final EntryModel model = new EntryModel();
    private final JTable table = new JTable(model);
    private JFileChooser chooser = new JFileChooser();
    private DesktopCore core;
    private File outDir = new File("out");

    // 中断支持：与手机端 ExtractFragment.cancelWork() 对齐
    private SwingWorker<?, ?> worker;
    private volatile boolean cancelled;
    private final JButton cancelBtn = new JButton("取消");

    // 文件浏览页
    private final JComboBox<String> unitCombo = new JComboBox<>();
    private final JLabel crumb = new JLabel("/");
    private final FsModel fsModel = new FsModel();
    private final JTable fsTable = new JTable(fsModel);
    private FsBrowser.Fs curFs;

    // 本地目录提取模式：源是普通文件夹，不走镜像解析
    private boolean localMode;
    private File localRoot;
    private final JTextField searchField = new JTextField();
    private java.util.List<FsBrowser.FsEntry> searchHits;
    /** 启动参数 --search 指定的搜索词, 解析完成后自动执行一次。 */
    private String pendingSearch;
    private String fsPath = "";
    private int fsBase = 0;

    public static void main(String[] args) {
        // Nimbus：跨平台一致，颜色全归 UIManager 管；系统 LAF 会无视大半颜色键
        try {
            for (UIManager.LookAndFeelInfo info : UIManager.getInstalledLookAndFeels()) {
                if ("Nimbus".equals(info.getName())) {
                    UIManager.setLookAndFeel(info.getClassName());
                    break;
                }
            }
        } catch (Exception ignored) {
        }
        M3.apply();
        // 支持: ImgExtract --dir <目录> 或 ImgExtract <镜像/压缩包>
        final String dirArg, srcArg, searchArg;
        String d = null, f = null, q = null;
        for (int i = 0; i < args.length; i++) {
            if ("--dir".equals(args[i]) && i + 1 < args.length) { d = args[++i]; }
            else if ("--search".equals(args[i]) && i + 1 < args.length) { q = args[++i]; }
            else if (!args[i].startsWith("-") && f == null) { f = args[i]; }
        }
        dirArg = d; srcArg = f; searchArg = q;
        SwingUtilities.invokeLater(() -> {
            DesktopGui gui = new DesktopGui();
            gui.build();
            if (dirArg != null) gui.openLocalDir(new File(dirArg));
            else if (srcArg != null) gui.parse(srcArg);
            if (searchArg != null) gui.pendingSearch = searchArg;
        });
    }

    private void build() {
        frame = new JFrame("直链提取 · 桌面版");
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.setSize(1180, 760);
        frame.setLocationRelativeTo(null);

        // 顶部: 源输入
        JPanel top = new JPanel(new BorderLayout(6, 0));
        top.setBorder(BorderFactory.createEmptyBorder(8, 8, 4, 8));
        JButton parseBtn = new JButton("解析");
        JButton openBtn = new JButton("本地文件");
        JButton dirBtn = new JButton("本地目录");
        M3.primary(parseBtn);
        M3.outlined(openBtn);
        M3.outlined(dirBtn);
        JPanel left = new JPanel(new BorderLayout(4, 0));
        left.add(new JLabel("源:"), BorderLayout.WEST);
        urlField.setToolTipText("https 直链, 或本地 .img/.zip/.tgz/.tar/.bin 路径");
        styleField(urlField);
        // 不再单独绑 ActionListener：回车交给 rootPane 默认按钮，避免解析两次
        left.add(urlField, BorderLayout.CENTER);
        top.add(left, BorderLayout.CENTER);
        JPanel btns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        btns.add(openBtn);
        btns.add(dirBtn);
        btns.add(parseBtn);
        // 键盘流：开了就能直接粘地址 + 回车，不用先点输入框
        frame.getRootPane().setDefaultButton(parseBtn);
        SwingUtilities.invokeLater(urlField::requestFocusInWindow);
        top.add(btns, BorderLayout.EAST);

        // 过滤条
        JPanel bar = new JPanel(new BorderLayout(6, 0));
        bar.setBorder(BorderFactory.createEmptyBorder(0, 8, 6, 8));
        bar.add(new JLabel("过滤:"), BorderLayout.WEST);
        filterField.setToolTipText("按名称/备注过滤, 例: boot / .img / payload");
        styleField(filterField);
        bar.add(filterField, BorderLayout.CENTER);
        JPanel quick = new JPanel(new FlowLayout(FlowLayout.RIGHT, 3, 0));
        for (String q : new String[]{"boot", ".img", "payload", "super", "全部"}) {
            JButton b = new JButton(q);
            M3.chip(b);
            b.addActionListener(e -> filterField.setText("全部".equals(q) ? "" : q));
            quick.add(b);
        }
        bar.add(quick, BorderLayout.EAST);

        JPanel north = new JPanel(new BorderLayout());
        north.add(top, BorderLayout.NORTH);
        north.add(bar, BorderLayout.SOUTH);

        // 表格
        model.setColumnIdentifiers(new Object[]{"选", "名称", "大小", "来源", "备注"});
        table.getColumnModel().getColumn(0).setMaxWidth(36);
        table.getColumnModel().getColumn(0).setPreferredWidth(36);
        table.getColumnModel().getColumn(2).setMaxWidth(110);
        table.getColumnModel().getColumn(3).setMaxWidth(90);
        table.setRowHeight(22);
        table.setShowGrid(false);
        table.setIntercellSpacing(new Dimension(0, 1));
        table.setAutoCreateRowSorter(true);
        table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);

        // 过滤 (名称/备注)
        TableRowSorter<EntryModel> sorter = new TableRowSorter<>(model);
        sorter.setRowFilter(new javax.swing.RowFilter<EntryModel, Integer>() {
            @Override
            public boolean include(Entry<? extends EntryModel, ? extends Integer> e) {
                String kw = filterField.getText().trim().toLowerCase();
                if (kw.isEmpty()) return true;
                int id = e.getIdentifier();
                DesktopCore.Entry it = id >= 0 && id < model.data.size() ? model.data.get(id) : null;
                return it != null && (it.name.toLowerCase().contains(kw)
                        || it.note.toLowerCase().contains(kw)
                        || it.group.toLowerCase().contains(kw));
            }
        });
        table.setRowSorter(sorter);
        filterField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            void upd() { sorter.sort(); updateStatus(); }
            public void insertUpdate(javax.swing.event.DocumentEvent e) { upd(); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { upd(); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { upd(); }
        });

        // 点击"选"列切换
        table.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseClicked(java.awt.event.MouseEvent e) {
                int row = table.rowAtPoint(e.getPoint());
                int col = table.columnAtPoint(e.getPoint());
                if (row < 0) return;
                if (col == 0) {
                    int mr = table.convertRowIndexToModel(row);
                    model.toggle(mr);
                    updateStatus();
                }
            }
        });

        table.setBackground(M3.SURFACE);
        table.setForeground(M3.ON_SURFACE);
        table.setOpaque(true);
        table.getTableHeader().setBackground(M3.SURFACE_CONTAINER_HIGH);
        table.getTableHeader().setForeground(M3.ON_SURFACE);
        table.getTableHeader().setFont(M3.font(13f, true));
        table.getTableHeader().setReorderingAllowed(false);
        table.setGridColor(M3.OUTLINE_VARIANT);
        table.setSelectionBackground(M3.PRIMARY_CONTAINER);
        table.setSelectionForeground(M3.ON_PRIMARY_CONTAINER);
        table.setFillsViewportHeight(true);
        table.setRowHeight(26);
        table.setDefaultRenderer(String.class, new javax.swing.table.DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable t, Object v,
                    boolean isSel, boolean hasFocus, int row, int col) {
                Component c = super.getTableCellRendererComponent(t, v, isSel, hasFocus, row, col);
                if (!isSel) c.setBackground(row % 2 == 0 ? M3.SURFACE : M3.SURFACE_CONTAINER_LOW);
                setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));
                return c;
            }
        });

        JScrollPane tablePane = new JScrollPane(table);
        tablePane.setBorder(BorderFactory.createTitledBorder("镜像条目 (点第一列勾选, 支持中文过滤)"));
        tablePane.getViewport().setBackground(M3.SURFACE);

        // 日志
        logArea.setEditable(false);
        logArea.setLineWrap(false);
        logArea.setFont(M3.font(12.5f, false));
        logArea.setForeground(M3.ON_SURFACE);
        logArea.setBackground(M3.SURFACE_CONTAINER_LOW);
        logArea.setCaretColor(M3.PRIMARY);
        JScrollPane logPane = new JScrollPane(logArea);
        logPane.setBorder(BorderFactory.createTitledBorder("日志"));
        logPane.getViewport().setBackground(M3.SURFACE_CONTAINER_LOW);
        logPane.setPreferredSize(new Dimension(0, 200));

        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("条目提取 (分区/容器)", tablePane);
        tabs.addTab("文件浏览 (分区内 / erofs / ext4 / fat / ntfs)", buildFsPanel());
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, tabs, logPane);
        split.setResizeWeight(0.72);

        // 底部操作
        JPanel bottom = new JPanel(new BorderLayout(6, 0));
        bottom.setBorder(BorderFactory.createEmptyBorder(6, 8, 8, 8));
        JPanel acts = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        JButton selAll = new JButton("全选");
        JButton selNone = new JButton("清空");
        JButton selInv = new JButton("反选");
        JButton extractBtn = new JButton("提取选中");
        JButton extractAll = new JButton("全都提取");
        JButton outBtn = new JButton("输出目录");
        M3.outlined(selAll); M3.outlined(selNone); M3.outlined(selInv);
        M3.primary(extractBtn); M3.primary(extractAll);
        M3.text(outBtn);
        selAll.addActionListener(e -> { model.setAllVisible(table, true); updateStatus(); });
        selNone.addActionListener(e -> { model.setAll(false); updateStatus(); });
        selInv.addActionListener(e -> { model.invert(); updateStatus(); });
        outBtn.addActionListener(e -> chooseOutDir());
        extractBtn.addActionListener(e -> extract(model.selected()));
        extractAll.addActionListener(e -> {
            List<DesktopCore.Entry> all = new ArrayList<>();
            for (DesktopCore.Entry en : model.data) if (!en.dir) all.add(en);
            extract(all);
        });
        M3.danger(cancelBtn);
        cancelBtn.setVisible(false);
        cancelBtn.addActionListener(e -> cancelWork());

        acts.add(selAll); acts.add(selNone); acts.add(selInv);
        acts.add(new JSeparator(SwingConstants.VERTICAL));
        acts.add(extractBtn); acts.add(extractAll); acts.add(outBtn);
        acts.add(cancelBtn);
        bottom.add(acts, BorderLayout.WEST);
        JPanel right = new JPanel(new BorderLayout(6, 0));
        progress.setPreferredSize(new Dimension(180, 14));
        progress.setBorder(BorderFactory.createEmptyBorder());
        progress.setForeground(M3.PRIMARY);
        progress.setBackground(M3.SURFACE_CONTAINER_HIGH);
        progress.setVisible(false);
        right.add(progress, BorderLayout.CENTER);
        statusLabel.setForeground(M3.ON_SURFACE_VARIANT);
        statusLabel.setFont(M3.font(12.5f, false));
        right.add(statusLabel, BorderLayout.EAST);
        bottom.add(right, BorderLayout.CENTER);

        for (Component c : new Component[]{top, bar, north, bottom, right, acts,
                split, tabs, tablePane, logPane, quick, btns, left}) {
            if (c instanceof JComponent) {
                ((JComponent) c).setOpaque(true);
                c.setBackground(M3.SURFACE);
            }
        }
        ((JComponent) frame.getContentPane()).setBackground(M3.SURFACE);

        frame.add(north, BorderLayout.NORTH);
        frame.add(split, BorderLayout.CENTER);
        frame.add(bottom, BorderLayout.SOUTH);

        parseBtn.addActionListener(e -> parse(urlField.getText().trim()));
        openBtn.addActionListener(e -> pickLocal());
        dirBtn.addActionListener(e -> pickLocalDir());
        urlField.addActionListener(e -> parse(urlField.getText().trim()));

        frame.setVisible(true);
        log("桌面版就绪。粘贴直链或点「本地文件」。全部解析在本机完成, 直链只按需 Range 读取。");
    }

    /** 输入框统一成 Material 填充式。 */
    private void styleField(JTextField f) {
        f.setBackground(M3.SURFACE);
        f.setForeground(M3.ON_SURFACE);
        f.setCaretColor(M3.PRIMARY);
        f.setFont(M3.font(13f, false));
        f.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(M3.OUTLINE_VARIANT, 1),
                BorderFactory.createEmptyBorder(6, 10, 6, 10)));
    }

    private void chooseOutDir() {
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setCurrentDirectory(outDir);
        if (chooser.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) {
            outDir = chooser.getSelectedFile();
            log("输出目录: " + outDir.getAbsolutePath());
        }
    }

    /** 选个本地文件夹当源，递归列出可提取文件。 */
    private void pickLocalDir() {
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (chooser.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) return;
        File dir = chooser.getSelectedFile();
        if (dir == null || !dir.isDirectory()) return;
        openLocalDir(dir);
    }

    /** 把某个目录当源：扫描并在条目表里列出。 */
    private void openLocalDir(final File dir) {
        localRoot = dir;
        localMode = true;
        curFs = null;
        searchHits = null;
        urlField.setText(dir.getAbsolutePath());
        final String kw = filterField.getText().trim();
        busy(true, "扫描目录中...");
        log("扫描目录: " + dir.getAbsolutePath() + (kw.isEmpty() ? "" : "  过滤: " + kw));
        new SwingWorker<java.util.List<DesktopCore.Entry>, String>() {
            @Override protected java.util.List<DesktopCore.Entry> doInBackground() {
                return LocalScan.scan(dir, kw, 0);
            }
            @Override protected void done() {
                busy(false, "就绪");
                try {
                    java.util.List<DesktopCore.Entry> list = get();
                    model.setData(list);
                    updateStatus();
                    refreshUnits();
                    long total = 0;
                    for (DesktopCore.Entry e : list) total += Math.max(0, e.size);
                    log("目录扫描完成: " + list.size() + " 个文件, 共 " + RangeClient.humanSize(total));
                    if (list.isEmpty()) log("没有匹配的文件, 换个关键字试试");
                } catch (Exception ex) {
                    log("扫描失败: " + ex.getMessage());
                }
            }
        }.execute();
    }

    /** 在当前镜像里递归搜关键字，结果进文件表。 */
    /** 等单元打开好再搜：打开是异步的, 这里最多重试 24 次 x 400ms。 */
    private void searchFs() {
        searchFs(0);
    }

    private void searchFs(final int attempt) {
        if (curFs == null && core != null && !core.units.isEmpty()) {
            if (attempt == 0) openUnit();
            if (attempt < 24) {
                javax.swing.Timer t = new javax.swing.Timer(400, e -> searchFs(attempt + 1));
                t.setRepeats(false);
                t.start();
                return;
            }
        }
        if (curFs == null) {
            // 归档类源没有文件系统, 退回按条目名搜
            if (core == null || core.entries.isEmpty()) { log("先打开一个单元再搜"); return; }
            String k = searchField.getText().trim().toLowerCase();
            if (k.isEmpty()) { log("搜索词是空的"); return; }
            java.util.List<DesktopCore.Entry> hits = new java.util.ArrayList<>();
            for (DesktopCore.Entry e : core.entries) {
                if (e.name.toLowerCase().contains(k)) hits.add(e);
            }
            model.setData(hits);
            updateStatus();
            log("搜索「" + searchField.getText().trim() + "」命中 " + hits.size() + " 个条目");
            return;
        }
        final String kw = searchField.getText().trim();
        if (kw.isEmpty()) { log("搜索词是空的"); return; }
        final String from = fsPath.isEmpty() ? "/" : "/" + fsPath;
        busy(true, "搜索中...");
        log("搜索「" + kw + "」  起点 " + from);
        final long t0 = System.currentTimeMillis();
        new SwingWorker<java.util.List<FsBrowser.FsEntry>, String>() {
            @Override protected java.util.List<FsBrowser.FsEntry> doInBackground() {
                java.util.List<FsBrowser.FsEntry> hits = new java.util.ArrayList<>();
                walkSearch(from, kw.toLowerCase(), hits, 0);
                return hits;
            }
            @Override protected void done() {
                busy(false, "就绪");
                try {
                    searchHits = get();
                    fsModel.setData(searchHits);
                    long ms = System.currentTimeMillis() - t0;
                    log("搜索完成: " + searchHits.size() + " 项, " + ms + " ms"
                            + (searchHits.size() >= 5000 ? "  (已截断到 5000)" : ""));
                    crumb.setText("/ 搜索结果: " + kw);
                } catch (Exception ex) {
                    log("搜索失败: " + ex.getMessage());
                }
            }
        }.execute();
    }

    /** 递归走文件系统，最多 5000 条、12 层。 */
    private void walkSearch(String dir, String kw, java.util.List<FsBrowser.FsEntry> hits, int depth) {
        if (depth > 12 || hits.size() >= 5000) return;
        java.util.List<FsBrowser.FsEntry> kids;
        try {
            kids = curFs.list(dir);
        } catch (Exception e) {
            return;
        }
        for (FsBrowser.FsEntry en : kids) {
            if (hits.size() >= 5000) return;
            String p = en.path == null ? "" : en.path;
            if (p.toLowerCase().contains(kw)) hits.add(en);
            if (en.dir) walkSearch(p.startsWith("/") ? p : "/" + p, kw, hits, depth + 1);
        }
    }

    private void pickLocal() {
        chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
        if (chooser.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) {
            urlField.setText(chooser.getSelectedFile().getAbsolutePath());
            parse(urlField.getText().trim());
        }
    }

    private void parse(final String src) {
        if (src == null || src.isEmpty()) { log("先填直链或选文件"); return; }
        model.reset();
        cancelled = false;
        busy(true, "解析中...");
        log("解析: " + src);
        final SwingWorker<Void, String> w = new SwingWorker<Void, String>() {
            DesktopCore result;
            Exception err;

            @Override protected Void doInBackground() {
                try {
                    DesktopCore c = new DesktopCore(this::publish, new File(System.getProperty("java.io.tmpdir")));
                    long t0 = System.currentTimeMillis();
                    RangeClient.Disk d = DesktopCore.open(src);
                    if (cancelled) { publish("已取消"); return null; }
                    c.load(d, src);
                    if (cancelled) { publish("已取消"); return null; }
                    long ms = System.currentTimeMillis() - t0;
                    publish("解析完成: " + c.entries.size() + " 条, " + ms + " ms");
                    result = c;
                } catch (Exception e) {
                    if (!cancelled) err = e;
                }
                return null;
            }

            @Override protected void process(List<String> chunks) {
                for (String s : chunks) log(s);
            }

            @Override protected void done() {
                busy(false, "就绪");
                if (cancelled) { log("已取消"); return; }
                if (err != null) { log("失败: " + err.getMessage()); return; }
                core = result;
                model.setData(core.entries);
                updateStatus();
                refreshUnits();
                if (pendingSearch != null) {
                    searchField.setText(pendingSearch);
                    pendingSearch = null;
                    SwingUtilities.invokeLater(() -> searchFs());
                }
                if (core.entries.isEmpty() && core.units.isEmpty()) log("该源没有可提取条目");
            }
        };
        worker = w;
        w.execute();
    }

    private void extract(final List<DesktopCore.Entry> todo) {
        if (todo == null || todo.isEmpty()) { log("没有选中任何条目"); return; }
        final File dir = new File(outDir, "extract_" + System.currentTimeMillis() / 1000);
        dir.mkdirs();
        cancelled = false;
        busy(true, "提取中 0/" + todo.size());
        log("开始提取 " + todo.size() + " 项 -> " + dir.getAbsolutePath());
        final long t0 = System.currentTimeMillis();
        final SwingWorker<Integer, String> w = new SwingWorker<Integer, String>() {
            int ok = 0, bad = 0;

            @Override protected Integer doInBackground() {
                for (int i = 0; i < todo.size(); i++) {
                    if (cancelled) { publish("已取消，停止在第 " + (i + 1) + " 项"); break; }
                    DesktopCore.Entry e = todo.get(i);
                    File out = LocalScan.GROUP.equals(e.group)
                            ? LocalScan.safeTarget(dir, e.name)
                            : new File(dir, e.baseName());
                    int k = 1;
                    while (out.exists()) {
                        String n = e.baseName();
                        int dot = n.lastIndexOf('.');
                        String stem = dot < 0 ? n : n.substring(0, dot);
                        String ext = dot < 0 ? "" : n.substring(dot);
                        out = new File(dir, stem + "_" + (k++) + ext);
                    }
                    try {
                        long ts = System.currentTimeMillis();
                        e.extractTo(out);
                        long cost = System.currentTimeMillis() - ts;
                        boolean lenOk = e.size <= 0 || out.length() == e.size;
                        publish((lenOk ? "✓ " : "✗ 长度不符 ") + out.getName() + "  "
                                + RangeClient.humanSize(out.length()) + "  " + cost + " ms");
                        if (lenOk) ok++; else bad++;
                    } catch (Exception ex) {
                        bad++;
                        publish("✗ " + e.name + ": " + ex.getMessage());
                    }
                    setProgress((i + 1) * 100 / todo.size());
                }
                return ok;
            }

            @Override protected void process(List<String> chunks) {
                for (String s : chunks) log(s);
                statusLabel.setText("提取中 " + Math.min(100, getProgress()) + "%");
            }

            @Override protected void done() {
                busy(false, "就绪");
                long ms = System.currentTimeMillis() - t0;
                if (cancelled) {
                    log("已取消: " + ok + " 成功, " + bad + " 失败, " + ms + " ms");
                } else {
                    log("完成: " + ok + " 成功, " + bad + " 失败, " + ms + " ms");
                }
                log("输出目录: " + dir.getAbsolutePath());
                if (Desktop.isDesktopSupported()) {
                    try { Desktop.getDesktop().open(dir); } catch (Exception ignored) { }
                }
            }
        };
        worker = w;
        w.execute();
    }

    /** 中断当前任务：置标记 + 让 worker 收尾。与手机端同语义。 */
    private void cancelWork() {
        if (worker == null || worker.isDone()) return;
        cancelled = true;
        worker.cancel(false);
        log("已请求取消，正在收尾...");
        statusLabel.setText("取消中...");
    }

    private void busy(boolean on, String msg) {
        progress.setVisible(on);
        progress.setIndeterminate(on);
        cancelBtn.setVisible(on);
        cancelBtn.setEnabled(on);
        statusLabel.setText(msg);
    }

    private void updateStatus() {
        if (core == null) return;
        int sel = 0;
        long bytes = 0;
        for (DesktopCore.Entry e : core.entries) {
            if (e.dir) continue;
            if (model.isSelected(e)) { sel++; bytes += Math.max(0, e.size); }
        }
        statusLabel.setText("共 " + core.entries.size() + " 项, 已选 " + sel
                + " 项 (" + RangeClient.humanSize(bytes) + ")");
    }

    /** 调试开关: -Dimgextract.debug=1 或 IMGEXTRACT_DEBUG=1 时同步打到控制台。 */
    private static final boolean DEBUG = "1".equals(System.getProperty("imgextract.debug"))
            || "1".equals(System.getenv("IMGEXTRACT_DEBUG"));

    private void log(String s) {
        if (DEBUG) System.out.println("[log] " + s);
        SwingUtilities.invokeLater(() -> {
            logArea.append(s + "\n");
            logArea.setCaretPosition(logArea.getDocument().getLength());
        });
    }

    // ================= 文件浏览 =================

    private JPanel buildFsPanel() {
        JPanel root = new JPanel(new BorderLayout(0, 4));

        JPanel top = new JPanel(new BorderLayout(6, 0));
        top.setBorder(BorderFactory.createEmptyBorder(6, 6, 0, 6));
        unitCombo.setPreferredSize(new Dimension(320, 26));
        JButton openBtn = new JButton("打开");
        JButton upBtn = new JButton("上级");
        JButton exportBtn = new JButton("导出选中");
        JButton exportAllBtn = new JButton("导出整个目录");
        JButton byPathBtn = new JButton("按路径导文件");
        M3.primary(openBtn);
        M3.outlined(upBtn); M3.outlined(exportBtn); M3.outlined(exportAllBtn);
        M3.text(byPathBtn);
        JPanel left = new JPanel(new BorderLayout(4, 0));
        left.add(new JLabel("单元/分区:"), BorderLayout.WEST);
        left.add(unitCombo, BorderLayout.CENTER);
        JButton searchBtn = new JButton("搜索");
        M3.outlined(searchBtn);
        styleField(searchField);
        searchField.setToolTipText("在整个镜像里递归搜关键字, 例 boot / .prop / lib64");
        searchField.setPreferredSize(new Dimension(190, 26));
        searchField.addActionListener(e -> searchFs());
        searchBtn.addActionListener(e -> searchFs());

        JPanel acts = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        acts.add(searchField); acts.add(searchBtn);
        acts.add(upBtn); acts.add(openBtn); acts.add(exportBtn); acts.add(exportAllBtn); acts.add(byPathBtn);
        top.add(left, BorderLayout.CENTER);
        top.add(acts, BorderLayout.EAST);

        crumb.setBorder(BorderFactory.createEmptyBorder(4, 10, 4, 6));
        crumb.setForeground(M3.ON_SURFACE_VARIANT);
        crumb.setFont(M3.font(12.5f, false));

        JPanel bar = new JPanel(new BorderLayout());
        bar.add(crumb, BorderLayout.WEST);

        fsTable.setRowHeight(26);
        fsTable.setBackground(M3.SURFACE);
        fsTable.setForeground(M3.ON_SURFACE);
        fsTable.setOpaque(true);
        fsTable.getTableHeader().setBackground(M3.SURFACE_CONTAINER_HIGH);
        fsTable.getTableHeader().setForeground(M3.ON_SURFACE);
        fsTable.getTableHeader().setFont(M3.font(13f, true));
        fsTable.getTableHeader().setReorderingAllowed(false);
        fsTable.setShowGrid(false);
        fsTable.setIntercellSpacing(new Dimension(0, 1));
        fsTable.setGridColor(M3.OUTLINE_VARIANT);
        fsTable.setSelectionBackground(M3.PRIMARY_CONTAINER);
        fsTable.setSelectionForeground(M3.ON_PRIMARY_CONTAINER);
        fsTable.setDefaultRenderer(Object.class, new javax.swing.table.DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable t, Object v,
                    boolean isSel, boolean hasFocus, int row, int col) {
                Component c = super.getTableCellRendererComponent(t, v, isSel, hasFocus, row, col);
                if (!isSel) c.setBackground(row % 2 == 0 ? M3.SURFACE : M3.SURFACE_CONTAINER_LOW);
                setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));
                return c;
            }
        });
        fsTable.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() != 2) return;
                int row = fsTable.rowAtPoint(e.getPoint());
                if (row < 0) return;
                FsBrowser.FsEntry en = fsModel.get(row);
                if (en == null) return;
                if (en.dir) openDir(en.path);
                else exportFsEntries(java.util.Collections.singletonList(en));
            }
        });
        JScrollPane sp = new JScrollPane(fsTable);

        JPanel north = new JPanel(new BorderLayout());
        north.add(top, BorderLayout.NORTH);
        north.add(bar, BorderLayout.CENTER);

        root.add(north, BorderLayout.NORTH);
        root.add(sp, BorderLayout.CENTER);

        unitCombo.addActionListener(e -> { /* 等"打开"按钮 */ });
        openBtn.addActionListener(e -> openUnit());
        upBtn.addActionListener(e -> {
            if (fsPath.isEmpty() || curFs == null) return;
            int i = fsPath.lastIndexOf('/');
            openDir(i <= 0 ? "" : fsPath.substring(0, i));
        });
        exportBtn.addActionListener(e -> {
            List<FsBrowser.FsEntry> sel = fsModel.selected(fsTable);
            if (sel.isEmpty()) { log("先在表格里选中文件 (Ctrl/Shift 多选)"); return; }
            exportFsEntries(sel);
        });
        exportAllBtn.addActionListener(e -> {
            if (curFs == null) { log("先打开一个单元"); return; }
            List<FsBrowser.FsEntry> files = new ArrayList<>();
            for (FsBrowser.FsEntry en : fsModel.data) if (!en.dir) files.add(en);
            if (files.isEmpty()) { log("当前目录没有文件"); return; }
            exportFsEntries(files);
        });
        byPathBtn.addActionListener(e -> {
            if (curFs == null) { log("先打开一个单元"); return; }
            String p = JOptionPane.showInputDialog(frame, "分区内路径 (/system/build.prop):", "/system/build.prop");
            if (p == null || p.trim().isEmpty()) return;
            final String path = p.trim();
            new SwingWorker<Void, String>() {
                @Override protected Void doInBackground() {
                    try {
                        File dir = new File(outDir, "extract_" + System.currentTimeMillis() / 1000);
                        dir.mkdirs();
                        String nm = path.substring(path.lastIndexOf('/') + 1);
                        File f = new File(dir, nm.isEmpty() ? "file.bin" : nm);
                        try (java.io.FileOutputStream fos = new java.io.FileOutputStream(f)) {
                            curFs.readFileTo(path, fos);
                        }
                        publish("✓ " + f.getName() + "  " + RangeClient.humanSize(f.length())
                                + "  <- " + path);
                    } catch (Exception ex) {
                        publish("✗ " + path + ": " + ex.getMessage());
                    }
                    return null;
                }
                @Override protected void process(List<String> chunks) { for (String s : chunks) log(s); }
            }.execute();
        });
        return root;
    }

    private void refreshUnits() {
        unitCombo.removeAllItems();
        if (core == null) return;
        for (int i = 0; i < core.units.size(); i++) {
            FsBrowser.Unit u = core.units.get(i);
            unitCombo.addItem(i + "  " + u.name + "  [" + RangeClient.humanSize(u.size) + "]"
                    + (u.fsType == null || u.fsType.isEmpty() ? "" : "  " + u.fsType));
        }
        if (core.units.isEmpty()) {
            unitCombo.addItem("(整个镜像作为文件系统)");
            log("文件浏览: 该源没有分区表, 尝试整个镜像当 FS");
        } else {
            log("文件浏览: " + core.units.size() + " 个可浏览单元, 选好点「打开」");
        }
    }

    private void openUnit() {
        if (core == null) { log("先解析一个源"); return; }
        int idx = unitCombo.getSelectedIndex();
        busy(true, "打开文件系统...");
        new SwingWorker<FsBrowser.Fs, String>() {
            Exception err;
            @Override protected FsBrowser.Fs doInBackground() {
                try {
                    if (core.units.isEmpty()) return core.openWholeFs();
                    if (idx < 0 || idx >= core.units.size()) return null;
                    return core.openFs(core.units.get(idx));
                } catch (Exception e) { err = e; return null; }
            }
            @Override protected void done() {
                busy(false, "就绪");
                if (err != null) { log("打开失败: " + err.getMessage()); return; }
                FsBrowser.Fs fs = null;
                try { fs = get(); } catch (Exception e) { log("打开失败: " + e); return; }
                if (fs == null) { log("这个单元不是可浏览的文件系统"); return; }
                curFs = fs;
                log("已打开 " + fs.kind + ": " + fs.label);
                openDir("");
            }
        }.execute();
    }

    private void openDir(final String path) {
        if (curFs == null) return;
        busy(true, "列目录...");
        new SwingWorker<List<FsBrowser.FsEntry>, String>() {
            Exception err;
            @Override protected List<FsBrowser.FsEntry> doInBackground() {
                try { return curFs.list(path); } catch (Exception e) { err = e; return null; }
            }
            @Override protected void done() {
                busy(false, "就绪");
                if (err != null) { log("列目录失败: " + err.getMessage()); return; }
                List<FsBrowser.FsEntry> list;
                try { list = get(); } catch (Exception e) { log("列目录失败: " + e); return; }
                fsPath = path;
                crumb.setText("  当前: /" + path + "    (" + list.size() + " 项, 双击目录进入 / 双击文件导出)");
                fsModel.setData(list);
                log("目录 /" + path + " -> " + list.size() + " 项");
            }
        }.execute();
    }

    private void exportFsEntries(final List<FsBrowser.FsEntry> items) {
        if (curFs == null || items.isEmpty()) return;
        final File dir = new File(outDir, "extract_" + System.currentTimeMillis() / 1000);
        dir.mkdirs();
        cancelled = false;
        busy(true, "导出 0/" + items.size());
        log("导出 " + items.size() + " 个文件 -> " + dir.getAbsolutePath());
        final SwingWorker<Integer, String> w = new SwingWorker<Integer, String>() {
            int ok = 0, bad = 0;
            @Override protected Integer doInBackground() {
                for (int i = 0; i < items.size(); i++) {
                    if (cancelled) { publish("已取消，停止在第 " + (i + 1) + " 项"); break; }
                    FsBrowser.FsEntry en = items.get(i);
                    File f = new File(dir, en.name);
                    try {
                        long ts = System.currentTimeMillis();
                        try (java.io.FileOutputStream fos = new java.io.FileOutputStream(f)) {
                            curFs.readFileTo(en.path, fos);
                        }
                        publish("✓ " + en.name + "  " + RangeClient.humanSize(f.length())
                                + "  " + (System.currentTimeMillis() - ts) + " ms");
                        ok++;
                    } catch (Exception ex) {
                        bad++;
                        publish("✗ " + en.name + ": " + ex.getMessage());
                    }
                    setProgress((i + 1) * 100 / Math.max(1, items.size()));
                }
                return ok;
            }
            @Override protected void process(List<String> chunks) {
                for (String x : chunks) log(x);
                statusLabel.setText("导出 " + getProgress() + "%");
            }
            @Override protected void done() {
                busy(false, "就绪");
                log((cancelled ? "已取消: " : "导出完成: ") + ok + " 成功, " + bad + " 失败");
                if (Desktop.isDesktopSupported()) {
                    try { Desktop.getDesktop().open(dir); } catch (Exception ignored) { }
                }
            }
        };
        worker = w;
        w.execute();
    }

    /** 目录表格模型。 */
    static class FsModel extends AbstractTableModel {
        final String[] cols = {"名称", "类型", "大小"};
        final List<FsBrowser.FsEntry> data = new ArrayList<>();

        void setData(List<FsBrowser.FsEntry> l) {
            data.clear();
            data.addAll(l);
            fireTableDataChanged();
        }

        FsBrowser.FsEntry get(int row) { return row >= 0 && row < data.size() ? data.get(row) : null; }

        List<FsBrowser.FsEntry> selected(JTable t) {
            List<FsBrowser.FsEntry> out = new ArrayList<>();
            for (int r : t.getSelectedRows()) {
                FsBrowser.FsEntry en = get(t.convertRowIndexToModel(r));
                if (en != null && !en.dir) out.add(en);
            }
            return out;
        }

        @Override public int getRowCount() { return data.size(); }
        @Override public int getColumnCount() { return cols.length; }
        @Override public String getColumnName(int c) { return cols[c]; }
        @Override public Object getValueAt(int r, int c) {
            FsBrowser.FsEntry en = data.get(r);
            switch (c) {
                case 0: return en.name;
                case 1: return en.dir ? "目录" : (en.type == 3 || en.type == 7 ? "软链" : "文件");
                default: return en.dir ? "" : RangeClient.humanSize(en.size);
            }
        }
    }

    // ================= 表格模型 =================
    static class EntryModel extends AbstractTableModel {
        final List<DesktopCore.Entry> data = new ArrayList<>();
        final List<Boolean> sel = new ArrayList<>();
        String[] cols = {"选", "名称", "大小", "来源", "备注"};

        void setColumnIdentifiers(Object[] c) { cols = new String[c.length]; for (int i = 0; i < c.length; i++) cols[i] = String.valueOf(c[i]); }

        void setData(List<DesktopCore.Entry> list) {
            data.clear();
            sel.clear();
            data.addAll(list);
            for (int i = 0; i < data.size(); i++) sel.add(false);
            fireTableDataChanged();
        }

        void reset() { setData(new ArrayList<>()); }

        void toggle(int row) { if (row >= 0 && row < sel.size()) { sel.set(row, !sel.get(row)); fireTableRowsUpdated(row, row); } }

        boolean isSelected(DesktopCore.Entry e) {
            int i = data.indexOf(e);
            return i >= 0 && sel.get(i);
        }

        void setAll(boolean v) {
            for (int i = 0; i < sel.size(); i++) sel.set(i, v && !data.get(i).dir);
            fireTableDataChanged();
        }

        void setAllVisible(JTable t, boolean v) {
            for (int r = 0; r < t.getRowCount(); r++) {
                int mr = t.convertRowIndexToModel(r);
                if (mr >= 0 && mr < data.size() && !data.get(mr).dir) sel.set(mr, v);
            }
            fireTableDataChanged();
        }

        void invert() {
            for (int i = 0; i < sel.size(); i++) if (!data.get(i).dir) sel.set(i, !sel.get(i));
            fireTableDataChanged();
        }

        List<DesktopCore.Entry> selected() {
            List<DesktopCore.Entry> out = new ArrayList<>();
            for (int i = 0; i < data.size(); i++) if (sel.get(i) && !data.get(i).dir) out.add(data.get(i));
            return out;
        }

        @Override public int getRowCount() { return data.size(); }
        @Override public int getColumnCount() { return cols.length; }
        @Override public String getColumnName(int c) { return cols[c]; }
        @Override public Class<?> getColumnClass(int c) { return c == 0 ? Boolean.class : String.class; }

        @Override public Object getValueAt(int r, int c) {
            DesktopCore.Entry e = data.get(r);
            switch (c) {
                case 0: return sel.get(r);
                case 1: return e.name;
                case 2: return RangeClient.humanSize(e.size);
                case 3: return e.group;
                default: return e.note;
            }
        }

        @Override public boolean isCellEditable(int r, int c) { return c == 0; }

        @Override public void setValueAt(Object v, int r, int c) {
            if (c == 0) { sel.set(r, Boolean.TRUE.equals(v)); fireTableRowsUpdated(r, r); }
        }
    }
}
