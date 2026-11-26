package com.fj.imgextract;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.TableRowSorter;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;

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

    /** 用户自选字体；空串回落内置栈。由 AppConfig 在启动时设。 */
    static String fontOverride = "";
    /** 基础字号（用户可调）。 */
    static int sizeBase = 13;

    /** Material 用的字体栈：优先用户自选，其次苹方/微软雅黑/Noto，找不到回落系统默认。 */
    static Font font(float size, boolean bold) {
        float px = sizeBase + (size - 13f);
        if (fontOverride != null && !fontOverride.isEmpty()) {
            Font f = new Font(fontOverride, bold ? Font.BOLD : Font.PLAIN, Math.round(px));
            if (!f.getFamily().equalsIgnoreCase(Font.DIALOG) || fontOverride.equalsIgnoreCase(Font.DIALOG))
                return f;
        }
        String[] stack = {"Microsoft YaHei UI", "PingFang SC", "Noto Sans CJK SC",
                          "Source Han Sans SC", "WenQuanYi Micro Hei"};
        java.awt.GraphicsEnvironment ge = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment();
        java.util.Set<String> avail = new java.util.HashSet<>();
        for (String n : ge.getAvailableFontFamilyNames()) avail.add(n.toLowerCase());
        for (String n : stack) {
            if (avail.contains(n.toLowerCase())) {
                return new Font(n, bold ? Font.BOLD : Font.PLAIN, Math.round(px));
            }
        }
        Font base = UIManager.getFont("Label.font");
        if (base == null) base = new Font(Font.SANS_SERIF, bold ? Font.BOLD : Font.PLAIN, Math.round(px));
        return base.deriveFont(bold ? Font.BOLD : Font.PLAIN, px);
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

    /** 半透明表面色：叠在背景图上就是毛玻璃。alpha 由 AppConfig.glassAlpha 控制。 */
    static Color glass(Color base) {
        int a = Math.round(255 * Math.max(0.15f, Math.min(1f, AppConfig.glassAlpha)));
        return new Color(base.getRed(), base.getGreen(), base.getBlue(), a);
    }

    /** 比基础表面更透一档，用在卡片里再套卡片时。 */
    static Color glassDeep(Color base) {
        int a = Math.round(255 * Math.max(0.10f, Math.min(1f, AppConfig.glassAlpha * 0.72f)));
        return new Color(base.getRed(), base.getGreen(), base.getBlue(), a);
    }
}

/**
 * 桌面图形界面: 与手机端同一套内核, 多了真正的搜索和多选批量提取。
 */
public class DesktopGui {

    private JFrame frame;
    private final JTextField urlField = new JTextField();
    private final JTextField filterField = new JTextField();
    private final JComboBox<String> cpuThreads = new JComboBox<>(new String[]{"自动", "1", "2", "4", "8"});
    private final JTextArea logArea = new JTextArea();
    private final JLabel statusLabel = new JLabel("就绪");
    private final JProgressBar progress = new JProgressBar();
    private final EntryModel model = new EntryModel();
    private final JTable table = new JTable(model);
    private JFileChooser chooser = new JFileChooser();
    private DesktopCore core;
    /** 输出目录：优先用上次选的，否则 exe/jar 同目录下的 ImgExtract_out（便携，不写 C 盘用户目录）。 */
    private File outDir = resolveOutDir();

    private static File resolveOutDir() {
        String saved = AppConfig.outDir;
        if (saved != null && !saved.isEmpty()) {
            File f = new File(saved);
            if (f.isDirectory()) return f;
        }
        return defaultOutDir();
    }

    private static File defaultOutDir() {
        // 1) 单文件 exe 会把它自己所在目录传进来 -> 输出就生成在用户放 exe 的那一层
        String home = System.getProperty("imgextract.home", "").trim();
        if (!home.isEmpty()) {
            File h = new File(home);
            if (h.isDirectory()) return new File(h, "ImgExtract_out");
        }
        // 2) 自带 JRE 的目录版：jar 在 <app>/lib/ 下，输出放 <app>/ImgExtract_out
        try {
            String p = DesktopGui.class.getProtectionDomain()
                    .getCodeSource().getLocation().toURI().getPath();
            File here = new File(p).getParentFile();
            if (here != null && here.isDirectory()) {
                return new File(here, "ImgExtract_out");
            }
        } catch (Exception ignored) { }
        return new File("ImgExtract_out");
    }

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

    // 外观：背景层（自带模糊）+ 背景图缓存
    private BackgroundRoot root;
    private BufferedImage bgImg;
    private JTabbedPane mainTabs;
    /** 正在跑的解析内核，取消时置 aborted。 */
    private volatile DesktopCore activeCore;
    private DownloadDialog downloadDialog;
    /** 扫描线程攒的增量条目，定时批量刷进表格。 */
    private final List<DesktopCore.Entry> pendingEntries =
            java.util.Collections.synchronizedList(new ArrayList<>());

