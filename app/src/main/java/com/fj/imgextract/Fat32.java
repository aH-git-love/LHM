package com.fj.imgextract;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * FAT32 文件系统远程解析(Java 移植)。
 * BPB -> 根目录/子目录 -> 32 字节目录项(8.3+LFN) -> 簇链 -> 文件读取。
 */
public class Fat32 {

    public static class DirEntry {
        public String name;
        public long size;
        public boolean isDir;
        public long firstCluster;
    }

    private final RangeClient.Disk img;
    private final long base;          // 分区起始字节
    private final int bytesPerSec;
    private final int secPerClus;
    private final int reservedSectors;
    private final int fatCount;
    private final long fatSize;       // 每份 FAT 扇区数
    private final long rootFirstCluster;
    private final long dataStart;

    public Fat32(RangeClient.Disk img, long base) throws IOException {
        this.img = img;
        this.base = base;
        byte[] b = img.read(base, 512);
        bytesPerSec = le16(b, 11);
        secPerClus = b[13] & 0xFF;
        reservedSectors = le16(b, 14);
        fatCount = b[16] & 0xFF;
        fatSize = le32(b, 36) & 0xFFFFFFFFL;
        rootFirstCluster = le32(b, 44) & 0xFFFFFFFFL;
        dataStart = reservedSectors + (long) fatCount * fatSize;
        if (bytesPerSec != 512) throw new IOException("FAT32 扇区大小非 512: " + bytesPerSec);
        if (secPerClus <= 0) throw new IOException("FAT32 簇大小非法");
    }

    private byte[] readSectors(long lba, int count) throws IOException {
        return img.read(base + lba * 512, (long) count * 512);
    }

    private long clusterToLba(long cluster) {
        return dataStart + (cluster - 2) * secPerClus;
    }

    private long fatNext(long cluster) throws IOException {
        long off = base + reservedSectors * 512 + cluster * 4;
        byte[] b = img.read(off, 4);
        return le32(b, 0) & 0x0FFFFFFFL;
    }

    private byte[] readCluster(long cluster) throws IOException {
        return readSectors(clusterToLba(cluster), secPerClus);
    }

    /** 根目录起始簇 (FAT32 常为 2, 也见过非 2 的)。 */
    public long rootCluster() { return rootFirstCluster; }

    /** 列出目录内容。root=true 走根目录, 否则按 dirCluster。 */
    public List<DirEntry> listDir(long dirCluster) throws IOException {
        List<DirEntry> out = new ArrayList<>();
        long cluster = dirCluster;
        int guard = 0;
        while (cluster >= 2 && guard++ < 2000000) {
            byte[] data = readCluster(cluster);
            for (int off = 0; off + 32 <= data.length; ) {
                byte attr = data[off + 11];
                if (data[off] == 0) break;          // 目录结束
                if (data[off] == 0xE5) { off += 32; continue; }  // 已删除
                // 长文件名(0x0F)
                if ((attr & 0x0F) == 0x0F) { off += 32; continue; }
                // 跳过卷标
                if ((attr & 0x08) != 0) { off += 32; continue; }
                boolean isDir = (attr & 0x10) != 0;
                String name = shortName(data, off);
                if (name.isEmpty()) { off += 32; continue; }
                DirEntry e = new DirEntry();
                e.name = name;
                e.size = le32(data, off + 28) & 0xFFFFFFFFL;
                e.isDir = isDir;
                e.firstCluster = ((long) le16(data, off + 20) << 16) | (le16(data, off + 26) & 0xFFFF);
                out.add(e);
                off += 32;
            }
            long next = fatNext(cluster);
            // 0x0FFFFFF8 及以上 = EOF 标记
            if (next >= 0x0FFFFFF8L || next == cluster || next < 2) break;
            cluster = next;
        }
        return out;
    }

    /** 按路径找文件, 返回 DirEntry 或 null。 */
    public DirEntry find(String path) throws IOException {
        String p = path.replace('\\', '/');
        while (p.startsWith("/")) p = p.substring(1);
        String[] parts = p.split("/");
        long cur = rootFirstCluster;
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].isEmpty()) continue;
            boolean last = i == parts.length - 1;
            List<DirEntry> ents = listDir(cur);
            DirEntry hit = null;
            for (DirEntry e : ents) if (e.name.equalsIgnoreCase(parts[i])) { hit = e; break; }
            if (hit == null) return null;
            if (last) return hit;
            if (!hit.isDir) return null;
            cur = hit.firstCluster;
        }
        return null;
    }

    /** 读取文件完整内容(按簇链拉取)。 */
    public byte[] readFile(DirEntry e) throws IOException {
        long remain = e.size;
        long cluster = e.firstCluster;
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        int guard = 0;
        while (remain > 0 && cluster >= 2 && guard++ < 2000000) {
            byte[] data = readCluster(cluster);
            int take = (int) Math.min(remain, data.length);
            out.write(data, 0, take);
            remain -= take;
            long next = fatNext(cluster);
            // 0x0FFFFFF8 及以上 = EOF 标记
            if (next >= 0x0FFFFFF8L || next == cluster || next < 2) break;
            cluster = next;
        }
        return out.toByteArray();
    }

    private String shortName(byte[] d, int o) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 8; i++) {
            char c = (char) (d[o + i] & 0xFF);
            if (c == ' ' || c == 0) break;
            sb.append(c);
        }
        byte ext = d[o + 8];
        if (ext != ' ' && ext != 0) {
            sb.append('.');
            for (int i = 0; i < 3; i++) {
                char c = (char) (d[o + 8 + i] & 0xFF);
                if (c == ' ' || c == 0) break;
                sb.append(c);
            }
        }
        return sb.toString();
    }

    static int le16(byte[] b, int o) { return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8); }
    static int le32(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
    }
}