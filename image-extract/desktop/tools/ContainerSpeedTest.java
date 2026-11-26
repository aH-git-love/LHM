package com.fj.imgextract;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Compares the ZIP stored/deflate Range-read path using an 8 MiB local fixture.
 * Compile from image-extract with JDK 8-compatible source/target and the v1.12 baseline jar:
 *   javac -encoding UTF-8 -source 8 -target 8 -cp "../最终版 v1.12/ImgExtract.jar" -d <baseline-test-classes> desktop/tools/ContainerSpeedTest.java
 * Compile the updated parser separately to override the jar:
 *   javac -encoding UTF-8 -source 8 -target 8 -cp desktop/dist/ImgExtract.jar -d <updated-test-classes> android/app/src/main/java/com/fj/imgextract/ZipArchive.java desktop/tools/ContainerSpeedTest.java
 * Run both with classpath order <output>;desktop/dist/ImgExtract.jar. Supply 130 for
 * the old 64 KiB read ceiling and 4 for 4 MiB reads (includes the local-header GET).
 */
public final class ContainerSpeedTest {
    private static final int PAYLOAD_SIZE = 8 * 1024 * 1024;
    private static final int GET_DELAY_MS = 15;
    private static final Pattern RANGE = Pattern.compile("bytes=(\\d+)-(\\d+)");

    public static void main(String[] args) throws Exception {
        int maxExtractGets = args.length == 0 ? Integer.MAX_VALUE : Integer.parseInt(args[0]);
        Files.createDirectories(Paths.get(System.getProperty("java.io.tmpdir")));

        byte[] payload = new byte[PAYLOAD_SIZE];
        new Random(0x5a4950434f4e5441L).nextBytes(payload);
        String expectedHash = sha256(payload);
        CRC32 expectedCrc = new CRC32();
        expectedCrc.update(payload, 0, payload.length);

        System.out.println("parser=" + ZipArchive.class.getProtectionDomain().getCodeSource().getLocation());
        run("stored", payload, ZipEntry.STORED, expectedHash, expectedCrc.getValue(), maxExtractGets);
        run("deflate", payload, ZipEntry.DEFLATED, expectedHash, expectedCrc.getValue(), maxExtractGets);
        System.out.println("CONTAINERSPEEDTEST: PASS");
    }

    private static void run(String label, byte[] payload, int method, String expectedHash,
                            long expectedCrc, int maxExtractGets) throws Exception {
        byte[] zip = zipFixture(payload, method);
        SlowRangeServer server = new SlowRangeServer(zip);
        try {
            long started = System.nanoTime();
            ZipArchive archive = new ZipArchive(new RangeClient.RemoteDisk(server.url()));
            if (archive.getEntries().size() != 1) throw new AssertionError(label + ": expected one ZIP entry");
            ZipArchive.ZEntry entry = archive.getEntries().get(0);
            if (!"payload.bin".equals(entry.name) || entry.method != method || entry.size != payload.length)
                throw new AssertionError(label + ": ZIP central directory mismatch");
            if (entry.crc != expectedCrc) throw new AssertionError(label + ": ZIP CRC metadata mismatch");
            int setupGets = server.gets.get();
            long setupMs = elapsedMs(started);

            DigestSink sink = new DigestSink(MessageDigest.getInstance("SHA-256"));
            long extractStarted = System.nanoTime();
            archive.extract(0, sink);
            long extractMs = elapsedMs(extractStarted);
            long totalMs = elapsedMs(started);
            String actualHash = hex(sink.digest.digest());
            int extractGets = server.gets.get() - setupGets;
            long actualCrc = sink.crc.getValue();

            if (sink.count != payload.length) throw new AssertionError(label + ": output length " + sink.count);
            if (!expectedHash.equals(actualHash)) throw new AssertionError(label + ": output SHA-256 mismatch");
            if (actualCrc != expectedCrc) throw new AssertionError(label + ": output CRC32 mismatch");
            if (extractGets > maxExtractGets)
                throw new AssertionError(label + ": extraction GET ceiling " + extractGets + " > " + maxExtractGets);
            if (server.failure.get() != null) throw new AssertionError(label + ": HTTP fixture failed", server.failure.get());
            if (server.served.get() < payload.length) throw new AssertionError(label + ": server byte count too small");

            System.out.printf(Locale.ROOT,
                    "%s zipBytes=%d setupGET=%d setupMs=%d extractGET=%d extractMs=%d totalGET=%d totalMs=%d servedBytes=%d outputBytes=%d sha256=%s crc32=%08x%n",
                    label, zip.length, setupGets, setupMs, extractGets, extractMs,
                    server.gets.get(), totalMs, server.served.get(), sink.count, actualHash, actualCrc);
        } finally {
            server.close();
        }
    }

