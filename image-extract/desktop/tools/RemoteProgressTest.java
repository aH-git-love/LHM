package com.fj.imgextract;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.GZIPOutputStream;

/**
 * Standalone desktop integration test; deliberately outside the shared runner.
 * Run after the product classes are ready; fixtures use java.io.tmpdir:
 * javac -J-XX:-UsePerfData --add-modules jdk.httpserver -encoding UTF-8 -cp desktop/build/classes -d <test-classes> desktop/tools/RemoteProgressTest.java
 * java -XX:-UsePerfData --add-modules jdk.httpserver -cp "<test-classes>;desktop/build/classes" com.fj.imgextract.RemoteProgressTest
 * No external network, fixture tools, product edits, or packaging required.
 */
public final class RemoteProgressTest {
    private static final int CHUNK = 4096;
    private static final int PREFETCH = 4 * 1024 * 1024;
    private static final long CANCEL_CALL_MS = 500;
    private static final long CANCEL_EXIT_MS = 3000;
    private static final Pattern BYTE_PROGRESS = Pattern.compile(
            "扫描 tgz\\s+([0-9]+(?:\\.[0-9]+)?)\\s*(B|KB|MB|GB)/([0-9]+(?:\\.[0-9]+)?)\\s*(B|KB|MB|GB)");
    private static long deadline;

    public static void main(String[] args) throws Exception {
        long started = System.nanoTime();
        deadline = started + TimeUnit.SECONDS.toNanos(22);
        Path tempRoot = Paths.get(System.getProperty("java.io.tmpdir"));
        Files.createDirectories(tempRoot);
        Path work = Files.createTempDirectory(tempRoot, "remote-progress-");
        ExecutorService worker = Executors.newSingleThreadExecutor(daemonFactory("remote-test-worker"));
        ExecutorService canceller = Executors.newSingleThreadExecutor(daemonFactory("remote-test-cancel"));
        try {
            byte[] payload = new byte[2 * 1024 * 1024];
            new Random(0x54675A52414E4745L).nextBytes(payload);
            byte[] version = "remote-progress-test=1\n".getBytes(StandardCharsets.UTF_8);
            byte[] tgz = fixture(payload, version);
            require(tgz.length > payload.length * 0.99, "Fixture must remain incompressible");
            require(tgz.length < PREFETCH, "Fixture must fit in the first 4 MiB prefetch");
            Files.write(work.resolve("fixture.tgz"), tgz);
            normalTest(work, worker, tgz, payload, version);
            cancellationTest(work, worker, canceller, tgz);
            require(elapsedMs(started) < 30000, "Suite exceeded 30 seconds");
        } finally {
            try {
                shutdown(worker);
            } finally {
                try {
                    shutdown(canceller);
                } finally {
                    try (Stream<Path> files = Files.walk(work)) {
                        Path[] paths = files.sorted(Comparator.reverseOrder()).toArray(Path[]::new);
                        for (Path path : paths) Files.deleteIfExists(path);
                    }
                }
            }
        }
        require(elapsedMs(started) < 30000, "Suite including cleanup exceeded 30 seconds");
        System.out.println("REMOTEPROGRESSTEST: 2/2 passed in " + elapsedMs(started) + " ms (including cleanup)");
    }

