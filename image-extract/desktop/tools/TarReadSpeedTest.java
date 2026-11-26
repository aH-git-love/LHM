package com.fj.imgextract;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Independent non-gzip TAR latency regression test; no product source edits.
 * Compile (from image-extract):
 * javac -J-XX:-UsePerfData --add-modules jdk.httpserver -cp desktop/dist/ImgExtract.jar -d <test-classes> desktop/tools/TarReadSpeedTest.java
 * Run with extraction GET ceiling (128 baseline; 8 for 1MiB; 2 for 4MiB):
 * java -XX:-UsePerfData --add-modules jdk.httpserver -cp "<test-classes>;desktop/dist/ImgExtract.jar" com.fj.imgextract.TarReadSpeedTest 128
 * Substitute desktop/build/classes for the jar to measure rebuilt classes.
 */
public final class TarReadSpeedTest {
    private static final int SIZE = 8 * 1024 * 1024;
    private static final int DELAY_MS = 15;
    private static final AtomicInteger GET = new AtomicInteger();
    private static final AtomicInteger HEAD = new AtomicInteger();
    private static final AtomicLong SERVED = new AtomicLong();

    public static void main(String[] args) throws Exception {
        int maxGets = args.length == 0 ? 128 : Integer.parseInt(args[0]);
        if (maxGets < 1) throw new IllegalArgumentException("Maximum GETs must be positive");
        Path temp = Paths.get(System.getProperty("java.io.tmpdir"));
        Files.createDirectories(temp);
        ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "tar-speed-deadline"); t.setDaemon(true); return t;
        });
        watchdog.schedule(() -> { System.err.println("FAIL deadline 14 seconds"); System.exit(2); }, 14, TimeUnit.SECONDS);
        long suiteStart = System.nanoTime();
        byte[] payload = new byte[SIZE];
        new Random(0x5441525350454544L).nextBytes(payload);
        String expected = hash(payload);
        byte[] tar = fixture(payload);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/fixture.tar", exchange -> serve(exchange, tar));
        server.start();
        Path output = Files.createTempFile(temp, "tar-speed-", ".bin");
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/fixture.tar";
            long setupStart = System.nanoTime();
            RangeClient.RemoteDisk disk = new RangeClient.RemoteDisk(url);
            TarGz reader = new TarGz(disk, false);
            TarGz.Entry entry = reader.find("payload.bin");
            if (entry == null || entry.size != SIZE) throw new AssertionError("TAR indexing failed");
            int setupGet = GET.get(), setupHead = HEAD.get();
            long setupBytes = SERVED.get(), setupMs = ms(setupStart);
            long extractStart = System.nanoTime();
            try (OutputStream out = Files.newOutputStream(output)) { reader.extract(entry, out); }
            long extractMs = ms(extractStart);
            int extractGet = GET.get() - setupGet;
            long networkBytes = SERVED.get() - setupBytes;
            long written = Files.size(output);
            String actual = hash(Files.readAllBytes(output));
            System.out.println("product=" + TarGz.class.getProtectionDomain().getCodeSource().getLocation());
            System.out.printf(Locale.ROOT, "fixtureBytes=%d payloadBytes=%d delayMs=%d setupHEAD=%d setupGET=%d setupBytes=%d setupMs=%d%n", tar.length, SIZE, DELAY_MS, setupHead, setupGet, setupBytes, setupMs);
            System.out.printf(Locale.ROOT, "extractGET=%d maxGET=%d networkBytes=%d outputBytes=%d extractMs=%d throughputMiBs=%.3f%n", extractGet, maxGets, networkBytes, written, extractMs, 8000.0 / Math.max(1, extractMs));
            System.out.println("expectedSHA256=" + expected);
            System.out.println("actualSHA256=" + actual);
            if (written != SIZE || networkBytes != SIZE || !actual.equals(expected)) throw new AssertionError("Byte/hash mismatch");
            if (extractGet > maxGets) throw new AssertionError("GET ceiling exceeded: " + extractGet + " > " + maxGets);
            System.out.println("PASS suiteMs=" + ms(suiteStart));
        } finally {
            server.stop(0);
            Files.deleteIfExists(output);
            watchdog.shutdownNow();
        }
    }

    private static void serve(HttpExchange exchange, byte[] tar) throws IOException {
        try {
            try { Thread.sleep(DELAY_MS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException(e); }
            exchange.getResponseHeaders().set("Accept-Ranges", "bytes");
            // Avoid unrelated keep-alive delayed-ACK artifacts in this fixed-latency fixture.
            exchange.getResponseHeaders().set("Connection", "close");
            if (exchange.getRequestMethod().equals("HEAD")) {
                HEAD.incrementAndGet();
                exchange.getResponseHeaders().set("Content-Length", Integer.toString(tar.length));
                exchange.sendResponseHeaders(200, -1);
                return;
            }
            if (!exchange.getRequestMethod().equals("GET")) { exchange.sendResponseHeaders(405, -1); return; }
            GET.incrementAndGet();
            String range = exchange.getRequestHeaders().getFirst("Range");
            if (range == null || !range.matches("bytes=\\d+-\\d+")) { exchange.sendResponseHeaders(400, -1); return; }
            String[] span = range.substring(6).split("-");
            int first = Integer.parseInt(span[0]), last = Integer.parseInt(span[1]);
            if (first < 0 || last < first || last >= tar.length) { exchange.sendResponseHeaders(416, -1); return; }
            int length = last - first + 1;
            exchange.getResponseHeaders().set("Content-Range", "bytes " + first + "-" + last + "/" + tar.length);
            exchange.sendResponseHeaders(206, length);
            SERVED.addAndGet(length);
            exchange.getResponseBody().write(tar, first, length);
        } finally { exchange.close(); }
    }

    private static byte[] fixture(byte[] payload) {
        byte[] tar = new byte[512 + payload.length + 1024];
        text(tar, 0, "payload.bin");
        octal(tar, 100, 8, 0644); octal(tar, 108, 8, 0); octal(tar, 116, 8, 0);
        octal(tar, 124, 12, payload.length); octal(tar, 136, 12, 0);
        Arrays.fill(tar, 148, 156, (byte) ' ');
        tar[156] = '0'; text(tar, 257, "ustar"); text(tar, 263, "00");
        int checksum = 0;
        for (int i = 0; i < 512; i++) checksum += tar[i] & 255;
        text(tar, 148, String.format(Locale.ROOT, "%06o", checksum)); tar[154] = 0; tar[155] = ' ';
        System.arraycopy(payload, 0, tar, 512, payload.length);
        return tar;
    }
    private static void octal(byte[] b, int off, int len, long value) { text(b, off, String.format(Locale.ROOT, "%0" + (len - 1) + "o", value)); }
    private static void text(byte[] b, int off, String value) { byte[] v = value.getBytes(StandardCharsets.US_ASCII); System.arraycopy(v, 0, b, off, v.length); }
    private static String hash(byte[] bytes) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
    private static long ms(long start) { return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start); }
}
