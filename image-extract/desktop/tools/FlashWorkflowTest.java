package com.fj.imgextract;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Actual archive -> offline advice -> image extraction, without running scripts. */
public final class FlashWorkflowTest {
    static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
    public static void main(String[] args) throws Exception {
        Path work = Files.createTempDirectory("flash-workflow-");
        DesktopCore core = new DesktopCore(s -> {}, work.toFile());
        try {
            byte[] boot = new byte[8192]; new Random(1414).nextBytes(boot);
            Path source = work.resolve("fastboot-package.zip");
            try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(source))) {
                add(z, "images/boot.img", boot);
                add(z, "images/vbmeta.img", new byte[4096]);
                add(z, "images/super.img_sparsechunk.0", new byte[1024]);
                add(z, "flash_all.bat", "echo should-never-run > script-ran.txt".getBytes(StandardCharsets.UTF_8));
                add(z, "android-info.txt", "require product=test-only".getBytes(StandardCharsets.UTF_8));
            }
            core.load(DesktopCore.open(source.toString()), source.toString());
            String report = FlashPackageAdvisor.analyze(core.entries, source.toString());
            check(report.contains("boot.img") && report.contains("vbmeta.img"), "known images absent");
            check(report.contains("分卷") && report.contains("flash_all.bat"), "layout/script advice absent");
            DesktopCore.Entry entry = core.entries.stream().filter(e -> e.name.equals("images/boot.img")).findFirst().orElseThrow();
            Path exported = work.resolve("output/boot.img"); entry.extractTo(exported.toFile());
            check(Arrays.equals(boot, Files.readAllBytes(exported)), "exported boot differs");
            check(!Files.exists(work.resolve("script-ran.txt")), "script was executed");
            check(DownloadDialog.suggestedName("https://example.test/a/firmware.zip?token=hidden").equals("firmware.zip"), "query leaked into name");
            check(!DownloadDialog.suggestedName("https://example.test/a/CON.zip").equalsIgnoreCase("CON.zip"), "reserved name");
            check(DownloadDialog.suggestedName("https://example.test/").equals("firmware.bin"), "fallback filename");
            System.out.println("FLASHWORKFLOWTEST: real ZIP listing, advice, exact boot export, no script execution, download filenames passed");
        } finally {
            core.close();
            try (java.util.stream.Stream<Path> paths = Files.walk(work)) {
                for (Path p : (Iterable<Path>) paths.sorted(Comparator.reverseOrder())::iterator) Files.deleteIfExists(p);
            }
        }
    }
    static void add(ZipOutputStream z, String name, byte[] content) throws IOException {
        z.putNextEntry(new ZipEntry(name)); z.write(content); z.closeEntry();
    }
}
