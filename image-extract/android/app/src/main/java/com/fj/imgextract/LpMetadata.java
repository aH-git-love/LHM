package com.fj.imgextract;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Android 动态分区 (super 分区) LP metadata 解析。
 * 真实布局 (AOSP liblp, 已用 8.4G 量产 super.img 校验):
 *   [0, 4096)            保留
 *   [4096, 8192)         LpMetadataGeometry 主副本 (magic 0x616c4467)
 *   [8192, 12288)        geometry 备份副本
 *   [12288, ...)         metadata slot[0..slot_count), 每个占 metadata_max_size 字节
 * 每个 slot 内: LpMetadataHeader (magic 0x414c5030, header_size 通常 256)
 *   header: magic@0, major@4(u16), minor@6(u16), header_size@8, header_checksum@12,
 *           tables_size@44, tables_checksum@48, 4 张表描述符 @80 (offset/num/size 各 u32)
 *   表数据基址 = slot 起点 + header_size (+ 描述符 offset)
 * 分区物理字节偏移 = extent.target_data * 512 (相对 super 分区; first_logical_sector 只在读整盘时有意义)。
 */
public class LpMetadata {

    public static class DynamicPartition {
        public String name;
        public long size;          // 字节 (Σ extents)
        public int firstExtentIndex;
        public int numExtents;
        public long physOffset;    // 首个线性 extent 的物理字节偏移; -1 = 全为 ZERO 或无 extent
        public long blockSize = 4096;
        public String fsType = ""; // 探测后填充 (erofs/ext4/f2fs)
        // ---- 多 extent 映射 (线性 + ZERO) ----
        public long[] extentStart = new long[0];  // 每段物理起始字节, -1 = ZERO 段
        public long[] extentSize = new long[0];   // 每段字节数
        public boolean contiguous;                // 全部线性、同 device 且物理连续

        /** 是否可直接按 physOffset+size 连续读取 (无零段、无跳段)。 */
        public boolean isLinear() { return contiguous && physOffset >= 0; }
    }

    private final RangeClient.Disk img;
    private long metaBase;                 // metadata slot 起点
    private long logicalBlockSize;
    public long imageBase;                 // super 分区在镜像中的起始偏移
    public final List<DynamicPartition> partitions = new ArrayList<>();
    public long superSize = 0;
    private long[] bdFirstSector;          // block device 首逻辑扇区
    private long[] extentNumSectors;
    private long[] extentTargetData;
    private int[] extentTargetType;        // 0=linear 1=zero
    private int[] extentDeviceIdx;         // target_source

    static final long GEOMETRY_MAGIC = 0x616c4467L;      // "gDla"
    static final long HEADER_MAGIC = 0x414c5030L;        // "0PLA"

    public LpMetadata(RangeClient.Disk img, long baseOffset) throws IOException {
        this.img = img;
        this.imageBase = baseOffset;
        parse(baseOffset);
    }

    /**
     * 按 extent 表提取分区内容 (ZERO 段补零), 内存只占一块。
     * 只有单段线性时可直接 physOffset+size 顺序读; 多段/含 ZERO 必须走本方法。
     */
    public void extract(DynamicPartition dp, java.io.OutputStream out) throws IOException {
        byte[] zeros = new byte[1 << 16];
        byte[] buf = new byte[1 << 20];
        for (int j = 0; j < dp.extentStart.length; j++) {
            long len = dp.extentSize[j];
            if (len <= 0) continue;
            if (dp.extentStart[j] < 0) {
                long left = len;
                while (left > 0) {
                    int n = (int) Math.min(left, zeros.length);
                    out.write(zeros, 0, n);
                    left -= n;
                }
                continue;
            }
            long done = 0;
            while (done < len) {
                int want = (int) Math.min(len - done, buf.length);
                byte[] b = img.read(imageBase + dp.extentStart[j] + done, want);
                if (b.length == 0) throw new IOException("提取中断: " + dp.name + " 缺少 " + (len - done) + " 字节");
                out.write(b, 0, b.length);
                done += b.length;
            }
        }
        out.flush();
    }

