package com.fj.imgextract;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Android OTA payload (CrAU) 解析器 —— 按需拉取版 (纯 Java)。
 *
 * 文件布局:
 *   magic "CrAU"
 *   uint64 file_format_version (major)
 *   uint64 manifest_size
 *   uint32 metadata_signature_size (major >= 2 才有)
 *   manifest[manifest_size]        (DeltaArchiveManifest protobuf)
 *   metadata_signature_message[metadata_signature_size]
 *   blobs[...]                     (data blobs, 从这开始)
 *
 * manifest 关键字段 (update_metadata.proto):
 *   block_size = 3 (uint32, 默认 4096)
 *   minor_version = 12 (uint32)
 *   partitions = 13 (repeated PartitionUpdate)
 *
 * PartitionUpdate: name=1, old_partition_info=6, new_partition_info=7,
 *                  operations=8 (repeated InstallOperation)
 * PartitionInfo: size=1, hash=2
 * InstallOperation: type=1, data_offset=2, data_length=3,
 *                   src_extents=4, src_length=5, dst_extents=6, dst_length=7
 * Extent: start_block=1, num_blocks=2
 *
 * 操作类型: REPLACE=0, REPLACE_BZ=1, MOVE=2, BSDIFF=3, SOURCE_COPY=4,
 *          SOURCE_BSDIFF=5, ZERO=6, DISCARD=7, REPLACE_XZ=8, PUFFDIFF=9,
 *          BROTLI_BSDIFF=10, ZUCCHINI=11, LZ4DIFF_BSDIFF=12, LZ4DIFF_PUFFDIFF=13
 */
final class OtaPayload {

    static final byte[] MAGIC = {'C', 'r', 'A', 'U'};
    static final long SPARSE = 0xFFFFFFFFFFFFFFFFL;   // kuint64max: 稀疏洞

    static final class Op {
        int type;
        long dataOffset;
        long dataLength;
        List<long[]> srcExtents = new ArrayList<>();   // {start, count}
        List<long[]> dstExtents = new ArrayList<>();
    }

    static final class Partition {
        String name = "";
        long size;          // new_partition_info.size
        byte[] newHash;     // new_partition_info.hash (SHA-256, 可能为空)
        List<Op> ops = new ArrayList<>();
    }

    final RangeClient.Disk disk;
    final long fileSize;
    long majorVersion;
    long manifestSize;
    long metadataSignatureSize;
    long blobsStart;              // data blobs 起始偏移 (manifest + metadata signature 之后)
    int blockSize = 4096;
    final List<Partition> partitions = new ArrayList<>();

    OtaPayload(RangeClient.Disk disk) throws IOException {
        this.disk = disk;
        this.fileSize = disk.size();
        parseHeader();
    }

    private byte[] read(long off, long len) throws IOException {
        if (len <= 0) return new byte[0];
        if (off < 0 || off + len > fileSize)
            throw new IOException("越界 off=" + off + " len=" + len + " size=" + fileSize);
        byte[] d = disk.read(off, (int) len);
        if (d.length != len) throw new IOException("Disk 返回不足");
        return d;
    }

    static long le64(byte[] b, int off) {
        long v = 0;
        for (int i = 0; i < 8; i++) v |= ((long) (b[off + i] & 0xFF)) << (8 * i);
        return v;
    }

    static long le32(byte[] b, int off) {
        return (b[off] & 0xFFL) | ((b[off + 1] & 0xFFL) << 8)
                | ((b[off + 2] & 0xFFL) << 16) | ((b[off + 3] & 0xFFL) << 24);
    }

    // ================= 解析 =================
    private void parseHeader() throws IOException {
        byte[] h = read(0, 24);
        for (int i = 0; i < 4; i++)
            if (h[i] != MAGIC[i]) throw new IOException("非 OTA payload (缺 CrAU magic)");
        majorVersion = le64(h, 4);
        manifestSize = le64(h, 12);
        long sigSize = 0;
        long manifestOff = 20;
        if (majorVersion >= 2) {
            byte[] s = read(20, 4);
            sigSize = le32(s, 0);
            manifestOff = 24;
        }
        if (manifestOff + manifestSize + sigSize > fileSize)
            throw new IOException("manifest 越界");
        this.metadataSignatureSize = sigSize;
        this.blobsStart = manifestOff + manifestSize + sigSize;

        byte[] manifest = read(manifestOff, manifestSize);
        parseManifest(manifest);
    }