    private static byte[] zipFixture(byte[] payload, int method) throws IOException {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream(PAYLOAD_SIZE + 65536);
        ZipOutputStream zip = new ZipOutputStream(bytes);
        ZipEntry entry = new ZipEntry("payload.bin");
        entry.setMethod(method);
        if (method == ZipEntry.STORED) {
            CRC32 crc = new CRC32();
            crc.update(payload, 0, payload.length);
            entry.setSize(payload.length);
            entry.setCompressedSize(payload.length);
            entry.setCrc(crc.getValue());
        }
        zip.putNextEntry(entry);
        zip.write(payload);
        zip.closeEntry();
        zip.finish();
        zip.close();
        return bytes.toByteArray();
    }

    private static final class SlowRangeServer implements AutoCloseable {
        private final byte[] data;
        private final HttpServer server;
        private final ExecutorService executor = Executors.newCachedThreadPool(r -> {
            Thread thread = new Thread(r, "zip-range-fixture");
            thread.setDaemon(true);
            return thread;
        });
        final AtomicInteger gets = new AtomicInteger();
        final AtomicInteger heads = new AtomicInteger();
        final AtomicLong served = new AtomicLong();
        final AtomicReference<Throwable> failure = new AtomicReference<Throwable>();

        SlowRangeServer(byte[] data) throws IOException {
            this.data = data;
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(executor);
            server.createContext("/fixture.zip", this::handle);
            server.start();
        }

        String url() { return "http://127.0.0.1:" + server.getAddress().getPort() + "/fixture.zip"; }

        private void handle(HttpExchange exchange) {
            try {
                exchange.getResponseHeaders().set("Accept-Ranges", "bytes");
                exchange.getResponseHeaders().set("Connection", "close");
                if ("HEAD".equals(exchange.getRequestMethod())) {
                    heads.incrementAndGet();
                    exchange.getResponseHeaders().set("Content-Length", Integer.toString(data.length));
                    exchange.sendResponseHeaders(200, -1);
                    return;
                }
                if (!"GET".equals(exchange.getRequestMethod())) {
                    exchange.sendResponseHeaders(405, -1);
                    return;
                }
                gets.incrementAndGet();
                Thread.sleep(GET_DELAY_MS);
                Matcher matcher = RANGE.matcher(String.valueOf(exchange.getRequestHeaders().getFirst("Range")));
                if (!matcher.matches()) {
                    exchange.sendResponseHeaders(400, -1);
                    throw new IOException("Missing/invalid Range header");
                }
                int first = Integer.parseInt(matcher.group(1));
                int last = Integer.parseInt(matcher.group(2));
                if (first < 0 || last < first || last >= data.length) {
                    exchange.sendResponseHeaders(416, -1);
                    throw new IOException("Range outside fixture: " + first + "-" + last);
                }
                int length = last - first + 1;
                exchange.getResponseHeaders().set("Content-Range", "bytes " + first + "-" + last + "/" + data.length);
                exchange.sendResponseHeaders(206, length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(data, first, length);
                }
                served.addAndGet(length);
            } catch (Throwable t) {
                failure.compareAndSet(null, t);
            } finally {
                exchange.close();
            }
        }

        @Override public void close() {
            server.stop(0);
            executor.shutdownNow();
        }
    }

    private static final class DigestSink extends OutputStream {
        final MessageDigest digest;
        final CRC32 crc = new CRC32();
        long count;
        DigestSink(MessageDigest digest) { this.digest = digest; }
        @Override public void write(int value) {
            digest.update((byte) value);
            crc.update(value);
            count++;
        }
        @Override public void write(byte[] bytes, int offset, int length) {
            digest.update(bytes, offset, length);
            crc.update(bytes, offset, length);
            count += length;
        }
    }

    private static String sha256(byte[] data) throws Exception {
        return hex(MessageDigest.getInstance("SHA-256").digest(data));
    }

    private static String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) result.append(String.format(Locale.ROOT, "%02x", value & 0xff));
        return result.toString();
    }

    private static long elapsedMs(long start) {
        return (System.nanoTime() - start) / 1000000L;
    }
}
