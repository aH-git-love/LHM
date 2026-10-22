package com.fj.imgextract;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Android sparse 镜像 (magic 0xED26FF3A) 的按需随机读取 Disk 实现。
 * 不展开全镜像: 解析 chunk 表, read() 只读需要的原始字节, 空洞返回 0。
 *
 * 布局:
 *   header(28B): magic/major/minor/file_hdr_sz/chunk_hdr_sz/blk_sz/total_blks/total_chunks/crc32
 *   每个 chunk: 头(12B): type(2) reserved(2) chunk_sz(4, 块数) total_sz(4, 含头)
 *     type 0xCAC1=RAW 0xCAC2=DONT_CARE 0xCAC3=FILL 0xCAC4=CRC32(忽略)
 */
public class SparseImage implements RangeClient.Disk {

    static final int SPARSE_MAGIC = 0xED26FF3A;
    static final int CHUNK_RAW = 0xCAC1;
    static final int CHUNK_DONT_CARE = 0xCAC2;
    static final int CHUNK_FILL = 0xCAC3;
    static final int CHUNK_CRC32 = 0xCAC4;

    /** 解析后的 chunk 映射: {type, 逻辑起始块, 块数, 数据文件偏移 或 fill 值} */
    private static final class Chunk {
        int type;
        long startBlock;    // 逻辑块起始
        long blocks;        // 块数
        long fileOff;       // RAW: 数据在文件中的偏移; 其他: -1
        int fill;           // FILL: 填充值
        long logicalBytes;  // 逻辑起始字节
    }

    private final RangeClient.Disk src;
    private final long blkSize;
    private final long totalBlocks;
    private final List<Chunk> chunks = new ArrayList<>();
    private final long fileSize;

    public SparseImage(RangeClient.Disk src) throws IOException {
        this.src = src;
        this.fileSize = src.size();
        byte[] h = src.read(0, 28);
        if (h.length < 28) throw new IOException("sparse 头不完整");
        int magic = (h[0] & 0xFF) | ((h[1] & 0xFF) << 8) | ((h[2] & 0xFF) << 16) | ((h[3] & 0xFF) << 24);
        if (magic != SPARSE_MAGIC) throw new IOException("非 sparse 镜像 magic=0x" + Integer.toHexString(magic));
        blkSize = le32(h, 12);
        if (blkSize <= 0) throw new IOException("blk_sz 非法: " + blkSize);
        totalBlocks = le32(h, 16);
        long off = 28;
        long logicalBlock = 0;
        while (off < fileSize && logicalBlock < totalBlocks) {
            byte[] ch = src.read(off, 12);
            if (ch.length < 12) throw new IOException("chunk 头越界 @" + off);
            int type = le16(ch, 0);
            long cBlocks = le32(ch, 4);
            long totalSz = le32(ch, 8);
            if (totalSz < 12) throw new IOException("chunk total_sz 非法 @" + off + ": " + totalSz);
            Chunk c = new Chunk();
            c.type = type;
            c.blocks = cBlocks;
            c.startBlock = logicalBlock;
            c.logicalBytes = logicalBlock * blkSize;
            switch (type) {
                case CHUNK_RAW:
                    c.fileOff = off + 12;
                    break;
                case CHUNK_FILL: {
                    // 标准 FILL: 头 + 4B fill 值 (total_sz=16)。部分生成器只写 12B 头 (无 fill 值, 视为 0)。
                    if (totalSz >= 16) {
                        byte[] f = src.read(off + 12, 4);
                        if (f.length >= 4) {
                            c.fill = (f[0] & 0xFF) | ((f[1] & 0xFF) << 8) | ((f[2] & 0xFF) << 16) | ((f[3] & 0xFF) << 24);
                        } else {
                            c.fill = 0;
                        }
                    } else {
                        c.fill = 0;
                    }
                    c.fileOff = -1;
                    break;
                }
                case CHUNK_DONT_CARE:
                    c.fileOff = -1;
                    break;
                case CHUNK_CRC32:
                    // 4 字节校验值, 无数据; 跳过即可
                    c.fileOff = -1;
                    break;
                default:
                    throw new IOException("未知 chunk 类型 0x" + Integer.toHexString(type) + " @" + off);
            }
            chunks.add(c);
            logicalBlock += cBlocks;
            off += totalSz;
        }
    }

    @Override
    public long size() {
        return totalBlocks * blkSize;
    }

    @Override
    public byte[] read(long offset, int length) throws IOException {
        return read(offset, (long) length);
    }

    @Override
    public byte[] read(long offset, long length) throws IOException {
        if (length <= 0) return new byte[0];
        long size = totalBlocks * (long) blkSize;
        if (offset >= size) return new byte[0];
        length = Math.min(length, size - offset);
        // 二分定位首个覆盖的 chunk
        int idx = lowerBound(offset);
        if (idx < 0) idx = 0;
        byte[] out = new byte[(int) length];
        long pos = offset;
        int outPos = 0;
        long end = offset + length;
        for (int i = idx; i < chunks.size() && pos < end; i++) {
            Chunk c = chunks.get(i);
            long chunkEnd = c.logicalBytes + c.blocks * blkSize;
            if (chunkEnd <= pos) continue;
            long takeStart = Math.max(pos, c.logicalBytes);
            long takeEnd = Math.min(end, chunkEnd);
            int want = (int) (takeEnd - takeStart);
            if (want <= 0) continue;
            if (outPos + want > out.length) want = out.length - outPos;
            if (c.fileOff >= 0) {
                long inChunk = takeStart - c.logicalBytes;
                long filePos = c.fileOff + inChunk;
                byte[] raw = src.read(filePos, want);
                if (raw.length != want) throw new IOException("SparseImage 底层读短: want=" + want + " got=" + raw.length + " @file " + filePos);
                System.arraycopy(raw, 0, out, outPos, want);
            } else if (c.type == CHUNK_FILL) {
                // FILL: 4 字节小端填充值按字节循环, 偏移可能不在 4 字节边界
                long inChunk = takeStart - c.logicalBytes;
                byte[] pat = {
                        (byte) c.fill, (byte) (c.fill >>> 8), (byte) (c.fill >>> 16), (byte) (c.fill >>> 24)
                };
                for (int k = 0; k < want; k++) out[outPos + k] = pat[(int) ((inChunk + k) & 3)];
            } else {
                java.util.Arrays.fill(out, outPos, outPos + want, (byte) 0);
            }
            outPos += want;
            pos = takeEnd;
        }
        return out;
    }

    private int lowerBound(long offset) {
        int lo = 0, hi = chunks.size() - 1, ans = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            Chunk c = chunks.get(mid);
            long chunkEnd = c.logicalBytes + c.blocks * blkSize;
            if (chunkEnd > offset) { ans = mid; hi = mid - 1; }
            else lo = mid + 1;
        }
        return ans;
    }

    static int le16(byte[] b, int o) { return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8); }
    static long le32(byte[] b, int o) {
        return (b[o] & 0xFFL) | ((b[o + 1] & 0xFFL) << 8) | ((b[o + 2] & 0xFFL) << 16) | ((b[o + 3] & 0xFFL) << 24);
    }
}