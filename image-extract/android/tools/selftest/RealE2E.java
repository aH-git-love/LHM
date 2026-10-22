package com.fj.imgextract;

import com.fj.imgextract.*;
import java.io.*;
import java.util.*;

/**
 * 真机链路冒烟测试 (需要本机存在刷机包):
 *   java RealE2E <tgz|super.img|tar> [分区名...]
 * 1) tgz/tar: 扫条目 -> 提取 super.img -> LP -> 分区 -> erofs
 * 2) 裸 super.img (sparse): LP -> 分区 -> erofs
 * 3) 裸 super.img (raw, 未 sparse): LP -> 分区 -> erofs
 */
public class RealE2E {
    static int pass = 0, fail = 0;

    public static void main(String[] args) throws Exception {
        String path = args[0];
        List<String> picks = args.length > 1 ? Arrays.asList(args[1].split(","))
                : Arrays.asList("mi_ext_a", "odm_dlkm_a", "system_a");

        SparseImage sp = null;
        RangeClient.Disk disk;
        if (path.endsWith(".img")) {
            RangeClient.FileDisk fd = new RangeClient.FileDisk(path);
            byte[] head = fd.read(0, 4);
            if ((head[0] & 0xFF) == 0x3A && (head[1] & 0xFF) == 0xFF) {
                System.out.println("== 裸 sparse super.img ==");
                sp = new SparseImage(fd);
                disk = sp;
                System.out.printf("  sparse 解包: 逻辑 %s, 文件 %s%n",
                        RangeClient.humanSize(sp.size()), RangeClient.humanSize(fd.size()));
            } else {
                System.out.println("== 裸 raw super.img (未 sparse) ==");
                disk = fd;
            }
        } else {
            System.out.println("== " + path.substring(path.lastIndexOf('/') + 1) + " ==");
            TarGz tg = new TarGz(new RangeClient.FileDisk(path), path.endsWith(".gz") || path.endsWith(".tgz"));
            check("条目数 > 0", tg.entries().size() > 0, tg.entries().size() + " 条");
            TarGz.Entry sup = null;
            for (TarGz.Entry e : tg.entries()) if (e.name.endsWith("super.img")) { sup = e; break; }
            check("包内含 super.img", sup != null, sup == null ? "未找到" : RangeClient.humanSize(sup.size));
            File f = new File(System.getProperty("java.io.tmpdir"), "fj-e2e-super.img");
            tg.extractToFile(sup, f);
            sp = new SparseImage(new RangeClient.FileDisk(f.getPath()));
            disk = sp;
            System.out.printf("  提取 super.img: %s -> 逻辑 %s%n",
                    RangeClient.humanSize(f.length()), RangeClient.humanSize(sp.size()));
        }

        LpMetadata lp = new LpMetadata(disk, 0);
        System.out.println("== LP 分区表 (" + lp.partitions.size() + ") ==");
        check("分区数 > 0", lp.partitions.size() > 0, lp.partitions.size() + " 个");
        int nonZero = 0, erofs = 0;
        for (LpMetadata.DynamicPartition p : lp.partitions) {
            if (p.size > 0) nonZero++;
            if ("erofs".equals(p.fsType)) erofs++;
        }
        System.out.printf("  非空分区 %d, erofs %d%n", nonZero, erofs);
        check("有非空分区", nonZero > 0, nonZero + " 个非空");
        check("erofs 探测命中", erofs > 0, erofs + "/" + lp.partitions.size());

        File dir = new File(System.getProperty("java.io.tmpdir"), "fj-e2e");
        dir.mkdirs();
        for (String name : picks) {
            LpMetadata.DynamicPartition dp = null;
            for (LpMetadata.DynamicPartition p : lp.partitions) if (p.name.equals(name)) dp = p;
            if (dp == null) { System.out.println("  [跳过] " + name + " 不存在"); continue; }
            File out = new File(dir, name + ".img");
            long s = System.currentTimeMillis();
            try (FileOutputStream fos = new FileOutputStream(out)) {
                if (dp.isLinear()) {
                    long done = 0;
                    byte[] buf = new byte[1 << 20];
                    while (done < dp.size) {
                        int want = (int) Math.min(buf.length, dp.size - done);
                        byte[] b = disk.read(dp.physOffset + done, want);
                        if (b.length == 0) break;
                        fos.write(b);
                        done += b.length;
                    }
                } else {
                    lp.extract(dp, fos);
                }
            }
            long ms = System.currentTimeMillis() - s;
            System.out.printf("  %-14s %-11s -> %9d B  %5d ms  (%s, %d extent)%n",
                    name, RangeClient.humanSize(dp.size), out.length(), ms,
                    dp.isLinear() ? "线性直读" : "多段/ZERO 补零", dp.extentStart.length);
            check(name + " 提取长度正确", out.length() == dp.size, out.length() + " / " + dp.size);

            RangeClient.FileDisk fd = new RangeClient.FileDisk(out.getPath());
            byte[] m = fd.read(1024, 4);
            long magic = (m[0] & 0xFFL) | ((m[1] & 0xFFL) << 8) | ((m[2] & 0xFFL) << 16) | ((m[3] & 0xFFL) << 24);
            check(name + " erofs magic", magic == 0xE0F5E1E2L, "magic=0x" + Long.toHexString(magic));
            if (magic == 0xE0F5E1E2L) {
                Erofs er = new Erofs(fd, 0, fd.size());
                List<Erofs.Entry> root = er.listDir(er.rootNidDbg());
                check(name + " erofs 根目录可列", root.size() > 0, root.size() + " 项");
                for (Erofs.Entry e : root) {
                    if (e.type == 1 && e.size > 0) {
                        byte[] data = er.readFile(er.readInode(e.nid));
                        check(name + " 文件内容可读 " + e.name, data.length == e.size, data.length + " / " + e.size);
                        break;
                    }
                }
            }
        }

        System.out.println();
        System.out.printf("真机链路: %d 通过, %d 失败%n", pass, fail);
        if (fail > 0) System.exit(1);
    }

    static void check(String what, boolean ok, String detail) {
        if (ok) { pass++; System.out.printf("  [OK]   %-34s %s%n", what, detail); }
        else { fail++; System.out.printf("  [FAIL] %-34s %s%n", what, detail); }
    }
}
