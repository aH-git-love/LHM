package com.fj.imgextract;

import java.util.List;

/** 真实 super.img 内 erofs system 分区测试。 */
public class RealErofs {
    static int pass = 0, fail = 0;

    public static void main(String[] args) throws Exception {
        String img = args[0];
        long base = Long.parseLong(args[1]);
        SparseImage sp = new SparseImage(new RangeClient.FileDisk(img));
        Erofs fs = new Erofs(sp, base);

        t("superblock 解析", () -> {
            return "inos=" + fs.getInos() + " rootNid=" + fs.getRootNid()
                    + " blockSize=" + fs.getBlockSize() + " metaBlk=" + fs.getMetaBlkAddr()
                    + " incompat=0x" + Integer.toHexString(fs.getFeatureIncompat());
        });

        t("root 目录列表", () -> {
            List<Erofs.Entry> root = fs.listDir(fs.getRootNid());
            StringBuilder sb = new StringBuilder(root.size() + " 项: ");
            int shown = 0;
            for (Erofs.Entry e : root) {
                if (e.name.equals(".") || e.name.equals("..")) continue;
                if (shown < 20) { sb.append(e.name).append("(").append(e.size).append("B) "); shown++; }
            }
            return sb.toString();
        });

        t("按路径查找 build.prop", () -> {
            Erofs.Entry e = fs.find("system/build.prop");
            if (e == null) {
                // 也可能直接在根下
                Erofs.Entry e2 = fs.find("build.prop");
                if (e2 == null) throw new Exception("system/build.prop 与 build.prop 都未找到");
                return "build.prop @root size=" + e2.size;
            }
            return "system/build.prop size=" + e.size + " layout=" + e.datalayout;
        });

        t("读取 build.prop 内容", () -> {
            Erofs.Entry e = fs.find("system/build.prop");
            if (e == null) throw new Exception("无 build.prop");
            byte[] d = fs.readFile(fs.readInode(e.nid));
            String s = new String(d, java.nio.charset.StandardCharsets.UTF_8);
            StringBuilder sb = new StringBuilder();
            for (String line : s.split("\n")) {
                if (line.startsWith("ro.build.version.release") || line.startsWith("ro.product.model")
                        || line.startsWith("ro.build.display.id") || line.startsWith("ro.build.version.incremental")
                        || line.startsWith("ro.build.flavor") || line.startsWith("ro.product.name")) {
                    sb.append(line.trim()).append(" | ");
                }
            }
            return d.length + "B: " + sb;
        });

        System.out.println("REALEROFS: " + pass + "/" + (pass + fail) + " 通过");
        System.exit(fail > 0 ? 1 : 0);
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