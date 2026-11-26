package com.fj.imgextract;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 本地目录提取：把一个普通文件夹当源，按关键字/后缀筛出文件，再按相对路径落到输出目录。
 *
 * 和镜像提取的区别只在于数据来自本机磁盘，不走 RangeClient。为了让上层的
 * 提取流程（进度、取消、日志）完全复用，这里产出同样是 DesktopCore.Entry，
 * 只是 writer 换成了文件拷贝，group 标记为 "local"。
 */
public final class LocalScan {

    private LocalScan() {
    }

    /** 单次扫描最多收这么多条，防止有人把整盘当选目录把内存撑爆。 */
    public static final int MAX_ITEMS = 200000;

    /** 递归深度上限。 */
    public static final int MAX_DEPTH = 24;

    public static final String GROUP = "local";

    /**
     * 扫目录。
     *
     * @param root   源目录
     * @param filter 关键字，多个用空格分隔；支持 *.ext 通配；空表示全都要
     * @param max    返回上限（<=0 用 MAX_ITEMS）
     */
    public static List<DesktopCore.Entry> scan(File root, String filter, int max) {
        final List<DesktopCore.Entry> out = new ArrayList<>();
        if (root == null || !root.exists()) return out;
        final int cap = max > 0 ? max : MAX_ITEMS;
        final String[] pats = splitPatterns(filter);
        walk(root, root, pats, out, cap, 0);
        return out;
    }

    private static void walk(File root, File dir, String[] pats,
                             List<DesktopCore.Entry> out, int cap, int depth) {
        if (out.size() >= cap || depth > MAX_DEPTH) return;
        File[] kids = dir.listFiles();
        if (kids == null) return;
        java.util.Arrays.sort(kids, (a, b) -> {
            if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
            return a.getName().compareToIgnoreCase(b.getName());
        });
        for (File f : kids) {
            if (out.size() >= cap) return;
            if (f.isDirectory()) {
                walk(root, f, pats, out, cap, depth + 1);
                continue;
            }
            String rel = relative(root, f);
            if (!matches(rel, pats)) continue;
            final File src = f;
            out.add(new DesktopCore.Entry(
                    rel, GROUP, f.length(), false, "本地文件",
                    o -> copy(src, o)));
        }
    }

    /** 相对路径，分隔符统一成 '/'。 */
    public static String relative(File root, File f) {
        String r = root.getAbsoluteFile().toURI().relativize(f.getAbsoluteFile().toURI()).getPath();
        if (r == null || r.isEmpty()) r = f.getName();
        if (r.endsWith("/")) r = r.substring(0, r.length() - 1);
        return r;
    }

    static String[] splitPatterns(String filter) {
        if (filter == null) return new String[0];
        String t = filter.trim();
        if (t.isEmpty()) return new String[0];
        return t.split("\\s+");
    }

    /** 任一模式命中即算命中；全是包含匹配，带 * 或 ? 的按通配匹配整段相对路径。 */
    static boolean matches(String rel, String[] pats) {
        if (pats.length == 0) return true;
        String low = rel.toLowerCase();
        for (String p : pats) {
            String s = p.toLowerCase();
            if (s.indexOf('*') >= 0 || s.indexOf('?') >= 0) {
                if (glob(s, low)) return true;
            } else if (low.contains(s)) {
                return true;
            }
        }
        return false;
    }

    private static boolean glob(String pat, String s) {
        StringBuilder rx = new StringBuilder();
        for (int i = 0; i < pat.length(); i++) {
            char c = pat.charAt(i);
            if (c == '*') rx.append(".*");
            else if (c == '?') rx.append('.');
            else if ("\\.[]{}()+-^$|".indexOf(c) >= 0) rx.append('\\').append(c);
            else rx.append(c);
        }
        try {
            return java.util.regex.Pattern.compile(rx.toString()).matcher(s).find();
        } catch (Exception e) {
            return false;
        }
    }

    private static void copy(File src, File out) throws Exception {
        File parent = out.getParentFile();
        if (parent != null) parent.mkdirs();
        try (FileInputStream in = new FileInputStream(src);
             FileOutputStream os = new FileOutputStream(out)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("已取消");
                os.write(buf, 0, n);
            }
        }
    }

    /**
     * 落盘时的相对路径清洗：挡住 ".."、绝对路径、Windows 保留名，
     * 保证不会跑出输出目录（和 Entry.baseName 一个思路，只是保留层级）。
     */
    public static File safeTarget(File dir, String rel) {
        String[] segs = rel.replace('\\', '/').split("/");
        List<String> keep = new ArrayList<>();
        for (String s : segs) {
            String t = s.trim();
            if (t.isEmpty() || ".".equals(t) || "..".equals(t)) continue;
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < t.length(); i++) {
                char c = t.charAt(i);
                if (c < 32 || "<>:\"|?*".indexOf(c) >= 0) sb.append('_');
                else sb.append(c);
            }
            String clean = sb.toString();
            if (clean.matches("(?i)con|prn|aux|nul|com[1-9]|lpt[1-9]")) clean = "_" + clean;
            while (clean.endsWith(".") || clean.endsWith(" ")) clean = clean.substring(0, clean.length() - 1);
            if (clean.isEmpty()) continue;
            if (clean.length() > 120) clean = clean.substring(0, 120);
            keep.add(clean);
        }
        if (keep.isEmpty()) keep.add("file");
        File cur = dir;
        for (String s : keep) cur = new File(cur, s);
        return cur;
    }
}
