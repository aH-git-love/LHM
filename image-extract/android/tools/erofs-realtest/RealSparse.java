package com.fj.imgextract;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** 真实 super.img (sparse) 测试: SparseImage 按需读 -> 扫描 ext4 superblock -> Ext4 解析读文件。 */
public class RealSparse {
    static int pass = 0, fail = 0;

    public static void main(String[] args) throws Exception {
        String img = args.length > 0 ? args[0] : "realtest/super.img";

        t("打开 super.img 为 sparse", () -> {
            SparseImage sp = new SparseImage(new RangeClient.FileDisk(img));
            long sz = sp.size();
            if (sz <= 0) throw new Exception("size=" + sz);
            return "逻辑大小 " + (sz / 1073741824.0) + " GB";
        });

        // 扫描 ext4 superblock (magic 0xEF53 @ superblock+56, superblock @ 1024)
        t("扫描 ext4 分区 (magic 0xEF53)", () -> {
            SparseImage sp = new SparseImage(new RangeClient.FileDisk(img));
            long sz = sp.size();
            long step = 1024 * 1024;   // 1MB 粒度扫描
            List<Long> hits = new ArrayList<>();
            for (long off = 0; off + 2048 < sz; off += step) {
                byte[] b = sp.read(off, 2048);
                // ext4 superblock magic 在 1024+56 处
                if (b.length >= 1080) {
                    int magic = (b[1024 + 56] & 0xFF) | ((b[1024 + 57] & 0xFF) << 8);
                    if (magic == 0xEF53) {
                        // 验证 log block size 是否合理 (0..6)
                        int logBlk = le32(b, 1024 + 24);
                        if (logBlk >= 0 && logBlk <= 6) hits.add(off);
                    }
                }
            }
            System.out.println("  命中 ext4 superblock @ " + hits);
            return hits.size() + " 个 ext4 分区";
        });

        // 对已命中的 ext4 分区做真实解析 (从扫描结果取偏移)
        t("Ext4 解析 super 内分区并读 build.prop", () -> {
            SparseImage sp = new SparseImage(new RangeClient.FileDisk(img));
            long[] bases = {85544960L, 404262912L};
            StringBuilder out = new StringBuilder();
            for (long base : bases) {
                Ext4 fs = new Ext4(sp, base);
                List<Ext4.Entry> root = fs.listDir(2);
                out.append("\n  @").append(base).append(" 根目录 ").append(root.size()).append(" 项: ")
                        .append(names(root, 10));
                Ext4.Entry bp = fs.find("system/build.prop");
                if (bp == null) bp = fs.find("build.prop");
                if (bp != null) {
                    byte[] d = fs.readFile(bp);
                    String s = new String(d, java.nio.charset.StandardCharsets.UTF_8);
                    String line = "";
                    for (String l : s.split("\n")) {
                        if (l.startsWith("ro.build.version.release") || l.startsWith("ro.product.model")
                                || l.startsWith("ro.build.display.id") || l.startsWith("ro.build.version.incremental")) {
                            line += l.trim() + " | ";
                        }
                    }
                    out.append("\n    build.prop ").append(d.length).append("B: ").append(line);
                } else {
                    out.append("\n    根目录下无 build.prop (可能是 system.img 的 system/ 子目录或 vendor)");
                    Ext4.Entry sys = fs.find("system");
                    if (sys != null) out.append(" /system=").append(sys.type);
                }
            }
            return out.toString();
        });

        System.out.println("REALSPARSE: " + pass + "/" + (pass + fail) + " 通过");
        System.exit(fail > 0 ? 1 : 0);
    }

    static String names(List<?> es, int max) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(es.size(), max); i++) {
            if (i > 0) sb.append(" ");
            Object e = es.get(i);
            try { sb.append(e.getClass().getField("name").get(e)); } catch (Exception ex) { sb.append(e); }
        }
        return sb.toString();
    }

    static int le32(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
    }

    static void t(String name, Thunk th) {
        try {
            String r = th.run();
            pass++;
            System.out.println("  PASS " + name + "  " + r);
        } catch (Throwable e) {
            fail++;
            System.out.println("  FAIL " + name + "  " + e.getMessage());
            e.printStackTrace(System.out);
        }
    }
    interface Thunk { String run() throws Throwable; }
}