    private void parseManifest(byte[] m) throws IOException {
        ProtoReader r = new ProtoReader(m);
        ProtoReader.Field f;
        while ((f = r.nextField()) != null) {
            switch (f.num) {
                case 3:   // block_size (uint32)
                    if (f.wire == 0) blockSize = (int) f.vint;
                    break;
                case 13:  // partitions (repeated PartitionUpdate)
                    if (f.wire == 2) parsePartition(f.bytes);
                    break;
                default:
                    break;
            }
        }
    }

    private void parsePartition(byte[] p) throws IOException {
        Partition pt = new Partition();
        ProtoReader r = new ProtoReader(p);
        ProtoReader.Field f;
        while ((f = r.nextField()) != null) {
            switch (f.num) {
                case 1:  // partition_name
                    if (f.wire == 2) pt.name = new String(f.bytes, java.nio.charset.StandardCharsets.UTF_8);
                    break;
                case 7:  // new_partition_info
                    if (f.wire == 2) {
                        ProtoReader ni = new ProtoReader(f.bytes);
                        ProtoReader.Field nf;
                        while ((nf = ni.nextField()) != null) {
                            if (nf.num == 1 && nf.wire == 0) pt.size = nf.vint;
                            else if (nf.num == 2 && nf.wire == 2) pt.newHash = nf.bytes;
                        }
                    }
                    break;
                case 8:  // operations
                    if (f.wire == 2) pt.ops.add(parseOp(f.bytes));
                    break;
                default:
                    break;
            }
        }
        partitions.add(pt);
    }

    private Op parseOp(byte[] o) throws IOException {
        Op op = new Op();
        ProtoReader r = new ProtoReader(o);
        ProtoReader.Field f;
        while ((f = r.nextField()) != null) {
            switch (f.num) {
                case 1:  // type
                    if (f.wire == 0) op.type = (int) f.vint;
                    break;
                case 2:  // data_offset
                    if (f.wire == 0) op.dataOffset = f.vint;
                    break;
                case 3:  // data_length
                    if (f.wire == 0) op.dataLength = f.vint;
                    break;
                case 4:  // src_extents
                    if (f.wire == 2) op.srcExtents.add(parseExtent(f.bytes));
                    break;
                case 6:  // dst_extents
                    if (f.wire == 2) op.dstExtents.add(parseExtent(f.bytes));
                    break;
                default:
                    break;
            }
        }
        return op;
    }

    private long[] parseExtent(byte[] e) throws IOException {
        long start = 0, count = 0;
        ProtoReader r = new ProtoReader(e);
        ProtoReader.Field f;
        while ((f = r.nextField()) != null) {
            if (f.wire == 0) {
                if (f.num == 1) start = f.vint;
                else if (f.num == 2) count = f.vint;
            }
        }
        return new long[]{start, count};
    }

    // ================= 提取 =================
    Partition findPartition(String name) {
        for (Partition p : partitions) if (p.name.equals(name)) return p;
        return null;
    }

    /** 应用指定分区的全部操作到 out (输出 = 新分区镜像, block_size 对齐)。 */
    void extractPartition(String name, OutputStream out) throws IOException {
        Partition pt = findPartition(name);
        if (pt == null) throw new IOException("payload 中无分区 " + name);
        applyOps(pt, out);
    }

