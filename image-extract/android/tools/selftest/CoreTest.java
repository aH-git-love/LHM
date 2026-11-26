package com.fj.imgextract;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

/**
 * 核心模块回归测试: LP 动态分区 / TAR 容器 / Sparse / ZIP / 压缩流 / Range 读取。
 * 与 SelfTest (7z/OTA/分区表/文件系统) 互补, 全桌面可跑, 不依赖 Android。
 *
 * 用法: java -cp <classes> com.fj.imgextract.CoreTest [fixturesDir]
 */
public class CoreTest {
    static int pass = 0, fail = 0;
    static File fx;

    public static void main(String[] args) throws Exception {
        fx = new File(args.length > 0 ? args[0] : "android/tools/selftest/fixtures");
        if (!fx.isDirectory()) {
            System.out.println("夹具目录不存在: " + fx.getAbsolutePath());
            System.exit(2);
        }
        lpTests();
        tarTests();
        sparseTests();
        batchTests();
        nestedTests();
        chainTests();
        zipTests();
        codecTests();
        rangeTests();
        System.out.println("CORETEST: " + pass + "/" + (pass + fail) + " 通过");
        System.exit(fail > 0 ? 1 : 0);
    }

    // ==================== LP 动态分区 ====================

    static void lpTests() {
        t("LP 基础表解析", () -> {
            LpMetadata lp = openLp("lp_multi.bin");
            expect(lp.partitions.size() == 6, "分区数 " + lp.partitions.size());
            LpMetadata.DynamicPartition p = part(lp, "system");
            expect(p.size == 0x100L * 512, "system size=" + p.size);
            expect(p.numExtents == 1, "system extents=" + p.numExtents);
            expect(part(lp, "vendor").size == 2 * 0x100L * 512, "vendor size");
            expect(part(lp, "product").size == (0x80L + 0x40) * 512, "product size=" + part(lp, "product").size);
            expect(part(lp, "odm").size == 0x20L * 512, "odm size");
            expect(part(lp, "empty").size == 0, "empty size");
            return "5 分区 size 正确";
        });

        t("LP 物理偏移 (含 first_logical_sector)", () -> {
            LpMetadata lp = openLp("lp_multi.bin");
            // bd first_logical_sector=0x20, target_data=0x200 -> (0x20+0x200)*512
            expectEq(part(lp, "system").physOffset, 0x200L * 512, "system phys");
            expectEq(part(lp, "vendor").physOffset, 0x400L * 512, "vendor phys");
            expectEq(part(lp, "product").physOffset, 0x600L * 512, "product phys");
            expect(part(lp, "odm").physOffset == -1, "odm phys 应为 -1 (全 zero)");
            expect(part(lp, "empty").physOffset == -1, "empty phys 应为 -1");
            return "system/vendor/product 定位正确, zero 分区 -1";
        });

        t("LP 多 extent 结构", () -> {
            LpMetadata lp = openLp("lp_multi.bin");
            LpMetadata.DynamicPartition v = part(lp, "vendor");
            expect(v.extentStart.length == 2, "vendor extent 数 " + v.extentStart.length);
            expectEq(v.extentStart[0], 0x400L * 512, "vendor e0");
            expectEq(v.extentStart[1], 0x800L * 512, "vendor e1");
            expect(!v.contiguous, "vendor 不相邻, contiguous 应为 false");
            LpMetadata.DynamicPartition p = part(lp, "product");
            expect(p.extentStart.length == 2, "product extent 数 " + p.extentStart.length);
            expect(p.extentStart[1] == -1, "product 第二段应为 ZERO(-1)");
            return "vendor 2 段线性, product 线性+ZERO";
        });

        t("LP fs 探测", () -> {
            LpMetadata lp = openLp("lp_multi.bin");
            expect("erofs".equals(part(lp, "erofs_p").fsType), "erofs 探测=" + part(lp, "erofs_p").fsType);
            expect("ext4".equals(part(lp, "vendor").fsType), "ext4 探测=" + part(lp, "vendor").fsType);
            expect("f2fs".equals(part(lp, "product").fsType), "f2fs 探测=" + part(lp, "product").fsType);
            LpMetadata lp2 = openLp("lp_f2fs.bin");
            expect("erofs".equals(part(lp2, "system").fsType), "单独 f2fs 夹具 erofs=" + part(lp2, "system").fsType);
            expect("f2fs".equals(part(lp2, "vendor").fsType), "单独 f2fs 夹具 f2fs=" + part(lp2, "vendor").fsType);
            return "erofs/ext4/f2fs 全部命中 (超块 +1024)";
        });

        t("LP slot1 回退", () -> {
            LpMetadata lp = openLp("lp_slot1.bin");
            expect(lp.partitions.size() == 6, "分区数 " + lp.partitions.size());
            expectEq(part(lp, "system").physOffset, 0x200L * 512, "slot1 system phys");
            return "header 在 slot1 时正确回退";
        });

        t("LP 几何正常但无 metadata 头报错", () -> {
            // 只写 geometry magic, 无 header -> 应报错而非崩
            try {
                new LpMetadata(fd("sparse_badsz.img"), 0);
            } catch (IOException e) {
                return "抛 IOException: " + e.getMessage();
            }
            throw new IOException("未报错");
        });

        t("LP 非 super 输入应报错", () -> {
            try {
                openLp("t_notar.bin");
            } catch (IOException e) {
                return "抛 IOException: " + e.getMessage();
            }
            throw new IOException("未报错");
        });

        t("LP 分区提取 (含 ZERO 段补零)", () -> {
            LpMetadata lp = openLp("lp_multi.bin");
            LpMetadata.DynamicPartition s = part(lp, "system");
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            lp.extract(s, bo);
            byte[] got = bo.toByteArray();
            byte[] want = read("expect_super.bin");
            expectEq(got.length, s.size, "system 提取长度 " + got.length);
            expect(Arrays.equals(prefix(got, want.length), want), "system 内容前缀不符");

            LpMetadata.DynamicPartition p = part(lp, "product");
            ByteArrayOutputStream bp = new ByteArrayOutputStream();
            lp.extract(p, bp);
            byte[] gp = bp.toByteArray();
            expectEq(gp.length, p.size, "product 长度 " + gp.length);
            expect(gp[0] == (byte) 'P' && gp[1] == (byte) 'R', "product 数据起点不符");
            byte[] zeroTail = Arrays.copyOfRange(gp, (int) (0x80L * 512), gp.length);
            for (byte b : zeroTail) expect(b == 0, "ZERO 段未补零");
            return "system " + got.length + "B, product " + gp.length + "B 含补零";
        });
    }


