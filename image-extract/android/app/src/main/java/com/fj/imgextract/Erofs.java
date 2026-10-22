package com.fj.imgextract;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * EROFS 只读解析 (Linux Enhanced ROM File System, Android 12+ 只读分区标准)。
 * 磁盘格式依据 Linux 内核 fs/erofs/erofs_fs.h (v6.10) 实现。
 *
 * 布局:
 *   superblock 128B @ 偏移 1024; inode 定位 = meta_blkaddr*块大小 + (nid << islotbits), islotbits=5
 *   inode: compact 32B / extended 64B; datalayout: 0=flat plain(未压缩) 1/3=压缩 2=flat inline(内联) 4=chunk
 *   dirent: 12B 按 nid 排序; 目录数据 = dirent数组 + 名字区(连续, 名字长度=相邻nameoff差值)
 *   压缩: LZ4=0 / LZMA=1 / DEFLATE=2 / ZSTD=3 (产品已有 LZMA 解码)
 */
public class Erofs {

    public static final int SUPER_MAGIC = 0xE0F5E1E2;
    static final long SUPER_OFFSET = 1024;
    static final int INODE_LAYOUT_COMPACT = 0, INODE_LAYOUT_EXTENDED = 1;
    static final int DATA_FLAT_PLAIN = 0, DATA_COMPRESSED_FULL = 1, DATA_FLAT_INLINE = 2,
            DATA_COMPRESSED_COMPACT = 3, DATA_CHUNK_BASED = 4;
    static final int COMPR_LZ4 = 0, COMPR_LZMA = 1, COMPR_DEFLATE = 2, COMPR_ZSTD = 3;

    public static final int S_IFMT = 0170000, S_IFDIR = 0040000, S_IFREG = 0100000, S_IFLNK = 0120000;

    private final RangeClient.Disk img;
    private final long base;            // 分区在镜像中的字节起始
    private final int blockSize;        // 块大小 (1 << blkszbits)
    private final int islotbits = 5;    // compact inode 32B -> nid << 5
    private final long metaBlkAddr;     // 元数据区起始块
    private final long rootNid;

    public long rootNidDbg() { return rootNid; }
    public String volumeName() { return volumeName; }
    private final String volumeName;
    private final long inos;
    private final long packedNid;
    private final int featureIncompat;
    private final long buildTime;
    private final long buildTimeNsec;

    public static class Entry {
        public String name;
        public int type;        // 0 未知 1 文件 2 目录 3 软链
        public long size;
        public long nid;
        public int datalayout;
        @Override public String toString() { return name; }
    }

    public static class Inode {
        public long nid;
        public int version;      // 0 compact / 1 extended
        public int datalayout;
        public int mode;
        public long size;
        public long rawBlkAddr;  // flat plain: 数据起始块; 内联: 0xFFFFFFFF
        public long uid, gid, nlink;
        public int xattrIsize;   // 内联 xattr 区大小(为内联数据定位用)
        public int formatRaw;
    }

    public Erofs(RangeClient.Disk img, long base) throws IOException {
        this(img, base, -1);
    }

    public Erofs(RangeClient.Disk img, long base, long hintSize) throws IOException {
        this.img = img;
        this.base = base;
        byte[] sb = img.read(base + SUPER_OFFSET, 128);
        if (sb.length < 128) throw new IOException("erofs superblock 不完整");
        int magic = (sb[0] & 0xFF) | ((sb[1] & 0xFF) << 8) | ((sb[2] & 0xFF) << 16) | ((sb[3] & 0xFF) << 24);
        if (magic != SUPER_MAGIC) throw new IOException("非 erofs: magic=0x" + Integer.toHexString(magic));
        int blkszbits = sb[12] & 0xFF;
        if (blkszbits < 9 || blkszbits > 16) throw new IOException("blkszbits 非法: " + blkszbits);
        blockSize = 1 << blkszbits;
        rootNid = le16(sb, 14);
        inos = le64(sb, 16);
        metaBlkAddr = le32(sb, 40);
        featureIncompat = (int) le32(sb, 80);
        buildTime = le64(sb, 24);
        buildTimeNsec = le32(sb, 32);
        packedNid = le64(sb, 96);
        volumeName = new String(sb, 68, 16, StandardCharsets.UTF_8).trim();
        // 探测分区总大小用于边界保护
        if (hintSize < 0) hintSize = img.size() - base;
        fsLength = hintSize;
    }

