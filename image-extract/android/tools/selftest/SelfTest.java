package com.fj.imgextract;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 产品组件本地自测: 7z/OTA/MBR/GPT/FAT32/NTFS/ext4。 */
public class SelfTest {
    static int pass = 0, fail = 0;

    public static void main(String[] args) throws Exception {
        String dir = args.length > 0 ? args[0]
                : "android/tools/selftest/fixtures";
        File base = new File(dir);

        // ---- 1. 7z ----
        t("7z 列出文件", () -> {
            SevenZ sz = new SevenZ(new RangeClient.FileDisk(new File(base, "test.7z").getPath()));
            List<SevenZ.FEntry> fs = sz.getFiles();
            Map<String, Long> meta = read7zMeta(base);
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, Long> me : meta.entrySet()) {
                boolean found = false;
                for (SevenZ.FEntry fe : fs) {
                    if (fe.name.equals(me.getKey()) && fe.size == me.getValue()) found = true;
                }
                if (!found) sb.append("缺 ").append(me.getKey()).append("; ");
            }
            if (sb.length() > 0) throw new IOException(sb.toString());
            return "列出 " + fs.size() + " 个文件";
        });
        t("7z 提取文件 (a.txt/b.bin/c中文.txt)", () -> {
            SevenZ sz = new SevenZ(new RangeClient.FileDisk(new File(base, "test.7z").getPath()));
            Map<String, Long> meta = read7zMeta(base);
            Map<String, byte[]> expect = read7zContent(base);
            for (Map.Entry<String, byte[]> me : expect.entrySet()) {
                SevenZ.FEntry hit = null;
                for (SevenZ.FEntry fe : sz.getFiles()) if (fe.name.equals(me.getKey())) { hit = fe; break; }
                if (hit == null) throw new IOException("找不到 " + me.getKey());
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                sz.extractFile(sz.getFiles().indexOf(hit), out);
                byte[] got = out.toByteArray();
                if (!crcEq(got, me.getValue())) throw new IOException(me.getKey() + " CRC 不符 got=" + crc(got) + " want=" + crc(me.getValue()));
            }
            return "3/3 提取 CRC 一致";
        });

        // ---- 2. OTA ----
        t("OTA 解析+提取 system", () -> {
            OtaPayload ota = new OtaPayload(new RangeClient.FileDisk(new File(base, "ota_payload.bin").getPath()));
            if (ota.partitions.isEmpty()) throw new IOException("无分区");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ota.extractPartition("system", out);
            byte[] got = out.toByteArray();
            byte[] want = Files.readAllBytes(Paths.get(new File(base, "ota_expect_system.bin").getPath()));
            if (!crcEq(got, want)) throw new IOException("system CRC 不符 got=" + crc(got) + " want=" + crc(want) + " len " + got.length + "/" + want.length);
            return "system " + got.length + "B CRC 一致";
        });

        // ---- 3. MBR ----
        t("MBR 分区表", () -> {
            PartitionTable.Result r = PartitionTable.parse(new RangeClient.FileDisk(new File(base, "disk_mbr.img").getPath()));
            if (!"MBR".equals(r.kind)) throw new IOException("kind=" + r.kind);
            if (r.parts.size() < 3) throw new IOException("分区数 " + r.parts.size());
            PartitionTable.Part p0 = r.parts.get(0);
            if (!p0.type.equals("0C") || p0.startLba != 2048 || p0.sectors != 1000)
                throw new IOException("分区0 " + p0.type + " @" + p0.startLba + "+" + p0.sectors);
            if (!r.parts.get(1).type.equals("07") || !r.parts.get(2).type.equals("83"))
                throw new IOException("分区1/2 类型错误");
            return r.parts.size() + " 个分区, 类型 " + r.parts.get(0).type + "/" + r.parts.get(1).type + "/" + r.parts.get(2).type;
        });