    private static void normalTest(Path work, ExecutorService worker, byte[] tgz,
                                   byte[] payload, byte[] version) throws Exception {
        try (SlowServer server = new SlowServer(tgz, false)) {
            ProgressLog log = new ProgressLog(server);
            DesktopCore core = new DesktopCore(log, work.toFile());
            RangeClient.RemoteDisk disk = new RangeClient.RemoteDisk(server.url());
            Future<?> load = worker.submit(() -> {
                core.load(disk, "fixture.tgz");
                return null;
            });
            await(load, 8000);
            Response first = server.firstLarge.get();
            require(first != null && first.start == 0 && first.length == tgz.length,
                    "Expected first scan read min(4 MiB, compressed size), from offset zero");
            List<Sample> samples = log.snapshot();
            require(samples.size() >= 3,
                    "Need >=3 partial byte progress reports BEFORE first prefetch completes; got " + samples);
            long distinct = samples.stream().map(s -> s.note).distinct().count();
            require(distinct >= 3, "Partial byte reports must advance: " + samples);
            double previous = -1;
            for (Sample sample : samples) {
                require(sample.done >= previous, "Partial byte progress regressed: " + samples);
                previous = sample.done;
            }
            require("tar".equals(core.kind), "Expected tar, got " + core.kind);
            require(core.entries.size() == 2, "Expected exactly two entries, got " + core.entries.size());
            DesktopCore.Entry random = entry(core, "random.bin", payload.length);
            DesktopCore.Entry etc = entry(core, "etc/version", version.length);
            require(log.entryCount.get() == 2, "Expected two streaming onEntry callbacks");
            core.prepareExtraction();
            Future<?> extract = worker.submit(() -> {
                random.extractTo(work.resolve("extract/random.bin").toFile());
                etc.extractTo(work.resolve("extract/etc/version").toFile());
                return null;
            });
            await(extract, 10000);
            require(Arrays.equals(payload, Files.readAllBytes(work.resolve("extract/random.bin"))),
                    "Extracted random.bin differs byte-for-byte");
            require(Arrays.equals(version, Files.readAllBytes(work.resolve("extract/etc/version"))),
                    "Extracted etc/version differs byte-for-byte");
            require(server.failure.get() == null, "HTTP server failed: " + server.failure.get());
            System.out.println("PASS slow TGZ: compressed=" + tgz.length + " bytes, partial="
                    + samples.size() + ", first=" + samples.get(0) + ", last="
                    + samples.get(samples.size() - 1) + "; two extracted files byte-identical");
        }
    }

    private static void cancellationTest(Path work, ExecutorService worker,
                                         ExecutorService canceller, byte[] tgz) throws Exception {
        try (SlowServer server = new SlowServer(tgz, true)) {
            ProgressLog log = new ProgressLog(server);
            DesktopCore core = new DesktopCore(log, work.toFile());
            RangeClient.RemoteDisk disk = new RangeClient.RemoteDisk(server.url());
            AtomicReference<Exception> observed = new AtomicReference<>();
            AtomicBoolean returnedNormally = new AtomicBoolean();
            CountDownLatch exited = new CountDownLatch(1);
            Future<?> load = worker.submit(() -> {
                try {
                    core.load(disk, "hung.tgz");
                    returnedNormally.set(true);
                    return null;
                } catch (Exception e) {
                    observed.set(e);
                    throw e;
                } finally {
                    exited.countDown();
                }
            });
            require(server.firstBlock.await(remainingMs(4000), TimeUnit.MILLISECONDS),
                    "Stalling server never sent its first 4 KiB");
            // Leave the body read pending; no timeout, interruption or Future.cancel creates a fake done.
            Thread.sleep(100);
            require(!load.isDone() && exited.getCount() == 1, "Load ended before cancellation");
            Response response = server.firstLarge.get();
            require(response != null && response.sent == CHUNK && !response.finished,
                    "Expected a genuinely hung first prefetch after exactly 4 KiB");
            long cancelStarted = System.nanoTime();
            Future<?> cancel = canceller.submit(core::cancel);
            await(cancel, CANCEL_CALL_MS);
            long callMs = elapsedMs(cancelStarted);
            require(callMs < CANCEL_CALL_MS, "core.cancel itself took " + callMs + " ms");
            boolean failed = false;
            try {
                long budget = CANCEL_EXIT_MS - elapsedMs(cancelStarted);
                require(budget > 0, "Cancellation consumed the exit deadline");
                await(load, budget);
            } catch (ExecutionException expected) {
                failed = true;
                require(expected.getCause() == observed.get(), "Worker Exception was not preserved");
            }
            long exitMs = elapsedMs(cancelStarted);
            require(exitMs < CANCEL_EXIT_MS, "Cancelled load took " + exitMs + " ms");
            require(failed && observed.get() != null && !returnedNormally.get(),
                    "Cancellation must end load with a recorded Exception, never normal success");
            require(exited.getCount() == 0 && load.isDone() && !load.isCancelled(),
                    "Actual worker must exit; Future cancellation alone is insufficient");
            require(core.aborted, "DesktopCore aborted flag was not set");
            require(server.release.getCount() == 1 && response.sent == CHUNK && !response.finished,
                    "The server must remain stalled until AFTER worker exit");
            require(server.largeCount.get() == 1, "Cancellation retried the hung request");
            System.out.println("PASS cancel: call=" + callMs + " ms, actual worker exit=" + exitMs
                    + " ms, normalReturn=" + returnedNormally.get() + ", exception=" + observed.get());
            observed.get().printStackTrace(System.out);
        }
    }