    private final long fsLength;

    private long iloc(long nid) {
        return base + metaBlkAddr * (long) blockSize + (nid << islotbits);
    }

    /** 读 inode, 返回数据结构。 */
    public Inode readInode(long nid) throws IOException {
        long loc = iloc(nid);
        byte[] h = img.read(loc, 32);
        if (h.length < 16) throw new IOException("inode 越界 nid=" + nid);
        int formatRaw = (h[0] & 0xFF) | ((h[1] & 0xFF) << 8);
        int version = formatRaw & 0x01;      // bit0
        int datalayout = (formatRaw >> 1) & 0x07; // bit1-3
        int xattrIcount = (h[2] & 0xFF) | ((h[3] & 0xFF) << 8);

        Inode in = new Inode();
        in.nid = nid;
        in.version = version;
        in.datalayout = datalayout;
        in.formatRaw = formatRaw;

        if (version == INODE_LAYOUT_EXTENDED) {
            byte[] x = img.read(loc, 64);
            in.mode = le16(x, 4);
            in.size = le64(x, 8);
            long iu = le32(x, 16);
            in.rawBlkAddr = iu;
            in.uid = le32(x, 24);
            in.gid = le32(x, 28);
            in.nlink = le32(x, 44);
            in.xattrIsize = xattrBodySize(xattrIcount);
            // 压缩 inode: i_u = compressed_blocks, 不表示起始块
        } else {
            in.mode = le16(h, 4);
            in.size = le32(h, 8);
            long iu = le32(h, 16);
            in.rawBlkAddr = iu;
            in.uid = le16(h, 24);
            in.gid = le16(h, 26);
            in.nlink = le16(h, 6);
            in.xattrIsize = xattrBodySize(xattrIcount);
        }
        return in;
    }

    static int xattrBodySize(int icount) {
        if (icount == 0) return 0;
        return 12 + 4 * (icount - 1);  // header 12B + (n-1)*4B
    }

    /** 内联数据偏移: inode 体 + xattr 区 */
    private long inlineDataOffset(long nid, Inode in) {
        return iloc(nid) + (in.version == INODE_LAYOUT_EXTENDED ? 64 : 32) + in.xattrIsize;
    }

    /** 读取文件内容 (未压缩 flat plain / inline / chunk)。压缩走 decompress()。 */
    public byte[] readFile(Inode in) throws IOException {
        if ((in.mode & S_IFMT) == S_IFLNK) {
            if (in.datalayout == DATA_FLAT_INLINE) {
                long off = inlineDataOffset(in.nid, in);
                return img.read(off, (int) in.size);
            }
            if (in.datalayout == DATA_FLAT_PLAIN) {
                long off = base + in.rawBlkAddr * (long) blockSize;
                return img.read(off, (int) in.size);
            }
        }
        switch (in.datalayout) {
            case DATA_FLAT_PLAIN: {
                long off = base + in.rawBlkAddr * (long) blockSize;
                return readSpan(off, in.size);
            }
            case DATA_FLAT_INLINE: {
                // FLAT_INLINE: rawBlkAddr==0xFFFFFFFF → 全部内联; 否则块对齐头部在 rawBlkAddr 块, 尾部(size%blk) 内联
                long ioff = inlineDataOffset(in.nid, in);
                if (in.rawBlkAddr == 0xFFFFFFFFL || (in.rawBlkAddr & 0xFFFFFFFFL) == 0xFFFFFFFFL) {
                    return readSpan(ioff, in.size);
                }
                long headLen = (in.size / (long) blockSize) * (long) blockSize;
                int inlineTail = (int) (in.size - headLen);
                byte[] out = new byte[(int) in.size];
                if (headLen > 0) {
                    byte[] head = readSpan(base + in.rawBlkAddr * (long) blockSize, headLen);
                    System.arraycopy(head, 0, out, 0, (int) headLen);
                }
                if (inlineTail > 0) {
                    byte[] tail = readSpan(ioff, inlineTail);
                    System.arraycopy(tail, 0, out, (int) headLen, inlineTail);
                }
                return out;
            }
            case DATA_CHUNK_BASED:
                return readChunked(in);
            case DATA_COMPRESSED_FULL:
            case DATA_COMPRESSED_COMPACT:
                return decompress(in);
            default:
                throw new IOException("不支持的 datalayout=" + in.datalayout + " @nid " + in.nid);
        }
    }

