package com.fj.imgextract;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Offline, memory-only smoke/regression test; no firmware or device required. */
public final class FlashPackageTest {
    private static int checks;

    private static DesktopCore.Entry entry(String name) {
        return entry(name, "zip", false);
    }

    private static DesktopCore.Entry entry(String name, String group, boolean directory) {
        return new DesktopCore.Entry(name, group, 1, directory, "", file -> {
            throw new AssertionError("Advisor invoked an extraction writer");
        });
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }

    private static void has(String report, String... parts) {
        for (String part : parts) check(report.contains(part), "Missing: " + part + "\n" + report);
    }

    private static void lacks(String report, String part) {
        check(!report.contains(part), "Unexpected: " + part + "\n" + report);
    }

    public static void main(String[] args) {
        long start = System.nanoTime();
        String fastboot = FlashPackageAdvisor.analyze(Arrays.asList(
                entry("images/boot.img"), entry("images/BOOT_A.IMG"), entry("images/boot_b.img"),
                entry("images/init_boot_a.img"), entry("images/vendor_boot_b.img"),
                entry("images/vbmeta.img"), entry("images/vbmeta_system_a.img"),
                entry("images/system.img"), entry("images/vendor_b.img"),
                entry("flash_all.bat"), entry("flash_all.sh"), entry("android-info.txt")), "rom.tgz");
        has(fastboot, "无需先转换售后包", "boot_a.img", "boot_b.img", "init_boot_a.img",
                "vendor_boot_b.img", "vbmeta_system_a.img", "system.img", "vendor_b.img",
                "flash_all.bat", "flash_all.sh", "android-info.txt", "A/B 槽位匹配", "下一步提取");
        lacks(fastboot, "本清单未见候选");
        has(fastboot, "并非确认机型", "不联网", "不运行 bat/sh", "不访问真实设备");

        String superReport = FlashPackageAdvisor.analyze(Arrays.asList(
                entry("images/super.img"), entry("super/system_a.img", "super", false),
                entry("payload.bin"), entry("payload.bin/vendor_a.img", "payload", false)), "super.img");
        has(superReport, "LP/sparse", "单个 Android sparse", "已有 super 解包层", "payload 分区提取");

        String chunks = FlashPackageAdvisor.analyze(Arrays.asList(
                entry("images/super.img_sparsechunk.0"), entry("images/super.img_sparsechunk.1")), "rom.zip");
        has(chunks, "super.img_sparsechunk.0", "super.img_sparsechunk.1", "按偏移拼合",
                "未提供分卷重组", "勿直接 concat 伪造 raw");
        String chunkSource = FlashPackageAdvisor.analyze(List.of(), "E:\\rom\\SUPER.IMG_SPARSECHUNK.2");
        has(chunkSource, "来源标签为分卷 sparsechunk", "未提供分卷重组");

        String mtk = FlashPackageAdvisor.analyze(List.of(entry("MTK_Android_scatter.txt")), "mtk.zip");
        has(mtk, "MTK scatter", "仅存在不代表布局有效", "不代表能转官方售后授权");
        String qualcomm = FlashPackageAdvisor.analyze(Arrays.asList(entry("rawprogram0.xml"),
                entry("rawprogram_unsparse.xml"), entry("patch0.xml"),
                entry("prog_firehose_ddr.elf"), entry("prog_firehose_lite.mbn")), "edl.7z");
        has(qualcomm, "rawprogram0.xml", "rawprogram_unsparse.xml", "patch0.xml",
                "prog_firehose_ddr.elf", "prog_firehose_lite.mbn", "不生成售后授权");
        for (String extension : List.of("ofp", "ops", "pac", "ozip", "tar.md5")) {
            String direct = FlashPackageAdvisor.analyze(Collections.emptyList(), "E:\\packages\\ROM." + extension.toUpperCase(Locale.ROOT));
            has(direct, "." + extension, "特殊格式线索", "来源标签只作格式线索", "对应格式和官方工具");
            String nested = FlashPackageAdvisor.analyze(List.of(entry("folder/rom." + extension)), "outer.zip");
            has(nested, "特殊格式线索：." + extension);
        }
        has(FlashPackageAdvisor.analyze(List.of(), "rom.tar.md5"), "无专用尾部校验支持", "实际内容被识别为 TAR");

        String empty = FlashPackageAdvisor.analyze(Collections.emptyList(), "empty-dir");
        has(empty, "0 个文件", "空目录", "来源类型未知", "本清单未见候选", "不等于整包缺失");
        String nullInput = FlashPackageAdvisor.analyze(null, null);
        has(nullInput, "0 个文件", "来源类型未知");
        String unknown = FlashPackageAdvisor.analyze(Arrays.asList(entry("random.dat"),
                entry("boot.img.bak"), entry("notrawprogram0.xml"), entry("notes/boot.img", "zip", true),
                null, entry(null), entry(" ")), "unknown.file");
        has(unknown, "3 个文件", "来源类型未知", "本清单未见候选");
        lacks(unknown, "启动/恢复候选：");
        lacks(unknown, "rawprogram 描述候选：");

        String windows = FlashPackageAdvisor.analyze(List.of(entry("ROM\\IMAGES\\INIT_BOOT_B.IMG")), "rom.zip");
        has(windows, "init_boot_b.img");
        String url = FlashPackageAdvisor.analyze(List.of(), "https://invalid.example/ROM.OFP?download=1#fragment");
        has(url, "特殊格式线索：.ofp");
        for (String archive : List.of("rom.zip", "rom.tar", "rom.tgz", "rom.tar.gz", "rom.7z"))
            has(FlashPackageAdvisor.analyze(List.of(), archive), "来源标签为归档候选", "实际格式识别");
        has(FlashPackageAdvisor.analyze(List.of(), "payload.bin"), "实际 CrAU 识别");
        has(FlashPackageAdvisor.analyze(List.of(), "boot.img"), ".img 不等于已识别分区格式");

        Locale saved = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            has(FlashPackageAdvisor.analyze(List.of(entry("IMAGES/INIT_BOOT.IMG")), "ROM.ZIP"), "init_boot.img");
        } finally {
            Locale.setDefault(saved);
        }
        String repeated = FlashPackageAdvisor.analyze(List.of(entry("images/boot_a.img")), "rom.zip");
        check(repeated.equals(FlashPackageAdvisor.analyze(List.of(entry("images/boot_a.img")), "rom.zip")),
                "Report must be deterministic");
        long elapsedNanos = System.nanoTime() - start;
        check(elapsedNanos < 200_000_000L, "Tests exceeded 200 ms: " + elapsedNanos / 1_000_000L);
        System.out.println("FlashPackageTest OK: " + checks + " checks, " + elapsedNanos / 1_000_000L + " ms");
    }
}