        // ---- 4. GPT ----
        t("GPT 分区表", () -> {
            PartitionTable.Result r = PartitionTable.parse(new RangeClient.FileDisk(new File(base, "disk_gpt.img").getPath()));
            if (!"GPT".equals(r.kind)) throw new IOException("kind=" + r.kind);
            if (r.parts.size() < 2) throw new IOException("分区数 " + r.parts.size());
            PartitionTable.Part p0 = r.parts.get(0);
            if (!p0.gptName.equals("Boot") || p0.startLba != 2048)
                throw new IOException("分区0 name=" + p0.gptName + " @" + p0.startLba);
            if (!r.parts.get(1).gptName.equals("System")) throw new IOException("分区1 name=" + r.parts.get(1).gptName);
            return r.parts.size() + " 个分区: " + p0.gptName + "/" + r.parts.get(1).gptName;
        });

        // ---- 5. FAT32 ----
        t("FAT32 读文件", () -> {
            Fat32 fs = new Fat32(new RangeClient.FileDisk(new File(base, "fat32.img").getPath()), 0);
            Fat32.DirEntry e = fs.find("HELLO.TXT");
            if (e == null) throw new IOException("HELLO.TXT 未找到");
            byte[] got = fs.readFile(e);
            byte[] want = Files.readAllBytes(Paths.get(new File(base, "fat32_expect.bin").getPath()));
            if (!crcEq(got, want)) throw new IOException("内容不符 got=" + new String(got) + " want=" + new String(want));
            return "HELLO.TXT " + got.length + "B 一致";
        });

        // ---- 6. NTFS ----
        t("NTFS 读文件", () -> {
            Ntfs fs = new Ntfs(new RangeClient.FileDisk(new File(base, "ntfs.img").getPath()), 0);
            Ntfs.Entry e = fs.find("hello.txt");
            if (e == null) throw new IOException("hello.txt 未找到");
            byte[] got = fs.readFile(e);
            byte[] want = Files.readAllBytes(Paths.get(new File(base, "ntfs_expect.bin").getPath()));
            if (!crcEq(got, want)) throw new IOException("内容不符 got=" + new String(got) + " want=" + new String(want));
            return "hello.txt " + got.length + "B 一致";
        });

        // ---- 7. ext4 ----
        t("ext4 读文件", () -> {
            Ext4 fs = new Ext4(new RangeClient.FileDisk(new File(base, "ext4.img").getPath()), 0);
            Ext4.Entry e = fs.find("hello.txt");
            if (e == null) throw new IOException("hello.txt 未找到");
            byte[] got = fs.readFile(e);
            byte[] want = Files.readAllBytes(Paths.get(new File(base, "ext4_expect.bin").getPath()));
            if (!crcEq(got, want)) throw new IOException("内容不符 got=" + new String(got) + " want=" + new String(want));
            return "hello.txt " + got.length + "B 一致";
        });

        System.out.println("SELFTEST: " + pass + "/" + (pass + fail) + " 通过");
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

    static Map<String, Long> read7zMeta(File base) throws IOException {
        Map<String, Long> m = new HashMap<>();
        List<String> lines = Files.readAllLines(Paths.get(new File(base, "_7z_meta.txt").getPath()), StandardCharsets.UTF_8);
        for (int i = 0; i + 2 < lines.size(); i += 3) m.put(lines.get(i), Long.parseLong(lines.get(i + 2)));
        return m;
    }
    static Map<String, byte[]> read7zContent(File base) throws IOException {
        Map<String, byte[]> m = new HashMap<>();
        List<String> lines = Files.readAllLines(Paths.get(new File(base, "_7z_meta.txt").getPath()), StandardCharsets.UTF_8);
        for (int i = 0; i + 2 < lines.size(); i += 3) {
            String fn = lines.get(i);
            m.put(fn, Files.readAllBytes(Paths.get(new File(base, "_7zsrc/" + fn).getPath())));
        }
        return m;
    }
    static boolean crcEq(byte[] a, byte[] b) { return crc(a) == crc(b) && a.length == b.length; }
    static int crc(byte[] b) {
        java.util.zip.CRC32 c = new java.util.zip.CRC32();
        c.update(b);
        return (int) c.getValue();
    }
}