    private static final class ProgressLog implements DesktopCore.Log {
        private final SlowServer server;
        private final List<Sample> partial = new ArrayList<>();
        final AtomicInteger entryCount = new AtomicInteger();
        ProgressLog(SlowServer server) { this.server = server; }
        @Override public void log(String text) { System.out.println("  " + text); }
        @Override public void onEntry(DesktopCore.Entry entry) { entryCount.incrementAndGet(); }
        @Override public synchronized void progress(int pct, String note) {
            Response response = server.firstLarge.get();
            Matcher m = BYTE_PROGRESS.matcher(note == null ? "" : note);
            if (response == null || response.finished || !m.find()) return;
            double done = bytes(m.group(1), m.group(2));
            double total = bytes(m.group(3), m.group(4));
            int sent = response.sent;
            if (sent > 0 && sent < response.length && done > 0 && done < total && pct < 95) {
                partial.add(new Sample(note, done, sent));
            }
        }
        synchronized List<Sample> snapshot() { return new ArrayList<>(partial); }
    }

    private static final class Sample {
        final String note;
        final double done;
        final int serverSent;
        Sample(String note, double done, int serverSent) {
            this.note = note; this.done = done; this.serverSent = serverSent;
        }
        @Override public String toString() { return note + " [serverSent=" + serverSent + "]"; }
    }

    private static final class Response {
        final int start, length;
        volatile int sent;
        volatile boolean finished;
        Response(int start, int length) { this.start = start; this.length = length; }
    }

    private static final class SlowServer implements AutoCloseable {
        final AtomicReference<Response> firstLarge = new AtomicReference<>();
        final AtomicReference<Exception> failure = new AtomicReference<>();
        final AtomicInteger largeCount = new AtomicInteger();
        final CountDownLatch firstBlock = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        private final HttpServer server;
        private final ExecutorService executor;
        private final byte[] data;
        private final boolean stall;
        private volatile boolean stopping;

        SlowServer(byte[] data, boolean stall) throws IOException {
            this.data = data;
            this.stall = stall;
            executor = Executors.newCachedThreadPool(daemonFactory("remote-test-http"));
            HttpServer created = null;
            try {
                created = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                created.setExecutor(executor);
                created.createContext("/fixture.tgz", this::handle);
                created.start();
                server = created;
            } catch (IOException | RuntimeException e) {
                if (created != null) created.stop(0);
                executor.shutdownNow();
                throw e;
            }
        }

        String url() { return "http://127.0.0.1:" + server.getAddress().getPort() + "/fixture.tgz"; }