    private void parse(long base) throws IOException {
        final long imgSize = img.size();
        if (imgSize - base < 8192) throw new IOException("镜像太小, 无 LP geometry");
        // geometry 主副本固定在 4096; 万一有前导偏移, 在 1MB 内按 4096 步进扫描
        long geoOff = -1;
        for (long off = 0; off < Math.min(imgSize - base, 1L << 20); off += 4096) {
            byte[] g = img.read(base + off, 8);
            if (g.length >= 4 && le32(g, 0) == GEOMETRY_MAGIC) { geoOff = base + off; break; }
        }
        if (geoOff < 0) throw new IOException("未找到 LP geometry");
        byte[] g = img.read(geoOff, 52);
        long metadataMax = le32(g, 40);
        long slotCount = le32(g, 44);
        logicalBlockSize = le32(g, 48);
        if (logicalBlockSize <= 0 || logicalBlockSize > (1 << 24)) logicalBlockSize = 4096;
        if (metadataMax <= 0 || metadataMax > (64L << 20)) metadataMax = 65536;
        if (slotCount <= 0 || slotCount > 16) slotCount = 2;
        superSize = imgSize - base;

        // metadata slot 区起点 = geometry + 2*4096 (跳过主副本与备份副本)
        long slotsStart = geoOff + 2 * 4096;
        IOException lastErr = null;
        for (int slot = 0; slot < slotCount; slot++) {
            long tryBase = slotsStart + slot * metadataMax;
            if (tryBase + 256 > imgSize) break;
            byte[] h = img.read(tryBase, 256);
            if (h.length < 152 || le32(h, 0) != HEADER_MAGIC) continue;
            try {
                parseSlot(h, tryBase, base);
                metaBase = tryBase;
                return;
            } catch (IOException e) {
                lastErr = e;
            }
        }
        if (lastErr != null) throw lastErr;
        throw new IOException("未找到 LP metadata header (slot 0.." + (slotCount - 1) + ")");
    }

    /** 解析单个 metadata slot: header -> 4 张表 -> 分区对象 -> fs 探测。 */
    private void parseSlot(byte[] h, long slotBase, long base) throws IOException {
        long headerSize = le32(h, 8);
        if (headerSize < 80 || headerSize > (1 << 16)) headerSize = 256;
        long[] to = new long[4], tn = new long[4], ts = new long[4];
        for (int i = 0; i < 4; i++) {
            int o = 80 + i * 12;
            to[i] = le32(h, o);
            tn[i] = le32(h, o + 4);
            ts[i] = le32(h, o + 8);
        }
        // 表基址有两种实现: (slot + header_size + offset) 与 (slot + offset)。
        // 用分区名的合法性打分挑正确的一个。
        long tablesBase = slotBase + headerSize;
        if (tableScore(tablesBase, to, tn, ts) < 0) {
            long alt = slotBase;
            if (tableScore(alt, to, tn, ts) > 0) tablesBase = alt;
        }
        if (tn[1] > (1 << 20)) throw new IOException("extents 表 num 异常: " + tn[1]);
        if (ts[1] < 24) throw new IOException("extents 表 entry_size 异常: " + ts[1]);

        // block_devices (表 3): first_logical_sector 只记录, 读分区镜像时不叠加
        int nBd = (int) Math.min(tn[3], 16);
        bdFirstSector = new long[Math.max(nBd, 1)];
        for (int i = 0; i < nBd; i++) {
            byte[] bd = img.read(tablesBase + to[3] + (long) i * ts[3], 16);
            bdFirstSector[i] = le64(bd, 0);
        }
        // extents (表 1)
        int nExt = (int) Math.min(tn[1], 1 << 20);
        extentNumSectors = new long[nExt];
        extentTargetData = new long[nExt];
        extentTargetType = new int[nExt];
        extentDeviceIdx = new int[nExt];
        for (int i = 0; i < nExt; i++) {
            byte[] ex = img.read(tablesBase + to[1] + (long) i * ts[1], 24);
            if (ex.length < 24) throw new IOException("extents 表读短 @" + i);
            extentNumSectors[i] = le64(ex, 0);
            extentTargetType[i] = (int) le32(ex, 8);
            extentTargetData[i] = le64(ex, 12);
            extentDeviceIdx[i] = (int) le32(ex, 20);
        }
        // partitions (表 0)
        int nPart = (int) Math.min(tn[0], 4096);
        for (int i = 0; i < nPart; i++) {
            byte[] p = img.read(tablesBase + to[0] + (long) i * ts[0], 52);
            if (p.length < 48) throw new IOException("partitions 表读短 @" + i);
            String name = new String(p, 0, 36, StandardCharsets.UTF_8).trim();
            int firstExt = (int) le32(p, 40);
            int numExt = (int) le32(p, 44);
            if (name.isEmpty()) continue;
            DynamicPartition dp = new DynamicPartition();
            dp.name = name;
            dp.firstExtentIndex = firstExt;
            dp.numExtents = numExt;
            int n = 0;
            while (n < numExt && firstExt + n < nExt && firstExt + n >= 0) n++;
            dp.extentStart = new long[n];
            dp.extentSize = new long[n];
            long size = 0;
            long firstLinear = -1;
            long nextExpected = -1;
            int firstDev = -1;
            boolean contiguous = n > 0;
            for (int j = 0; j < n; j++) {
                int ei = firstExt + j;
                long bytes = extentNumSectors[ei] * 512;
                dp.extentSize[j] = bytes;
                size += bytes;
                if (extentTargetType[ei] != 0 || bytes <= 0) {
                    dp.extentStart[j] = -1;      // ZERO 段: 读取时补零
                    contiguous = false;
                    nextExpected = -1;
                    continue;
                }
                int dev = extentDeviceIdx[ei];
                if (dev < 0 || dev >= bdFirstSector.length) {
                    dp.extentStart[j] = -1;
                    contiguous = false;
                    nextExpected = -1;
                    continue;
                }
                long pos = base + extentTargetData[ei] * 512;
                dp.extentStart[j] = pos;
                if (firstLinear < 0) firstLinear = pos;
                if (firstDev < 0) firstDev = dev;
                else if (firstDev != dev) contiguous = false;
                if (nextExpected >= 0 && pos != nextExpected) contiguous = false;
                nextExpected = pos + bytes;
            }
            dp.size = size;
            dp.physOffset = firstLinear;
            dp.contiguous = contiguous && firstLinear >= 0;
            dp.blockSize = logicalBlockSize;
            partitions.add(dp);
        }
        probeFsTypes();
    }