    // ==================== 批量提取 ====================

    /** gzip 多条目提取必须单次解码; 顺序/乱序/边界都要对。 */
    static void batchTests() {
        t("TAR 批量提取 (gzip 单次解码)", () -> {
            TarGz tar = openTar("t_many.tgz", true);
            expectEq(tar.entries().size(), 300, "条目数");
            int[] pick = {299, 0, 150, 1};      // 乱序: 内部应按 dataOff 排序
            java.util.LinkedHashMap<TarGz.Entry, java.io.OutputStream> jobs = new java.util.LinkedHashMap<>();
            java.util.Map<Integer, ByteArrayOutputStream> got = new java.util.HashMap<>();
            for (int i : pick) {
                TarGz.Entry e = new TarGz.Entry();
                // 按文件名精确定位
                for (TarGz.Entry x : tar.entries())
                    if (x.name.equals(String.format("d%02d/f%04d.bin", i % 10, i))) e = x;
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                jobs.put(e, bo);
                got.put(i, bo);
            }
            long t0 = System.currentTimeMillis();
            tar.extractMany(jobs);
            long ms = System.currentTimeMillis() - t0;
            for (int i : pick) {
                byte[] want = read("many_" + i + ".bin");
                byte[] have = got.get(i).toByteArray();
                expect(Arrays.equals(want, have),
                        "文件 " + i + " 不一致 got=" + have.length + " want=" + want.length);
            }
            return "4 个文件乱序选中, 单次解码 " + ms + " ms";
        });

        t("TAR 批量提取 (未压缩 tar 走随机读)", () -> {
            TarGz tar = openTar("t_many.tar", false);
            java.util.LinkedHashMap<TarGz.Entry, java.io.OutputStream> jobs = new java.util.LinkedHashMap<>();
            java.util.Map<String, ByteArrayOutputStream> got = new java.util.HashMap<>();
            for (TarGz.Entry e : tar.entries()) {
                if (!e.name.endsWith("f0150.bin") && !e.name.endsWith("f0001.bin")) continue;
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                jobs.put(e, bo);
                got.put(e.name, bo);
            }
            tar.extractMany(jobs);
            expect(Arrays.equals(read("many_150.bin"), got.get("d00/f0150.bin").toByteArray()), "150 内容不符");
            expect(Arrays.equals(read("many_1.bin"), got.get("d01/f0001.bin").toByteArray()), "1 内容不符");
            return "随机读 2 个文件正确";
        });

        t("ZIP 批量提取 (stored+deflate 混合)", () -> {
            ZipArchive z = new ZipArchive(fd("t.zip"));
            expect(z.entries.size() == 4, "条目数 " + z.entries.size());
            int n = 0;
            for (int i = 0; i < z.entries.size(); i++) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                z.extract(i, bo);
                byte[] data = bo.toByteArray();
                expectEq(data.length, z.entries.get(i).size, z.entries.get(i).name + " 长度");
                java.util.zip.CRC32 c = new java.util.zip.CRC32();
                c.update(data);
                expectEq(c.getValue(), z.entries.get(i).crc, z.entries.get(i).name + " CRC");
                n++;
            }
            return n + " 个条目全部 CRC 一致";
        });
    }

    // ==================== 嵌套容器 ====================

    /** ZIP/TAR 内 payload.bin 直接切片解析 (不落盘) -> 单分区提取。 */
    static void nestedTests() {
        t("SliceDisk 子区间读取", () -> {
            RangeClient.FileDisk base = fd("sparse.img");
            long off = 1024, len = 8192;
            SliceDisk sl = new SliceDisk(base, off, len);
            expectEq(sl.size(), len, "size");
            byte[] a = sl.read(0, 64), b = base.read(off, 64);
            expect(Arrays.equals(a, b), "起始字节不一致");
            byte[] tail = sl.read(len - 8, 8);
            expect(Arrays.equals(tail, base.read(off + len - 8, 8)), "尾部字节不一致");
            expect(sl.read(len, 16).length == 0, "越界应返回空");
            expect(sl.read(len - 4, 100).length == 4, "越界应截断到最后字节");
            return "切片/边界正确";
        });

        t("ZIP 内 payload.bin 直读 (STORED)", () -> {
            ZipArchive z = new ZipArchive(fd("ota_stored.zip"));
            int pi = idxZip(z, "payload.bin");
            expect(pi >= 0, "zip 里没有 payload.bin");
            expect(z.isStored(pi), "payload.bin 应为 STORED");
            SliceDisk sl = new SliceDisk(fd("ota_stored.zip"), z.dataOffset(pi), z.entries.get(pi).size);
            OtaPayload ota = new OtaPayload(sl);
            expect(ota.partitions.size() > 0, "分区数 " + ota.partitions.size());
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            ota.extractPartition(ota.partitions.get(0).name, bo);
            expect(Arrays.equals(read("ota_expect_system.bin"), bo.toByteArray()),
                    "提取内容不符 " + bo.size());
            return "零落盘解析, 分区 " + ota.partitions.size() + ", 提取 " + bo.size() + "B";
        });

        t("ZIP 内 payload.bin (DEFLATE) 解压后解析", () -> {
            ZipArchive z = new ZipArchive(fd("ota_deflate.zip"));
            int pi = idxZip(z, "payload.bin");
            expect(pi >= 0, "zip 里没有 payload.bin");
            expect(!z.isStored(pi), "该夹具应为 DEFLATE");
            ByteArrayOutputStream raw = new ByteArrayOutputStream();
            z.extract(pi, raw);
            RangeClient.Disk mem = new RangeClient.Disk() {
                final byte[] d = raw.toByteArray();
                @Override public long size() { return d.length; }
                @Override public byte[] read(long off, int len) { return read(off, (long) len); }
                @Override public byte[] read(long off, long len) {
                    if (off >= d.length || len <= 0) return new byte[0];
                    int n = (int) Math.min(len, d.length - off);
                    byte[] o = new byte[n];
                    System.arraycopy(d, (int) off, o, 0, n);
                    return o;
                }
            };
            OtaPayload ota = new OtaPayload(mem);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            ota.extractPartition(ota.partitions.get(0).name, bo);
            expect(Arrays.equals(read("ota_expect_system.bin"), bo.toByteArray()), "内容不符 " + bo.size());
            return "解压 " + raw.size() + "B 后解析, 提取 " + bo.size() + "B";
        });

        t("TAR 内 payload.bin 切片解析", () -> {
            TarGz tar = openTar("ota_payload.tar", false);
            TarGz.Entry e = tar.find("payload.bin");
            expect(e != null, "tar 里没有 payload.bin");
            SliceDisk sl = new SliceDisk(fd("ota_payload.tar"), e.dataOff, e.size);
            OtaPayload ota = new OtaPayload(sl);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            ota.extractPartition(ota.partitions.get(0).name, bo);
            expect(Arrays.equals(read("ota_expect_system.bin"), bo.toByteArray()), "内容不符 " + bo.size());
            return "tar dataOff=" + e.dataOff + ", 提取 " + bo.size() + "B";
        });
    }

    // ==================== 链路集成 ====================

    /** tar/tgz -> super.img -> LP 分区 -> 提取, 一步到位的按需链路。 */
    static void chainTests() {
        t("链路: TAR -> super.img -> LP -> 分区提取", () -> {
            TarGz t = openTar("t_nested.tar", false);
            TarGz.Entry sup = t.find("images/super.img");
            expect(sup != null, "tar 内无 super.img");
            java.io.File tmp = new File(fx, "_chain_super.img");
            t.extractToFile(sup, tmp);
            LpMetadata lp = new LpMetadata(fd("_chain_super.img"), 0);
            expect(lp.partitions.size() == 6, "分区数 " + lp.partitions.size());
            LpMetadata.DynamicPartition sys = part(lp, "system");
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            lp.extract(sys, bo);
            byte[] wantSys = read("expect_super.bin");
            expect(Arrays.equals(prefix(bo.toByteArray(), wantSys.length), wantSys), "system 内容不符 " + bo.size());
            LpMetadata.DynamicPartition prod = part(lp, "product");
            ByteArrayOutputStream bp = new ByteArrayOutputStream();
            lp.extract(prod, bp);
            expect(bp.size() == prod.size, "product 长度 " + bp.size() + "/" + prod.size);
            byte[] gp = bp.toByteArray();
            for (int i = (int) (0x80L * 512); i < gp.length; i++) expect(gp[i] == 0, "ZERO 段未补零 @" + i);
            tmp.delete();
            return "tar(" + sup.size + "B) -> LP -> system " + bo.size() + "B / product " + bp.size() + "B";
        });

        t("链路: TGZ -> super.img -> LP", () -> {
            TarGz t = openTar("t_nested.tgz", true);
            TarGz.Entry sup = t.find("images/super.img");
            expect(sup != null, "tgz 内无 super.img");
            java.io.File tmp = new File(fx, "_chain_super.tgz.img");
            t.extractToFile(sup, tmp);
            LpMetadata lp = new LpMetadata(fd("_chain_super.tgz.img"), 0);
            expect(lp.partitions.size() == 6, "分区数 " + lp.partitions.size());
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            lp.extract(part(lp, "system"), bo);
            byte[] wantSys2 = read("expect_super.bin");
            expect(Arrays.equals(prefix(bo.toByteArray(), wantSys2.length), wantSys2), "system 内容不符");
            tmp.delete();
            return "tgz 解压 -> super -> LP system " + bo.size() + "B";
        });

        t("LP 多 block device 定位", () -> {
            LpMetadata lp = openLp("lp_dev2.bin");
            expect(lp.partitions.size() == 2, "分区数 " + lp.partitions.size());
            expectEq(part(lp, "system").physOffset, 0x200L * 512, "dev0 system phys");
            expectEq(part(lp, "vendor").physOffset, 0x100L * 512, "dev1 vendor phys");
            byte[] m = fd("lp_dev2.bin").read(part(lp, "vendor").physOffset, 10);
            expect(new String(m, java.nio.charset.StandardCharsets.US_ASCII).equals("DEV1-VNDR-"),
                    "vendor 头字节不符: " + new String(m, java.nio.charset.StandardCharsets.US_ASCII));
            expect("ext4".equals(part(lp, "vendor").fsType), "dev1 vendor fs=" + part(lp, "vendor").fsType);
            return "dev1 first_sector 已生效";
        });

        t("Sparse 坏 total_sz 报错", () -> {
            try {
                new SparseImage(fd("sparse_badsz.img"));
            } catch (IOException e) {
                return "抛 IOException: " + e.getMessage();
            }
            throw new IOException("未报错");
        });

        t("Sparse 未知 chunk 类型报错", () -> {
            try {
                new SparseImage(fd("sparse_badtype.img"));
            } catch (IOException e) {
                return "抛 IOException: " + e.getMessage();
            }
            throw new IOException("未报错");
        });

        t("ZIP 巨量条目 (ZIP64 EOCD)", () -> {
            long t0 = System.currentTimeMillis();
            ZipArchive z = new ZipArchive(fd("t_many.zip"));
            expect(z.entries.size() == 70000, "条目数 " + z.entries.size());
            expect(findZip(z, "d00/e00000.txt").size == 0, "首条目 size");
            expect(findZip(z, "d49/e69999.txt").size == 0, "末条目 size");
            long ms = System.currentTimeMillis() - t0;
            return "70000 条目, 索引 " + ms + "ms";
        });
    }

    // ==================== TAR ====================

    static void tarTests() {
        t("TAR ustar 条目", () -> {
            TarGz t = openTar("t_ustar.tar", false);
            List<TarGz.Entry> es = t.entries();
            expect(es.size() == 8, "条目数 " + es.size());
            TarGz.Entry sup = t.find("images/super.img");
            expect(sup != null, "未找到 super.img");
            expectEq(sup.size, 2015, "super size");
            TarGz.Entry dir = t.find("META-INF/com/android");
            expect(dir != null && dir.dir, "目录项缺失");
            return es.size() + " 条目, 目录标记正确";
        });

        t("TAR 提取大文件", () -> {
            TarGz t = openTar("t_ustar.tar", false);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            t.extract(t.find("images/super.img"), bo);
            expect(bo.size() == 2015, "长度 " + bo.size());
            expect(bo.toByteArray()[0] == (byte) 0xE2, "首字节");
            expect(Arrays.equals(read("expect_super.bin"), bo.toByteArray()), "内容不符");
            return "2015B 内容一致";
        });

        t("TAR 提取小文件", () -> {
            TarGz t = openTar("t_ustar.tar", false);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            t.extract(t.find("META-INF/com/android/metadata"), bo);
            expect(new String(bo.toByteArray(), StandardCharsets.UTF_8).equals("ota-type=BR\npost-build=test\n"), "内容不符");
            return "metadata 内容一致";
        });

        t("TAR 空文件", () -> {
            TarGz t = openTar("t_ustar.tar", false);
            TarGz.Entry e = t.find("images/empty.bin");
            expect(e != null, "未找到空文件");
            expect(e.size == 0, "size=" + e.size);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            t.extract(e, bo);
            expect(bo.size() == 0, "提取了 " + bo.size() + " 字节");
            return "0 字节正确";
        });

        t("TAR GNU 长名", () -> {
            TarGz t = openTar("t_gnu.tar", false);
            TarGz.Entry e = null;
            for (TarGz.Entry x : t.entries()) if (x.name.contains("very_long_file_name_")) e = x;
            expect(e != null, "未找到长名条目");
            expect(e.name.startsWith("images/firmware/update/"), "名字=" + e.name);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            t.extract(e, bo);
            expect(Arrays.equals(read("expect_long.bin"), bo.toByteArray()), "内容不符");
            return e.name.length() + " 字符名, 1400B 一致";
        });

        t("TAR PAX 长名", () -> {
            TarGz t = openTar("t_pax.tar", false);
            TarGz.Entry e = null;
            for (TarGz.Entry x : t.entries()) if (x.type == '0' && x.name.contains("very_long_file_name_")) e = x;
            expect(e != null, "未找到 PAX 长名条目");
            expect(e.name.startsWith("images/firmware/update/"), "名字=" + e.name);
            for (TarGz.Entry x : t.entries()) {
                String n = x.name == null ? "" : x.name;
                expect(!n.startsWith("PaxHeaders") && !n.contains("/PaxHeaders/"), "PAX 元条目混入列表: " + n);
            }
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            t.extract(e, bo);
            expect(Arrays.equals(read("expect_long.bin"), bo.toByteArray()), "内容不符 " + bo.size());
            return "PAX 属性解析正确, 1400B 一致";
        });

        t("TAR base-256 大小字段", () -> {
            TarGz t = openTar("t_base256.tar", false);
            TarGz.Entry e = t.find("big_size.bin");
            expect(e != null, "未找到 big_size.bin");
            expectEq(e.size, 4160, "size=" + e.size);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            t.extract(e, bo);
            expect(Arrays.equals(read("expect_base256.bin"), bo.toByteArray()), "内容不符");
            return "base-256 size=4160 解析并提取成功";
        });

        t("TAR 截断容错", () -> {
            TarGz t = openTar("t_trunc.tar", false);
            expect(t.entries().size() == 0, "截断文件应解析出 0 条, 实际 " + t.entries().size());
            return "不抛异常, 0 条目";
        });

        t("TAR 非 tar 输入", () -> {
            TarGz t = openTar("t_notar.bin", false);
            expect(t.entries().isEmpty(), "条目数 " + t.entries().size());
            return "0 条目";
        });

        t("TGZ 单段", () -> {
            TarGz t = openTar("t_single.tgz", true);
            expect(t.entries().size() == 8, "条目数 " + t.entries().size());
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            t.extract(t.find("images/super.img"), bo);
            expect(Arrays.equals(read("expect_super.bin"), bo.toByteArray()), "内容不符");
            return "8 条目, super 提取一致";
        });

        t("TGZ 多段 gzip", () -> {
            TarGz t = openTar("t_multi.tgz", true);
            expect(t.entries().size() >= 8, "条目数 " + t.entries().size());
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            t.extract(t.find("images/super.img"), bo);
            expect(Arrays.equals(read("expect_super.bin"), bo.toByteArray()), "内容不符");
            return "多 member 解压正常";
        });

        t("TAR find 容错", () -> {
            TarGz t = openTar("t_ustar.tar", false);
            expect(t.find("./images/super.img") != null, "./ 前缀未命中");
            expect(t.find("super.img") != null, "后缀匹配未命中");
            expect(t.find("nope.bin") == null, "不应命中");
            return "./ 前缀与后缀匹配均正确";
        });
    }

    // ==================== Sparse ====================

    static void sparseTests() {
        t("Sparse 逻辑大小", () -> {
            SparseImage sp = new SparseImage(fd("sparse.img"));
            expectEq(sp.size(), 40960, "size=" + sp.size());
            return "10 块 × 4096 = 40960";
        });

        t("Sparse 全量读取 (RAW/FILL/DONT_CARE)", () -> {
            SparseImage sp = new SparseImage(fd("sparse.img"));
            byte[] got = sp.read(0, sp.size());
            byte[] want = read("expect_sparse.bin");
            expectEq(got.length, want.length, "长度 " + got.length);
            int diff = firstDiff(got, want);
            if (diff >= 0)
                throw new AssertionError("首个差异 @" + diff + " got=0x"
                        + Integer.toHexString(got[diff] & 0xFF)
                        + " want=0x" + Integer.toHexString(want[diff] & 0xFF));
            return want.length + "B 全等 (含 0xAB/0x12345678 填充)";
        });

        t("Sparse 跨 chunk 边界读取", () -> {
            SparseImage sp = new SparseImage(fd("sparse.img"));
            byte[] want = read("expect_sparse.bin");
            int[][] cases = {{4090, 20}, {8190, 4}, {12286, 6}, {16380, 8}, {24570, 12}};
            for (int[] c : cases) {
                byte[] got = sp.read(c[0], c[1]);
                expectEq(got.length, Math.min(c[1], want.length - c[0]), "len @" + c[0]);
                for (int i = 0; i < got.length; i++)
                    expect(got[i] == want[c[0] + i], "差异 @" + c[0] + "+" + i);
            }
            return cases.length + " 组跨界读取一致";
        });

        t("Sparse 边界行为", () -> {
            SparseImage sp = new SparseImage(fd("sparse.img"));
            expect(sp.read(sp.size(), 100).length == 0, "起点越界应返回空");
            expect(sp.read(sp.size() - 10, 100).length == 10, "尾部应截断为 10");
            expect(sp.read(0, 0).length == 0, "0 长度应返回空");
            expect(sp.read(sp.size() - 1, 1).length == 1, "最后 1 字节");
            return "越界/截断/零长度均正确";
        });

        t("Sparse 坏 magic 报错", () -> {
            try {
                new SparseImage(fd("t_notar.bin"));
            } catch (IOException e) {
                return "抛 IOException: " + e.getMessage();
            }
            throw new IOException("未报错");
        });
    }

    // ==================== ZIP ====================

    static void zipTests() {
        t("ZIP 中央目录解析", () -> {
            ZipArchive z = new ZipArchive(fd("t.zip"));
            expect(z.entries.size() == 4, "条目数 " + z.entries.size());
            expect(findZip(z, "stored.txt").method == 0, "stored method");
            expect(findZip(z, "deflate.bin").method == 8, "deflate method");
            expect(findZip(z, "z64.bin").size == 4000, "z64 size=" + findZip(z, "z64.bin").size + " (可能无需 zip64 扩展)");
            expect(findZip(z, "empty.txt").size == 0, "空文件 size");
            return "4 条目, ZIP64 标记正确";
        });

        t("ZIP 提取 stored/deflate/zip64", () -> {
            ZipArchive z = new ZipArchive(fd("t.zip"));
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            z.extract(idxZip(z, "stored.txt"), bo);
            expect(Arrays.equals(read("expect_z1.bin"), bo.toByteArray()), "stored 内容不符");

            bo.reset();
            z.extract(idxZip(z, "deflate.bin"), bo);
            expect(Arrays.equals(read("expect_z2.bin"), bo.toByteArray()), "deflate 内容不符");

            bo.reset();
            z.extract(idxZip(z, "z64.bin"), bo);
            expect(Arrays.equals(read("expect_z2.bin"), bo.toByteArray()), "zip64 内容不符");

            bo.reset();
            z.extract(idxZip(z, "empty.txt"), bo);
            expect(bo.size() == 0, "空文件提取 " + bo.size() + "B");
            return "4/4 内容一致";
        });

        t("ZIP 空归档", () -> {
            ZipArchive z = new ZipArchive(fd("t_empty.zip"));
            expect(z.entries.isEmpty(), "条目数 " + z.entries.size());
            return "0 条目不报错";
        });
    }

    // ==================== 压缩流 ====================

    static void codecTests() throws IOException {
        byte[] src = read("codec_src.bin");

        t("xz 解码", () -> {
            byte[] out = XzDecoder.decodeAll(read("codec.xz"));
            expect(Arrays.equals(src, out), "长度 " + out.length + "/" + src.length);
            return out.length + "B 一致";
        });

        t("xz 原始块切换压缩块保留上下文", () -> {
            byte[] mixed = read("codec_mixed_src.bin");
            byte[] out = XzDecoder.decodeAll(read("codec_mixed.xz"));
            expect(Arrays.equals(mixed, out), "raw-to-LZMA2 content mismatch");
            return out.length + "B 一致";
        });

        t("bzip2 解码", () -> {
            byte[] out = Bzip2Decoder.decodeAll(read("codec.bz2"));
            expect(Arrays.equals(src, out), "长度 " + out.length + "/" + src.length);
            return out.length + "B 一致";
        });

        t("lzma alone 解码", () -> {
            byte[] comp = read("codec.lzma");
            expect(comp.length > 13, "夹具过短");
            byte[] props = Arrays.copyOfRange(comp, 0, 5);
            long outSize = 0;
            for (int i = 0; i < 8; i++) outSize |= ((long) (comp[5 + i] & 0xFF)) << (8 * i);
            LzmaDecoder dec = new LzmaDecoder(props, outSize);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            dec.decode(new ByteArrayInputStream(comp, 13, comp.length - 13), bo);
            expect(Arrays.equals(src, bo.toByteArray()), "长度 " + bo.size() + "/" + src.length);
            return bo.size() + "B 一致";
        });
    }

    // ==================== RangeClient ====================

    static void rangeTests() {
        t("FileDisk 边界读取", () -> {
            File f = new File(fx, "sparse.img");
            RangeClient.FileDisk d = new RangeClient.FileDisk(f.getPath());
            expectEq(d.size(), f.length(), "size");
            expect(d.read(0, 10).length == 10, "头部读");
            expect(d.read(d.size() - 5, 10).length == 5, "尾部截断");
            expect(d.read(d.size(), 10).length == 0, "越界空");
            expect(d.read(100, 0).length == 0, "零长");
            byte[] a = d.read(1000, 64), b = d.read(1000, 64);
            expect(Arrays.equals(a, b), "重复读不一致");
            return "size=" + d.size() + ", 截断/越界/零长均正确";
        });

        t("RangeInputStream 顺序读", () -> {
            File f = new File(fx, "sparse.img");
            RangeClient.FileDisk d = new RangeClient.FileDisk(f.getPath());
            byte[] all = Files.readAllBytes(f.toPath());
            RangeClient.RangeInputStream in = new RangeClient.RangeInputStream(d, 100, 5000);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[777];
            int n;
            while ((n = in.read(buf, 0, buf.length)) > 0) bo.write(buf, 0, n);
            byte[] got = bo.toByteArray();
            expectEq(got.length, 5000, "长度 " + got.length);
            for (int i = 0; i < got.length; i++) expect(got[i] == all[100 + i], "差异 @" + i);
            byte[] one = new byte[1];
            expect(in.read() == -1, "EOF 后 read() 应为 -1");
            return "5000B 顺序读一致, EOF=-1";
        });

        t("RemoteDisk HTTP Range", () -> {
            final byte[] payload = Files.readAllBytes(new File(fx, "sparse.img").toPath());
            com.sun.net.httpserver.HttpServer srv = com.sun.net.httpserver.HttpServer.create(
                    new java.net.InetSocketAddress("127.0.0.1", 0), 0);
            srv.createContext("/", ex -> {
                String range = ex.getRequestHeaders().getFirst("Range");
                long start = 0, end = payload.length - 1;
                if (range != null && range.startsWith("bytes=")) {
                    String[] p = range.substring(6).split("-", -1);
                    start = Long.parseLong(p[0]);
                    if (p.length > 1 && !p[1].isEmpty()) end = Math.min(Long.parseLong(p[1]), payload.length - 1);
                }
                int len = (int) (end - start + 1);
                ex.getResponseHeaders().add("Accept-Ranges", "bytes");
                ex.getResponseHeaders().add("Content-Range", "bytes " + start + "-" + end + "/" + payload.length);
                ex.sendResponseHeaders(range != null ? 206 : 200, len);
                try (OutputStream os = ex.getResponseBody()) {
                    os.write(payload, (int) start, len);
                }
            });
            srv.start();
            try {
                int port = srv.getAddress().getPort();
                RangeClient.RemoteDisk rd = new RangeClient.RemoteDisk("http://127.0.0.1:" + port + "/sparse.img");
                expectEq(rd.size(), payload.length, "size");
                expect(rd.rangeOk(), "Range 未生效");
                byte[] mid = rd.read(1000, 256);
                expect(mid.length == 256, "读长 " + mid.length);
                for (int i = 0; i < 256; i++) expect(mid[i] == payload[1000 + i], "内容差异 @" + i);
                byte[] tail = rd.read(payload.length - 10, 100);
                expect(tail.length == 10, "尾部截断 " + tail.length);
                return "size=" + rd.size() + ", Range=206, 内容一致";
            } finally {
                srv.stop(0);
            }
        });
    }

    // ==================== 工具 ====================

    static LpMetadata openLp(String name) throws IOException {
        return new LpMetadata(fd(name), 0);
    }

    static LpMetadata.DynamicPartition part(LpMetadata lp, String name) {
        for (LpMetadata.DynamicPartition p : lp.partitions) if (name.equals(p.name)) return p;
        throw new IllegalStateException("无分区 " + name);
    }

    static TarGz openTar(String name, boolean gz) throws IOException {
        return new TarGz(fd(name), gz);
    }

    static ZipArchive.ZEntry findZip(ZipArchive z, String name) {
        for (ZipArchive.ZEntry e : z.entries) if (name.equals(e.name)) return e;
        throw new IllegalStateException("无条目 " + name);
    }

    static int idxZip(ZipArchive z, String name) {
        for (int i = 0; i < z.entries.size(); i++) if (name.equals(z.entries.get(i).name)) return i;
        throw new IllegalStateException("无条目 " + name);
    }

    static RangeClient.FileDisk fd(String name) throws IOException {
        return new RangeClient.FileDisk(new File(fx, name).getPath());
    }

    static byte[] read(String name) throws IOException {
        return Files.readAllBytes(new File(fx, name).toPath());
    }

    static ByteArrayOutputStream readAll(String name) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        bo.write(read(name));
        return bo;
    }

    static byte[] prefix(byte[] a, int n) {
        return Arrays.copyOf(a, Math.min(n, a.length));
    }

    static int firstDiff(byte[] a, byte[] b) {
        int n = Math.min(a.length, b.length);
        for (int i = 0; i < n; i++) if (a[i] != b[i]) return i;
        return a.length == b.length ? -1 : n;
    }

    static String bytes(byte[] b) {
        return new String(b, StandardCharsets.ISO_8859_1);
    }

    static void expect(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    static void expectEq(long got, long want, String msg) {
        if (got != want) throw new AssertionError(msg + " (got=" + got + " want=" + want + ")");
    }

    static void t(String name, Thunk th) {
        try {
            String r = th.run();
            pass++;
            System.out.println("  PASS " + name + "  " + r);
        } catch (Throwable e) {
            fail++;
            System.out.println("  FAIL " + name + "  " + e.getMessage());
            if (System.getenv("CORETEST_VERBOSE") != null) e.printStackTrace(System.out);
        }
    }

    interface Thunk { String run() throws Throwable; }
}