    /** 连续读取 [off, off+size), 可能跨 2GB 分片读 */
    private byte[] readSpan(long off, long size) throws IOException {
        if (size > Integer.MAX_VALUE) throw new IOException("文件过大: " + size);
        byte[] out = new byte[(int) size];
        int got = 0;
        while (got < size) {
            int want = (int) Math.min(1 << 24, size - got);
            byte[] b = img.read(off + got, want);
            if (b.length == 0) throw new IOException("读取越界 @ " + (off + got));
            System.arraycopy(b, 0, out, got, b.length);
            got += b.length;
        }
        return out;
    }

    /** chunk-based 文件: 每个 chunk 一个块号 (4B) 或索引 (8B) */
    private byte[] readChunked(Inode in) throws IOException {
        throw new IOException("chunk-based 文件暂不支持 (nid=" + in.nid + ")");
    }

    /** 压缩文件解压 (LZ4 0padding / MicroLZMA, 按 pcluster 迭代, zmap.c 移植)。 */
    private byte[] decompress(Inode in) throws IOException {
        // 读 map header: 位于 inode 体+xattr 之后, 8B 对齐
        long inodeEnd = iloc(in.nid) + (in.version == INODE_LAYOUT_EXTENDED ? 64 : 32) + in.xattrIsize;
        long mhOff = (inodeEnd + 7) & ~7L;
        if (mhOff + 8 > base + fsLength) throw new IOException("map header 越界");
        byte[] mh = img.read(mhOff, 8);
        int hAdvise = le16(mh, 4);
        int hAlgorithm = mh[6] & 0xFF;
        int hClusterLo = mh[7] & 0x0F;
        int lclusterbits = 12 + hClusterLo;
        boolean bigPc = (hAdvise & Z_ADVISE_BIG_PCLUSTER_1) != 0;
        boolean compacted2b = (hAdvise & Z_ADVISE_COMPACTED_2B) != 0;

        if ((hAdvise & (Z_ADVISE_INLINE_PCLUSTER | Z_ADVISE_INTERLACED_PCLUSTER
                | Z_ADVISE_FRAGMENT_PCLUSTER)) != 0)
            throw new IOException("特殊 pcluster 不支持 (advise=0x" + Integer.toHexString(hAdvise) + ")");
        if (hClusterLo != 0)
            throw new IOException("lclusterbits=" + lclusterbits + " 暂不支持");

        long ebase = 8 + ((inodeEnd + 7) & ~7L);
        byte[] out = new byte[(int) in.size];
        long mLa = 0;
        int guard = 0;
        while (mLa < in.size) {
            if (++guard > 1000000) throw new IOException("decompress 步进超限 @ " + mLa);
            long[] ext = mapBlocks(in, mLa, ebase, lclusterbits, compacted2b, bigPc);
            long la0 = ext[0], llen = ext[1], pblk = ext[2], plen = ext[3];
            if (la0 < 0 || llen <= 0 || la0 >= in.size) throw new IOException("bad extent la=" + la0 + " llen=" + llen);
            long pos = pblk << 12;
            if (pos >= base + fsLength) throw new IOException("压缩数据越界 @" + pos);
            byte[] enc = readSpan(base + pos, (int) Math.min(plen, 1 << 26));
            byte[] dec;
                switch (hAlgorithm) {
                case 0:
                    dec = lz4Decode(enc, (int) llen);
                    break;
                case 1:
                    throw new IOException("MicroLZMA 需 LzmaDecoder @nid " + in.nid);
                case 2:
                    throw new IOException("DEFLATE 需 java.util.zip @nid " + in.nid);
                case 3:
                    throw new IOException("ZSTD 需 ZSTD 解压库 (magic 28 5f 2f fd) @nid " + in.nid);
                default:
                    throw new IOException("不支持的压缩算法 " + hAlgorithm);
            }
            int copy = (int) Math.min(dec.length, in.size - la0);
            System.arraycopy(dec, 0, out, (int) la0, copy);
            mLa = la0 + llen;
        }
        return out;
    }

