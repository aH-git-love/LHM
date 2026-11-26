package com.fj.imgextract;

import java.io.*;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.zip.*;

/** Real compressed fixtures; run with -Xmx768m; fixtures use java.io.tmpdir. */
public final class ExtractionSpeedTest {
    private static final int MIB = 1 << 20;
    private static final Map<String, byte[]> HASH = new HashMap<>();
    private static final DesktopCore.Log QUIET = s -> { };
    private static void check(boolean value, String text) {
        if (!value) throw new AssertionError(text);
    }
    private static long cpu() {
        return ((com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean())
                .getProcessCpuTime();
    }
    private static long millis(long start) { return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start); }
    private static void fill(Random random, byte[] block) {
        random.nextBytes(block);
        for (int i = 0; i < block.length; i++) block[i] &= 31;
    }
    private static byte[] hash(Path file) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = Files.newInputStream(file)) {
            byte[] b = new byte[1 << 16]; int n;
            while ((n = in.read(b)) >= 0) md.update(b, 0, n);
        }
        return md.digest();
    }
    private static void verify(List<DesktopCore.Entry> entries, Path output) throws Exception {
        for (DesktopCore.Entry e : entries)
            check(Arrays.equals(HASH.get(e.name), hash(output.resolve(e.baseName()))), "SHA mismatch: " + e.name);
    }
    private static void noParts(Path root) throws IOException {
        try (java.util.stream.Stream<Path> paths = Files.walk(root)) {
            check(paths.noneMatch(p -> p.getFileName().toString().endsWith(".part")), "leaked .part");
        }
    }
    private static void workersExited() {
        for (Thread t : Thread.getAllStackTraces().keySet())
            check(!t.isAlive() || !t.getName().startsWith("imgextract-worker-"), "live extraction worker");
    }
    private static void zip(Path root) throws Exception {
        Path source = root.resolve("fixture.zip");
        Random random = new Random(49123);
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(source))) {
            byte[] block = new byte[1 << 16];
            for (int e = 0; e < 8; e++) {
                String name = "entry" + e + ".img";
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                zip.putNextEntry(new ZipEntry(name));
                for (int b = 0; b < 64; b++) { fill(random, block); zip.write(block); md.update(block); }
                zip.closeEntry(); HASH.put(name, md.digest());
            }
        }
        try (DesktopCore core = new DesktopCore(QUIET, root.toFile())) {
            core.load(new RangeClient.FileDisk(source.toString()), source.toString());
            // Warm up Inflater and NIO before comparing the same 32 MiB selection.
            ExtractionEngine.extract(core, core.entries, root.resolve("zip-warm").toFile(), false, 1, () -> false, null);
            long start = System.nanoTime(), cpuStart = cpu();
            ExtractionEngine.Result serial = ExtractionEngine.extract(core, core.entries,
                    root.resolve("zip-serial").toFile(), false, 1, () -> false, null);
            long serialMs = millis(start), serialCpu = (cpu() - cpuStart) / 1_000_000;
            start = System.nanoTime(); cpuStart = cpu();
            ExtractionEngine.Result parallel = ExtractionEngine.extract(core, core.entries,
                    root.resolve("zip-parallel").toFile(), false, 4, () -> false, null);
            long parallelMs = millis(start), parallelCpu = (cpu() - cpuStart) / 1_000_000;
            check(serial.succeeded == 8 && parallel.succeeded == 8 && parallel.failed == 0, "ZIP result");
            verify(core.entries, root.resolve("zip-serial")); verify(core.entries, root.resolve("zip-parallel"));
            System.out.printf(Locale.ROOT,
                    "ZIP 32MiB serialMs=%d parallelMs=%d serialCpuMs=%d parallelCpuMs=%d parallelCpu/wall=%.2f SHA256=all8-match%n",
                    serialMs, parallelMs, serialCpu, parallelCpu, parallelCpu / (double) Math.max(1, parallelMs));
            AtomicInteger active = new AtomicInteger(), maximum = new AtomicInteger();
            CyclicBarrier barrier = new CyclicBarrier(2);
            List<DesktopCore.Entry> wrapped = new ArrayList<>();
            for (DesktopCore.Entry e : core.entries.subList(0, 2))
                wrapped.add(new DesktopCore.Entry(e.name, "zip", e.size, false, "", out -> {
                    int count = active.incrementAndGet(); maximum.accumulateAndGet(count, Math::max);
                    try { barrier.await(8, TimeUnit.SECONDS); e.extractTo(out); }
                    finally { active.decrementAndGet(); }
                }));
            ExtractionEngine.Result concurrency = ExtractionEngine.extract(core, wrapped,
                    root.resolve("zip-barrier").toFile(), false, 2, () -> false, null);
            check(concurrency.succeeded == 2 && maximum.get() >= 2, "real decoding workers failed overlap");
            verify(wrapped, root.resolve("zip-barrier"));
            System.out.println("CONCURRENCY real ZIP decode writers peak=" + maximum.get());
        }
    }
    private static void octal(byte[] header, int off, int len, long value) {
        byte[] valueBytes = Long.toOctalString(value).getBytes(StandardCharsets.US_ASCII);
        Arrays.fill(header, off, off + len, (byte) '0');
        System.arraycopy(valueBytes, 0, header, off + len - 1 - valueBytes.length, valueBytes.length);
        header[off + len - 1] = 0;
    }
    private static byte[] header(String name, int size) {
        byte[] h = new byte[512]; byte[] n = name.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(n, 0, h, 0, n.length);
        octal(h, 100, 8, 0644); octal(h, 124, 12, size); h[156] = '0';
        byte[] magic = "ustar\0".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(magic, 0, h, 257, magic.length);
        Arrays.fill(h, 148, 156, (byte) ' ');
        long sum = 0; for (byte b : h) sum += b & 255;
        octal(h, 148, 8, sum); return h;
    }
    private static final class CountDisk implements RangeClient.Disk, AutoCloseable {
        final RangeClient.FileDisk source;
        final AtomicLong bytes = new AtomicLong();
        final AtomicInteger passes = new AtomicInteger();
        volatile AtomicBoolean cancelOnRead;
        CountDisk(Path p) throws IOException { source = new RangeClient.FileDisk(p.toString()); }
        public long size() { return source.size(); }
        public byte[] read(long off, long len) throws IOException { return read(off, (int) len); }
        public byte[] read(long off, int len) throws IOException {
            byte[] data = source.read(off, len);
            bytes.addAndGet(data.length); if (off == 0) passes.incrementAndGet();
            if (cancelOnRead != null) cancelOnRead.set(true);
            return data;
        }
        void reset() { bytes.set(0); passes.set(0); }
        public void close() throws IOException { source.close(); }
    }
    private static void tgz(Path root) throws Exception {
        Path source = root.resolve("fixture.tgz");
        Random random = new Random(9531);
        try (OutputStream out = new GZIPOutputStream(Files.newOutputStream(source), 1 << 16)) {
            byte[] block = new byte[1 << 16];
            for (int e = 0; e < 12; e++) {
                String name = "tar" + e + ".img";
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                out.write(header(name, MIB));
                for (int b = 0; b < 16; b++) { fill(random, block); out.write(block); md.update(block); }
                HASH.put(name, md.digest());
            }
            out.write(new byte[1024]);
        }
        try (CountDisk disk = new CountDisk(source); DesktopCore core = new DesktopCore(QUIET, root.toFile())) {
            core.load(disk, source.toString());
            List<DesktopCore.Entry> selection = new ArrayList<>(core.entries.subList(9, 12));
            disk.reset(); long start = System.nanoTime();
            for (DesktopCore.Entry e : selection) e.extractTo(root.resolve("tgz-baseline").resolve(e.baseName()).toFile());
            long baselineMs = millis(start), baselineBytes = disk.bytes.get(); int baselinePasses = disk.passes.get();
            disk.reset(); start = System.nanoTime();
            ExtractionEngine.Result result = ExtractionEngine.extract(core, selection,
                    root.resolve("tgz-batch").toFile(), false, 4, () -> false, null);
            long batchMs = millis(start), batchBytes = disk.bytes.get(); int batchPasses = disk.passes.get();
            check(result.succeeded == 3 && result.failed == 0, "TGZ result");
            check(baselinePasses == 3 && batchPasses == 1 && batchBytes < baselineBytes, "TGZ replay count");
            verify(selection, root.resolve("tgz-baseline")); verify(selection, root.resolve("tgz-batch"));
            System.out.printf("TGZ late3 baselineMs=%d batchMs=%d baselineRead=%d batchRead=%d baselinePasses=%d batchPasses=%d SHA256=all3-match%n",
                    baselineMs, batchMs, baselineBytes, batchBytes, baselinePasses, batchPasses);
            AtomicBoolean cancelled = new AtomicBoolean(); disk.cancelOnRead = cancelled;
            result = ExtractionEngine.extract(core, selection, root.resolve("tgz-cancel").toFile(),
                    false, 4, cancelled::get, null);
            check(result.cancelled && result.succeeded == 0 && result.failed == 3, "TGZ cancellation result");
            noParts(root); workersExited(); disk.cancelOnRead = null; core.prepareExtraction();
            AtomicInteger commits = new AtomicInteger(); cancelled.set(false);
            result = ExtractionEngine.extract(core, selection, root.resolve("tgz-commit-cancel").toFile(),
                    false, 4, cancelled::get, (e, f, error, ms, complete, total) -> {
                        if (error == null && commits.incrementAndGet() == 1) cancelled.set(true);
                    });
            check(result.cancelled && result.succeeded == 1 && result.failed == 2, "batch committed output retention: cancelled=" + result.cancelled + " succeeded=" + result.succeeded + " failed=" + result.failed);
            check(Files.isRegularFile(root.resolve("tgz-commit-cancel").resolve(selection.get(0).baseName())), "committed file lost");
            noParts(root); workersExited();
            System.out.println("TGZ cancellation: replay cleanup + committed file retention passed");
        }
    }
    private static DesktopCore.Entry value(String name, String group, int size, byte[] bytes) {
        return new DesktopCore.Entry(name, group, size, false, "", out -> Files.write(out.toPath(), bytes));
    }
    private static void regressions(Path root) throws Exception {
        Path target = root.resolve("names"); Files.createDirectories(target);
        Files.write(target.resolve("same.img"), new byte[]{9});
        DesktopCore.Entry first = value("a/same.img", "zip", 1, new byte[]{1});
        List<DesktopCore.Entry> list = Arrays.asList(first, first,
                value("b/SAME.img", "zip", 1, new byte[]{2}),
                value("short.img", "zip", 4, new byte[]{3}),
                new DesktopCore.Entry("dir", "zip", 0, true, "", out -> { throw new AssertionError("directory writer"); }));
        try (DesktopCore core = new DesktopCore(QUIET, root.toFile())) {
            ExtractionEngine.Result result = ExtractionEngine.extract(core, list, target.toFile(), false, 4,
                    () -> false, (e, f, error, ms, done, total) -> { throw new IllegalStateException("listener failure"); });
            check(result.succeeded == 2 && result.failed == 1, "dedupe/failure/listener stats");
            check(Files.readAllBytes(target.resolve("same.img"))[0] == 9, "existing overwritten");
            check(Files.readAllBytes(target.resolve("same_2.img"))[0] == 1, "first suffix");
            check(Files.readAllBytes(target.resolve("SAME_3.img"))[0] == 2, "case suffix");
            check(!Files.exists(target.resolve("short.img")), "short output committed");
            Path previous = root.resolve("old.img"); Files.write(previous, new byte[]{7});
            try { value("short", "zip", 4, new byte[]{1}).extractTo(previous.toFile()); throw new AssertionError("length accepted"); }
            catch (IOException expected) { check(Files.readAllBytes(previous)[0] == 7, "old target lost"); }
            result = ExtractionEngine.extract(core, Arrays.asList(
                    value("folder/../a.img", LocalScan.GROUP, 1, new byte[]{1}),
                    value("nested/b.img", "zip", 1, new byte[]{2})),
                    root.resolve("localpaths").toFile(), true, 4, () -> false, null);
            check(result.succeeded == 2 && Files.exists(root.resolve("localpaths/folder/a.img"))
                    && Files.exists(root.resolve("localpaths/b.img")), "local-only paths");
            AtomicBoolean cancel = new AtomicBoolean(); AtomicInteger active = new AtomicInteger();
            CountDownLatch started = new CountDownLatch(1);
            DesktopCore.Entry ongoing = new DesktopCore.Entry("ongoing.img", "zip", -1, false, "", out -> {
                active.incrementAndGet(); started.countDown();
                try (OutputStream os = Files.newOutputStream(out.toPath())) {
                    byte[] data = new byte[1 << 16];
                    while (!Thread.currentThread().isInterrupted()) os.write(data);
                    throw new InterruptedIOException("已取消");
                } finally { active.decrementAndGet(); }
            });
            Thread canceller = new Thread(() -> {
                try { check(started.await(8, TimeUnit.SECONDS), "cancel start timeout"); cancel.set(true); }
                catch (InterruptedException ex) { throw new RuntimeException(ex); }
            }, "extraction-test-canceller");
            canceller.start();
            result = ExtractionEngine.extract(null, Collections.singletonList(ongoing),
                    root.resolve("cancel-local").toFile(), false, 4, cancel::get, null);
            canceller.join();
            check(result.cancelled && result.failed == 1 && active.get() == 0, "cancel worker exit/stats");
            check(!Files.exists(root.resolve("cancel-local/ongoing.img")), "cancel file committed");
            noParts(root); workersExited();
            core.prepareExtraction();
            DesktopCore.Entry fatal = new DesktopCore.Entry("fatal.img", "zip", 1, false, "", out -> {
                Files.write(out.toPath(), new byte[]{1});
                throw new OutOfMemoryError("synthetic worker error");
            });
            try {
                ExtractionEngine.extract(core, Collections.singletonList(fatal), root.resolve("fatal").toFile(),
                        false, 2, () -> false, null);
                throw new AssertionError("worker Error silently ignored");
            } catch (IOException expected) {
                check(expected.getCause() instanceof OutOfMemoryError, "worker Error cause lost");
            }
            noParts(root); workersExited();
        }
        System.out.println("REGRESSIONS case collisions / existing target / dedupe / directory / short output / local paths / listener exceptions / cancellation / true worker exit / worker Error passed");
    }
    private static void remote(Path root) throws Exception {
        byte[] source = Files.readAllBytes(root.resolve("fixture.zip"));
        AtomicInteger active = new AtomicInteger(), peak = new AtomicInteger();
        AtomicBoolean extracting = new AtomicBoolean(), cancelOnRequest = new AtomicBoolean(), cancel = new AtomicBoolean();
        CountDownLatch overlap = new CountDownLatch(2);
        com.sun.net.httpserver.HttpServer server = com.sun.net.httpserver.HttpServer.create(
                new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        ExecutorService http = Executors.newFixedThreadPool(6);
        server.setExecutor(http);
        server.createContext("/fixture.zip", exchange -> {
            boolean counted = false;
            try {
                exchange.getResponseHeaders().set("Accept-Ranges", "bytes");
                if ("HEAD".equals(exchange.getRequestMethod())) {
                    exchange.getResponseHeaders().set("Content-Length", Integer.toString(source.length));
                    exchange.sendResponseHeaders(200, -1); return;
                }
                String range = exchange.getRequestHeaders().getFirst("Range");
                long begin = 0, end = source.length - 1;
                if (range != null) {
                    String[] values = range.substring(6).split("-", -1);
                    begin = Long.parseLong(values[0]);
                    if (values.length > 1 && !values[1].isEmpty()) end = Long.parseLong(values[1]);
                    end = Math.min(end, source.length - 1);
                    exchange.getResponseHeaders().set("Content-Range", "bytes " + begin + "-" + end + "/" + source.length);
                }
                if (extracting.get()) {
                    counted = true; int now = active.incrementAndGet(); peak.accumulateAndGet(now, Math::max);
                    if (cancelOnRequest.get()) cancel.set(true);
                    else {
                        overlap.countDown();
                        try {
                            if (!overlap.await(8, TimeUnit.SECONDS)) throw new IOException("parallel GET timeout");
                        } catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new IOException(ex); }
                    }
                }
                exchange.sendResponseHeaders(range == null ? 200 : 206, end - begin + 1);
                try (OutputStream out = exchange.getResponseBody()) {
                    for (long pos = begin; pos <= end;) {
                        int length = (int) Math.min(1 << 16, end - pos + 1);
                        out.write(source, (int) pos, length); pos += length;
                    }
                }
            } catch (IOException expectedDisconnect) { /* cancellation closes active bodies */ }
            finally { exchange.close(); if (counted) active.decrementAndGet(); }
        });
        server.start();
        try (DesktopCore core = new DesktopCore(QUIET, root.toFile())) {
            core.load(new RangeClient.RemoteDisk("http://127.0.0.1:" + server.getAddress().getPort() + "/fixture.zip"), "remote zip");
            extracting.set(true);
            ExtractionEngine.Result result = ExtractionEngine.extract(core, core.entries,
                    root.resolve("remote-zip").toFile(), false, 4, () -> false, null);
            check(result.succeeded == 8 && result.failed == 0 && peak.get() >= 2, "remote parallel ZIP result");
            verify(core.entries, root.resolve("remote-zip")); workersExited();
            cancelOnRequest.set(true);
            result = ExtractionEngine.extract(core, core.entries, root.resolve("remote-cancel").toFile(),
                    false, 4, cancel::get, null);
            check(result.cancelled, "remote cancellation missing");
            workersExited(); noParts(root);
            System.out.println("REMOTE ZIP SHA256=all8-match peakConcurrentGET=" + peak.get() + " cancellation=true workersExited=true");
        } finally {
            server.stop(0); http.shutdownNow(); check(http.awaitTermination(10, TimeUnit.SECONDS), "HTTP worker leak");
        }
    }

    public static void main(String[] args) throws Exception {
        Path parent = Paths.get(System.getProperty("java.io.tmpdir")); Files.createDirectories(parent);
        Path root = Files.createTempDirectory(parent, "extraction-speed-");
        try {
            System.out.printf("CPU=%d maxHeapMiB=%d autoThreads=%d%n", Runtime.getRuntime().availableProcessors(),
                    Runtime.getRuntime().maxMemory() / MIB, ExtractionEngine.defaultThreads());
            zip(root); tgz(root); regressions(root); remote(root);
            System.out.println("EXTRACTIONSPEEDTEST PASS");
        } finally {
            try (java.util.stream.Stream<Path> paths = Files.walk(root)) {
                for (Path p : (Iterable<Path>) paths.sorted(Comparator.reverseOrder())::iterator) Files.deleteIfExists(p);
            }
        }
    }
}
