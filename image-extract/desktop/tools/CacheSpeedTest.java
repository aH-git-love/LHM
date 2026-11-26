package com.fj.imgextract;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.GZIPOutputStream;

/** Standalone desktop cache correctness and delayed-HTTP speed test. */
public final class CacheSpeedTest {
    private static final Pattern RANGE = Pattern.compile("bytes=(\\d+)-(\\d*)");
    private static final String OLD_LIMIT = System.getProperty(SessionCacheDisk.LIMIT_PROPERTY);

    public static void main(String[] args) throws Exception {
        Path base = Paths.get(System.getProperty("java.io.tmpdir"));
        Files.createDirectories(base);
        Path work = Files.createTempDirectory(base, "cache-speed-test-");
        try {
            unitTests(work);
            byte[] payload = new byte[1536 * 1024];
            new Random(0x54475A4341434845L).nextBytes(payload);
            byte[] fixture = gzipTar("payload.bin", payload);
            Scenario baseline = runScenario(work, fixture, 0);
            Scenario cached = runScenario(work, fixture, 512);
            require(Arrays.equals(payload, baseline.output), "baseline extraction differs");
            require(Arrays.equals(payload, cached.output), "cached extraction differs");
            require(cached.gets < baseline.gets, "cache must reduce GET count: baseline="
                    + baseline.gets + " cache=" + cached.gets);
            require(cached.bytes < baseline.bytes, "cache must reduce network bytes");
            System.out.println("PASS delayed HTTP TGZ: baseline GET=" + baseline.gets + " bytes="
                    + baseline.bytes + " elapsed=" + baseline.elapsedMs + "ms; cache GET="
                    + cached.gets + " bytes=" + cached.bytes + " elapsed=" + cached.elapsedMs
                    + "ms; output SHA-256=" + hex(java.security.MessageDigest.getInstance("SHA-256").digest(cached.output)));
            System.out.println("CACHESPEEDTEST: all checks passed");
        } finally {
            if (OLD_LIMIT == null) System.clearProperty(SessionCacheDisk.LIMIT_PROPERTY);
            else System.setProperty(SessionCacheDisk.LIMIT_PROPERTY, OLD_LIMIT);
            try (Stream<Path> paths = Files.walk(work)) {
                for (Path p : paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new)) Files.deleteIfExists(p);
            }
        }
    }

    private static void unitTests(Path work) throws Exception {
        byte[] contents = new byte[SessionCacheDisk.BLOCK_SIZE * 2];
        new Random(17).nextBytes(contents);
        CountingDisk partial = new CountingDisk(contents);
        SessionCacheDisk c = new SessionCacheDisk(partial, work.toFile(), () -> false,
                SessionCacheDisk.BLOCK_SIZE);
        try {
            require(Arrays.equals(Arrays.copyOfRange(contents, 0, 2), c.read(0, 2)), "magic read mismatch");
            require(partial.calls == 1 && partial.requested.get(0) == 2, "small read got enlarged");
            c.read(0, SessionCacheDisk.BLOCK_SIZE);
            int afterFill = partial.calls;
            c.read(11, 100);
            require(partial.calls == afterFill, "cached read hit network");
            c.read(SessionCacheDisk.BLOCK_SIZE, SessionCacheDisk.BLOCK_SIZE);
            c.read(SessionCacheDisk.BLOCK_SIZE, SessionCacheDisk.BLOCK_SIZE);
            require(partial.calls == afterFill + 2, "cache limit did not pass through second block");
        } finally { c.close(); }

        AtomicBoolean cancelled = new AtomicBoolean();
        CountingDisk cancelSource = new CountingDisk(Arrays.copyOf(contents, SessionCacheDisk.BLOCK_SIZE));
        SessionCacheDisk cancelCache = new SessionCacheDisk(cancelSource, work.toFile(), cancelled::get,
                SessionCacheDisk.BLOCK_SIZE);
        try {
            cancelCache.read(0, SessionCacheDisk.BLOCK_SIZE);
            int calls = cancelSource.calls;
            cancelled.set(true);
            boolean threw = false;
            try { cancelCache.read(0, 10); }
            catch (java.io.InterruptedIOException expected) { threw = true; }
            require(threw && cancelSource.calls == calls, "cancelled cache hit did not stop before serving data");
        } finally { cancelCache.close(); }

        Path fileAsParent = work.resolve("not-a-directory");
        Files.write(fileAsParent, new byte[] {1});
        CountingDisk writeFailureSource = new CountingDisk(Arrays.copyOf(contents, SessionCacheDisk.BLOCK_SIZE));
        SessionCacheDisk writeFailure = new SessionCacheDisk(writeFailureSource, fileAsParent.toFile(),
                () -> false, SessionCacheDisk.BLOCK_SIZE);
        try {
            byte[] a = writeFailure.read(0, SessionCacheDisk.BLOCK_SIZE);
            byte[] b = writeFailure.read(0, SessionCacheDisk.BLOCK_SIZE);
            require(Arrays.equals(a, b) && writeFailureSource.calls == 2,
                    "cache write failure did not fall back to source");
        } finally { writeFailure.close(); }
        System.out.println("PASS cache unit checks: exact small range, successful block hit, capacity pass-through, cancel-on-hit, write-failure fallback");
    }

    private static Scenario runScenario(Path work, byte[] fixture, long cacheMiB) throws Exception {
        System.setProperty(SessionCacheDisk.LIMIT_PROPERTY, Long.toString(cacheMiB));
        try (DelayedServer server = new DelayedServer(fixture)) {
            DesktopCore core = new DesktopCore(new DesktopCore.Log() {
                @Override public void log(String s) { }
                @Override public void progress(int pct, String note) { }
            }, work.toFile());
            long started = System.nanoTime();
            try {
                core.load(new RangeClient.RemoteDisk(server.url()), "cache-speed-test.tgz");
                require("tar".equals(core.kind) && core.entries.size() == 1, "TGZ scan failed");
                DesktopCore.Entry entry = core.entries.get(0);
                Path out1 = work.resolve("out-" + cacheMiB + "-1.bin");
                Path out2 = work.resolve("out-" + cacheMiB + "-2.bin");
                core.prepareExtraction();
                entry.extractTo(out1.toFile());
                core.prepareExtraction();
                entry.extractTo(out2.toFile());
                byte[] first = Files.readAllBytes(out1);
                require(Arrays.equals(first, Files.readAllBytes(out2)), "repeated extracted files differ");
                return new Scenario(first, server.gets.get(), server.bytes.get(),
                        (System.nanoTime() - started) / 1_000_000L);
            } finally { core.closeCache(); }
        }
    }

    private static final class Scenario {
        final byte[] output; final int gets; final long bytes, elapsedMs;
        Scenario(byte[] output, int gets, long bytes, long elapsedMs) {
            this.output = output; this.gets = gets; this.bytes = bytes; this.elapsedMs = elapsedMs;
        }
    }

    private static final class CountingDisk implements RangeClient.Disk {
        final byte[] data; int calls; final java.util.List<Integer> requested = new java.util.ArrayList<>();
        CountingDisk(byte[] data) { this.data = data; }
        public long size() { return data.length; }
        public byte[] read(long offset, int length) {
            calls++; requested.add(length);
            if (offset < 0 || offset >= data.length || length <= 0) return new byte[0];
            return Arrays.copyOfRange(data, (int) offset, (int) Math.min(data.length, offset + length));
        }
        public byte[] read(long offset, long length) throws IOException {
            if (length > Integer.MAX_VALUE) throw new IOException("too long");
            return read(offset, (int) length);
        }
    }

    private static final class DelayedServer implements AutoCloseable {
        final AtomicLong bytes = new AtomicLong(); final java.util.concurrent.atomic.AtomicInteger gets = new java.util.concurrent.atomic.AtomicInteger();
        final byte[] data; final HttpServer server; final ExecutorService executor = Executors.newCachedThreadPool();
        DelayedServer(byte[] data) throws IOException {
            this.data = data;
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(executor);
            server.createContext("/data.tgz", this::handle);
            server.start();
        }
        String url() { return "http://127.0.0.1:" + server.getAddress().getPort() + "/data.tgz"; }
        private void handle(HttpExchange x) {
            try {
                x.getResponseHeaders().set("Accept-Ranges", "bytes");
                if ("HEAD".equals(x.getRequestMethod())) {
                    x.getResponseHeaders().set("Content-Length", Integer.toString(data.length));
                    x.sendResponseHeaders(200, -1); return;
                }
                Matcher m = RANGE.matcher(String.valueOf(x.getRequestHeaders().getFirst("Range")));
                if (!m.matches()) throw new IOException("Range header missing");
                int start = Integer.parseInt(m.group(1));
                int end = m.group(2).isEmpty() ? data.length - 1
                        : Math.min(data.length - 1, Integer.parseInt(m.group(2)));
                if (start < 0 || start > end) throw new IOException("bad range");
                int count = end - start + 1;
                x.getResponseHeaders().set("Content-Range", "bytes " + start + "-" + end + "/" + data.length);
                gets.incrementAndGet();
                Thread.sleep(75);
                x.sendResponseHeaders(206, count);
                try (OutputStream out = x.getResponseBody()) { out.write(data, start, count); }
                bytes.addAndGet(count);
            } catch (Exception e) {
                try { x.close(); } catch (Exception ignored) { }
            }
        }
        public void close() { server.stop(0); executor.shutdownNow(); }
    }

    private static byte[] gzipTar(String name, byte[] payload) throws IOException {
        byte[] header = new byte[512];
        put(header, 0, 100, name);
        octal(header, 100, 8, 0644); octal(header, 108, 8, 0); octal(header, 116, 8, 0);
        octal(header, 124, 12, payload.length); octal(header, 136, 12, 0);
        Arrays.fill(header, 148, 156, (byte) ' '); header[156] = '0';
        put(header, 257, 6, "ustar"); header[262] = 0; put(header, 263, 2, "00");
        long sum = 0; for (byte b : header) sum += b & 255;
        String checksum = String.format(java.util.Locale.ROOT, "%06o", sum);
        put(header, 148, 6, checksum); header[154] = 0; header[155] = ' ';
        ByteArrayOutputStream tar = new ByteArrayOutputStream();
        tar.write(header); tar.write(payload);
        int pad = (512 - payload.length % 512) % 512;
        tar.write(new byte[pad]); tar.write(new byte[1024]);
        ByteArrayOutputStream zipped = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(zipped)) { tar.writeTo(gz); }
        return zipped.toByteArray();
    }

    private static void put(byte[] b, int off, int max, String s) {
        byte[] value = s.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(value, 0, b, off, Math.min(value.length, max));
    }
    private static void octal(byte[] b, int off, int len, long value) {
        String s = String.format(java.util.Locale.ROOT, "%0" + (len - 1) + "o", value);
        put(b, off, len - 1, s); b[off + len - 1] = 0;
    }
    private static String hex(byte[] bytes) {
        StringBuilder s = new StringBuilder();
        for (byte b : bytes) s.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
        return s.toString();
    }
    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
