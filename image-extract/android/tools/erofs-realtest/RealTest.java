package com.fj.imgextract;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;

/**
 * 真实 payload.bin 测试: 列出分区 -> 按需提取指定分区, 提取产物对照 manifest SHA-256。
 * 用法: RealTest <payload.bin> <outdir> [part1,part2,...]
 */
public class RealTest {
    static int pass = 0, fail = 0;
    static String outDir;

    public static void main(String[] args) throws Exception {
        if (args.length < 2) { System.out.println("用法: RealTest <payload.bin> <outdir> [parts]"); return; }
        File payload = new File(args[0]);
        outDir = args[1];
        System.out.println("payload: " + payload.getPath() + " (" + payload.length() + " B)");

        OtaPayload ota = new OtaPayload(new RangeClient.FileDisk(payload.getPath()));
        System.out.println("block_size=" + ota.blockSize + " partitions=" + ota.partitions.size());

        // 全分区 ops 类型统计
        Map<Integer, Integer> typeCnt = new HashMap<>();
        for (OtaPayload.Partition p : ota.partitions) {
            for (OtaPayload.Op op : p.ops) typeCnt.merge(op.type, 1, Integer::sum);
        }
        System.out.println("ops 类型分布: " + typeCnt + " (0=REPLACE 1=REPLACE_BZ 8=REPLACE_XZ 6=ZERO 7=DISCARD)");
        long totalNew = 0;
        for (OtaPayload.Partition p : ota.partitions) {
            totalNew += p.size;
            System.out.println("  分区 " + p.name + " newSize=" + p.size + " ops=" + p.ops.size()
                    + " hash=" + (p.newHash != null ? hex(p.newHash, 8) + "..." : "(无)"));
        }
        System.out.println("全分区 newSize 合计: " + totalNew + " B = " + (totalNew / 1073741824.0) + " GB");

        String[] targets = args.length > 2 ? args[2].split(",") : new String[]{"abl", "boot", "misc"};
        for (String name : targets) {
            t("提取分区 " + name.trim(), () -> {
                String nm = name.trim();
                OtaPayload.Partition pt = ota.findPartition(nm);
                if (pt == null) throw new IOException("payload 中无分区 " + nm);
                File f = new File(outDir, "part_" + nm + ".img");
                FileOutputStream fos = new FileOutputStream(f);
                long t0 = System.currentTimeMillis();
                try {
                    ota.extractPartition(nm, fos);
                } finally {
                    fos.close();
                }
                long ms = System.currentTimeMillis() - t0;
                long sz = f.length();
                // SHA-256 校验
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                byte[] buf = new byte[1 << 20];
                java.io.FileInputStream in = new java.io.FileInputStream(f);
                int n;
                while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
                in.close();
                byte[] got = md.digest();
                String msg;
                if (pt.newHash != null && pt.newHash.length == 32) {
                    boolean ok = MessageDigest.isEqual(got, pt.newHash);
                    msg = ok ? "SHA-256 一致 ✓" : "SHA-256 不符! got=" + hex(got, 8) + " want=" + hex(pt.newHash, 8);
                    if (!ok) throw new IOException(msg);
                } else {
                    msg = "manifest 无 hash, 本机 SHA-256=" + hex(got, 8) + "...";
                }
                System.out.println("  -> " + f.getPath() + " " + sz + " B  耗时 " + ms + "ms  " + msg);
                // 探测产物类型
                try {
                    PartitionTable.Result r = PartitionTable.parse(new RangeClient.FileDisk(f.getPath()));
                    if (r != null) {
                        System.out.println("     分区表: " + r.kind + " parts=" + r.parts.size());
                        for (PartitionTable.Part p : r.parts) {
                            System.out.println("       part" + p.idx + " " + p.type + " " + p.fsType
                                    + " @" + p.startLba + "+" + p.sectors + " " + p.sizeHuman());
                        }
                    } else {
                        System.out.println("     无分区表 (raw 镜像)");
                    }
                } catch (Exception e) {
                    System.out.println("     分区表解析跳过: " + e.getMessage());
                }
                return sz + " B";
            });
        }
        System.out.println("REALTEST: " + pass + "/" + (pass + fail) + " 通过");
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

    static String hex(byte[] b, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(n, b.length); i++) sb.append(String.format("%02x", b[i]));
        return sb.toString();
    }
}
