package com.fj.imgextract;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.CRC32;

/** Standalone real CrAU v2/protobuf fixture, delayed HTTP and extraction regression. */
public final class OtaSpeedTest {
    static final int BLOCK = 4096;
    static int passed;
    static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    static void pass(String message) { passed++; System.out.println("PASS " + message); }
    static byte[] data(int length) {
        byte[] b = new byte[length];
        for (int i = 0; i < length; i++) b[i] = (byte)(i * 31 + (i >>> 12));
        return b;
    }
    static void var(OutputStream o, long value) throws IOException {
        while ((value & ~127L) != 0) { o.write((int)value & 127 | 128); value >>>= 7; }
        o.write((int)value);
    }
    static void num(OutputStream o, int field, long value) throws IOException { var(o, field << 3); var(o, value); }
    static void bytes(OutputStream o, int field, byte[] value) throws IOException {
        var(o, (field << 3) | 2); var(o, value.length); o.write(value);
    }
    static byte[] extent(long start, long count) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream(); num(b, 1, start); num(b, 2, count); return b.toByteArray();
    }
    static byte[] op(int type, long offset, long length, long start, long blocks) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        num(b, 1, type); num(b, 2, offset); num(b, 3, length); bytes(b, 6, extent(start, blocks)); return b.toByteArray();
    }
    static byte[] partition(String name, long size, List<byte[]> operations) throws IOException {
        ByteArrayOutputStream p = new ByteArrayOutputStream(), info = new ByteArrayOutputStream();
        bytes(p, 1, name.getBytes("UTF-8")); num(info, 1, size); bytes(p, 7, info.toByteArray());
        for (byte[] operation : operations) bytes(p, 8, operation);
        return p.toByteArray();
    }
    static byte[] payload(int blockSize, byte[] blobs, byte[]... partitions) throws IOException {
        ByteArrayOutputStream m = new ByteArrayOutputStream(); num(m, 3, blockSize);
        for (byte[] p : partitions) bytes(m, 13, p);
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        all.write(ByteBuffer.allocate(24).put(new byte[]{'C','r','A','U'}).putLong(2).putLong(m.size()).putInt(0).array());
        all.write(m.toByteArray()); all.write(blobs); return all.toByteArray();
    }
    static byte[] smallFixture(int count) throws IOException {
        List<byte[]> ops = new ArrayList<byte[]>();
        for (int i = 0; i < count; i++) ops.add(op(0, (long)i * BLOCK, BLOCK, i, 1));
        byte[] wanted = data(count * BLOCK), other = data(8 << 20);
        ByteArrayOutputStream blobs = new ByteArrayOutputStream(); blobs.write(wanted); blobs.write(other);
        return payload(BLOCK, blobs.toByteArray(), partition("boot", wanted.length, ops),
                partition("unselected", other.length, Arrays.asList(op(0, wanted.length, other.length, 0, other.length / BLOCK))));
    }
    static final class MemoryDisk implements RangeClient.Disk {
        final byte[] b; int reads; int maxRead; long received;
        MemoryDisk(byte[] b) { this.b = b; }
        public long size() { return b.length; }
        public byte[] read(long off, long len) throws IOException { return read(off, Math.toIntExact(len)); }
        public byte[] read(long off, int len) throws IOException {
            if (off < 0 || len < 0 || off > b.length || len > b.length - off) throw new IOException("fixture bounds");
            reads++; received += len; maxRead = Math.max(maxRead, len); return Arrays.copyOfRange(b, (int)off, (int)off + len);
        }
    }
    static final class Fixture implements AutoCloseable {
        final byte[] b; final HttpServer server;
        final AtomicInteger gets = new AtomicInteger(); final AtomicLong received = new AtomicLong();
        final int delay;
        Fixture(byte[] b, int delay) throws IOException {
            this.b = b; this.delay = delay;
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(Executors.newCachedThreadPool(r -> { Thread t = new Thread(r, "ota-http-test"); t.setDaemon(true); return t; }));
            server.createContext("/payload.bin", x -> { try { serve(x); } finally { x.close(); } }); server.start();
        }
        String url() { return "http://127.0.0.1:" + server.getAddress().getPort() + "/payload.bin"; }
        void serve(HttpExchange x) throws IOException {
            x.getResponseHeaders().set("Accept-Ranges", "bytes");
            if ("HEAD".equals(x.getRequestMethod())) { x.getResponseHeaders().set("Content-Length", "" + b.length); x.sendResponseHeaders(200, -1); return; }
            gets.incrementAndGet();
            try { Thread.sleep(delay); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
            String range = x.getRequestHeaders().getFirst("Range"); check(range != null, "range required");
            String[] v = range.substring(6).split("-"); int start = Integer.parseInt(v[0]), end = Integer.parseInt(v[1]);
            check(start >= 0 && end >= start && end < b.length, "valid server range");
            int n = end - start + 1; received.addAndGet(n);
            x.getResponseHeaders().set("Content-Range", "bytes " + start + "-" + end + "/" + b.length);
            x.sendResponseHeaders(206, n); x.getResponseBody().write(b, start, n);
        }
        public void close() { server.stop(0); }
    }
    static void benchmark(String label) throws Exception {
        final int count = 96;
        try (Fixture f = new Fixture(smallFixture(count), 15)) {
            OtaPayload p = new OtaPayload(new RangeClient.RemoteDisk(f.url()));
            int before = f.gets.get(); long bytesBefore = f.received.get();
            File temp = File.createTempFile("ota-speed-", ".img");
            try {
                long start = System.nanoTime();
                try (OutputStream out = new FileOutputStream(temp)) { p.extractPartition("boot", out); }
                long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
                byte[] got = java.nio.file.Files.readAllBytes(temp.toPath());
                check(Arrays.equals(got, data(count * BLOCK)), "HTTP extracted bytes");
                check(f.received.get() - bytesBefore == got.length, "only selected partition downloaded");
                System.out.println(label + ": ops=" + count + " extractionGET=" + (f.gets.get() - before)
                        + " bytes=" + (f.received.get() - bytesBefore) + " writeBytes=" + got.length + " elapsedMs=" + ms);
                if (!"BASELINE".equals(label)) check(f.gets.get() - before == 1, "coalesced one GET");
            } finally {
                java.nio.file.Files.deleteIfExists(temp.toPath());
            }
        }
        pass("delayed HTTP real OTA v2 fixture and file output");
    }
    static byte[] compressed(String base64) { return Base64.getDecoder().decode(base64); }
    static final String XZ = "/Td6WFoAAATm1rRGAgAhARYAAAB0L+Wj//8RAWxdAABv/f//o7f/Rz5IFXI5YVG4kijmo4YH+e7kHoLTL8U6PAFLsX7JiopNL6MN2X+m44wjEVPgWRjFdYrid/i2lH8MasDedElk4ulcU7IE2PdEDKtfDW1G6eXDdoi3llestk3haR1v+0uIEGxCy4g/XACP0E6vJiiUcR89jyThcJ6nI1/sKMuF0ZWYin4qkfIndfcZwAaYTZj92K/VkA/EJVP49ZE2MQWlsO5vwXBNRwzRkRGqrWAdus6xJxhcWYbpZlJYvul2rFnk5VsFCPnH2q38+1IrdM0eWyBC+d1TPfgpZAk7gMsqbN+1O/DEvS5fqg8+S2ZCkBMO/xCT+HF4WfgLzf+VKEYPqfx83vuaMC5WwI+F84OBwGXEJVP49ZE2MQWlsO5vwXBNRwzRkRGqrWAdus6xJxhcWYbpZlJYvul2rFnk5VsFCPnH2q38+1IrdM0eWyBC+d1TPfgpZAk7gMsqbN+1O/DEvEgn5lif/xABKwDsc1On/b6ufDEan7eNMW5wnqcjX+woy4XRlZiKfiqR8id19xnABphNmP3Yr9WQD8QlU/j1kTYxBaWw7m/BcE1HDNGREaqtYB26zrEnGFxZhulmUli+6XasWeTlWwUI+cfarfz7Uit0zR5bIEL53VM9+ClkCTuAyyps37U78MS9Ll+qDz5LZkKQEw7/EJP4cXhZ+AvN/5UoRg+p/Hze+5owLlbAj4Xzg4HAZcQlU/j1kTYxBaWw7m/BcE1HDNGREaqtYB26zrEnGFxZhulmUli+6XasWeTlWwUI+cfarfz7Uit0zR5bIEL53VM9+ClkCTuAyyps37U78MS9Ll+qDz5LZkKQEw7/EJP4cXhZ+AvN/5UoRg+p/Hze+5owLlbAj4Xzg4HAZcQlUQ8/sp//EAErAOxzU6f9vq58MRqft40xbnCepyNf7CjLhdGVmIp+KpHyJ3X3GcAGmE2Y/div1ZAPxCVT+PWRNjEFpbDub8FwTUcM0ZERqq1gHbrOsScYXFmG6WZSWL7pdqxZ5OVbBQj5x9qt/PtSK3TNHlsgQvndUz34KWQJO4DLKmzftTvwxL0uX6oPPktmQpATDv8Qk/hxeFn4C83/lShGD6n8fN77mjAuVsCPhfODgcBlxCVT+PWRNjEFpbDub8FwTUcM0ZERqq1gHbrOsScYXFmG6WZSWL7pdqxZ5OVbBQj5x9qt/PtSK3TNHlsgQvndUz34KWQJO4DLKmzftTvwxL0uX6oPPktmQpATDv8Qk/hxeFn4C83/lShGD6n8fN77mjAuVsCPhfODgcBlxCVRDz+yn/8QASsA7HNTp/2+rnwxGp+3jTFucJ6nI1/sKMuF0ZWYin4qkfIndfcZwAaYTZj92K/VkA/EJVP49ZE2MQWlsO5vwXBNRwzRkRGqrWAdus6xJxhcWYbpZlJYvul2rFnk5VsFCPnH2q38+1IrdM0eWyBC+d1TPfgpZAk7gMsqbN+1O/DEvS5fqg8+S2ZCkBMO/xCT+HF4WfgLzf+VKEYPqfx83vuaMC5WwI+F84OBwGXEJVP49ZE2MQWlsO5vwXBNRwzRkRGqrWAdus6xJxhcWYbpZlJYvul2rFnk5VsFCPnH2q38+1IrdM0eWyBC+d1TPfgpZAk7gMsqbN+1O/DEvS5fqg8+S2ZCkBMO/xCT+HF4WfgLzf+VKEYPqfx83vuaMC5WwI+F84OBwGXEJVEPP7KAA7oABQB7YffvAAAAAC0r4M46TxjTAAGmCoCAgARmzyJ2scRn+wIAAAAABFla";
    static final String BZ = "QlpoOTFBWSZTWThXHOUACAhAAMAEAAggADDMBSmmCAbEIB4u5IpwoSBwrjnK";
    static byte[] one(int type, byte[] blob, long size, long blocks) throws IOException {
        return payload(BLOCK, blob, partition("boot", size, Arrays.asList(op(type, 0, blob.length, 0, blocks))));
    }
    static byte[] extract(byte[] fixture) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new OtaPayload(new MemoryDisk(fixture)).extractPartition("boot", out); return out.toByteArray();
    }
    interface Call { void run() throws IOException; }
    static IOException fails(Call call) {
        try { call.run(); throw new AssertionError("expected IOException"); }
        catch (IOException expected) { return expected; }
    }
    static void reject(byte[] fixture, String name) throws IOException {
        MemoryDisk disk = new MemoryDisk(fixture); OtaPayload p = new OtaPayload(disk);
        ByteArrayOutputStream out = new ByteArrayOutputStream(); int before = disk.reads;
        fails(() -> p.extractPartition("boot", out));
        check(out.size() == 0 && disk.reads == before, name + " before reads/writes");
    }
    static void correctness() throws Exception {
        byte[] raw = data(BLOCK);
        List<byte[]> ops = Arrays.asList(op(0, 0, BLOCK, 1, 1), op(6, 0, 0, 3, 1), op(7, 0, 0, 4, 1));
        byte[] got = extract(payload(BLOCK, raw, partition("boot", 6 * BLOCK, ops)));
        byte[] expected = new byte[6 * BLOCK]; System.arraycopy(raw, 0, expected, BLOCK, BLOCK);
        check(Arrays.equals(got, expected), "ordered gaps, ZERO, DISCARD, trailing gap");
        for (int type : new int[]{8, 1}) {
            int size = type == 8 ? 8 << 20 : 1 << 20;
            byte[] blob = compressed(type == 8 ? XZ : BZ);
            long start = System.nanoTime();
            got = extract(one(type, blob, size, size / BLOCK));
            check(Arrays.equals(got, new byte[size]), "decoded output " + type);
            System.out.println("decode type=" + type + " compressed=" + blob.length + " output=" + size
                    + " elapsedMs=" + TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
            byte[] shortFixture = one(type, blob, size + BLOCK, size / BLOCK + 1);
            fails(() -> extract(shortFixture));
            byte[] longFixture = one(type, blob, size - BLOCK, size / BLOCK - 1);
            fails(() -> extract(longFixture));
        }
        pass("XZ/BZ exact decoded lengths; ordered gaps/ZERO/DISCARD; short/long decode rejects");
    }
    static void bounds() throws Exception {
        byte[] b = data(BLOCK);
        reject(one(0, Arrays.copyOf(b, BLOCK - 1), BLOCK, 1), "short REPLACE");
        reject(payload(BLOCK, b, partition("boot", BLOCK, Arrays.asList(op(0, Long.MAX_VALUE, BLOCK, 0, 1)))), "offset overflow");
        reject(payload(BLOCK, b, partition("boot", BLOCK, Arrays.asList(op(0, 0, -1, 0, 1)))), "unsigned data length");
        reject(payload(BLOCK, b, partition("boot", 0, Arrays.asList(op(0, 0, BLOCK, Long.MAX_VALUE, 1)))), "extent start multiplication");
        reject(payload(BLOCK, b, partition("boot", 0, Arrays.asList(op(0, 0, BLOCK, 0, Long.MAX_VALUE)))), "extent length multiplication");
        reject(payload(BLOCK, b, partition("boot", BLOCK, Arrays.asList(op(0, 0, BLOCK, 1, 1)))), "partition size");
        reject(payload(BLOCK, b, partition("boot", 2 * BLOCK, Arrays.asList(op(0, 0, BLOCK, 0, 1), op(0, 0, BLOCK, 0, 1)))), "overlap");
        reject(payload(BLOCK, b, partition("boot", 3 * BLOCK, Arrays.asList(op(0, 0, BLOCK, 2, 1), op(0, 0, BLOCK, 0, 1)))), "unordered");
        reject(one(4, b, BLOCK, 1), "SOURCE_COPY"); reject(one(3, b, BLOCK, 1), "BSDIFF");
        fails(() -> new OtaPayload(new MemoryDisk(payload(0, b))));
        OtaPayload p = new OtaPayload(new MemoryDisk(one(0, b, BLOCK, 1)));
        fails(() -> p.readBlob(Long.MAX_VALUE, 1)); fails(() -> p.readBlob(0, Long.MAX_VALUE));
        pass("malformed offset/length/extent overflow, size, overlap/order, delta rejection, block size");
    }
    static void cacheBounds() throws Exception {
        int count = 1300; byte[] fixture = smallFixture(count); MemoryDisk disk = new MemoryDisk(fixture);
        OtaPayload p = new OtaPayload(disk); int before = disk.reads; long received = disk.received;
        ByteArrayOutputStream out = new ByteArrayOutputStream(); p.extractPartition("boot", out);
        check(Arrays.equals(out.toByteArray(), data(count * BLOCK)), "large selected partition bytes");
        check(disk.reads - before == 2 && disk.maxRead <= 4 << 20, "4MiB bounded two reads");
        check(disk.received - received == (long)count * BLOCK, "no unselected bytes");
        byte[] b = data(3 * BLOCK);
        fixture = payload(BLOCK, b, partition("boot", 2 * BLOCK,
                Arrays.asList(op(0, 0, BLOCK, 0, 1), op(0, 2 * BLOCK, BLOCK, 1, 1))));
        disk = new MemoryDisk(fixture); p = new OtaPayload(disk); before = disk.reads; received = disk.received;
        p.extractPartition("boot", new ByteArrayOutputStream());
        check(disk.reads - before == 2 && disk.received - received == 2 * BLOCK, "blob gap not prefetched");
        byte[] large = data((9 << 20) + BLOCK);
        disk = new MemoryDisk(one(0, large, large.length, large.length / BLOCK));
        p = new OtaPayload(disk); before = disk.reads; received = disk.received;
        out = new ByteArrayOutputStream(); p.extractPartition("boot", out);
        check(Arrays.equals(large, out.toByteArray()), "single raw operation over 4MiB bytes");
        check(disk.reads - before == 3 && disk.maxRead <= (4 << 20)
                && disk.received - received == large.length, "single raw operation three bounded reads");
        pass("4MiB cache cap, multiple windows, no unselected/gap bytes, raw operation over 4MiB");
    }
    static void cancellation() throws Exception {
        final IOException marker = new IOException("test cancel");
        byte[] fixture = one(8, compressed(XZ), 8 << 20, (8 << 20) / BLOCK);
        final AtomicInteger decoderCallbacks = new AtomicInteger();
        final OtaPayload cancelPayload = new OtaPayload(new MemoryDisk(fixture), (done, total) -> {
            check(done >= 0 && done <= total, "progress bounds");
            for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
                if (frame.getClassName().contains("OtaPayload$CheckedInput")) {
                    decoderCallbacks.incrementAndGet(); throw marker;
                }
            }
        });
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        long start = System.nanoTime();
        check(fails(() -> cancelPayload.extractPartition("boot", output)) == marker, "decoder callback IOException identity");
        long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        check(decoderCallbacks.get() > 0 && output.size() == 0 && ms < 2000, "XZ input cancellation before output: " + ms);
        System.out.println("XZ decode cancellation elapsedMs=" + ms + " writes=" + output.size());
        final long[] previous = {-1}; final int[] events = {0};
        OtaPayload p = new OtaPayload(new MemoryDisk(smallFixture(96)), (done, total) -> {
            check(done >= previous[0] && done <= total, "monotonic progress"); previous[0] = done; events[0]++;
        });
        p.extractPartition("boot", new ByteArrayOutputStream());
        check(previous[0] == 96 * BLOCK && events[0] > 1, "final progress exact");
        final OtaPayload interrupted = new OtaPayload(new MemoryDisk(smallFixture(1)));
        Thread.currentThread().interrupt();
        try { check(fails(() -> interrupted.extractPartition("boot", new ByteArrayOutputStream())) instanceof InterruptedIOException, "thread cancellation"); }
        finally { check(Thread.interrupted(), "interrupt preserved"); }
        final OtaPayload immediate = new OtaPayload(new MemoryDisk(smallFixture(1)));
        final IOException writeMarker = new IOException("write failed");
        check(fails(() -> immediate.extractPartition("boot", new OutputStream() { public void write(int n) throws IOException { throw writeMarker; } })) == writeMarker, "write exception identity");
        for (int type : new int[]{0, 6, 8, 1}) {
            int size = type == 8 ? 8 << 20 : 1 << 20;
            byte[] blob = type == 8 ? compressed(XZ) : type == 1 ? compressed(BZ)
                    : type == 0 ? data(size) : new byte[0];
            final OtaPayload chunked = new OtaPayload(new MemoryDisk(one(type, blob, size, size / BLOCK)),
                    (done, total) -> { if (done >= (64 << 10)) throw marker; });
            final ByteArrayOutputStream sink = new ByteArrayOutputStream();
            check(fails(() -> chunked.extractPartition("boot", sink)) == marker, "64KiB cancel identity type=" + type);
            check(sink.size() == (64 << 10), "64KiB cancellation boundary type=" + type + " bytes=" + sink.size());
        }
        pass("mid-XZ decode abort, callback identity, monotonic/final progress, interruption, write errors, raw/ZERO/XZ/BZ 64KiB cancellation");
    }
    public static void main(String[] args) throws Exception {
        benchmark(args.length > 0 ? args[0] : "OPTIMIZED");
        if (args.length == 0 || !"BASELINE".equals(args[0])) { correctness(); bounds(); cacheBounds(); cancellation(); }
        System.out.println("OtaSpeedTest: " + passed + " groups passed");
    }
}
