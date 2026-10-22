package com.fj.imgextract;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 真实 ishtar 包测试: GPT 分区表解析 + 官方 CRC 清单对照。 */
public class RealGpt {
    static int pass = 0, fail = 0;
    static String imgDir;

    public static void main(String[] args) throws Exception {
        imgDir = args.length > 0 ? args[0] : "realtest/img";

        // 官方 crclist 对照表
        Map<String, String> crc = new HashMap<>();
        for (String line : Files.readAllLines(Paths.get(imgDir + "/crclist.txt"), StandardCharsets.UTF_8)) {
            if (line.startsWith("CRC")) continue;
            String[] p = line.trim().split("\\s+");
            if (p.length == 2) crc.put(p[0], p[1]);
        }
        System.out.println("官方 crclist: " + crc.size() + " 项");

        // 1. GPT 分区表解析 (gpt_main0-5, gpt_both0-2) —— 4K 扇区 UFS
        // 小米按物理分区切分多份 GPT 表, 各自只含该 UFS LUN 的分区
        String[] gptFiles = {"gpt_main0.bin", "gpt_main1.bin", "gpt_main2.bin", "gpt_main3.bin",
                "gpt_main4.bin", "gpt_main5.bin", "gpt_both0.bin", "gpt_both1.bin", "gpt_both2.bin"};
        int totalParts = 0;
        for (String gf : gptFiles) {
            t("GPT 解析 " + gf, () -> {
                PartitionTable.Result r = PartitionTable.parse(new RangeClient.FileDisk(imgDir + "/" + gf));
                if (r == null) throw new IOException("未识别");
                if (!"GPT".equals(r.kind)) throw new IOException("kind=" + r.kind);
                if (r.parts.isEmpty()) throw new IOException("无分区");
                return r.parts.size() + " 分区, 扇区 " + r.sectorSize + "B, " + r.gptCrcNote;
            });
        }
        // 汇总分区名集合 (跨表收集, 验证关键分区存在)
        Map<String, String> allParts = new HashMap<>();
        for (String gf : gptFiles) {
            PartitionTable.Result r = PartitionTable.parse(new RangeClient.FileDisk(imgDir + "/" + gf));
            if (r != null) for (PartitionTable.Part p : r.parts) allParts.put(p.gptName, gf);
        }
        System.out.println("跨表收集分区: " + allParts.size() + " 个唯一名");
        t("关键分区存在性 (boot_a/vendor_boot_a/super/misc)", () -> {
            for (String need : new String[]{"boot_a", "vendor_boot_a", "init_boot_a", "super", "misc", "recovery_a", "dtbo_a"}) {
                if (!allParts.containsKey(need)) throw new IOException("缺分区 " + need);
            }
            return "7/7 存在";
        });

        // 2. 提取产物对照官方 CRC (crclist.txt)
        t("CRC 对照 boot_ab", () -> crcCheck("boot.img", "boot_ab", crc));
        t("CRC 对照 init_boot_ab", () -> crcCheck("init_boot.img", "init_boot_ab", crc));
        t("CRC 对照 misc", () -> crcCheck("misc.img", "misc", crc));
        t("CRC 对照 dtbo_ab", () -> crcCheck("dtbo.img", "dtbo_ab", crc));
        t("CRC 对照 vendor_boot_ab", () -> crcCheck("vendor_boot.img", "vendor_boot_ab", crc));
        t("CRC 对照 recovery_ab", () -> crcCheck("recovery.img", "recovery_ab", crc));
        t("CRC 对照 vbmeta_system_ab", () -> crcCheck("vbmeta_system.img", "vbmeta_system_ab", crc));

        // 3. abl.elf 也是 crclist 项? crclist 用 abl_ab, 但包内文件名 abl.elf
        t("CRC 对照 abl_ab (abl.elf)", () -> crcCheck("abl.elf", "abl_ab", crc));

        System.out.println("REALGPT: " + pass + "/" + (pass + fail) + " 通过");
        System.exit(fail > 0 ? 1 : 0);
    }

    static String crcCheck(String file, String key, Map<String, String> crc) throws IOException {
        File f = new File(imgDir + "/" + file);
        if (!f.exists()) throw new IOException("缺少 " + file);
        int c = crc32(f);
        String got = String.format("%08x", c);
        String want = crc.get(key);
        if (want == null) throw new IOException("crclist 无 " + key);
        want = want.replace("0x", "").toLowerCase();
        if (!got.equals(want)) throw new IOException(file + " CRC " + got + " != 官方 " + want);
        return file + " " + got + " == 官方 ✓";
    }

    static int crc32(File f) throws IOException {
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        byte[] buf = new byte[1 << 20];
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        int n;
        while ((n = in.read(buf)) > 0) crc.update(buf, 0, n);
        in.close();
        return (int) crc.getValue();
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
