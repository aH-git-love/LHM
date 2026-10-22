package com.fj.imgextract;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 命令行界面: 直链/本地镜像 -> 列清单 -> 按名字提取。
 * 手机端能干的事这里都能干, 而且不用管 gzip 重解压。
 */
public class DesktopCli {

    private static void print(String s) { System.out.println(s); }

    private static void usage() {
        print("用法:");
        print("  ImgExtract <源>                          仅列出全部条目");
        print("  ImgExtract <源> --get <名字或正则> ...   提取匹配的条目");
        print("  ImgExtract <源> --all                    提取全部条目");
        print("  ImgExtract <源> --get X --out <目录>     指定输出目录 (默认 ./out)");
        print("  ImgExtract <源> --filter <关键字>        列表只显示匹配项");
        print("  ImgExtract gui                           打开图形界面");
        print("");
        print("  <源> 可以是 https 直链, 也可以是本地 .img/.zip/.tgz/.tar/.bin");
        print("  条目名支持子串匹配, 正则用 --regex <pattern>");
        print("");
        print("文件级浏览 (分区表 / LP 分区 / erofs / ext4 / fat32 / ntfs):");
        print("  ImgExtract <源> --units                列出可浏览单元 (分区等)");
        print("  ImgExtract <源> --unit 3 --ls /        列目录");
        print("  ImgExtract <源> --unit 3 --path /etc --tree 2    从 /etc 递归 2 层");
        print("  ImgExtract <源> --unit 3 --ls /etc     列子目录");
        print("  ImgExtract <源> --unit 3 --cat /etc/build.prop --out dir");
        print("  ImgExtract <源> --unit 3 --tree        递归列整棵 (默认 3 层)");
        print("  --unit 接受序号或名字子串; 整个镜像是 FS 时可省略");
    }

    public static int run(String[] args) {
        if (args.length == 0) { usage(); return 0; }
        List<String> names = new ArrayList<>();
        boolean all = false, regex = false, showUnits = false;
        String out = "out", filter = null, unitSel = null, lsPath = null, catPath = null;
        int treeDepth = -1;
        String treePath = "/";
        String src = null;
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            switch (a) {
                case "--get": case "-g":
                    if (++i < args.length) names.add(args[i]);
                    break;
                case "--all": case "-a": all = true; break;
                case "--regex": regex = true; break;
                case "--out": case "-o":
                    if (++i < args.length) out = args[i];
                    break;
                case "--filter": case "-f":
                    if (++i < args.length) filter = args[i];
                    break;
                case "--units": showUnits = true; break;
                case "--unit": case "-u":
                    if (++i < args.length) unitSel = args[i];
                    break;
                case "--ls":
                    if (++i < args.length) lsPath = args[i];
                    break;
                case "--cat":
                    if (++i < args.length) catPath = args[i];
                    break;
                case "--path":
                    if (++i < args.length) treePath = args[i];
                    break;
                case "--tree":
                    treeDepth = 3;
                    if (i + 1 < args.length && args[i + 1].matches("\\d+")) treeDepth = Integer.parseInt(args[++i]);
                    break;
                case "--help": case "-h": usage(); return 0;
                default:
                    if (a.startsWith("-")) { print("未知参数: " + a); usage(); return 2; }
                    if (src == null) src = a;
                    else { print("多余的参数: " + a); usage(); return 2; }
            }
        }
        if (src == null) { usage(); return 2; }

