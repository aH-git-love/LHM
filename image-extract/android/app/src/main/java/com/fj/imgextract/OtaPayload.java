package com.fj.imgextract;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Android OTA payload (CrAU) 解析器 —— 按需拉取版 (纯 Java)。
 *
 * 文件布局（头部整数均为大端）:
 *   magic "CrAU"
 *   uint64 file_format_version (major)
 *   uint64 manifest_size
 *   uint32 metadata_signature_size (仅 v2)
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

    /** Throw IOException from the callback to abort. Repeated done values are decode heartbeats. */
    interface Progress {
        void onProgress(long completed, long total) throws IOException;
    }
    private static final int READ_AHEAD = 4 << 20;
    private static final int WRITE_CHUNK = 64 << 10;
    private final Progress progress;
    /** Mutable state owned by one partition extraction; the parsed payload remains shareable. */
    private static final class ExtractionContext {
        long completed;
        final long total;
        long nextHeartbeat;
        long lastReported;
        ExtractionContext(long total) { this.total = total; }
    }
    private final ThreadLocal<ExtractionContext> extractionContext = new ThreadLocal<ExtractionContext>();

    OtaPayload(RangeClient.Disk disk) throws IOException { this(disk, null); }

    OtaPayload(RangeClient.Disk disk, Progress progress) throws IOException {
        this.disk = disk;
        this.progress = progress;
        this.fileSize = disk.size();
        parseHeader();
    }

    private void checkpoint(boolean force) throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("OTA 提取已取消");
        ExtractionContext context = extractionContext.get();
        if (context != null && progress != null) {
            long now = System.nanoTime();
            if (force || context.completed - context.lastReported >= WRITE_CHUNK || now - context.nextHeartbeat >= 0) {
                context.nextHeartbeat = now + 10000000L;
                context.lastReported = context.completed;
                synchronized (progress) { progress.onProgress(context.completed, context.total); }
            }
        }
    }

    private void countCompleted(long amount) {
        ExtractionContext context = extractionContext.get();
        if (context != null) context.completed += amount;
    }

    private long completed() {
        ExtractionContext context = extractionContext.get();
        return context == null ? 0 : context.completed;
    }

    private byte[] read(long off, long len) throws IOException {
        if (off < 0 || len < 0 || len > Integer.MAX_VALUE || off > fileSize || len > fileSize - off)
            throw new IOException("越界 off=" + off + " len=" + len + " size=" + fileSize);
        checkpoint(false);
        if (len == 0) return new byte[0];
        byte[] d = disk.read(off, (int) len);
        checkpoint(false);
        if (d == null || d.length != len) throw new IOException("Disk 返回长度不符");
        return d;
    }

    static long be64(byte[] b, int off) {
        long v = 0;
        for (int i = 0; i < 8; i++) v = (v << 8) | (b[off + i] & 0xFFL);
        return v;
    }

    static long be32(byte[] b, int off) {
        return ((b[off] & 0xFFL) << 24) | ((b[off + 1] & 0xFFL) << 16)
                | ((b[off + 2] & 0xFFL) << 8) | (b[off + 3] & 0xFFL);
    }

    // ================= 解析 =================
    private void parseHeader() throws IOException {
        // AOSP update_metadata.proto: magic(4) | major u64BE | manifest size u64BE
        // followed only in v2 by metadata signature size u32BE.
        final int baseHeaderSize = 20;
        final int signatureSizeFieldLength = 4;
        byte[] h = read(0, baseHeaderSize);
        for (int i = 0; i < MAGIC.length; i++)
            if (h[i] != MAGIC[i]) throw new IOException("非 OTA payload (缺 CrAU magic)");
        majorVersion = be64(h, 4);
        if (majorVersion != 1 && majorVersion != 2)
            throw new IOException("不支持的 OTA payload 主版本: 0x" + Long.toHexString(majorVersion));
        manifestSize = be64(h, 12);
        if (manifestSize <= 0 || manifestSize > Integer.MAX_VALUE)
            throw new IOException("无效的 OTA manifest 长度: 0x" + Long.toHexString(manifestSize));

        long manifestOff = baseHeaderSize;
        if (majorVersion == 2) {
            metadataSignatureSize = be32(read(baseHeaderSize, signatureSizeFieldLength), 0);
            manifestOff += signatureSizeFieldLength;
        }
        // read() 已保证完整头部存在；先减后比较，避免长度相加溢出。
        long remaining = fileSize - manifestOff;
        if (manifestSize > remaining) throw new IOException("OTA manifest 越界");
        if (metadataSignatureSize > remaining - manifestSize)
            throw new IOException("OTA metadata signature 越界");
        blobsStart = manifestOff + manifestSize + metadataSignatureSize;
        parseManifest(read(manifestOff, manifestSize));
    }

    private void parseManifest(byte[] m) throws IOException {
        ProtoReader r = new ProtoReader(m);
        ProtoReader.Field f;
        while ((f = r.nextField()) != null) {
            switch (f.num) {
                case 3:   // block_size (uint32)
                    if (f.wire == 0) {
                        if (f.vint <= 0 || f.vint > Integer.MAX_VALUE) throw new IOException("无效 OTA block_size");
                        blockSize = (int) f.vint;
                    }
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
        ExtractionContext previous = extractionContext.get();
        try {
            applyOps(pt, out);
        } finally {
            if (previous == null) extractionContext.remove();
            else extractionContext.set(previous);
        }
    }

    /** Validate every operation before writing or fetching any blob. Output streams require ordered extents. */
    void applyOps(Partition pt, OutputStream out) throws IOException {
        ExtractionContext previous = extractionContext.get();
        ExtractionContext context = new ExtractionContext(validate(pt));
        extractionContext.set(context);
        try {
            checkpoint(true);
            BlobReader blobs = new BlobReader(pt);
            for (int i = 0; i < pt.ops.size(); i++) {
                checkpoint(true);
                Op op = pt.ops.get(i);
                ExtentOutput target = new ExtentOutput(op, out);
            if (op.type == 6 || op.type == 7) {
                target.zeros();
            } else if (op.type == 0) {
                long offset = op.dataOffset, left = op.dataLength;
                while (left > 0) {
                    int want = (int)Math.min(READ_AHEAD, left);
                    blobs.ensure(offset, want, i);
                    int at = (int)(offset - blobs.offset);
                    int n = Math.min(want, blobs.data.length - at);
                    target.write(blobs.data, at, n);
                    offset += n;
                    left -= n;
                }
            } else {
                if (op.dataLength > Integer.MAX_VALUE) throw new IOException("OTA 压缩操作过大");
                CheckedInput in;
                if (op.dataLength <= READ_AHEAD) {
                    blobs.ensure(op.dataOffset, (int)op.dataLength, i);
                    in = new CheckedInput(blobs.data, (int)(op.dataOffset - blobs.offset), (int)op.dataLength);
                } else {
                    in = new CheckedInput(readBlob(op.dataOffset, op.dataLength), 0, (int)op.dataLength);
                }
                try {
                    if (op.type == 8) XzDecoder.decodeToStream(in, (int)op.dataLength, target);
                    else Bzip2Decoder.decodeToStream(in, target);
                } catch (Abort abort) { throw abort.failure; }
            }
            target.finish();
        }
            writeZeros(out, context.total - context.completed);
            checkpoint(true);
            out.flush();
        } finally {
            if (previous == null) extractionContext.remove();
            else extractionContext.set(previous);
        }
    }

    private static boolean hasBlob(Op op) { return op.type == 0 || op.type == 1 || op.type == 8; }

    private long extentBytes(long value) throws IOException {
        if (value < 0 || value > Long.MAX_VALUE / blockSize) throw new IOException("OTA extent 长度溢出");
        return value * blockSize;
    }

    private long validate(Partition pt) throws IOException {
        if (blockSize <= 0) throw new IOException("无效 OTA block_size");
        if (pt.size < 0) throw new IOException("无效 OTA 分区长度");
        long end = 0;
        for (int i = 0; i < pt.ops.size(); i++) {
            checkpoint(false);
            Op op = pt.ops.get(i);
            if (!hasBlob(op) && op.type != 6 && op.type != 7)
                throw new IOException("不支持的操作类型 " + op.type + " (分区 " + pt.name + " 操作 " + i + "; delta 需要旧分区)");
            if (op.dataOffset < 0 || op.dataLength < 0 || op.dataOffset > fileSize - blobsStart
                    || op.dataLength > fileSize - blobsStart - op.dataOffset)
                throw new IOException("OTA blob 越界: 操作 " + i);
            if ((op.type == 1 || op.type == 8) && (op.dataLength == 0 || op.dataLength > Integer.MAX_VALUE))
                throw new IOException("无效 OTA 压缩长度");
            long need = 0;
            for (long[] e : op.dstExtents) {
                long start = extentBytes(e[0]), length = extentBytes(e[1]);
                if (start < end) throw new IOException("OTA 目标 extent 重叠或乱序 (需要随机访问输出)");
                if (length > Long.MAX_VALUE - start || length > Long.MAX_VALUE - need)
                    throw new IOException("OTA 目标 extent 溢出");
                end = start + length;
                need += length;
                if (pt.size > 0 && end > pt.size) throw new IOException("OTA 目标 extent 超出分区长度");
            }
            if (op.type == 0 && op.dataLength != need) throw new IOException("OTA REPLACE 数据长度与目标 extent 不符");
            if ((op.type == 6 || op.type == 7) && op.dataLength != 0)
                throw new IOException("OTA ZERO/DISCARD 含非零数据长度");
        }
        return pt.size > 0 ? pt.size : end;
    }

    /** Per-extraction cache: selected partition only, contiguous blobs only, never more than 4MiB. */
    private final class BlobReader {
        final Partition pt;
        byte[] data = new byte[0];
        long offset = -1;
        BlobReader(Partition pt) { this.pt = pt; }
        void ensure(long off, int want, int operation) throws IOException {
            checkpoint(false);
            if (off >= offset && off - offset <= data.length && want <= data.length - (off - offset)) return;
            Op current = pt.ops.get(operation);
            long end = current.dataOffset + current.dataLength;
            long length = Math.min(READ_AHEAD, end - off);
            for (int j = operation + 1; length < READ_AHEAD && j < pt.ops.size(); j++) {
                Op next = pt.ops.get(j);
                if (!hasBlob(next) || next.dataLength == 0 || next.dataOffset != end) break;
                if (next.dataLength > READ_AHEAD - length) break;
                length += next.dataLength;
                end += next.dataLength;
            }
            // Drop the previous buffer before allocating the next bounded request.
            data = new byte[0];
            data = readBlob(off, length);
            offset = off;
        }
    }

    /** Check both decoder input and output; the existing XZ decoder works in <=2MiB LZMA2 chunks. */
    private final class CheckedInput extends ByteArrayInputStream {
        CheckedInput(byte[] b, int offset, int length) { super(b, offset, length); }
        private void check() {
            try { checkpoint(false); } catch (IOException failure) { throw new Abort(failure); }
        }
        @Override public synchronized int read() { check(); return super.read(); }
        @Override public synchronized int read(byte[] b, int off, int len) { check(); return super.read(b, off, len); }
        @Override public synchronized long skip(long n) { check(); return super.skip(n); }
    }
    private static final class Abort extends RuntimeException {
        final IOException failure;
        Abort(IOException failure) { super(failure); this.failure = failure; }
    }

    /** Sequential extent sink; gaps are explicit zeros, short/oversized decoded data are errors. */
    private final class ExtentOutput extends OutputStream {
        final Op op;
        final OutputStream out;
        int index;
        long remaining;
        ExtentOutput(Op op, OutputStream out) { this.op = op; this.out = out; }
        private boolean advance() throws IOException {
            while (remaining == 0 && index < op.dstExtents.size()) {
                long[] e = op.dstExtents.get(index++);
                writeZeros(out, extentBytes(e[0]) - completed());
                remaining = extentBytes(e[1]);
            }
            return remaining > 0;
        }
        @Override public void write(int value) throws IOException { write(new byte[]{(byte)value}, 0, 1); }
        @Override public void write(byte[] b, int off, int len) throws IOException {
            while (len > 0) {
                checkpoint(false);
                if (!advance()) throw new IOException("OTA 解压数据超出目标 extent");
                int n = (int)Math.min(Math.min(remaining, WRITE_CHUNK), len);
                out.write(b, off, n);
                countCompleted(n);
                remaining -= n;
                off += n;
                len -= n;
                checkpoint(false);
            }
        }
        void zeros() throws IOException {
            while (advance()) { writeZeros(out, remaining); remaining = 0; }
        }
        void finish() throws IOException {
            if (advance()) throw new IOException("OTA 数据不足，目标 extent 未写完整");
        }
        @Override public void flush() throws IOException { checkpoint(false); }
    }

    private void writeZeros(OutputStream out, long n) throws IOException {
        byte[] zero = new byte[(int)Math.min(n, WRITE_CHUNK)];
        while (n > 0) {
            checkpoint(false);
            int take = (int)Math.min(n, zero.length);
            out.write(zero, 0, take);
            n -= take;
            countCompleted(take);
            checkpoint(false);
        }
    }

    /** Read a relative blob range with subtraction-first bounds checks. */
    byte[] readBlob(long off, long len) throws IOException {
        if (off < 0 || len < 0 || off > fileSize - blobsStart || len > fileSize - blobsStart - off)
            throw new IOException("OTA blob 越界");
        return read(blobsStart + off, len);
    }
}