    /** 表基址打分: 首几个分区名必须可打印 ASCII 且 extent 索引在范围内。 */
    private int tableScore(long tablesBase, long[] to, long[] tn, long[] ts) throws IOException {
        if (tn[0] <= 0 || ts[0] < 48) return -1;
        int probe = (int) Math.min(tn[0], 4);
        int score = 0;
        for (int i = 0; i < probe; i++) {
            byte[] p = img.read(tablesBase + to[0] + (long) i * ts[0], 48);
            if (p.length < 48) return -1;
            int nameLen = 0;
            boolean ok = true;
            for (int k = 0; k < 36; k++) {
                int c = p[k] & 0xFF;
                if (c == 0) break;
                if (c < 0x20 || c > 0x7E) { ok = false; break; }
                nameLen++;
            }
            int firstExt = (int) le32(p, 40);
            int numExt = (int) le32(p, 44);
            if (!ok || nameLen == 0) return -1;
            if (numExt < 0 || firstExt < 0) return -1;
            if (tn[1] > 0 && firstExt + (long) numExt > tn[1]) return -1;
            score++;
        }
        return score;
    }

    /** 探测 fs 类型: erofs/f2fs/ext4 超块都在分区起始 +1024 处。 */
    private void probeFsTypes() throws IOException {
        for (DynamicPartition dp : partitions) {
            if (dp.physOffset < 0 || dp.size < 2048) continue;
            for (int j = 0; j < dp.extentStart.length; j++) {
                long segStart = dp.extentStart[j];
                long segSize = dp.extentSize[j];
                if (segStart < 0 || segSize < 2048) continue;
                try {
                    byte[] m = img.read(segStart + 1024, 4);
                    if (m.length < 4) continue;
                    long magic = le32(m, 0);
                    if (magic == 0xE0F5E1E2L) { dp.fsType = "erofs"; break; }
                    if (magic == 0xF2F52010L) { dp.fsType = "f2fs"; break; }
                    byte[] e = img.read(segStart + 1024 + 0x38, 2);   // ext4 magic @0x438
                    if (e.length >= 2 && (e[0] & 0xFF) == 0x53 && (e[1] & 0xFF) == 0xEF) dp.fsType = "ext4";
                } catch (IOException ignored) { }
                break;   // 只看第一段
            }
        }
    }

    /** 简化: 支持单个线性分区内含 sparse 头时解开其逻辑起点/大小 (嵌套 sparse 少见, 返回 null 则由上层整体 sparse 处理)。 */
    private long[] sparseProbe(long phys, long size, int firstExtIdx) {
        return null;
    }

    static long le32(byte[] b, int o) {
        return (b[o] & 0xFFL) | ((b[o + 1] & 0xFFL) << 8) | ((b[o + 2] & 0xFFL) << 16) | ((b[o + 3] & 0xFFL) << 24);
    }
    static long le64(byte[] b, int o) {
        if (o + 8 > b.length) return 0;
        return (b[o] & 0xFFL) | ((b[o + 1] & 0xFFL) << 8) | ((b[o + 2] & 0xFFL) << 16) | ((b[o + 3] & 0xFFL) << 24)
                | ((b[o + 4] & 0xFFL) << 32) | ((b[o + 5] & 0xFFL) << 40) | ((b[o + 6] & 0xFFL) << 48) | ((b[o + 7] & 0xFFL) << 56);
    }
}