        DesktopCore core = new DesktopCore(DesktopCli::print, new File(System.getProperty("java.io.tmpdir")));
        try {
            long t0 = System.currentTimeMillis();
            RangeClient.Disk disk = DesktopCore.open(src);
            core.load(disk, src);
            long ms = System.currentTimeMillis() - t0;
            print("条目数: " + core.entries.size() + "  (解析 " + ms + " ms)");
            boolean fsMode = showUnits || lsPath != null || catPath != null || treeDepth >= 0;
            if (core.entries.isEmpty() && !fsMode) return 0;

            List<DesktopCore.Entry> show = new ArrayList<>();
            for (DesktopCore.Entry e : core.entries) {
                if (filter == null || e.name.toLowerCase().contains(filter.toLowerCase())) show.add(e);
            }
            long total = 0;
            for (DesktopCore.Entry e : show) total += Math.max(0, e.size);
            print(String.format("%-6s %-52s %12s  %s", "序号", "名称", "大小", "备注"));
            for (int i = 0; i < show.size(); i++) {
                DesktopCore.Entry e = show.get(i);
                print(String.format("%-6d %-52s %12s  %s", i,
                        trunc(e.name, 52), RangeClient.humanSize(e.size), e.note));
            }
            if (filter != null) print("筛选后 " + show.size() + " 项, 共 " + RangeClient.humanSize(total));
            else print("合计 " + RangeClient.humanSize(total));

            if (!all && names.isEmpty() && !showUnits && lsPath == null && catPath == null && treeDepth < 0) return 0;

            // ---------- 文件级浏览 ----------
            if (showUnits || lsPath != null || catPath != null || treeDepth >= 0) {
                return fsCommands(core, showUnits, unitSel, lsPath, catPath, treeDepth, treePath, out);
            }


            List<DesktopCore.Entry> todo = new ArrayList<>();
            if (all) {
                todo.addAll(show);
            } else {
                for (String n : names) {
                    boolean hit = false;
                    for (DesktopCore.Entry e : core.entries) {
                        if (e.dir) continue;
                        boolean m = regex ? Pattern.compile(n).matcher(e.name).find()
                                : e.name.contains(n) || e.baseName().equals(n);
                        if (m) { todo.add(e); hit = true; }
                    }
                    if (!hit) print("警告: 没有匹配到 \"" + n + "\"");
                }
            }
            if (todo.isEmpty()) { print("没有可提取的条目"); return 1; }

            File dir = new File(out);
            dir.mkdirs();
            int ok = 0, bad = 0;
            long t1 = System.currentTimeMillis();
            for (int i = 0; i < todo.size(); i++) {
                DesktopCore.Entry e = todo.get(i);
                File f = new File(dir, uniqueName(dir, e.baseName(), i));
                try {
                    long ts = System.currentTimeMillis();
                    e.extractTo(f);
                    long cost = System.currentTimeMillis() - ts;
                    boolean lenOk = e.size <= 0 || f.length() == e.size;
                    print(String.format("[%d/%d] %s  %s  %d ms%s", i + 1, todo.size(), f.getName(),
                            RangeClient.humanSize(f.length()), cost,
                            lenOk ? "" : "  ✗ 期望 " + e.size + " 字节"));
                    if (lenOk) ok++; else bad++;
                } catch (Exception ex) {
                    bad++;
                    print("[" + (i + 1) + "/" + todo.size() + "] " + e.name + " 失败: " + ex.getMessage());
                }
            }
            print("完成: " + ok + " 成功, " + bad + " 失败, 用时 "
                    + (System.currentTimeMillis() - t1) + " ms -> " + dir.getAbsolutePath());
            return bad == 0 ? 0 : 1;
        } catch (Exception e) {
            print("错误: " + e.getMessage());
            return 1;
        }
    }

    /** 文件级: --units / --ls / --cat / --tree。 */
    private static int fsCommands(DesktopCore core, boolean showUnits, String unitSel,
                                  String lsPath, String catPath, int treeDepth, String treePath, String out) {
        try {
            if (core.units.isEmpty()) {
                FsBrowser.Fs whole = core.openWholeFs();
                if (whole == null) {
                    print("该源没有可浏览的文件系统 (先看条目列表)");
                    return 1;
                }
                return fsDo(whole, lsPath, catPath, treeDepth, treePath, out);
            }
            print(String.format("%-5s %-24s %-14s %-10s %s", "序号", "单元", "大小", "文件系统", "备注"));
            for (int i = 0; i < core.units.size(); i++) {
                FsBrowser.Unit u = core.units.get(i);
                print(String.format("%-5d %-24s %-14s %-10s %s", i, trunc2(u.name, 24),
                        RangeClient.humanSize(u.size), u.fsType, u.note));
            }
            if (showUnits && lsPath == null && catPath == null && treeDepth < 0) return 0;

            FsBrowser.Unit unit = pickUnit(core, unitSel);
            if (unit == null) { print("没找到单元: " + unitSel); return 1; }
            FsBrowser.Fs fs = core.openFs(unit);
            if (fs == null) {
                print("单元 " + unit.name + " 不是可浏览的文件系统 ("
                        + ("".equals(unit.fsType) ? "未知" : unit.fsType) + ")");
                return 1;
            }
            print("打开 " + fs.kind + " : " + unit.name);
            return fsDo(fs, lsPath, catPath, treeDepth, treePath, out);
        } catch (Exception e) {
            print("错误: " + e.getMessage());
            return 1;
        }
    }

    private static FsBrowser.Unit pickUnit(DesktopCore core, String sel) {
        if (sel == null) return core.units.isEmpty() ? null : core.units.get(0);
        try {
            int i = Integer.parseInt(sel);
            if (i >= 0 && i < core.units.size()) return core.units.get(i);
        } catch (NumberFormatException ignored) {
        }
        for (FsBrowser.Unit u : core.units) if (u.name.contains(sel)) return u;
        return null;
    }

    private static int fsDo(FsBrowser.Fs fs, String lsPath, String catPath, int treeDepth,
                            String treePath, String out) throws Exception {
        if (catPath != null) {
            File dir = new File(out);
            dir.mkdirs();
            String name = catPath.substring(catPath.lastIndexOf('/') + 1);
            if (name.isEmpty()) name = "file.bin";
            File f = new File(dir, name);
            long t0 = System.currentTimeMillis();
            try (java.io.FileOutputStream fos = new java.io.FileOutputStream(f)) {
                fs.readFileTo(catPath, fos);
            }
            print("提取 " + catPath + " -> " + f.getAbsolutePath()
                    + "  " + RangeClient.humanSize(f.length())
                    + "  " + (System.currentTimeMillis() - t0) + " ms");
            return 0;
        }
        if (treeDepth >= 0) {
            String root = treePath.equals("/") ? "" : treePath;
            print("递归列 " + (root.isEmpty() ? "/" : root) + " (深度 " + treeDepth + ")");
            walk(fs, root, treeDepth, 0);
            return 0;
        }
        String dir = lsPath == null ? "/" : lsPath;
        if (dir.equals("/")) dir = "";
        print("目录 " + (dir.isEmpty() ? "/" : dir));
        int n = 0;
        for (FsBrowser.FsEntry e : fs.list(dir)) {
            print(String.format("  %-40s %12s  %s", trunc2(e.name, 40),
                    e.dir ? "-" : RangeClient.humanSize(e.size), e.dir ? "目录" : FsBrowser.typeName(e.type)));
            n++;
        }
        print("共 " + n + " 项");
        return 0;
    }

    private static void walk(FsBrowser.Fs fs, String dir, int depth, int indent) throws Exception {
        if (depth < 0) return;
        for (FsBrowser.FsEntry e : fs.list(dir)) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < indent; i++) sb.append("  ");
            sb.append(e.dir ? "[D] " : "    ").append(e.name);
            if (!e.dir) sb.append("  ").append(RangeClient.humanSize(e.size));
            print(sb.toString());
            if (e.dir) walk(fs, e.path, depth - 1, indent + 1);
        }
    }

    private static String trunc2(String s, int n) {
        return s.length() <= n ? s : s.substring(0, n - 2) + "..";
    }

    private static String trunc(String s, int n) {
        return s.length() <= n ? s : "..." + s.substring(s.length() - (n - 3));
    }

    private static String uniqueName(File dir, String base, int seq) {
        String name = base == null || base.isEmpty() ? ("file" + seq) : base;
        File f = new File(dir, name);
        int k = 1;
        while (f.exists()) {
            int dot = name.lastIndexOf('.');
            String stem = dot < 0 ? name : name.substring(0, dot);
            String ext = dot < 0 ? "" : name.substring(dot);
            f = new File(dir, stem + "_" + (k++) + ext);
        }
        return f.getName();
    }
}
