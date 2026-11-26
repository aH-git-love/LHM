package com.fj.imgextract;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Standalone OTA header regression; no external fixtures. */
public final class OtaHeaderTest {
    // DeltaArchiveManifest: block_size = 4096 (short enough to keep a v1 payload below 24 bytes).
    private static final byte[] LEGACY_MANIFEST = {0x18, (byte) 0x80, 0x20};
    // DeltaArchiveManifest: partitions { partition_name: "boot" }.
    private static final byte[] MANIFEST = {0x6a, 6, 0x0a, 4, 'b', 'o', 'o', 't'};
    private static int passed;

    public static void main(String[] args) throws IOException {
        byte[] v1 = payload(1, LEGACY_MANIFEST, new byte[0]);
        MemoryDisk v1Disk = new MemoryDisk(v1, v1.length);
        OtaPayload ota = new OtaPayload(v1Disk);
        check(v1.length == 23 && ota.majorVersion == 1 && ota.manifestSize == 3
                && ota.metadataSignatureSize == 0 && ota.blobsStart == v1.length, "v1 header");
        checkReads(v1Disk, "0:20", "20:3");
        passed++;

        // A multi-byte signature length detects incorrect BE/LE interpretation of the u32 field.
        byte[] v2 = payload(2, MANIFEST, new byte[0x0102]);
        MemoryDisk v2Disk = new MemoryDisk(v2, v2.length);
        ota = new OtaPayload(v2Disk);
        check(ota.majorVersion == 2 && ota.manifestSize == MANIFEST.length
                && ota.metadataSignatureSize == 0x0102 && ota.blobsStart == v2.length, "v2 header");
        check(ota.partitions.size() == 1 && ota.findPartition("boot") != null, "manifest offset");
        checkReads(v2Disk, "0:20", "20:4", "24:8");
        passed++;

        // Abstract disk with a sparse signature region; its bytes must not be read by header parsing.
        long unsignedSig = 0x80000001L;
        byte[] v2Sparse = payload(2, MANIFEST, new byte[0]);
        ByteBuffer.wrap(v2Sparse).putInt(20, (int) unsignedSig);
        MemoryDisk v2SparseDisk = new MemoryDisk(v2Sparse, v2Sparse.length + unsignedSig);
        ota = new OtaPayload(v2SparseDisk);
        check(ota.metadataSignatureSize == unsignedSig && ota.blobsStart == v2SparseDisk.size(),
                "unsigned v2 signature length");
        checkReads(v2SparseDisk, "0:20", "20:4", "24:8");
        passed++;

        byte[] badMagic = Arrays.copyOf(v1, v1.length);
        badMagic[0] = 'X';
        reject("bad magic", badMagic, badMagic.length, "0:20");
        reject("truncated v1 header", v1, 19);
        reject("truncated v2 header", v2, 23, "0:20");
        reject("short read despite reported complete header", Arrays.copyOf(v2, 23), v2.length,
                "0:20", "20:4");
        reject("invalid disk size", v2, -1);
        reject("unknown version zero", header(0, 0, 0), 20, "0:20");
        reject("unknown version three", header(3, 0, 0), 24, "0:20");
        reject("unsigned version high bit", header(Long.MIN_VALUE, 0, 0), 24, "0:20");
        reject("little-endian header", ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
                .put(new byte[]{'C', 'r', 'A', 'U'}).putLong(2).putLong(0).putInt(0).array(),
                24, "0:20");
        reject("empty manifest v1", header(1, 0, 0), 20, "0:20");
        reject("empty manifest v2", header(2, 0, 0), 24, "0:20");
        reject("unsigned manifest high bit", header(1, Long.MIN_VALUE, 0), Long.MAX_VALUE, "0:20");
        reject("oversized manifest", header(1, 1L + Integer.MAX_VALUE, 0), Long.MAX_VALUE, "0:20");
        reject("manifest narrowing wraparound", header(1, (1L << 32) + 3, 0), Long.MAX_VALUE, "0:20");
        reject("overflowing manifest end", header(2, Long.MAX_VALUE, 1), Long.MAX_VALUE, "0:20");
        reject("truncated manifest", v1, v1.length - 1, "0:20");
        reject("short manifest read despite reported file size", Arrays.copyOf(v1, v1.length - 1),
                v1.length, "0:20", "20:3");
        reject("truncated signature", v2, v2.length - 1, "0:20", "20:4");
        reject("unsigned signature exceeds file", v2Sparse, v2Sparse.length, "0:20", "20:4");
        System.out.println("OTA HEADER TEST: " + passed + " passed");
    }

    private static byte[] header(long version, long manifestSize, int signatureSize) {
        ByteBuffer header = ByteBuffer.allocate(version == 1 ? 20 : 24).order(ByteOrder.BIG_ENDIAN);
        header.put(new byte[]{'C', 'r', 'A', 'U'}).putLong(version).putLong(manifestSize);
        if (version != 1) header.putInt(signatureSize);
        return header.array();
    }

    private static byte[] payload(long version, byte[] manifest, byte[] signature) {
        byte[] header = header(version, manifest.length, signature.length);
        return ByteBuffer.allocate(header.length + manifest.length + signature.length)
                .put(header).put(manifest).put(signature).array();
    }

    private static void reject(String name, byte[] bytes, long size, String... reads) throws IOException {
        MemoryDisk disk = new MemoryDisk(bytes, size);
        try {
            new OtaPayload(disk);
            throw new AssertionError(name + ": expected IOException");
        } catch (IOException expected) {
            checkReads(disk, reads);
            passed++;
        }
    }

    private static void checkReads(MemoryDisk disk, String... expected) {
        check(disk.reads.equals(Arrays.asList(expected)),
                "expected reads " + Arrays.toString(expected) + ", got " + disk.reads);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class MemoryDisk implements RangeClient.Disk {
        final byte[] bytes;
        final long size;
        final List<String> reads = new ArrayList<>();

        MemoryDisk(byte[] bytes, long size) {
            this.bytes = bytes;
            this.size = size;
        }

        @Override public long size() {
            return size;
        }

        @Override public byte[] read(long offset, int length) {
            reads.add(offset + ":" + length);
            check(offset >= 0 && offset <= bytes.length && length >= 0 && length <= 24,
                    "unexpected disk request: " + offset + ":" + length);
            return Arrays.copyOfRange(bytes, (int) offset, Math.min(bytes.length, (int) offset + length));
        }

        @Override public byte[] read(long offset, long length) {
            return read(offset, Math.toIntExact(length));
        }
    }
}