    static final int Z_ADVISE_COMPACTED_2B = 0x0001;
    static final int Z_ADVISE_BIG_PCLUSTER_1 = 0x0002;
    static final int Z_ADVISE_BIG_PCLUSTER_2 = 0x0004;
    static final int Z_ADVISE_INLINE_PCLUSTER = 0x0008;
    static final int Z_ADVISE_INTERLACED_PCLUSTER = 0x0010;
    static final int Z_ADVISE_FRAGMENT_PCLUSTER = 0x0020;
    static final int Z_LI_D0_CBLKCNT = 1 << 11;
    static final int Z_LCLUSTER_TYPE_PLAIN = 0, Z_LCLUSTER_TYPE_HEAD1 = 1,
            Z_LCLUSTER_TYPE_NONHEAD = 2, Z_LCLUSTER_TYPE_HEAD2 = 3;

    public long ilocOf(long nid) { return iloc(nid); }

    public long[] mapBlocksDbg(Inode in, long mLa, long ebase, int lclusterbits,
                               boolean compacted2b, boolean bigPc) throws IOException {
        return mapBlocks(in, mLa, ebase, lclusterbits, compacted2b, bigPc);
    }

    /** z_erofs_load_lcluster_from_disk: 加载第 lcn 个逻辑簇索引。返回 {lcn, type, clusterofs, delta0, delta1, pblk, compressedblks} */
    private long[] loadLcluster(Inode in, long ebase, int lclusterbits,
                                boolean compacted2b, boolean bigPc, long lcn, boolean lookahead) throws IOException {
        int totalidx = (int) ((in.size + (1L << lclusterbits) - 1) >> lclusterbits);
        if (lcn >= totalidx || lclusterbits > 14) throw new IOException("lcn 越界 " + lcn);
        // ebase 布局
        long ebase0 = ebase;
        int compacted4bInitial = ((int) ((32 - (ebase0 % 32)) / 4)) & 7;
        int compacted2bCnt = 0;
        if (compacted2b && compacted4bInitial < totalidx)
            compacted2bCnt = ((totalidx - compacted4bInitial) / 16) * 16;
        long pos = ebase0;
        int shift = 2;
        long l = lcn;
        if (l >= compacted4bInitial) {
            pos += compacted4bInitial * 4L;
            l -= compacted4bInitial;
            if (l < compacted2bCnt) shift = 1;
            else { pos += compacted2bCnt * 2L; l -= compacted2bCnt; }
        }
        pos += l * (1 << shift);
        int vcnt = shift == 2 ? 2 : 16;
        int lobits = Math.max(lclusterbits, 12);
        int encodebits = (((vcnt << shift) - 4) * 8) >> ilog2(vcnt);
        long packOff = pos & ((vcnt << shift) - 1);
        long packBase = pos - packOff;
        if (packBase + (vcnt << shift) > base + fsLength) throw new IOException("索引 pack 越界");
        byte[] pack = img.read(packBase, vcnt << shift);
        int i = (int) (packOff >> shift);
        long[] dx = decodeCompacted(pack, i, lobits, encodebits);
        long lo = dx[0];
        int type = (int) dx[1];

        long clusterofs, delta0 = 0, delta1 = 0, pblk = -1, compressedblks = -1;
        if (type == Z_LCLUSTER_TYPE_NONHEAD) {
            clusterofs = 1L << lclusterbits;
            if (lookahead) {
                // get_compacted_la_distance: 从 i 起数非HEAD
                long d1 = 0;
                int j = i;
                while (true) {
                    long[] x = decodeCompacted(pack, j, lobits, encodebits);
                    if (x[1] != Z_LCLUSTER_TYPE_NONHEAD) break;
                    d1++;
                    j++;
                    if (j >= vcnt) break;
                }
                if (j >= vcnt && !((lo & Z_LI_D0_CBLKCNT) != 0)) d1 += lo - 1;
                if (d1 == 0) d1 = 1;   // work around pre-1.0 mkfs
                delta1 = d1;
            }
            if ((lo & Z_LI_D0_CBLKCNT) != 0) {
                if (!bigPc) throw new IOException("CBLKCNT 但非 big pcluster");
                compressedblks = lo & ~Z_LI_D0_CBLKCNT;
                delta0 = 1;
                return new long[]{lcn, type, clusterofs, delta0, delta1, -1, compressedblks};
            }
            if (i + 1 != vcnt) {
                delta0 = lo;
                return new long[]{lcn, type, clusterofs, delta0, delta1, -1, -1};
            }
            // pack 末尾特殊: lo 存 delta[1], delta[0] 由前一项推导
            lo = decodeCompacted(pack, i - 1, lobits, encodebits)[0];
            long pt = decodeCompacted(pack, i - 1, lobits, encodebits)[1];
            if (pt != Z_LCLUSTER_TYPE_NONHEAD) lo = 0;
            else if ((lo & Z_LI_D0_CBLKCNT) != 0) lo = 1;
            delta0 = lo + 1;
            return new long[]{lcn, type, clusterofs, delta0, delta1, -1, -1};
        }
        // HEAD/PLAIN
        clusterofs = lo;
        if ((hAdviseCheck() & Z_ADVISE_BIG_PCLUSTER_2) == 0) {
            int nblk = 1;
            int j = i;
            while (j > 0) {
                j--;
                long[] x = decodeCompacted(pack, j, lobits, encodebits);
                if (x[1] == Z_LCLUSTER_TYPE_NONHEAD) j -= (int) x[0];
                if (j >= 0) nblk++;
            }
            pblk = le32(pack, (vcnt << shift) - 4) + nblk;
        } else {
            throw new IOException("BIG_PCLUSTER_2 未实现");
        }
        return new long[]{lcn, type, clusterofs, 0, 0, pblk, -1};
    }

