package com.fj.imgextract;

/** 完整校验 build.prop 全部属性。 */
public class RealErofsPropFull {
    public static void main(String[] args) throws Exception {
        String img = args[0];
        long base = Long.parseLong(args[1]);
        SparseImage sp = new SparseImage(new RangeClient.FileDisk(img));
        Erofs fs = new Erofs(sp, base);
        Erofs.Entry e = fs.find("etc/build.prop");
        byte[] d = fs.readFile(fs.readInode(e.nid));
        String s = new String(d, java.nio.charset.StandardCharsets.UTF_8);
        String[] lines = s.split("\n");
        System.out.println("总行数: " + lines.length);
        for (String line : lines) {
            String t = line.trim();
            if (t.startsWith("ro.") || t.startsWith("persist.") || t.startsWith("sys.")
                    || t.startsWith("vendor.") || t.startsWith("dalvik.") || t.startsWith("pm.")
                    || t.startsWith("debug.") || t.startsWith("media.")) {
                System.out.println("  " + t);
            }
        }
        // 校验: 文件尾部是否有截断迹象 (以关键标志结尾)
        System.out.println("尾部64B文本: " + new String(d, Math.max(0, d.length - 64), Math.min(64, d.length)).replace("\n", "\\n"));
        System.exit(0);
    }
}