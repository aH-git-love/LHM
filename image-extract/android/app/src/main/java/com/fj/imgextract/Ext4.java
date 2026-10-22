package com.fj.imgextract;

import java.io.IOException;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * ext2/3/4 卷远程解析(Java 移植)。
 * 超块 -> 块组描述符 -> inode 表 -> inode(extent 树) -> 目录/文件提取。
 */
public class Ext4 {

    public static class Entry {
        public String name;
        public long ino;
        public int type;   // 1=文件 2=目录 7=符号链接
        public long size;
    }

    private final RangeClient.Disk img;
    private final long base;
    private final int blockSize;
    private final int inodesPerGroup;
    private final int blocksPerGroup;
    private final long totalBlocks;
    private final int inodeSize;
    private final int gdtBlock;
    private final long[] groupInodeTable;   // 每组的 inode 表起始块

    private static final int EXTENT_MAGIC = 0xF30A;

    public Ext4(RangeClient.Disk img, long base) throws IOException {
        this.img = img;
        this.base = base;
        byte[] sb = img.read(base + 1024, 1024);
        if (sb.length < 1024 || le16(sb, 56) != 0xEF53)
            throw new IOException("分区不是 ext2/3/4");
        int logBlk = le32(sb, 24);
        blockSize = 1024 << logBlk;
        inodesPerGroup = le32(sb, 40);
        blocksPerGroup = le32(sb, 32);
        // s_blocks_count_lo @0x04, s_blocks_count_hi @0x150
        long blocksLo = le32(sb, 0x04) & 0xFFFFFFFFL;
        long blocksHi = 0;
        if (sb.length >= 0x154) blocksHi = le32(sb, 0x150) & 0xFFFFFFFFL;
        long tb = (blocksHi << 32) | blocksLo;
        if (tb <= 0) tb = le64(sb, 0x20);       // 兜底: 老代码(旧格式/异常镜像)
        if (tb <= 0) tb = (long) blocksPerGroup; // 极端兜底: 按每组块数估算
        totalBlocks = tb;
        int is = le16(sb, 0x58);
        if (is < 128) is = 256;
        inodeSize = is;
        gdtBlock = (blockSize == 1024) ? 2 : 1;
        int groupCount = (int) ((totalBlocks + blocksPerGroup - 1) / blocksPerGroup);
        if (groupCount < 1) groupCount = 1;
        byte[] gdt = img.read(base + (long) gdtBlock * blockSize, (long) groupCount * 64);
        groupInodeTable = new long[groupCount];
        for (int i = 0; i < groupCount; i++) {
            int o = i * 64;
            long lo = le32(gdt, o + 8) & 0xFFFFFFFFL;
            long hi = le32(gdt, o + 0x20) & 0xFFFFFFFFL;
            groupInodeTable[i] = (hi << 32) | lo;
        }
    }

    private long inodeOffset(long ino) {
        int g = (int) ((ino - 1) / inodesPerGroup);
        int inGroup = (int) ((ino - 1) % inodesPerGroup);
        return base + groupInodeTable[g] * blockSize + (long) inGroup * inodeSize;
    }

    /** 读取 inode 关键字段。 */
    private long[] readInode(long ino) throws IOException {
        byte[] raw = img.read(inodeOffset(ino), inodeSize);
        if (raw.length < inodeSize) throw new IOException("inode " + ino + " 读取不完整");
        int mode = le16(raw, 0);
        long size = le32(raw, 4) & 0xFFFFFFFFL;
        // i_size_high @0x6C (0x28..0x63 是 i_block, 0x64=generation)
        long sizeHi = (inodeSize >= 0x70) ? (le32(raw, 0x6C) & 0xFFFFFFFFL) : 0;
        size = (sizeHi << 32) | size;
        byte[] iBlock = new byte[60];
        System.arraycopy(raw, 0x28, iBlock, 0, 60);
        return new long[]{ino, mode, size, le32(raw, 0x20) & 0xFFFFFFFFL}; // ino, mode, size
    }

    /** 解析 extent 树: 返回 TreeMap<逻辑块, List<long[]{physBlk, cnt}>> */
    private Map<Long, List<long[]>> parseExtent(byte[] iBlock, int depth, int entries) throws IOException {
        Map<Long, List<long[]>> ext = new TreeMap<>();
        int pos = 12;
        for (int i = 0; i < entries && pos + 12 <= iBlock.length; i++) {
            if (depth == 0) {
                // 叶子: ee_block(4) ee_len(2) ee_start_hi(2) ee_start_lo(4)
                long eeBlock = le32(iBlock, pos) & 0xFFFFFFFFL;
                int eeLen = le16(iBlock, pos + 4);
                int startHi = le16(iBlock, pos + 6);
                long startLo = le32(iBlock, pos + 8) & 0xFFFFFFFFL;
                long start = ((long) startHi << 32) | startLo;
                if (start != 0) {
                    ext.computeIfAbsent(eeBlock, k -> new ArrayList<>()).add(new long[]{start, eeLen});
                }
            } else {
                // 内部节点: ei_block(4) ei_leaf_lo(4) ei_leaf_hi(2)
                long eiBlock = le32(iBlock, pos) & 0xFFFFFFFFL;
                long leafLo = le32(iBlock, pos + 4) & 0xFFFFFFFFL;
                int leafHi = le16(iBlock, pos + 8);
                long leafBlk = ((long) leafHi << 32) | leafLo;
                byte[] node = img.read(base + leafBlk * blockSize, blockSize);
                if (node.length >= 12) {
                    int d2 = le16(node, 6);
                    int e2 = le16(node, 2);
                    Map<Long, List<long[]>> sub = parseExtent(node, d2, e2);
                    for (Map.Entry<Long, List<long[]>> me : sub.entrySet()) {
                        ext.computeIfAbsent(me.getKey(), k -> new ArrayList<>()).addAll(me.getValue());
                    }
                }
            }
            pos += 12;
        }
        return ext;
    }