    private int hAdviseCheck() { return 0; }

    /** decode_compactedbits */
    private long[] decodeCompacted(byte[] pack, int i, int lobits, int encodebits) {
        int bitpos = encodebits * i;
        int v = (int) le32(pack, bitpos / 8) >>> (bitpos & 7);
        long lo = v & ((1 << lobits) - 1);
        int type = (v >>> lobits) & 3;
        return new long[]{lo, type};
    }

    /** z_erofs_extent_lookback: 从 lcn 往回找 HEAD。返回 {headLcn, headClusterofs, headType, pblk} */
    private long[] extentLookback(Inode in, long ebase, int lclusterbits,
                                  boolean compacted2b, boolean bigPc, long lcn, long lookbackDistance) throws IOException {
        int guard = 0;
        while (lcn >= lookbackDistance && guard++ < 100000) {
            long cur = lcn - lookbackDistance;
            long[] r = loadLcluster(in, ebase, lclusterbits, compacted2b, bigPc, cur, false);
            int type = (int) r[1];
            if (type == Z_LCLUSTER_TYPE_NONHEAD) {
                lcn = cur;
                lookbackDistance = r[3];  // delta0
                if (lookbackDistance == 0) break;
                continue;
            }
            return new long[]{cur, r[2], type, r[5]};
        }
        throw new IOException("bogus lookback distance " + lookbackDistance + " @lcn " + lcn);
    }