    public static void main(String[] args) {
        // 先读 UI 偏好（背景/字体/毛玻璃），再 apply 才能用上
        AppConfig.load();
        M3.fontOverride = AppConfig.fontFamily;
        M3.sizeBase = AppConfig.fontSize;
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

        // 背景层：有背景图就模糊铺满，没有就走内置渐变；所有面板半透明叠在上面
        root = new BackgroundRoot();
        root.setLayout(new BorderLayout());
        frame.setContentPane(root);
        loadBackground();

        // 顶部: 源输入
        JPanel top = new JPanel(new BorderLayout(6, 0));
        top.setBorder(BorderFactory.createEmptyBorder(8, 8, 4, 8));
        JButton parseBtn = new JButton("解析");
        JButton openBtn = new JButton("本地文件");
        JButton dirBtn = new JButton("本地目录");
        JButton cfgBtn = new JButton("外观");
        JButton downloadBtn = new JButton("下载");
        JButton packageBtn = new JButton("包诊断");
        M3.outlined(downloadBtn);
        M3.outlined(packageBtn);
        downloadBtn.addActionListener(e -> {
            if (downloadDialog == null || !downloadDialog.isDisplayable()) {
                downloadDialog = new DownloadDialog(frame, urlField.getText().trim(), outDir, file -> {
                    urlField.setText(file.getAbsolutePath());
                    parse(file.getAbsolutePath());
                });
            }
            downloadDialog.setVisible(true);
            downloadDialog.toFront();
        });
        packageBtn.addActionListener(e -> showPackageAdvice());
        M3.primary(parseBtn);
        M3.outlined(openBtn);
        M3.outlined(dirBtn);
        M3.outlined(cfgBtn);
        cfgBtn.addActionListener(e -> openSettings());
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
        btns.add(downloadBtn);
        btns.add(packageBtn);
        btns.add(cfgBtn);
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
        quick.add(new JLabel("CPU 并发"));
        cpuThreads.setToolTipText("自动按 CPU/堆内存选择线程；ZIP、普通 TAR、super 和 OTA 分区可并行；TGZ 多选只解一次；远程最多4线程。7z 和本地目录按序处理，实际速度取决于格式、网络和磁盘");
        quick.add(cpuThreads);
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

        table.setBackground(M3.glass(M3.SURFACE));
        table.setForeground(M3.ON_SURFACE);
        table.setOpaque(true);
        table.getTableHeader().setBackground(M3.glassDeep(M3.SURFACE_CONTAINER_HIGH));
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
                setOpaque(true);
                if (!isSel) c.setBackground(row % 2 == 0 ? M3.glass(M3.SURFACE) : M3.glassDeep(M3.SURFACE_CONTAINER_LOW));
                setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));
                return c;
            }
        });

        JScrollPane tablePane = new JScrollPane(table);
        tablePane.setBorder(BorderFactory.createTitledBorder("镜像条目 (点第一列勾选, 支持中文过滤)"));
        tablePane.setOpaque(false);
        tablePane.getViewport().setOpaque(false);
        tablePane.getViewport().setBackground(M3.glass(M3.SURFACE));

        // 日志
        logArea.setEditable(false);
        logArea.setLineWrap(false);
        logArea.setFont(M3.font(12.5f, false));
        logArea.setForeground(M3.ON_SURFACE);
        logArea.setBackground(M3.glass(M3.SURFACE_CONTAINER_LOW));
        logArea.setCaretColor(M3.PRIMARY);
        logArea.setOpaque(true);
        JScrollPane logPane = new JScrollPane(logArea);
        logPane.setBorder(BorderFactory.createTitledBorder("日志"));
        logPane.setOpaque(false);
        logPane.getViewport().setOpaque(false);
        logPane.getViewport().setBackground(M3.glass(M3.SURFACE_CONTAINER_LOW));
        logPane.setPreferredSize(new Dimension(0, 200));

        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("镜像解析 (自动识别)", buildParsePanel());
        tabs.addTab("条目提取 (分区/容器)", tablePane);
        tabs.addTab("文件浏览 (分区内 / erofs / ext4 / fat / ntfs)", buildFsPanel());
        tabs.addTab("音视频分离", buildMediaPanel());
        mainTabs = tabs;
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

        // 毛玻璃：面板用半透明表面色，背景图/渐变透过来就是磨砂感
        for (Component c : new Component[]{north, bottom, right, acts, quick, btns, left, bar}) {
            if (c instanceof JComponent) {
                ((JComponent) c).setOpaque(true);
                c.setBackground(M3.glass(M3.SURFACE));
            }
        }
        // 顶栏/底栏再透一档，让背景更明显
        top.setOpaque(false);
        split.setOpaque(false);
        split.setBackground(new Color(0, 0, 0, 0));
        split.setBorder(null);
        tabs.setOpaque(false);

        root.add(north, BorderLayout.NORTH);
        root.add(split, BorderLayout.CENTER);
        root.add(bottom, BorderLayout.SOUTH);

        parseBtn.addActionListener(e -> parse(urlField.getText().trim()));
        openBtn.addActionListener(e -> pickLocal());
        dirBtn.addActionListener(e -> pickLocalDir());
        urlField.addActionListener(e -> parse(urlField.getText().trim()));

        frame.setVisible(true);
        log("桌面版就绪。粘贴直链或点「本地文件」。全部解析在本机完成, 直链只按需 Range 读取。");
    }

    private void showPackageAdvice() {
        if (worker != null && !worker.isDone()) { log("请等待当前任务结束后查看完整包诊断。"); return; }
        java.util.List<DesktopCore.Entry> snapshot = new ArrayList<>(model.data);
        JTextArea text = new JTextArea(FlashPackageAdvisor.analyze(snapshot, urlField.getText().trim()));
        text.setEditable(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setCaretPosition(0);
        text.setFont(M3.font(13f, false));
        JScrollPane scroll = new JScrollPane(text);
        scroll.setPreferredSize(new Dimension(800, 500));
        JOptionPane.showMessageDialog(frame, scroll, "线刷包 / 镜像诊断", JOptionPane.INFORMATION_MESSAGE);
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
            AppConfig.outDir = outDir.getAbsolutePath();
            AppConfig.save();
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
        if (worker != null && !worker.isDone()) { log("当前任务仍在运行，请等待结束或取消后重试"); return; }
        final DesktopCore previousCore = core;
        core = null;
        localRoot = dir;
        localMode = true;
        curFs = null;
        searchHits = null;
        urlField.setText(dir.getAbsolutePath());
        final String kw = filterField.getText().trim();
        busy(true, "扫描目录中...");
        log("扫描目录: " + dir.getAbsolutePath() + (kw.isEmpty() ? "" : "  过滤: " + kw));
        final SwingWorker<java.util.List<DesktopCore.Entry>, String> scanWorker = new SwingWorker<java.util.List<DesktopCore.Entry>, String>() {
            @Override protected java.util.List<DesktopCore.Entry> doInBackground() {
                if (previousCore != null) previousCore.close();
                return LocalScan.scan(dir, kw, 0);
            }
            @Override protected void done() {
                busy(false, "就绪");
                try {
                    java.util.List<DesktopCore.Entry> list = get();
                    model.setData(list);
                    updateStatus();
                    refreshUnits();
                    refreshParseInfo();
                    long total = 0;
                    for (DesktopCore.Entry e : list) total += Math.max(0, e.size);
                    log("目录扫描完成: " + list.size() + " 个文件, 共 " + RangeClient.humanSize(total));
                    if (list.isEmpty()) log("没有匹配的文件, 换个关键字试试");
                } catch (Exception ex) {
                    log("扫描失败: " + ex.getMessage());
                }
            }
        };
        worker = scanWorker;
        scanWorker.execute();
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
        if (worker != null && !worker.isDone()) { log("当前任务仍在运行，请等待结束或取消后重试"); return; }
        if (src == null || src.isEmpty()) { log("先填直链或选文件"); return; }
        final DesktopCore previousCore = core;
        core = null;
        model.reset();
        cancelled = false;
        busy(true, "解析中...");
        log("解析: " + src);
        final SwingWorker<Void, String> w = new SwingWorker<Void, String>() {
            DesktopCore result;
            Exception err;

            @Override protected Void doInBackground() {
                java.util.Timer flush = null;
                DesktopCore c = null;
                try {
                    if (previousCore != null) previousCore.close();
                    c = new DesktopCore(new DesktopCore.Log() {
                        @Override public void log(String s) { publish(s); }
                        @Override public void progress(int pct, String note) {
                            publish("@@PROGRESS@" + Math.min(99, Math.max(0, pct)) + "@" + note);
                        }
                        @Override public void onEntry(DesktopCore.Entry e) { pendingEntries.add(e); }
                    }, Locations.tmpDir());
                    activeCore = c;
                    final DesktopCore parsingCore = c;
                    // 每 400ms 把攒下的条目一次性刷进表格，避免逐条 repaint 卡死 UI
                    final java.util.Timer f = new java.util.Timer(true);
                    flush = f;
                    f.schedule(new java.util.TimerTask() {
                        @Override public void run() {
                            synchronized (pendingEntries) {
                                if (pendingEntries.isEmpty()) return;
                                final java.util.List<DesktopCore.Entry> batch =
                                        new ArrayList<>(pendingEntries);
                                pendingEntries.clear();
                                SwingUtilities.invokeLater(() -> {
                                    if (cancelled || activeCore != parsingCore) return;
                                    for (DesktopCore.Entry e : batch) model.addRow(e);
                                    updateStatus();
                                });
                            }
                        }
                    }, 200, 400);
                    long t0 = System.currentTimeMillis();
                    RangeClient.Disk d = DesktopCore.open(src);
                    c.source = d;
                    if (cancelled) { c.cancel(); publish("已取消"); return null; }
                    c.load(d, src);
                    if (cancelled) { publish("已取消"); return null; }
                    long ms = System.currentTimeMillis() - t0;
                    publish("@@PROGRESS@99@整理结果");
                    publish("解析完成: " + c.entries.size() + " 条, " + ms + " ms");
                    result = c;
                } catch (Exception e) {
                    if (!cancelled) err = e;
                } finally {
                    if (flush != null) flush.cancel();
                    if (result == null && c != null) c.close();
                    activeCore = null;
                }
                return null;
            }

            @Override protected void process(List<String> chunks) {
                for (String s : chunks) {
                    if (s.startsWith("@@PROGRESS@")) {
                        int a = s.indexOf('@', 11);
                        try {
                            int pct = Integer.parseInt(s.substring(11, a));
                            showProgress(pct, s.substring(a + 1));
                        } catch (Exception ignored) { }
                    } else {
                        log(s);
                    }
                }
            }

            @Override protected void done() {
                if (err == null && !cancelled) showProgress(100, "解析");
                busy(false, "就绪");
                if (cancelled || err != null) {
                    synchronized (pendingEntries) { pendingEntries.clear(); }
                    model.reset();
                    core = null;
                    log(cancelled ? "已取消" : "失败: " + err.getMessage());
                    return;
                }
                core = result;
                // 增量已加过的不再重复：直接整体重设一遍，保持与内核一致
                synchronized (pendingEntries) { pendingEntries.clear(); }
                model.setData(core.entries);
                updateStatus();
                refreshUnits();
                refreshParseInfo();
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
        if (worker != null && !worker.isDone()) {
            log("当前任务仍在运行，扫描完成后即可提取；取消扫描后请重新解析");
            return;
        }
        final int requestedThreads = cpuThreads.getSelectedIndex() == 0 ? 0
                : Integer.parseInt((String) cpuThreads.getSelectedItem());
        final File dir = new File(outDir, "extract_" + System.currentTimeMillis() / 1000);
        dir.mkdirs();
        cancelled = false;
        busy(true, "提取中 0/" + todo.size());
        showProgress(0, "提取");
        log("开始提取 " + todo.size() + " 项 -> " + dir.getAbsolutePath());
        final long t0 = System.currentTimeMillis();
        final SwingWorker<Integer, String> w = new SwingWorker<Integer, String>() {
            int ok = 0, bad = 0;

            @Override protected Integer doInBackground() {
                if (core != null) {
                    try { core.prepareExtraction(); }
                    catch (Exception ex) { publish("提取准备失败: " + ex.getMessage()); return 0; }
                }
                // 让条目里的进度回调指向本次提取 worker（解析 worker 已经结束）
                if (core != null) {
                    core.setLog(new DesktopCore.Log() {
                        @Override public void log(String s) { publish(s); }
                        @Override public void progress(int pct, String note) {
                            if (todo.size() == 1)
                                publish("@@PROGRESS@" + Math.max(0, Math.min(100, pct)) + "@" + note);
                        }
                    });
                }
                if (core != null) core.phaseLabel = "批量提取";
                publish("CPU 可用逻辑核 " + Runtime.getRuntime().availableProcessors()
                        + "，解包并发上限 " + (requestedThreads == 0 ? ExtractionEngine.defaultThreads() : requestedThreads));
                try {
                    ExtractionEngine.Result result = ExtractionEngine.extract(core, todo, dir, true,
                            requestedThreads, () -> cancelled,
                            (entry, output, error, millis, completed, total) -> {
                                publish(error == null
                                        ? "✓ " + output.getName() + "  " + RangeClient.humanSize(output.length()) + "  " + millis + " ms"
                                        : "✗ " + entry.name + ": " + error.getMessage());
                                publish("@@PROGRESS@" + (total == 0 ? 100 : completed * 100 / total)
                                        + "@已处理 " + completed + "/" + total);
                            });
                    ok = result.succeeded;
                    bad = result.failed;
                    if (result.cancelled) cancelled = true;
                } catch (Exception ex) {
                    bad++;
                    publish("提取任务失败: " + ex.getMessage());
                }
                return ok;
            }

            @Override protected void process(List<String> chunks) {
                for (String s : chunks) {
                    if (s.startsWith("@@PROGRESS@")) {
                        int a = s.indexOf('@', 11);
                        try {
                            showProgress(Integer.parseInt(s.substring(11, a)), s.substring(a + 1));
                        } catch (Exception ignored) { }
                    } else {
                        log(s);
                    }
                }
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
        cancelled = true;
        DesktopCore c = activeCore != null ? activeCore : core;
        if (c != null) c.cancel();
        cancelBtn.setEnabled(false);
        log("已请求取消，正在收尾...");
        statusLabel.setText("取消中...");
    }

    private void busy(boolean on, String msg) {
        cpuThreads.setEnabled(!on);
        progress.setVisible(on);
        progress.setIndeterminate(on);
        progress.setValue(0);
        if (on) progress.setStringPainted(false);
        cancelBtn.setVisible(on);
        cancelBtn.setEnabled(on);
        statusLabel.setText(msg);
    }

    /** 实时进度：pct 0..100，同时更新状态栏和进度条文字。 */
    private void showProgress(int pct, String note) {
        if (pct < 0) pct = 0;
        if (pct > 100) pct = 100;
        progress.setVisible(true);
        progress.setIndeterminate(false);
        progress.setStringPainted(true);
        progress.setValue(pct);
        progress.setString(pct + "%");
        if (note != null && !note.isEmpty()) statusLabel.setText(note + " " + pct + "%");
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

    // ================= 镜像解析（独立自动识别页） =================

    /** 镜像解析页：输入源后自动识别类型，列出检测到的格式/分区表/文件系统。 */
    private JPanel buildParsePanel() {
        JPanel root = new JPanel(new BorderLayout(8, 8));
        root.setOpaque(false);
        root.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));

        // 顶部输入：这里必须是独立输入框，Swing 一个组件只能挂一个父容器，
        // 直接复用 urlField 会把它从顶栏挪走
        JPanel head = new JPanel(new BorderLayout(6, 0));
        head.setOpaque(false);
        final JTextField parseSrc = new JTextField();
        styleField(parseSrc);
        parseSrc.setToolTipText("镜像路径 / 直链 / 压缩包，回车即解析");
        JButton goBtn = new JButton("解析");
        M3.primary(goBtn);
        head.add(parseSrc, BorderLayout.CENTER);
        head.add(goBtn, BorderLayout.EAST);
        goBtn.addActionListener(e -> {
            String v = parseSrc.getText().trim();
            if (v.isEmpty()) { log("先填源"); return; }
            urlField.setText(v);
            parse(v);
        });
        parseSrc.addActionListener(e -> {
            String v = parseSrc.getText().trim();
            if (v.isEmpty()) return;
            urlField.setText(v);
            parse(v);
        });
        // 顶栏改了源，这边跟着同步
        urlField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            void sync() { if (!parseSrc.getText().equals(urlField.getText())) parseSrc.setText(urlField.getText()); }
            public void insertUpdate(javax.swing.event.DocumentEvent e) { sync(); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { sync(); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { sync(); }
        });

        // 识别结果卡片
        JPanel card = new JPanel(new BorderLayout(6, 6));
        card.setOpaque(false);
        card.setBorder(BorderFactory.createTitledBorder("识别结果（自动）"));
        JTextArea info = new JTextArea();
        info.setEditable(false);
        info.setLineWrap(true);
        info.setFont(M3.font(13f, false));
        info.setForeground(M3.ON_SURFACE);
        info.setBackground(M3.glass(M3.SURFACE_CONTAINER_LOW));
        info.setOpaque(true);
        info.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
        card.add(info, BorderLayout.CENTER);

        // 解析时把识别信息写进这个面板
        parseInfoArea = info;

        JButton detailBtn = new JButton("进入条目提取 / 文件浏览");
        M3.outlined(detailBtn);
        detailBtn.addActionListener(e -> {
            if (mainTabs != null) mainTabs.setSelectedIndex(1);
        });
        card.add(detailBtn, BorderLayout.SOUTH);

        root.add(head, BorderLayout.NORTH);
        root.add(card, BorderLayout.CENTER);
        return root;
    }

    private javax.swing.JTextArea parseInfoArea;

    // ================= 音视频分离 =================

    private JPanel buildMediaPanel() {
        JPanel root = new JPanel(new BorderLayout(8, 8));
        root.setOpaque(false);
        root.setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));

        JPanel head = new JPanel(new BorderLayout(6, 0));
        head.setOpaque(false);
        JTextField urlMedia = new JTextField();
        styleField(urlMedia);
        urlMedia.setToolTipText("粘贴视频/音乐链接：YouTube / B站 / 网易云 / QQ音乐 / 抖音 等");
        JButton go = new JButton("开始");
        JButton probeBtn = new JButton("预览信息");
        JButton outBtn2 = new JButton("输出目录");
        M3.primary(go); M3.outlined(probeBtn); M3.text(outBtn2);
        JPanel row = new JPanel(new BorderLayout(6, 0));
        row.setOpaque(false);
        row.add(urlMedia, BorderLayout.CENTER);
        JPanel rb = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        rb.setOpaque(false);
        rb.add(probeBtn); rb.add(outBtn2); rb.add(go);
        row.add(rb, BorderLayout.EAST);
        head.add(row, BorderLayout.NORTH);
        root.add(head, BorderLayout.NORTH);

        // 模式 + 当前输出
        JPanel opt = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        opt.setOpaque(false);
        opt.add(new JLabel("模式:"));
        JComboBox<String> mode = new JComboBox<>(new String[]{"提取音频(mp3)", "保留视频(mp4)"});
        mode.setFont(M3.font(13f, false));
        mode.setBackground(M3.glass(M3.SURFACE));
        mode.setForeground(M3.ON_SURFACE);
        opt.add(mode);
        opt.add(new JLabel("  Cookies:"));
        JComboBox<String> ck = new JComboBox<>(new String[]{"匿名", "Chrome 登录态", "Edge 登录态", "Firefox 登录态"});
        ck.setFont(M3.font(12.5f, false));
        ck.setToolTipText("需要登录/VIP 才能听完整音源时选浏览器登录态");
        opt.add(ck);
        opt.add(new JLabel("  输出:"));
        JLabel outLbl = new JLabel(outDir.getAbsolutePath());
        outLbl.setForeground(M3.ON_SURFACE_VARIANT);
        opt.add(outLbl);
        root.add(opt, BorderLayout.CENTER);

        // 进度卡片
        JPanel prog = new JPanel(new BorderLayout(6, 6));
        prog.setOpaque(false);
        prog.setBorder(BorderFactory.createTitledBorder("处理日志"));
        JTextArea ma = new JTextArea();
        ma.setEditable(false); ma.setLineWrap(true);
        ma.setFont(M3.font(12.5f, false));
        ma.setForeground(M3.ON_SURFACE);
        ma.setBackground(M3.glass(M3.SURFACE_CONTAINER_LOW));
        ma.setOpaque(true);
        ma.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
        prog.add(new JScrollPane(ma), BorderLayout.CENTER);
        root.add(prog, BorderLayout.SOUTH);

        outBtn2.addActionListener(e -> { chooseOutDir(); outLbl.setText(outDir.getAbsolutePath()); });
        probeBtn.addActionListener(e -> {
            String u = urlMedia.getText().trim();
            if (u.isEmpty()) { ma.setText("先填链接"); return; }
            new SwingWorker<String, String>() {
                @Override protected String doInBackground() { return MediaExtractor.probe(u, s -> publish(s)); }
                @Override protected void process(List<String> c) { for (String s : c) ma.append(s + "\n"); }
                @Override protected void done() { try { String r = get(); ma.append(r == null ? "无法预览（可能失效/需登录）\n" : "信息: " + r + "\n"); } catch (Exception ex) { ma.append("预览失败: " + ex.getMessage() + "\n"); } }
            }.execute();
        });
        go.addActionListener(e -> {
            String u = urlMedia.getText().trim();
            if (u.isEmpty()) { ma.setText("先填链接\n"); return; }
            MediaExtractor.Kind k = mode.getSelectedIndex() == 1 ? MediaExtractor.Kind.VIDEO : MediaExtractor.Kind.AUDIO;
            String browser = null;
            switch (ck.getSelectedIndex()) {
                case 1: browser = "chrome"; break;
                case 2: browser = "edge"; break;
                case 3: browser = "firefox"; break;
                default: browser = null;
            }
            final String ckBrowser = browser;
            ma.setText("");
            new SwingWorker<File, String>() {
                @Override protected File doInBackground() throws Exception {
                    return MediaExtractor.extract(u, outDir, k, ckBrowser, s -> publish(s));
                }
                @Override protected void process(List<String> c) { for (String s : c) { ma.append(s + "\n"); log(s); } }
                @Override protected void done() {
                    try {
                        File f = get();
                        ma.append("完成 -> " + f.getAbsolutePath() + "\n");
                        if (Desktop.isDesktopSupported()) Desktop.getDesktop().open(f.getParentFile());
                    } catch (Exception ex) {
                        Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                        if (cause instanceof MediaExtractor.MissingTool) {
                            ma.append("缺组件: " + cause.getMessage() + "\n");
                        } else {
                            ma.append("失败: " + cause.getMessage() + "\n");
                        }
                    }
                }
            }.execute();
        });
        return root;
    }

    // ================= 外观 / 背景 =================

    /** 背景根面板：模糊铺背景图，或画内置渐变；子面板半透明叠上来 = 毛玻璃。 */
    private final class BackgroundRoot extends JPanel {
        BackgroundRoot() { super(new BorderLayout()); }
        @Override protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            int w = getWidth(), h = getHeight();
            Graphics2D g2 = (Graphics2D) g;
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            if (bgImg != null) {
                // 铺满 + 居中裁剪
                double s = Math.max((double) w / bgImg.getWidth(), (double) h / bgImg.getHeight());
                int dw = (int) (bgImg.getWidth() * s), dh = (int) (bgImg.getHeight() * s);
                int dx = (w - dw) / 2, dy = (h - dh) / 2;
                BufferedImage blurred = (AppConfig.bgBlur > 0) ? blur(bgImg, AppConfig.bgBlur) : bgImg;
                g2.drawImage(blurred, dx, dy, dw, dh, null);
                // 压一层浅色蒙版，保证文字可读
                g2.setColor(new Color(251, 248, 253, 70));
                g2.fillRect(0, 0, w, h);
            } else {
                GradientPaint gp = new GradientPaint(0, 0, new Color(0x35, 0x63, 0xE9),
                        0, h, new Color(0xD, 0x1B, 0x4B));
                g2.setPaint(gp);
                g2.fillRect(0, 0, w, h);
            }
        }
    }

    /** 简单 box 模糊（多次均值），够毛玻璃用。 */
    private static BufferedImage blur(BufferedImage src, int radius) {
        if (radius <= 0) return src;
        int w = src.getWidth(), h = src.getHeight();
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        int r = Math.min(radius, 12);
        int[] in = new int[w * h];
        int[] tmp = new int[w * h];
        src.getRGB(0, 0, w, h, in, 0, w);
        for (int pass = 0; pass < 2; pass++) {
            // 横向
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int sum = 0, cnt = 0;
                    for (int k = -r; k <= r; k++) {
                        int xx = x + k;
                        if (xx >= 0 && xx < w) { sum += in[y * w + xx]; cnt++; }
                    }
                    tmp[y * w + x] = sum / cnt;
                }
            }
            // 纵向
            for (int x = 0; x < w; x++) {
                for (int y = 0; y < h; y++) {
                    int sum = 0, cnt = 0;
                    for (int k = -r; k <= r; k++) {
                        int yy = y + k;
                        if (yy >= 0 && yy < h) { sum += tmp[yy * w + x]; cnt++; }
                    }
                    in[y * w + x] = sum / cnt;
                }
            }
        }
        out.setRGB(0, 0, w, h, in, 0, w);
        return out;
    }

    private void loadBackground() {
        File f = AppConfig.bgFile();
        if (f == null) { bgImg = null; return; }
        try { bgImg = ImageIO.read(f); }
        catch (Exception e) { bgImg = null; }
        frame.repaint();
    }

    /** 外观设置弹窗：背景图上传、字体选择、字号、毛玻璃强度。 */
    private void openSettings() {
        JDialog d = new JDialog(frame, "外观设置", true);
        d.setLayout(new BorderLayout(10, 10));
        d.setSize(460, 360);
        d.setLocationRelativeTo(frame);

        JPanel p = new JPanel(new GridLayout(0, 1, 8, 8));
        p.setOpaque(false);
        p.setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));

        // 背景图
        JPanel bgRow = new JPanel(new BorderLayout(6, 0)); bgRow.setOpaque(false);
        JLabel bgLbl = new JLabel(AppConfig.bgFile() == null ? "(默认渐变)" : AppConfig.bgFile().getName());
        bgLbl.setForeground(M3.ON_SURFACE_VARIANT);
        JButton pickBg = new JButton("上传背景图");
        M3.outlined(pickBg);
        JButton clearBg = new JButton("清除");
        M3.text(clearBg);
        bgRow.add(bgLbl, BorderLayout.CENTER);
        JPanel bb = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0)); bb.setOpaque(false);
        bb.add(pickBg); bb.add(clearBg);
        bgRow.add(bb, BorderLayout.EAST);
        pickBg.addActionListener(e -> {
            JFileChooser fc = new JFileChooser();
            fc.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("图片", "png", "jpg", "jpeg", "webp"));
            if (fc.showOpenDialog(d) == JFileChooser.APPROVE_OPTION) {
                AppConfig.bgImage = fc.getSelectedFile().getAbsolutePath();
                bgLbl.setText(fc.getSelectedFile().getName());
                loadBackground();
            }
        });
        clearBg.addActionListener(e -> { AppConfig.bgImage = ""; bgImg = null; bgLbl.setText("(默认渐变)"); frame.repaint(); });
        p.add(new JLabel("背景图：")); p.add(bgRow);

        // 字体
        java.awt.GraphicsEnvironment ge = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment();
        java.util.List<String> fonts = new ArrayList<>();
        fonts.add("(默认 微软雅黑/苹方)");
        for (String n : ge.getAvailableFontFamilyNames()) {
            Font test = new Font(n, Font.PLAIN, 12);
            if (!test.getFamily().equalsIgnoreCase(Font.DIALOG) && !fonts.contains(n)) fonts.add(n);
        }
        JComboBox<String> fontBox = new JComboBox<>(fonts.toArray(new String[0]));
        if (AppConfig.fontFamily.isEmpty()) fontBox.setSelectedIndex(0);
        else { for (int i = 0; i < fonts.size(); i++) if (fonts.get(i).equals(AppConfig.fontFamily)) fontBox.setSelectedIndex(i); }
        p.add(new JLabel("字体：")); p.add(fontBox);

        // 字号
        JLabel sizeLbl = new JLabel("字号：" + AppConfig.fontSize);
        JSlider sizeS = new JSlider(11, 18, AppConfig.fontSize);
        sizeS.setOpaque(false);
        sizeS.setMajorTickSpacing(1); sizeS.setSnapToTicks(true); sizeS.setPaintTicks(true); sizeS.setPaintLabels(true);
        p.add(sizeLbl); p.add(sizeS);
        sizeS.addChangeListener(e -> sizeLbl.setText("字号：" + sizeS.getValue()));

        // 毛玻璃强度（越小越透）
        JLabel alphaLbl = new JLabel("面板不透明度：" + Math.round(AppConfig.glassAlpha * 100) + "%");
        JSlider alphaS = new JSlider(35, 100, Math.round(AppConfig.glassAlpha * 100));
        alphaS.setOpaque(false); alphaS.setMajorTickSpacing(5); alphaS.setSnapToTicks(true); alphaS.setPaintTicks(true); alphaS.setPaintLabels(true);
        p.add(alphaLbl); p.add(alphaS);
        alphaS.addChangeListener(e -> alphaLbl.setText("面板不透明度：" + alphaS.getValue() + "%"));

        d.add(p, BorderLayout.CENTER);

        JButton apply = new JButton("应用并保存");
        M3.primary(apply);
        JButton toolsBtn = new JButton("下载音视频组件");
        M3.outlined(toolsBtn);
        JButton close = new JButton("关闭");
        M3.outlined(close);
        JPanel foot = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0)); foot.setOpaque(false);
        foot.add(toolsBtn); foot.add(close); foot.add(apply);
        d.add(foot, BorderLayout.SOUTH);

        toolsBtn.addActionListener(e -> {
            toolsBtn.setEnabled(false);
            new SwingWorker<Void, String>() {
                @Override protected Void doInBackground() throws Exception {
                    MediaExtractor.ensureTools(s -> publish(s));
                    return null;
                }
                @Override protected void process(List<String> c) {
                    for (String s : c) log(s);
                }
                @Override protected void done() {
                    toolsBtn.setEnabled(true);
                    try {
                        get();
                        JOptionPane.showMessageDialog(d, "组件就绪，可以直接在「音视频分离」页用了。",
                                "完成", JOptionPane.INFORMATION_MESSAGE);
                    } catch (Exception ex) {
                        Throwable c = ex.getCause() != null ? ex.getCause() : ex;
                        JOptionPane.showMessageDialog(d, "下载失败: " + c.getMessage()
                                + "\n可手动把 yt-dlp.exe 和 ffmpeg.exe 放到程序目录的 tools/ 下。",
                                "失败", JOptionPane.ERROR_MESSAGE);
                    }
                }
            }.execute();
        });

        apply.addActionListener(e -> {
            AppConfig.fontFamily = fontBox.getSelectedIndex() == 0 ? "" : (String) fontBox.getSelectedItem();
            AppConfig.fontSize = sizeS.getValue();
            AppConfig.glassAlpha = alphaS.getValue() / 100f;
            AppConfig.save();
            // 立刻生效：重设字体覆盖 + 重画背景
            M3.fontOverride = AppConfig.fontFamily;
            M3.sizeBase = AppConfig.fontSize;
            frame.repaint();
            log("外观已更新并保存（重启完全生效字体，面板透明度即时生效）");
            d.dispose();
        });
        close.addActionListener(e -> d.dispose());
        d.setVisible(true);
    }

    // ================= 文件浏览 =================

    private JPanel buildFsPanel() {
        JPanel root = new JPanel(new BorderLayout(0, 4));
        root.setOpaque(false);

        JPanel top = new JPanel(new BorderLayout(6, 0));
        top.setBorder(BorderFactory.createEmptyBorder(6, 6, 0, 6));
        top.setOpaque(false);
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

    /** 把自动识别结果写进「镜像解析」页。 */
    private void refreshParseInfo() {
        if (parseInfoArea == null) return;
        if (localMode) {
            StringBuilder sb = new StringBuilder();
            sb.append("源类型: 本地目录\n");
            if (localRoot != null) sb.append("路径: ").append(localRoot.getAbsolutePath()).append('\n');
            sb.append("可提取文件: ").append(model.data.size()).append(" 项\n\n");
            sb.append("本地目录模式不走镜像解析，直接按关键字/后缀筛文件，\n提取时保留子目录层级。");
            parseInfoArea.setText(sb.toString());
            return;
        }
        if (core == null) return;
        StringBuilder sb = new StringBuilder();
        sb.append("源类型: ").append(core.kind == null || core.kind.isEmpty() ? "未知" : core.kind)
                .append("\n总大小: ").append(RangeClient.humanSize(core.source.size()))
                .append("\n可提取条目: ").append(core.entries.size()).append(" 项")
                .append("\n可浏览单元: ").append(core.units.size()).append(" 个\n\n");
        if (!core.units.isEmpty()) {
            sb.append("分区 / 文件系统:\n");
            for (int i = 0; i < core.units.size(); i++) {
                FsBrowser.Unit u = core.units.get(i);
                sb.append("  [").append(i).append("] ").append(u.name)
                        .append("  ").append(RangeClient.humanSize(u.size));
                if (u.fsType != null && !u.fsType.isEmpty()) sb.append("  (").append(u.fsType).append(")");
                if (u.note != null && !u.note.isEmpty()) sb.append("  ").append(u.note);
                sb.append("\n");
            }
        } else {
            sb.append("（该源没有分区表，按整体内容解析）\n");
        }
        parseInfoArea.setText(sb.toString());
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

        /** 边扫边加：追加一行并通知表格。 */
        void addRow(DesktopCore.Entry e) {
            int i = data.size();
            data.add(e);
            sel.add(false);
            fireTableRowsInserted(i, i);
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