        private void handle(HttpExchange exchange) {
            Response response = null;
            try {
                exchange.getResponseHeaders().set("Accept-Ranges", "bytes");
                exchange.getResponseHeaders().set("Content-Type", "application/gzip");
                if ("HEAD".equals(exchange.getRequestMethod())) {
                    exchange.getResponseHeaders().set("Content-Length", Integer.toString(data.length));
                    exchange.sendResponseHeaders(200, -1);
                    return;
                }
                require("GET".equals(exchange.getRequestMethod()), "Unexpected HTTP method");
                int start = 0, end = data.length - 1;
                String range = exchange.getRequestHeaders().getFirst("Range");
                if (range != null) {
                    Matcher m = Pattern.compile("bytes=(\\d+)-(\\d*)").matcher(range);
                    require(m.matches(), "Unexpected Range: " + range);
                    start = Integer.parseInt(m.group(1));
                    if (!m.group(2).isEmpty()) end = Math.min(end, Integer.parseInt(m.group(2)));
                    require(start >= 0 && start <= end, "Out-of-range request: " + range);
                    exchange.getResponseHeaders().set("Content-Range", "bytes " + start + "-" + end + "/" + data.length);
                }
                int length = end - start + 1;
                response = new Response(start, length);
                boolean large = length > 64 * 1024;
                if (large) {
                    largeCount.incrementAndGet();
                    firstLarge.compareAndSet(null, response);
                }
                exchange.sendResponseHeaders(range == null ? 200 : 206, length);
                try (OutputStream out = exchange.getResponseBody()) {
                    for (int pos = start; pos <= end;) {
                        int count = Math.min(CHUNK, end - pos + 1);
                        out.write(data, pos, count);
                        out.flush();
                        pos += count;
                        response.sent += count;
                        if (large && response.sent == CHUNK) {
                            firstBlock.countDown();
                            if (stall) {
                                release.await();
                                return;
                            }
                        }
                        // Every GET, including short identification reads, is paced.
                        Thread.sleep(5);
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                if (!stopping) failure.compareAndSet(null, e);
            } catch (Exception e) {
                if (!stopping) failure.compareAndSet(null, e);
            } finally {
                if (response != null) response.finished = true;
                exchange.close();
            }
        }

        @Override public void close() throws InterruptedException {
            stopping = true;
            release.countDown();
            try { server.stop(0); }
            finally { shutdown(executor); }
        }
    }

    private static byte[] fixture(byte[] payload, byte[] version) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(out)) {
            tarFile(gzip, "random.bin", payload);
            tarFile(gzip, "etc/version", version);
            gzip.write(new byte[1024]);
        }
        return out.toByteArray();
    }

    private static void tarFile(OutputStream out, String name, byte[] data) throws IOException {
        byte[] header = new byte[512];
        put(header, 0, name);
        octal(header, 100, 8, 0644);
        octal(header, 108, 8, 0);
        octal(header, 116, 8, 0);
        octal(header, 124, 12, data.length);
        octal(header, 136, 12, 0);
        Arrays.fill(header, 148, 156, (byte) ' ');
        header[156] = '0';
        put(header, 257, "ustar");
        put(header, 263, "00");
        long sum = 0;
        for (byte value : header) sum += value & 255;
        octal(header, 148, 7, sum);
        header[155] = ' ';
        out.write(header);
        out.write(data);
        out.write(new byte[(512 - data.length % 512) % 512]);
    }

    private static void put(byte[] dest, int offset, String text) {
        byte[] bytes = text.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(bytes, 0, dest, offset, bytes.length);
    }

    private static void octal(byte[] dest, int offset, int width, long value) {
        String text = Long.toOctalString(value);
        Arrays.fill(dest, offset, offset + width - 1, (byte) '0');
        put(dest, offset + width - 1 - text.length(), text);
    }

    private static DesktopCore.Entry entry(DesktopCore core, String name, long size) {
        for (DesktopCore.Entry entry : core.entries) {
            if (entry.name.equals(name)) {
                require(!entry.dir && entry.size == size && "tar".equals(entry.group),
                        "Incorrect entry metadata for " + name);
                return entry;
            }
        }
        throw new AssertionError("Missing entry: " + name);
    }

    private static double bytes(String value, String unit) {
        return Double.parseDouble(value) * Math.pow(1024, Arrays.asList("B", "KB", "MB", "GB").indexOf(unit));
    }

    private static void await(Future<?> future, long maximumMs) throws Exception {
        future.get(remainingMs(maximumMs), TimeUnit.MILLISECONDS);
    }

    private static long remainingMs(long maximumMs) {
        long left = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
        require(left > 0, "Suite exceeded its 22-second work budget");
        return Math.min(maximumMs, left);
    }

    private static long elapsedMs(long started) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }

    private static ThreadFactory daemonFactory(String prefix) {
        AtomicInteger sequence = new AtomicInteger();
        return task -> {
            Thread thread = new Thread(task, prefix + "-" + sequence.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }

    private static void shutdown(ExecutorService executor) throws InterruptedException {
        executor.shutdownNow();
        require(executor.awaitTermination(1, TimeUnit.SECONDS), "Executor did not terminate");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