    /** 压缩长度 (z_erofs_get_extent_compressedlen 简化): HEAD1 非bigpcl1 → 1 块 */
    private long getCompressedlen(Inode in, long ebase, int lclusterbits, boolean compacted2b,
                                  boolean bigPc, int headType, long headLcn, long delta0, long initLcn) throws IOException {
        boolean bigpcl1 = bigPc;
        boolean bigpcl2 = (hAdviseCheck() & Z_ADVISE_BIG_PCLUSTER_2) != 0;
        if ((headType == Z_LCLUSTER_TYPE_HEAD1 && !bigpcl1) ||
                ((headType == Z_LCLUSTER_TYPE_PLAIN || headType == Z_LCLUSTER_TYPE_HEAD2) && !bigpcl2) ||
                ((headLcn + 1) << lclusterbits) >= in.size)
            return 1;
        long lcn = headLcn + 1;
        long[] r = loadLcluster(in, ebase, lclusterbits, compacted2b, bigPc, lcn, false);
        if (r[1] == Z_LCLUSTER_TYPE_NONHEAD) {
            if (r[3] != 1) throw new IOException("bogus CBLKCNT");
            return r[6] > 0 ? r[6] : 1;
        }
        return 1;
    }

    /** z_erofs_map_blocks_fo: 映射逻辑偏移 mLa 的 extent。返回 {m_la, m_llen, pblk, plen} */
    private long[] mapBlocks(Inode in, long mLa, long ebase, int lclusterbits,
                             boolean compacted2b, boolean bigPc) throws IOException {
        long ofs = mLa;
        long initLcn = ofs >> lclusterbits;
        int endoff = (int) (ofs & ((1L << lclusterbits) - 1));
        long[] m = loadLcluster(in, ebase, lclusterbits, compacted2b, bigPc, initLcn, false);
        long lcn = m[0];
        int type = (int) m[1];
        long clusterofs = m[2];
        long delta0 = m[3];
        long pblk = m[5];
        int headType = -1;
        long headLcn = -1, headClusterofs = 0, mLa0;

        long end = (lcn + 1L) << lclusterbits;
        if (type == Z_LCLUSTER_TYPE_PLAIN || type == Z_LCLUSTER_TYPE_HEAD1 || type == Z_LCLUSTER_TYPE_HEAD2) {
            if (endoff >= clusterofs) {
                headType = type;
                headLcn = lcn;
                headClusterofs = clusterofs;
                mLa0 = (lcn << lclusterbits) | clusterofs;
            } else {
                // 属于前一个 pcluster
                if (lcn == 0) throw new IOException("invalid logical cluster 0");
                end = (lcn << lclusterbits) | clusterofs;
                delta0 = 1;
                long[] lb = extentLookback(in, ebase, lclusterbits, compacted2b, bigPc, lcn, delta0);
                headLcn = lb[0];
                headClusterofs = lb[1];
                headType = (int) lb[2];
                pblk = lb[3];
                mLa0 = (headLcn << lclusterbits) | headClusterofs;
            }
        } else if (type == Z_LCLUSTER_TYPE_NONHEAD) {
            long[] lb = extentLookback(in, ebase, lclusterbits, compacted2b, bigPc, lcn, delta0);
            headLcn = lb[0];
            headClusterofs = lb[1];
            headType = (int) lb[2];
            pblk = lb[3];
            mLa0 = (headLcn << lclusterbits) | headClusterofs;
        } else {
            throw new IOException("未知 lcluster type " + type);
        }
        long llen = end - mLa0;
        if (mLa0 + llen > in.size) llen = in.size - mLa0;
        if (llen <= 0) throw new IOException("llen<=0");
        // plen
        long compressedblks = getCompressedlen(in, ebase, lclusterbits, compacted2b, bigPc,
                headType, headLcn, delta0, initLcn);
        long plen = compressedblks << 12;
        return new long[]{mLa0, llen, pblk, plen};
    }

    static int ilog2(int v) {
        int r = 0;
        while (v > 1) { v >>= 1; r++; }
        return r;
    }