    private Map<Long, List<long[]>> extentOf(long[] ino) throws IOException {
        byte[] raw = img.read(inodeOffset(ino[0]), inodeSize);
        byte[] iBlock = new byte[60];
        System.arraycopy(raw, 0x28, iBlock, 0, 60);
        if (le16(iBlock, 0) != EXTENT_MAGIC) return null;
        int depth = le16(iBlock, 6);
        int entries = le16(iBlock, 2);
        return parseExtent(iBlock, depth, entries);
    }

    /** 读 inode 数据 [offset, offset+len)。 */
    public byte[] readInodeData(long ino, long offset, int len) throws IOException {
        long[] inoInfo = readInode(ino);
        long size = inoInfo[2];
        if (offset >= size) return new byte[0];
        len = (int) Math.min(len, size - offset);
        // 快速符号链接(<=60B 存 i_block)
        int mode = (int) inoInfo[1];
        if ((mode & 0xF000) == 0xA000 && size <= 60) {
            byte[] raw = img.read(inodeOffset(ino), inodeSize);
            byte[] d = new byte[len];
            System.arraycopy(raw, 0x28 + (int) offset, d, 0, len);
            return d;
        }
        Map<Long, List<long[]>> ext = extentOf(inoInfo);
        if (ext == null) throw new IOException("inode 不使用 extent 树");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        long wantEnd = offset + len;
        for (Map.Entry<Long, List<long[]>> me : ext.entrySet()) {
            long lba = me.getKey();
            for (long[] run : me.getValue()) {
                long pblk = run[0];
                long cnt = run[1];
                long segStart = lba * blockSize;
                long segEnd = segStart + cnt * blockSize;
                if (offset >= segEnd || wantEnd <= segStart) continue;
                long takeStart = Math.max(offset, segStart);
                long takeEnd = Math.min(wantEnd, segEnd);
                long inSeg = takeStart - segStart;
                int n = (int) (takeEnd - takeStart);
                long phys = base + (pblk + inSeg / blockSize) * blockSize + (inSeg % blockSize);
                byte[] chunk = img.read(phys, n);
                out.write(chunk);
            }
        }
        byte[] r = out.toByteArray();
        if (r.length > len) { byte[] t = new byte[len]; System.arraycopy(r, 0, t, 0, len); return t; }
        return r;
    }

    /** 列出目录。 */
    public List<Entry> listDir(long ino) throws IOException {
        List<Entry> out = new ArrayList<>();
        byte[] data = readInodeData(ino, 0, 1 << 20);
        int pos = 0;
        while (pos + 8 <= data.length) {
            long eIno = le32(data, pos) & 0xFFFFFFFFL;
            int recLen = le16(data, pos + 4);
            int nameLen = data[pos + 6] & 0xFF;
            int ftype = data[pos + 7] & 0xFF;
            if (recLen == 0) break;
            if (eIno != 0 && nameLen > 0 && pos + 8 + nameLen <= data.length) {
                String name = new String(data, pos + 8, nameLen, StandardCharsets.UTF_8);
                Entry e = new Entry();
                e.ino = eIno;
                e.name = name;
                e.type = ftype;
                e.size = 0;
                if ((ftype == 1 || ftype == 2) && eIno != 0) {
                    try { e.size = readInode(eIno)[2]; } catch (Exception ignored) {}
                }
                out.add(e);
            }
            pos += recLen;
        }
        return out;
    }

    /** 按路径找文件。 */
    public Entry find(String path) throws IOException {
        String p = path.replace('\\', '/');
        while (p.startsWith("/")) p = p.substring(1);
        String[] parts = p.split("/");
        long cur = 2; // 根目录
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].isEmpty()) continue;
            boolean last = i == parts.length - 1;
            List<Entry> ents = listDir(cur);
            Entry hit = null;
            for (Entry e : ents) if (e.name.equals(parts[i])) { hit = e; break; }
            if (hit == null) return null;
            if (last) return hit;
            if (hit.type != 2) return null;
            cur = hit.ino;
        }
        return null;
    }

    public byte[] readFile(Entry e) throws IOException {
        return readInodeData(e.ino, 0, (int) Math.min(e.size, 1 << 24));
    }

    static int le16(byte[] b, int o) { return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8); }
    static int le32(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
    }
    static long le64(byte[] b, int o) {
        long v = 0;
        for (int i = 7; i >= 0; i--) v = (v << 8) | (b[o + i] & 0xFF);
        return v;
    }
}