package com.fj.imgextract;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * MBR(含扩展分区 EBR 链) / GPT 分区表解析 + 文件系统类型探测。
 * 全部通过 Range 按需读取, 最多拉几十 KB。
 */
public class PartitionTable {

    public static class Part {
        public int idx;
        public String type;          // "0C" 等 hex
        public String label;         // 人类可读
        public long startLba;
        public long sectors;
        public String fsType = "unknown";
        public String gptName = "";
        public boolean logical;
        public int sectorSize = 512; // GPT 扇区大小 (512/4096), MBR 固定 512

        public long startByte() { return startLba * sectorSize; }
        public long size() { return sectors * sectorSize; }
        public String sizeHuman() { return RangeClient.humanSize(size()); }
        public String typeName() {
            switch (type) {
                case "0B": case "0C": return "FAT32-LBA";
                case "07": return "NTFS/exFAT/HPFS";
                case "83": return "Linux";
                case "05": case "0F": return "Extended-LBA";
                default: return label == null ? type : label;
            }
        }
    }

    public static class Result {
        public String kind;          // "MBR" / "GPT"
        public List<Part> parts = new ArrayList<>();
        public String gptCrcNote = "";
        public int sectorSize = 512; // 探测到的扇区大小 (512 或 4096)
    }

    public static Result parse(RangeClient.Disk img) throws IOException {
        byte[] lba0 = img.read(0, 512);
        if (lba0.length < 512) throw new IOException("镜像太小, 读不到 512B");
        boolean mbrSig = (lba0[510] & 0xFF) == 0x55 && (lba0[511] & 0xFF) == 0xAA;
        // GPT: LBA1 有 "EFI PART"。支持 512B 扇区(SD/eMMC) 与 4096B 扇区(UFS)。
        // 两个候选位置都探测: 512 (512B 扇区) 和 4096 (4K 扇区)。
        for (int probe : new int[]{512, 4096}) {
            byte[] lba1 = img.read(probe, 512);
            if (lba1.length >= 8 && new String(lba1, 0, 8).equals("EFI PART")) {
                Result r = parseGpt(img, lba1, probe == 4096 ? 4096 : 512);
                r.sectorSize = probe;
                return r;
            }
        }
        if (mbrSig) return parseMbr(img, lba0);
        return null;
    }

    private static Result parseMbr(RangeClient.Disk img, byte[] mbr) throws IOException {
        Result r = new Result();
        r.kind = "MBR";
        for (int i = 0; i < 4; i++) {
            int e = 446 + i * 16;
            byte type = mbr[e + 4];
            long start = (long) (mbr[e + 8] & 0xFF) | ((long) (mbr[e + 9] & 0xFF) << 8)
                    | ((long) (mbr[e + 10] & 0xFF) << 16) | ((long) (mbr[e + 11] & 0xFF) << 24);
            long sectors = (long) (mbr[e + 12] & 0xFF) | ((long) (mbr[e + 13] & 0xFF) << 8)
                    | ((long) (mbr[e + 14] & 0xFF) << 16) | ((long) (mbr[e + 15] & 0xFF) << 24);
            if (type == 0) continue;
            Part p = new Part();
            p.idx = r.parts.size();
            p.type = String.format("%02X", type);
            p.startLba = start;
            p.sectors = sectors;
            p.logical = false;
            r.parts.add(p);
            // 扩展分区: 沿 EBR 链找逻辑分区
            if (type == 0x05 || type == 0x0F) {
                long ebrBase = start;
                long nextEbr = ebrBase;
                int guard = 0;
                while (guard++ < 64) {
                    byte[] ebr = img.read(nextEbr * 512, 512);
                    if (ebr.length < 512) break;
                    boolean ok = (ebr[510] & 0xFF) == 0x55 && (ebr[511] & 0xFF) == 0xAA;
                    if (!ok) break;
                    // 第一个条目 = 逻辑分区
                    long st = lba32(ebr, 446 + 8);
                    long se = lba32(ebr, 446 + 12);
                    byte t = ebr[446 + 4];
                    if (t != 0 && st != 0) {
                        Part lp = new Part();
                        lp.idx = r.parts.size();
                        lp.type = String.format("%02X", t);
                        lp.startLba = ebrBase + st;   // 逻辑分区绝对 LBA = 扩展基 + 相对
                        lp.sectors = se;
                        lp.logical = true;
                        r.parts.add(lp);
                    }
                    // 第二个条目 = 下一个 EBR 的相对位置
                    long nst = lba32(ebr, 446 + 8 + 16);
                    if (nst == 0) break;
                    nextEbr = ebrBase + nst;
                    if (nextEbr <= ebrBase) break;
                }
            }
        }
        // 探测文件系统类型(轻量: 只读每个分区头几百字节)
        for (Part p : r.parts) p.fsType = probeFs(img, p);
        return r;
    }