    /** LZ4 block 解压 (erofs: 无 4B 长度前缀, 0padding 下从 src 直接解码, 期望输出 outputSize)。 */
    private byte[] lz4Decode(byte[] src, int outputSize) throws IOException {
        // 0padding fixup: 从块内找第一个非零字节 (数据起点)
        int start = 0;
        while (start < src.length && src[start] == 0) start++;
        if (start == src.length) throw new IOException("全零压缩块");
        byte[] out = new byte[Math.max(outputSize, 1)];
        int ip = start, op = 0, end = src.length;
        int iters = 0;
        try {
            while (ip < end && op < outputSize) {
                if (++iters > 100000) throw new IOException("LZ4 迭代超限 ip=" + ip + " op=" + op);
                int token = src[ip++] & 0xFF;
                int litLen = token >> 4;
                if (litLen == 15) {
                    int b;
                    do { b = src[ip++] & 0xFF; litLen += b; } while (b == 255 && ip < end);
                }
                if (ip + litLen > end) break;
                if (op + litLen > outputSize) litLen = outputSize - op;
                System.arraycopy(src, ip, out, op, litLen);
                ip += litLen;
                op += litLen;
                if (ip >= end || op >= outputSize) break;
                int offset = (src[ip] & 0xFF) | ((src[ip + 1] & 0xFF) << 8);
                ip += 2;
                int matchLen = token & 0x0F;
                if (matchLen == 15) {
                    int b;
                    do { b = src[ip++] & 0xFF; matchLen += b; } while (b == 255 && ip < end);
                }
                matchLen += 4;
                if (offset == 0 || offset > op) break;
                if (op + matchLen > outputSize) matchLen = outputSize - op;
                for (int k = 0; k < matchLen; k++) out[op + k] = out[op - offset + k];
                op += matchLen;
            }
        } catch (ArrayIndexOutOfBoundsException e) {
            throw new IOException("LZ4 数据损坏");
        }
        if (op != outputSize) {
            java.util.Arrays.fill(out, Math.max(op, 0), outputSize, (byte) 0);
        }
        return out;
    }

    // ============ 目录 ============

    /** 列目录 */
    public List<Entry> listDir(long nid) throws IOException {
        Inode in = readInode(nid);
        if ((in.mode & S_IFMT) != S_IFDIR) throw new IOException("nid " + nid + " 不是目录");
        return parseDir(in);
    }

    /** 目录数据: 从磁盘读 rawa 数据 (inline 或 plain) */
    private byte[] dirData(Inode in) throws IOException {
        return readFile(in);
    }

    private List<Entry> parseDir(Inode in) throws IOException {
        byte[] data = dirData(in);
        List<Entry> list = new ArrayList<>();
        int blk = dirBlockSize();
        if (data.length < 12) return list;
        for (long boff = 0; boff < data.length; boff += blk) {
            int b = (int) boff;
            int blockLen = (int) Math.min(blk, data.length - boff);
            if (blockLen < 12) break;
            // 块内第一个 dirent 的 nameoff (块内偏移) => 块内 dirent 数
            int firstOff = le16(data, b + 8);
            if (firstOff <= 0 || firstOff > blockLen) continue;
            int ndirents = firstOff / 12;
            for (int i = 0; i < ndirents; i++) {
                int e = b + i * 12;
                if (e + 12 > b + blockLen) break;
                long nid = le64(data, e);
                int nameoff = le16(data, e + 8);          // 块内偏移
                int ft = data[e + 10] & 0xFF;
                int nextOff = (i + 1 < ndirents) ? le16(data, e + 12 + 8) : blockLen;
                if (nextOff <= nameoff || nextOff > blockLen) nextOff = blockLen;
                if (nameoff < 0 || nameoff >= blockLen) continue;
                int len = Math.min(nextOff - nameoff, blockLen - nameoff);
                if (len <= 0) continue;
                String name = new String(data, b + nameoff, len, StandardCharsets.UTF_8);
                Entry en = new Entry();
                en.nid = nid;
                en.name = name;
                if (ft == 1) en.type = 1;
                else if (ft == 2) en.type = 2;
                else if (ft == 7) en.type = 3;
                else en.type = ft;
                list.add(en);
            }
        }
        for (Entry e : list) {
            if (e.name.equals(".") || e.name.equals("..")) continue;
            try {
                Inode ci = readInode(e.nid);
                e.size = ci.size;
                e.datalayout = ci.datalayout;
            } catch (IOException ignored) { }
        }
        return list;
    }

    /** 按路径查找, "a/b/c" 形式。 */
    public Entry find(String path) throws IOException {
        long nid = rootNid;
        if (path == null || path.isEmpty()) return entryOf(nid);
        for (String part : path.split("/")) {
            if (part.isEmpty()) continue;
            nid = lookup(nid, part);
            if (nid < 0) return null;
            lastName = part;
        }
        return entryOf(nid);
    }

