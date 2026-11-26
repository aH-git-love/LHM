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
        print("  ImgExtract <源> --all --threads 4        CPU 并行提取（0 自动，1 顺序）");
        print("  ImgExtract <源> --get X --out <目录>     指定输出目录 (默认 ./out)");
        print("  ImgExtract <源> --filter <关键字>        列表只显示匹配项");
        print("  ImgExtract gui                           打开图形界面");
        print("  ImgExtract <源> --package-info           线刷包/售后包目录特征诊断");
        print("  ImgExtract --lsdir <目录> --package-info  已解包线刷目录诊断");
        print("  ImgExtract --download <URL> --out <文件> 内置多连接下载/继续");
        print("    --connections 4 --limit-kib 0 --sha256 HASH（可选）");
        print("    --referer URL --cookie VALUE（可选；下载模式 --out 为文件）");
        print("");
        print("  <源> 可以是 https 直链, 也可以是本地 .img/.zip/.tgz/.tar/.bin");
        print("  条目名支持子串匹配; 正则写成 --get '<pattern>' --regex");
        print("");
        print("文件级浏览 (分区表 / LP 分区 / erofs / ext4 / fat32 / ntfs):");
        print("  ImgExtract <源> --units                列出可浏览单元 (分区等)");
        print("  ImgExtract <源> --unit 3 --ls /        列目录");
        print("  ImgExtract <源> --unit 3 --path /etc --tree 2    从 /etc 递归 2 层");
        print("  ImgExtract <源> --unit 3 --ls /etc     列子目录");
        print("  ImgExtract <源> --unit 3 --cat /etc/build.prop --out dir");
        print("  ImgExtract <源> --unit 3 --tree        递归列整棵 (默认 3 层)");
        print("  --unit 接受序号或名字子串; 整个镜像是 FS 时可省略");
        print("");
        print("本地目录 (不走镜像):");
        print("  ImgExtract --lsdir <目录> --filter <关键字>     递归列文件");
        print("  ImgExtract --copydir <目录> --out <目录>        按相对路径拷出来");
        print("");
        print("镜像内搜索:");
        print("  ImgExtract <源> --search <关键字>               递归搜路径, 命中进表");
    }

    public static int run(String[] args) {
        if (args.length == 0) { usage(); return 0; }
        if ("--download".equals(args[0])) return DownloadCli.run(args);
        List<String> names = new ArrayList<>();
        boolean all = false, regex = false, showUnits = false, packageInfo = false;
        String out = "out", filter = null, unitSel = null, lsPath = null, catPath = null;
        String lsDir = null, searchKw = null;
        boolean copyDir = false;
        int extractionThreads = 0;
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
                case "--regex":
                    regex = true;
                    // 也允许 --regex <pattern> 直接把模式写在后面
                    if (i + 1 < args.length && !args[i + 1].startsWith("-")) {
                        names.add(args[++i]);
                    }
                    break;
                case "--out": case "-o":
                    if (++i < args.length) out = args[i];
                    break;
                case "--filter": case "-f":
                    if (++i < args.length) filter = args[i];
                    break;
                case "--threads":
                    try {
                        if (++i >= args.length) throw new IllegalArgumentException();
                        extractionThreads = Integer.parseInt(args[i]);
                        if (extractionThreads < 0 || extractionThreads > 16) throw new IllegalArgumentException();
                    } catch (IllegalArgumentException ex) {
                        print("--threads 需要 0–16 的整数，0 为自动"); return 2;
                    }
                    break;
                case "--package-info": packageInfo = true; break;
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
                case "--lsdir":
                    if (++i < args.length) lsDir = args[i];
                    break;
                case "--copydir":
                    if (++i < args.length) { lsDir = args[i]; copyDir = true; }
                    break;
                case "--search":
                    if (++i < args.length) searchKw = args[i];
                    break;
                case "--help": case "-h": usage(); return 0;
                default:
                    if (a.startsWith("-")) { print("未知参数: " + a); usage(); return 2; }
                    if (src == null) src = a;
                    else { print("多余的参数: " + a); usage(); return 2; }
            }
        }
        // 本地目录模式：不碰镜像解析, 也不需要 src
        if (lsDir != null) {
            if (packageInfo) {
                print(FlashPackageAdvisor.analyze(LocalScan.scan(new File(lsDir), "", 0), lsDir));
                return 0;
            }
            return localDirMode(new java.io.File(lsDir), filter, out, copyDir);
        }
        if (src == null) { usage(); return 2; }

        DesktopCore core = new DesktopCore(new DesktopCore.Log() {
            private long lastProgress;
            @Override public void log(String s) { print(s); }
            @Override public void progress(int pct, String note) {
                long now = System.nanoTime();
                if (now - lastProgress >= 1_000_000_000L) {
                    lastProgress = now;
                    print("进度 " + pct + "% " + note);
                }
            }
        }, Locations.tmpDir());
        try {
            long t0 = System.currentTimeMillis();
            RangeClient.Disk disk = DesktopCore.open(src);
            core.load(disk, src);
            long ms = System.currentTimeMillis() - t0;
            print("条目数: " + core.entries.size() + "  (解析 " + ms + " ms)");
            if (packageInfo) print(FlashPackageAdvisor.analyze(core.entries, src));
            if (searchKw != null) {
                return searchMode(core, unitSel, searchKw, out);
            }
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

            if (!all && names.isEmpty() && !showUnits && lsPath == null && catPath == null
                    && treeDepth < 0) return 0;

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
            long t1 = System.currentTimeMillis();
            core.prepareExtraction();
            core.phaseLabel = "批量提取";
            print("CPU 可用逻辑核 " + Runtime.getRuntime().availableProcessors()
                    + "，解包并发上限 " + (extractionThreads == 0 ? ExtractionEngine.defaultThreads() : extractionThreads));
            ExtractionEngine.Result result = ExtractionEngine.extract(core, todo, dir, false,
                    extractionThreads, () -> Thread.currentThread().isInterrupted(),
                    (entry, output, error, millis, completed, count) -> {
                        if (error == null) print(String.format("[%d/%d] %s  %s  %d ms", completed, count,
                                output.getName(), RangeClient.humanSize(output.length()), millis));
                        else print("[" + completed + "/" + count + "] " + entry.name + " 失败: " + error.getMessage());
                    });
            print("完成: " + result.succeeded + " 成功, " + result.failed + " 失败, 用时 "
                    + (System.currentTimeMillis() - t1) + " ms -> " + dir.getAbsolutePath());
            return result.cancelled || result.failed != 0 ? 1 : 0;
        } catch (Exception e) {
            print("错误: " + e.getMessage());
            if (packageInfo) print(FlashPackageAdvisor.analyze(core.entries, src));
            return 1;
        } finally {
            core.close();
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

    /** 本地目录：--lsdir 列文件, --copydir 顺带拷到输出目录。 */
    private static int localDirMode(java.io.File dir, String filter, String out, boolean copy) {
        if (!dir.isDirectory()) { print("不是目录: " + dir); return 2; }
        java.util.List<DesktopCore.Entry> list = LocalScan.scan(dir, filter, 0);
        long total = 0;
        print(String.format("%-6s %-58s %12s", "序号", "相对路径", "大小"));
        for (int i = 0; i < list.size(); i++) {
            DesktopCore.Entry e = list.get(i);
            total += Math.max(0, e.size);
            print(String.format("%-6d %-58s %12s", i, trunc(e.name, 58), RangeClient.humanSize(e.size)));
        }
        print("合计 " + list.size() + " 个文件, " + RangeClient.humanSize(total));
        if (!copy) return 0;
        java.io.File dirOut = new java.io.File(out, "copydir_" + System.currentTimeMillis() / 1000);
        int ok = 0, bad = 0;
        for (DesktopCore.Entry e : list) {
            java.io.File f = LocalScan.safeTarget(dirOut, e.name);
            try {
                f.getParentFile().mkdirs();
                e.extractTo(f);
                ok++;
            } catch (Exception ex) {
                bad++;
                print("  ✗ " + e.name + ": " + ex.getMessage());
            }
        }
        print("拷贝完成: " + ok + " 成功, " + bad + " 失败 -> " + dirOut.getAbsolutePath());
        return bad == 0 ? 0 : 1;
    }

    /** 在镜像里递归搜关键字。 */
    private static int searchMode(DesktopCore core, String unitSel, String kw, String out) {
        FsBrowser.Fs fs;
        try {
            if (core.units.isEmpty()) {
                fs = core.openWholeFs();
            } else {
                FsBrowser.Unit unit = pickUnit(core, unitSel);
                if (unit == null) { print("没找到单元: " + unitSel); return 2; }
                fs = core.openFs(unit);
            }
        } catch (Exception e) {
            print("打开文件系统失败: " + e.getMessage());
            return 2;
        }
        if (fs == null) {
            // 归档类源 (zip/tar/7z) 没有文件系统, 退一步搜条目名
            java.util.List<DesktopCore.Entry> hits = new java.util.ArrayList<>();
            for (DesktopCore.Entry e : core.entries) {
                if (e.name.toLowerCase().contains(kw.toLowerCase())) hits.add(e);
            }
            print(String.format("%-6s %-58s %12s", "序号", "条目", "大小"));
            for (int i = 0; i < hits.size(); i++) {
                print(String.format("%-6d %-58s %12s", i, trunc(hits.get(i).name, 58),
                        RangeClient.humanSize(hits.get(i).size)));
            }
            print("命中 " + hits.size() + " 项 (按条目名匹配)");
            return 0;
        }
        java.util.List<FsBrowser.FsEntry> hits = new java.util.ArrayList<>();
        walkSearch(fs, "/", kw.toLowerCase(), hits, 0);
        print(String.format("%-6s %-58s %12s", "序号", "路径", "大小"));
        for (int i = 0; i < hits.size(); i++) {
            FsBrowser.FsEntry e = hits.get(i);
            print(String.format("%-6d %-58s %12s", i, trunc(e.path, 58), RangeClient.humanSize(e.size)));
        }
        print("命中 " + hits.size() + " 项" + (hits.size() >= 5000 ? " (已截断)" : ""));
        return 0;
    }

    private static void walkSearch(FsBrowser.Fs fs, String dir, String kw,
                                   java.util.List<FsBrowser.FsEntry> hits, int depth) {
        if (depth > 12 || hits.size() >= 5000) return;
        java.util.List<FsBrowser.FsEntry> kids;
        try {
            kids = fs.list(dir);
        } catch (Exception e) {
            return;
        }
        for (FsBrowser.FsEntry en : kids) {
            if (hits.size() >= 5000) return;
            String p = en.path == null ? "" : en.path;
            if (p.toLowerCase().contains(kw)) hits.add(en);
            if (en.dir) walkSearch(fs, p.startsWith("/") ? p : "/" + p, kw, hits, depth + 1);
        }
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