    private static Result parseGpt(RangeClient.Disk img, byte[] lba1, int sectorSize) throws IOException {
        Result r = new Result();
        r.kind = "GPT";
        // 头字段
        long entriesLba = le64(lba1, 72);
        int entriesCount = le32(lba1, 80);
        int entrySize = le16(lba1, 84);
        if (entrySize < 128) entrySize = 128;
        // CRC 校验(头+条目), 只做提示
        int hdrCrc = le32(lba1, 16);
        try {
            byte[] hdrCopy = lba1.clone();
            for (int i = 16; i < 20; i++) hdrCopy[i] = 0;
            int crc = Crc32.crc32(hdrCopy, 0, 92);
            if (crc == hdrCrc) r.gptCrcNote = "头 CRC32 校验通过";
            else r.gptCrcNote = "警告: 头 CRC32 不匹配";
        } catch (Exception e) { r.gptCrcNote = "头 CRC32 计算异常"; }
        byte[] entries = img.read(entriesLba * sectorSize, (long) entriesCount * entrySize);
        for (int i = 0; i < entriesCount; i++) {
            int e = i * entrySize;
            byte type0 = entries[e];
            if (type0 == 0) continue; // 空条目
            Part p = new Part();
            p.idx = r.parts.size();
            p.sectorSize = sectorSize;
            p.startLba = le64(entries, e + 32);
            p.sectors = le64(entries, e + 40);
            StringBuilder nm = new StringBuilder();
            for (int j = 0; j < 36; j += 2) {
                char c = (char) ((entries[e + 56 + j] & 0xFF) | ((entries[e + 57 + j] & 0xFF) << 8));
                if (c == 0) break;
                nm.append(c);
            }
            p.gptName = nm.toString();
            String guidHex = guidOf(entries, e);
            p.type = guidHex;
            p.label = guidHex;
            r.parts.add(p);
        }
        for (Part p : r.parts) p.fsType = probeFs(img, p);
        return r;
    }

    private static long lba32(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
    }
    private static long le64(byte[] b, int o) {
        long v = 0;
        for (int i = 7; i >= 0; i--) v = (v << 8) | (b[o + i] & 0xFF);
        return v;
    }
    private static int le32(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
    }
    private static int le16(byte[] b, int o) { return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8); }

    private static String guidOf(byte[] b, int o) {
        // GPT GUID 是标准小端 GUID
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("%08X", le32(b, o))).append("-")
          .append(String.format("%04X", le16(b, o + 4))).append("-")
          .append(String.format("%04X", le16(b, o + 6))).append("-");
        for (int i = 0; i < 2; i++) sb.append(String.format("%02X", b[o + 8 + i] & 0xFF));
        sb.append("-");
        for (int i = 0; i < 6; i++) sb.append(String.format("%02X", b[o + 10 + i] & 0xFF));
        return sb.toString();
    }

    /** 文件系统类型探测: FAT32/NTFS/ext2-3-4/ISO, 读分区头几百字节。 */
    public static String probeFs(RangeClient.Disk img, Part p) {
        try {
            byte[] b = img.read(p.startByte(), 4096);
            if (b.length < 512) return "unknown";
            // FAT32: BPB fsType @0x52
            String fsType = new String(b, 0x52, 8);
            if (fsType.startsWith("FAT32")) return "FAT32";
            // NTFS: OEM @3
            if (new String(b, 3, 8).equals("NTFS    ")) return "NTFS";
            // FAT12/16: fsType @0x36
            String fs16 = new String(b, 0x36, 8);
            if (fs16.startsWith("FAT")) return fs16.trim();
            // ext2/3/4: 超块 @1024, magic 0xEF53
            if (b.length >= 1080) {
                int magic = (b[1024 + 56] & 0xFF) | ((b[1024 + 57] & 0xFF) << 8);
                if (magic == 0xEF53) {
                    // feature_compat @0x5C
                    long compat = le32(b, 1024 + 0x5C) & 0xFFFFFFFFL;
                    String feats = "ext2";
                    if ((compat & 0x4) != 0) feats = "ext3";
                    if ((compat & 0x40) != 0) feats = "ext4";
                    return feats;
                }
            }
        } catch (Exception e) { /* ignore */ }
        return "unknown";
    }
}