    /** find() 最近一次命中的名字 (entryOf 不反查名字, 靠它补)。 */
    private String lastName = "";

    /** 用 name 补齐 entryOf 的结果。 */
    public Entry entryOf(long nid) throws IOException {
        Inode in = readInode(nid);
        Entry e = new Entry();
        e.nid = nid;
        e.name = lastName;
        e.size = in.size;
        e.datalayout = in.datalayout;
        e.type = ((in.mode & S_IFMT) == S_IFDIR) ? 2 : ((in.mode & S_IFMT) == S_IFLNK) ? 3 : 1;
        return e;
    }

    /** 旧签名保留: entryOf(nid) 但显式给名字。 */
    public Entry entryOf(long nid, String name) throws IOException {
        lastName = name;
        return entryOf(nid);
    }

    public long getRootNid() { return rootNid; }

    public long lookupDbg(long dirNid, String name) throws IOException {
        return lookup(dirNid, name);
    }

    long lookup(long dirNid, String name) throws IOException {
        Inode in = readInode(dirNid);
        if ((in.mode & S_IFMT) != S_IFDIR) return -1;
        byte[] data = dirData(in);
        int blk = dirBlockSize();
        if (data.length < 12) return -1;
        byte[] want = name.getBytes(StandardCharsets.UTF_8);
        for (long boff = 0; boff < data.length; boff += blk) {
            int b = (int) boff;
            int blockLen = (int) Math.min(blk, data.length - boff);
            if (blockLen < 12) break;
            int firstOff = le16(data, b + 8);
            if (firstOff <= 0 || firstOff > blockLen) continue;
            int ndirents = firstOff / 12;
            for (int i = 0; i < ndirents; i++) {
                int e = b + i * 12;
                int nameoff = le16(data, e + 8);
                int nextOff = (i + 1 < ndirents) ? le16(data, e + 12 + 8) : blockLen;
                if (nextOff <= nameoff || nextOff > blockLen) nextOff = blockLen;
                int len = Math.min(nextOff - nameoff, blockLen - nameoff);
                if (len == want.length) {
                    boolean eq = true;
                    for (int k = 0; k < len; k++) if (data[b + nameoff + k] != want[k]) { eq = false; break; }
                    if (eq) return le64(data, e);
                }
            }
        }
        return -1;
    }

    /** 目录块大小: dirblkbits(0 表示等同 blkszbits)。 */
    private int dirBlockSize() throws IOException {
        byte[] sb = img.read(base + SUPER_OFFSET, 128);
        int dirblkbits = sb[90] & 0xFF;
        if (dirblkbits == 0) return blockSize;
        return 1 << dirblkbits;
    }

    // ============ 元数据 ============

    public long getInos() { return inos; }
    public int getBlockSize() { return blockSize; }
    public long getMetaBlkAddr() { return metaBlkAddr; }
    public long getPackedNid() { return packedNid; }
    public int getFeatureIncompat() { return featureIncompat; }
    public long getBuildTime() { return buildTime; }
    public long getBuildTimeNsec() { return buildTimeNsec; }
    public long getFsLength() { return fsLength; }
    public RangeClient.Disk getDisk() { return img; }
    public long getBase() { return base; }

    static int le16(byte[] b, int o) { return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8); }
    static long le32(byte[] b, int o) {
        return (b[o] & 0xFFL) | ((b[o + 1] & 0xFFL) << 8) | ((b[o + 2] & 0xFFL) << 16) | ((b[o + 3] & 0xFFL) << 24);
    }
    static long le64(byte[] b, int o) {
        long v = 0;
        for (int i = 7; i >= 0; i--) v = (v << 8) | (b[o + i] & 0xFF);
        return v;
    }

    public static String humanBytes(long n) {
        if (n < 1024) return n + " B";
        double d = n;
        String[] u = {"B", "KB", "MB", "GB", "TB"};
        int i = 0;
        while (d >= 1024 && i < u.length - 1) { d /= 1024; i++; }
        return String.format(Locale.US, "%.2f %s", d, u[i]);
    }
}