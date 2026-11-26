package com.fj.imgextract;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Concurrently extracts partitions from one parsed payload and verifies isolated progress/abort state. */
public final class OtaParallelTest {
    private static final int BLOCK = 4096;
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    private static byte[] hash(byte[] data) throws Exception { return MessageDigest.getInstance("SHA-256").digest(data); }
    private static void varint(OutputStream out, long value) throws IOException {
        while ((value & ~0x7fL) != 0) { out.write((int)((value & 0x7f) | 0x80)); value >>>= 7; }
        out.write((int)value);
    }
    private static void fieldVarint(OutputStream out, int field, long value) throws IOException {
        varint(out, field << 3); varint(out, value);
    }
    private static void fieldBytes(OutputStream out, int field, byte[] bytes) throws IOException {
        varint(out, (field << 3) | 2); varint(out, bytes.length); out.write(bytes);
    }
    private static byte[] partition(String name, byte[] data, long blobOffset) throws Exception {
        ByteArrayOutputStream p = new ByteArrayOutputStream();
        fieldBytes(p, 1, name.getBytes("UTF-8"));
        ByteArrayOutputStream info = new ByteArrayOutputStream();
        fieldVarint(info, 1, data.length); fieldBytes(info, 2, hash(data));
        fieldBytes(p, 7, info.toByteArray());
        ByteArrayOutputStream extent = new ByteArrayOutputStream();
        fieldVarint(extent, 1, 0); fieldVarint(extent, 2, data.length / BLOCK);
        ByteArrayOutputStream op = new ByteArrayOutputStream();
        fieldVarint(op, 1, 0); // REPLACE
        fieldVarint(op, 2, blobOffset); fieldVarint(op, 3, data.length);
        fieldBytes(op, 6, extent.toByteArray());
        fieldBytes(p, 8, op.toByteArray());
        return p.toByteArray();
    }
    private static byte[] headerPayload(byte[] first, byte[] second) throws Exception {
        ByteArrayOutputStream manifest = new ByteArrayOutputStream();
        fieldVarint(manifest, 3, BLOCK);
        fieldBytes(manifest, 13, partition("boot", first, 0));
        fieldBytes(manifest, 13, partition("system", second, first.length));
        byte[] m = manifest.toByteArray();
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        all.write("CrAU".getBytes("US-ASCII")); writeBe64(all, 2); writeBe64(all, m.length); writeBe32(all, 0);
        all.write(m); all.write(first); all.write(second);
        return all.toByteArray();
    }
    private static void writeBe64(OutputStream out, long value) throws IOException {
        for (int i = 7; i >= 0; i--) out.write((int)(value >>> (i * 8)) & 255);
    }
    private static void writeBe32(OutputStream out, int value) throws IOException {
        for (int i = 3; i >= 0; i--) out.write((value >>> (i * 8)) & 255);
    }
    static final class Disk implements RangeClient.Disk {
        final byte[] data; final AtomicInteger active = new AtomicInteger(), peak = new AtomicInteger();
        Disk(byte[] data) { this.data = data; }
        public long size() { return data.length; }
        public byte[] read(long offset, int length) throws IOException {
            int n = active.incrementAndGet(); peak.accumulateAndGet(n, Math::max);
            try {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("cancelled");
                int start = (int)Math.min(data.length, offset), count = (int)Math.min(length, data.length - start);
                byte[] result = Arrays.copyOfRange(data, start, start + count);
                try { Thread.sleep(2); }
                catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new InterruptedIOException("cancelled"); }
                return result;
            } finally { active.decrementAndGet(); }
        }
        public byte[] read(long offset, long length) throws IOException {
            if (length > Integer.MAX_VALUE) throw new IOException("read too large");
            return read(offset, (int)length);
        }
    }
    private static Throwable pair(OtaPayload payload, Path dir, String prefix) throws Exception {
        CountDownLatch ready = new CountDownLatch(2), go = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread boot = new Thread(() -> extract(payload, "boot", dir.resolve(prefix + "-boot.img"), ready, go, failure), prefix + "-boot");
        Thread system = new Thread(() -> extract(payload, "system", dir.resolve(prefix + "-system.img"), ready, go, failure), prefix + "-system");
        boot.start(); system.start();
        check(ready.await(5, TimeUnit.SECONDS), "workers did not reach barrier"); go.countDown();
        boot.join(15_000); system.join(15_000);
        check(!boot.isAlive() && !system.isAlive(), "OTA workers failed to exit");
        return failure.get();
    }
    private static void extract(OtaPayload payload, String name, Path output, CountDownLatch ready,
                                CountDownLatch go, AtomicReference<Throwable> failure) {
        try {
            ready.countDown(); go.await();
            try (OutputStream out = Files.newOutputStream(output)) { payload.extractPartition(name, out); }
        } catch (Throwable ex) { failure.compareAndSet(null, ex); }
    }
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("ota-parallel-");
        try {
            byte[] boot = new byte[3 << 20], system = new byte[2 << 20];
            new Random(71).nextBytes(boot); new Random(72).nextBytes(system);
            Disk disk = new Disk(headerPayload(boot, system));
            ConcurrentHashMap<String, Long> lastProgress = new ConcurrentHashMap<>();
            OtaPayload parsed = new OtaPayload(disk, (completed, total) -> {
                String thread = Thread.currentThread().getName();
                Long previous = lastProgress.put(thread, completed);
                if (total <= 0 || completed < 0 || (previous != null && completed < previous))
                    throw new IOException("per-partition progress state was corrupted");
            });
            check(parsed.partitions.size() == 2 && parsed.partitions.get(0).size == boot.length
                    && parsed.partitions.get(1).size == system.length, "manifest decode");
            check(pair(parsed, root, "normal") == null, "parallel extraction failed");
            check(Arrays.equals(hash(boot), hash(Files.readAllBytes(root.resolve("normal-boot.img")))), "boot SHA mismatch");
            check(Arrays.equals(hash(system), hash(Files.readAllBytes(root.resolve("normal-system.img")))), "system SHA mismatch");
            check(disk.peak.get() > 1, "source reads did not overlap");

            AtomicInteger canceledCallbacks = new AtomicInteger();
            OtaPayload cancellable = new OtaPayload(disk, (completed, total) -> {
                if (Thread.currentThread().getName().startsWith("cancel-boot") && completed >= BLOCK) {
                    canceledCallbacks.incrementAndGet(); throw new IOException("cancel one partition");
                }
            });
            Throwable canceled = pair(cancellable, root, "cancel");
            check(canceled instanceof IOException && canceledCallbacks.get() > 0, "partition cancellation not isolated");
            check(Arrays.equals(hash(system), hash(Files.readAllBytes(root.resolve("cancel-system.img")))),
                    "sibling partition was affected by callback abort");
            check(!Files.exists(root.resolve("cancel-boot.img")) || Files.size(root.resolve("cancel-boot.img")) < boot.length,
                    "canceled output unexpectedly complete");
            System.out.println("OTAPARALLEL: shared manifest, 2 concurrent partitions, independent progress and cancellation, source overlap="
                    + disk.peak.get() + ", successful partition SHA-256 matches");
        } finally {
            try (java.util.stream.Stream<Path> files = Files.walk(root)) {
                Iterator<Path> paths = files.sorted(Comparator.reverseOrder()).iterator();
                while (paths.hasNext()) Files.deleteIfExists(paths.next());
            }
        }
    }
}