    /** 应用操作, 输出到 out。旧分区数据从 oldDisk 读 (SOURCE_COPY/BSDIFF 需要, 可为 null)。 */
    void applyOps(Partition pt, OutputStream out) throws IOException {
        long totalWritten = 0;
        for (int oi = 0; oi < pt.ops.size(); oi++) {
            Op op = pt.ops.get(oi);
            long needDst = 0;
            for (long[] e : op.dstExtents) {
                if (e[0] == SPARSE) continue;
                needDst += e[1] * blockSize;
            }
            switch (op.type) {
                case 0: {  // REPLACE: 分块流式读, 大分区不进内存
                    writeExtentsStreaming(op, out);
                    totalWritten += needDst;
                    break;
                }
                case 8: {  // REPLACE_XZ
                    byte[] comp = read(blobsStart + op.dataOffset, op.dataLength);
                    byte[] data = XzDecoder.decodeAll(comp);
                    writeExtents(op.dstExtents, data, out, 0, data.length);
                    totalWritten += needDst;
                    break;
                }
                case 1: {  // REPLACE_BZ
                    byte[] comp = read(blobsStart + op.dataOffset, op.dataLength);
                    byte[] data = Bzip2Decoder.decodeAll(comp);
                    writeExtents(op.dstExtents, data, out, 0, data.length);
                    totalWritten += needDst;
                    break;
                }
                case 6: case 7: {  // ZERO / DISCARD -> 写零
                    writeExtents(op.dstExtents, null, out, 0, needDst);
                    totalWritten += needDst;
                    break;
                }
                case 4: {  // SOURCE_COPY
                    byte[] data = readSource(op.srcExtents);
                    writeExtents(op.dstExtents, data, out, 0, data.length);
                    totalWritten += needDst;
                    break;
                }
                case 2: {  // MOVE (同分区内移动, deprecated)
                    byte[] data = readSource(op.srcExtents);
                    writeExtents(op.dstExtents, data, out, 0, data.length);
                    totalWritten += needDst;
                    break;
                }
                default:
                    throw new IOException("不支持的操作类型 " + op.type + " (分区 " + pt.name + " 操作 " + oi + ")");
            }
        }
        // 尾部补齐 block 对齐
        long pad = (blockSize - (totalWritten % blockSize)) % blockSize;
        while (pad-- > 0) out.write(0);
        out.flush();
    }

    /** 从本 payload 已有输出读 src extents (按输出流内偏移读取)。 */
    private byte[] readSource(List<long[]> extents) throws IOException {
        // 注意: SOURCE_* 读的是旧分区。无旧分区数据源时无法实现——由调用方负责提供。
        throw new IOException("SOURCE_* 操作需要旧分区数据源 (当前不支持)");
    }

    /**
     * REPLACE 操作: 直接从 blob 按 4MB 分块读, 按 dst extents 顺序写出。
     * 旧实现把整个 blob 读进 byte[], 8GB 的 system 会 OOM。
     */
    private void writeExtentsStreaming(Op op, OutputStream out) throws IOException {
        final int CHUNK = 4 << 20;
        long blobOff = blobsStart + op.dataOffset;
        long blobLeft = op.dataLength;
        for (long[] e : op.dstExtents) {
            long blocks = e[1];
            if (e[0] == SPARSE) {
                writeZeros(out, blocks * blockSize);
                continue;
            }
            long bytes = blocks * blockSize;
            while (bytes > 0) {
                int want = (int) Math.min(CHUNK, bytes);
                if (blobLeft <= 0) {
                    writeZeros(out, bytes);      // 数据不足: 剩余补零
                    bytes = 0;
                    break;
                }
                int take = (int) Math.min(want, blobLeft);
                byte[] chunk = read(blobOff, take);
                out.write(chunk);
                blobOff += take;
                blobLeft -= take;
                bytes -= take;
            }
        }
    }

    /** 把 data (可能不足) 写入 dst extents; data==null 表示全零。 */
    private void writeExtents(List<long[]> extents, byte[] data, OutputStream out,
                              long dataOff, long dataLen) throws IOException {
        long pos = dataOff;
        for (long[] e : extents) {
            long blocks = e[1];
            if (e[0] == SPARSE) {
                writeZeros(out, blocks * blockSize);
                continue;
            }
            long want = blocks * blockSize;
            if (data == null) {
                // 全零填充 (ZERO/DISCARD 或数据不足的补零)
                writeZeros(out, want);
                continue;
            }
            long have = pos < dataLen ? Math.min(want, dataLen - pos) : 0;
            if (have > 0) {
                out.write(data, (int) pos, (int) have);
                pos += have;
            }
            long zeros = want - have;
            if (zeros > 0) writeZeros(out, zeros);
        }
    }

    private void writeZeros(OutputStream out, long n) throws IOException {
        byte[] z = new byte[(int) Math.min(n, 8192)];
        while (n > 0) {
            int c = (int) Math.min(n, z.length);
            out.write(z, 0, c);
            n -= c;
        }
    }

    // ================= 工具 =================
    /** 读取整个 blobs 区中的一段 (按需)。 */
    byte[] readBlob(long off, long len) throws IOException {
        return read(blobsStart + off, len);
    }
}
