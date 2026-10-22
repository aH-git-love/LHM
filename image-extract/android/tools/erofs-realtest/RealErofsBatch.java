package com.fj.imgextract;

import java.util.Locale;

/** 批量提取 erofs 文件验证: ELF 魔数 / 文本 / 压缩小文件。 */
public class RealErofsBatch {
    static int pass = 0, fail = 0;

    public static void main(String[] args) throws Exception {
        String img = args[0];
        long base = Long.parseLong(args[1]);
        SparseImage sp = new SparseImage(new RangeClient.FileDisk(img));
        Erofs fs = new Erofs(sp, base);

        t("etc/build.prop (11505B LZ4)", () -> {
            Erofs.Entry e = fs.find("etc/build.prop");
            byte[] d = fs.readFile(fs.readInode(e.nid));
            String s = new String(d, java.nio.charset.StandardCharsets.UTF_8);
            if (!s.contains("OS3.0.4.0.WMACNXM")) throw new Exception("指纹缺失");
            return d.length + "B 含指纹";
        });

        t("lib64/libxmi_high_dynamic_range_cdsp.so (178MB)", () -> {
            Erofs.Entry e = fs.find("lib64/libxmi_high_dynamic_range_cdsp.so");
            byte[] d = fs.readFile(fs.readInode(e.nid));
            if (d.length < 4 || (d[0] != 0x7F || d[1] != 'E' || d[2] != 'L' || d[3] != 'F'))
                throw new Exception("非 ELF: " + hex(d, 0, 4));
            int elfClass = d[4] & 0xFF;
            return d.length + "B ELF class=" + elfClass + " 前16B=" + hex(d, 0, 16);
        });

        t("lib64/sqlite3.so (1.1MB)", () -> {
            Erofs.Entry e = fs.find("lib64/sqlite3.so");
            byte[] d = fs.readFile(fs.readInode(e.nid));
            if (d.length < 4 || d[0] != 0x7F || d[1] != 'E' || d[2] != 'L' || d[3] != 'F')
                throw new Exception("非 ELF");
            return d.length + "B ELF ok";
        });

        t("etc/audio_policy_engine_configuration_mi.xml (990B)", () -> {
            Erofs.Entry e = fs.find("etc/audio_policy_engine_configuration_mi.xml");
            byte[] d = fs.readFile(fs.readInode(e.nid));
            String s = new String(d, java.nio.charset.StandardCharsets.UTF_8);
            if (!s.trim().startsWith("<")) throw new Exception("非 XML: " + hex(d, 0, 16));
            return d.length + "B XML: " + s.trim().substring(0, Math.min(50, s.trim().length()));
        });

        t("bin/sbridge (5.1MB ELF)", () -> {
            Erofs.Entry e = fs.find("bin/sbridge");
            byte[] d = fs.readFile(fs.readInode(e.nid));
            if (d.length < 4 || d[0] != 0x7F || d[1] != 'E' || d[2] != 'L' || d[3] != 'F')
                throw new Exception("非 ELF");
            return d.length + "B ELF ok";
        });

        t("apex/com.xiaomi.wifi.apex (315KB)", () -> {
            Erofs.Entry e = fs.find("apex/com.xiaomi.wifi.apex");
            byte[] d = fs.readFile(fs.readInode(e.nid));
            String s = new String(d, 0, Math.min(20, d.length), java.nio.charset.StandardCharsets.UTF_8);
            return d.length + "B head=" + s.replace("\n", "\\n");
        });

        t("etc/NOTICE.xml.gz (63KB gzip)", () -> {
            Erofs.Entry e = fs.find("etc/NOTICE.xml.gz");
            byte[] d = fs.readFile(fs.readInode(e.nid));
            if (d.length < 2 || (d[0] & 0xFF) != 0x1F || (d[1] & 0xFF) != 0x8B)
                throw new Exception("非 gzip: " + hex(d, 0, 4));
            return d.length + "B gzip ok";
        });

        System.out.println("REALEROFSBATCH: " + pass + "/" + (pass + fail) + " 通过");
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
        }
    }
    interface Thunk { String run() throws Throwable; }
    static String hex(byte[] b, int o, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = o; i < Math.min(o + n, b.length); i++) sb.append(String.format(Locale.US, "%02x", b[i] & 0xFF));
        return sb.toString();
    }
}