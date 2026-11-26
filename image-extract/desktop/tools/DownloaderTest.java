import com.fj.imgextract.SegmentedDownloader;
import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Standalone: javac --add-modules jdk.httpserver -d <test-classes> ... */
public final class DownloaderTest {
    static final int M = 1024 * 1024;
    static final long SIZE = 24L * M;
    static final byte[] BLOCK = new byte[64 * 1024];
    static { new Random(1701).nextBytes(BLOCK); }
    static Path root;
    static String base;
    static HttpServer server;
    static ExecutorService serverThreads;
    static final List<Endpoint> endpoints = new ArrayList<>();
    static int passed;
    static final class Endpoint implements HttpHandler {
        final String path;
        final AtomicLong bytes = new AtomicLong();
        final AtomicInteger active = new AtomicInteger(), peak = new AtomicInteger(), rangeRequests = new AtomicInteger();
        volatile String etag = "\"v1\"";
        long size = SIZE;
        int delay;
        boolean single, unknown, headDenied, wrongRange, ignoreAfterProbe, stall, headers;
        Endpoint(String path) { this.path = path; endpoints.add(this); server.createContext(path, this); }
        public void handle(HttpExchange x) throws IOException {
            try {
                if (headers && (!"session=yes".equals(x.getRequestHeaders().getFirst("Cookie")) ||
                        !"https://example.test/".equals(x.getRequestHeaders().getFirst("Referer")) ||
                        !x.getRequestHeaders().getFirst("User-Agent").startsWith("curl/"))) {
                    x.sendResponseHeaders(403, -1); return;
                }
                if (!etag.isEmpty()) x.getResponseHeaders().set("ETag", etag);
                if (x.getRequestMethod().equals("HEAD")) {
                    if (headDenied) { x.sendResponseHeaders(405, -1); return; }
                    if (!unknown) x.getResponseHeaders().set("Content-Length", Long.toString(size));
                    x.sendResponseHeaders(200, -1); return;
                }
                String range = x.getRequestHeaders().getFirst("Range");
                long start = 0, end = size - 1;
                int code = 200;
                boolean probe = "bytes=0-0".equals(range);
                if (range != null && !single && !(ignoreAfterProbe && !probe)) {
                    String[] bounds = range.substring(6).split("-");
                    start = Long.parseLong(bounds[0]); end = Long.parseLong(bounds[1]); code = 206;
                    String ifRange = x.getRequestHeaders().getFirst("If-Range");
                    if (ifRange != null && !ifRange.equals(etag)) { code = 200; start = 0; end = size - 1; }
                    else x.getResponseHeaders().set("Content-Range", "bytes " + (start + (wrongRange && !probe ? 1 : 0)) + "-" + end + "/" + size);
                }
                if (!probe && range != null) rangeRequests.incrementAndGet();
                long len = end - start + 1;
                x.sendResponseHeaders(code, unknown && code == 200 ? 0 : len);
                int concurrent = active.incrementAndGet(); peak.accumulateAndGet(concurrent, Math::max);
                try (OutputStream out = x.getResponseBody()) {
                    if (stall && !probe) { try { Thread.sleep(60000); } catch (InterruptedException ignored) { } return; }
                    for (long pos = start; pos <= end;) {
                        int offset = (int)(pos % BLOCK.length);
                        int n = (int)Math.min(Math.min(BLOCK.length - offset, end - pos + 1), 32768);
                        out.write(BLOCK, offset, n); bytes.addAndGet(n); pos += n;
                        if (delay > 0 && !probe) try { Thread.sleep(delay); } catch (InterruptedException e) { return; }
                    }
                } finally { active.decrementAndGet(); }
            } catch (IOException ignored) { } finally { x.close(); }
        }
    }
    static SegmentedDownloader.Options options(int n) { var o = new SegmentedDownloader.Options(); o.connections = n; return o; }
    static SegmentedDownloader downloader(Endpoint e, Path f, SegmentedDownloader.Options o, SegmentedDownloader.Progress p) {
        return new SegmentedDownloader(base + e.path, f.toFile(), o, p);
    }
    static void require(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    static void pass(String name) { passed++; System.out.println("PASS " + name); }
    static void content(Path f, long size) throws Exception {
        require(Files.size(f) == size, "size " + f);
        try (InputStream in = Files.newInputStream(f)) {
            byte[] b = new byte[BLOCK.length]; long pos = 0;
            for (int n; (n = in.read(b)) >= 0;) for (int i = 0; i < n; i++, pos++)
                if (b[i] != BLOCK[(int)(pos % BLOCK.length)]) throw new AssertionError("content mismatch at " + pos);
        }
    }
    static IOException fail(SegmentedDownloader d) throws Exception {
        try { d.download(); throw new AssertionError("Expected IOException"); } catch (IOException e) { return e; }
    }
    static final class Run {
        final Thread thread;
        volatile Throwable failure;
        Run(SegmentedDownloader d) { thread = new Thread(() -> { try { d.download(); } catch (Throwable e) { failure = e; } }, "test-download"); thread.start(); }
        void finish() throws Exception { thread.join(10000); require(!thread.isAlive(), "download thread remained alive"); }
    }
    static void waitUntil(java.util.function.BooleanSupplier condition) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condition.getAsBoolean()) { if (System.nanoTime() > end) throw new AssertionError("wait timeout"); Thread.sleep(10); }
    }
    static void noWorkers() throws Exception {
        for (Thread t : Thread.getAllStackTraces().keySet())
            require(!t.isAlive() || !t.getName().startsWith("segmented-downloader-"), "leaked thread " + t.getName());
    }
    public static void main(String[] args) throws Exception {
        root = Files.createTempDirectory("downloader-tests-");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serverThreads = Executors.newCachedThreadPool(); server.setExecutor(serverThreads); server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        try {
            Endpoint parallel = new Endpoint("/parallel"); parallel.delay = 2;
            long start = System.nanoTime();
            downloader(parallel, root.resolve("serial.bin"), options(1), null).download();
            long serial = System.nanoTime() - start;
            parallel.peak.set(0); start = System.nanoTime();
            downloader(parallel, root.resolve("parallel.bin"), options(4), null).download();
            long concurrent = System.nanoTime() - start;
            content(root.resolve("parallel.bin"), SIZE);
            require(parallel.peak.get() >= 2, "active>=2");
            require(concurrent < serial * 0.8, "parallel speedup " + serial + " / " + concurrent);
            pass("parallel content, active=" + parallel.peak + ", serial=" + serial/1000000 + "ms parallel=" + concurrent/1000000 + "ms");

            Endpoint resume = new Endpoint("/resume"); resume.delay = 3;
            Path resumed = root.resolve("resume.bin"); AtomicReference<SegmentedDownloader> ref = new AtomicReference<>();
            var d = downloader(resume, resumed, options(2), (c,t,s,state) -> { if (c >= 12L*M) ref.get().cancel(); }); ref.set(d);
            Run run = new Run(d); run.finish(); require(run.failure instanceof IOException, "cancel must throw");
            require(Files.exists(Path.of(resumed + ".part.meta")), "meta retained");
            long before = resume.bytes.get();
            downloader(resume, resumed, options(4), null).download();
            long reused = resume.bytes.get() - before;
            require(reused < SIZE - 4L*M, "resume should save bytes: " + reused); content(resumed, SIZE); noWorkers();
            pass("cancel + resume fewer bytes=" + reused);

            Endpoint changed = new Endpoint("/changed"); changed.delay = 3;
            Path change = root.resolve("changed.bin"); AtomicReference<SegmentedDownloader> cr = new AtomicReference<>();
            d = downloader(changed, change, options(2), (c,t,s,state) -> { if (c >= 12L*M) cr.get().cancel(); }); cr.set(d);
            run = new Run(d); run.finish(); changed.etag = "\"v2\""; before = changed.bytes.get();
            downloader(changed, change, options(4), null).download();
            require(changed.bytes.get() - before >= SIZE, "etag must reset"); content(change, SIZE); pass("changed ETag resets checkpoints");

            Endpoint ignored = new Endpoint("/ignored"); ignored.ignoreAfterProbe = true;
            Path old = root.resolve("old.bin"); Files.writeString(old, "OLD");
            fail(downloader(ignored, old, options(4), null)); require(Files.readString(old).equals("OLD"), "old target preserved"); pass("GET200 after range probe aborts job");
            Endpoint wrong = new Endpoint("/wrong"); wrong.wrongRange = true;
            fail(downloader(wrong, root.resolve("wrong.bin"), options(4), null)); pass("incorrect Content-Range rejected");

            Endpoint single = new Endpoint("/single"); single.single = true; single.unknown = true; single.headDenied = true; single.size = 2L*M;
            AtomicBoolean unknown = new AtomicBoolean();
            downloader(single, root.resolve("single.bin"), options(8), (c,t,s,state) -> { if (t == -1) unknown.set(true); require(!javax.swing.SwingUtilities.isEventDispatchThread(), "callback EDT"); }).download();
            content(root.resolve("single.bin"), single.size); require(unknown.get(), "unknown total"); pass("HEAD fallback, unknown-size single stream");

            Endpoint hash = new Endpoint("/hash"); hash.size = 2L*M;
            var hashOptions = options(4); hashOptions.expectedSha256 = "00".repeat(32);
            fail(downloader(hash, old, hashOptions, null)); require(Files.readString(old).equals("OLD"), "hash preserves old target");
            require(Files.exists(Path.of(old + ".part")), "hash retains part"); pass("hash mismatch keeps old target and part");
            try { hashOptions.expectedSha256 = "xyz"; downloader(hash, old, hashOptions, null); throw new AssertionError("invalid hash accepted"); }
            catch (IllegalArgumentException expected) { pass("64hex hash validation"); }

            Endpoint stall = new Endpoint("/stall"); stall.stall = true;
            Path locked = root.resolve("locked.bin"); d = downloader(stall, locked, options(4), null); run = new Run(d);
            waitUntil(() -> stall.active.get() >= 2);
            fail(downloader(stall, locked, options(4), null));
            start = System.nanoTime(); d.cancel(); run.finish();
            require(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(3), "cancel <3s"); require(run.failure instanceof IOException, "cancel signals failure"); noWorkers();
            pass("same-target lock + stalled-body cancellation <3s, workers exited");

            Endpoint limited = new Endpoint("/limited"); limited.size = 1L*M;
            var limitedOptions = options(8); limitedOptions.bytesPerSecond = 512L*1024;
            start = System.nanoTime(); downloader(limited, root.resolve("limited.bin"), limitedOptions, null).download();
            require(System.nanoTime() - start > TimeUnit.MILLISECONDS.toNanos(1800), "global rate limit"); pass("global bandwidth limit");
            limitedOptions.bytesPerSecond = 1; d = downloader(limited, root.resolve("rate-cancel.bin"), limitedOptions, null); run = new Run(d);
            Thread.sleep(300); start = System.nanoTime(); d.cancel(); run.finish(); require(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(3), "rate sleep cancellation"); pass("bandwidth sleep cancellation");

            Endpoint auth = new Endpoint("/auth"); auth.headers = true; auth.size = M;
            var authOptions = options(20); authOptions.cookie = "session=yes"; authOptions.referer = "https://example.test/";
            downloader(auth, root.resolve("auth.bin"), authOptions, null).download(); content(root.resolve("auth.bin"), M); require(auth.peak.get() <= 8, "max8"); pass("Cookie/Referer/curl User-Agent + max8");

            Endpoint noValidator = new Endpoint("/novalidator"); noValidator.etag = ""; noValidator.delay = 3;
            Path nv = root.resolve("novalidator.bin"); AtomicReference<SegmentedDownloader> nr = new AtomicReference<>();
            d = downloader(noValidator, nv, options(2), (c,t,s,state) -> { if (c >= 12L*M) nr.get().cancel(); }); nr.set(d); run = new Run(d); run.finish();
            before = noValidator.bytes.get(); downloader(noValidator, nv, options(4), null).download();
            require(noValidator.bytes.get() - before >= SIZE, "no validator resets"); pass("no-validator resume resets");

            // A large sparse checkpoint makes hashing last long enough for the 200ms callback cadence.
            Endpoint hashing = new Endpoint("/hashcancel"); hashing.size = 768L*M;
            Path hf = root.resolve("hashcancel.bin");
            try (RandomAccessFile f = new RandomAccessFile(hf + ".part", "rw")) { f.setLength(hashing.size); }
            Properties p = new Properties(); p.setProperty("version", "1"); p.setProperty("url", base+hashing.path);
            p.setProperty("size", Long.toString(hashing.size)); p.setProperty("validator", hashing.etag);
            p.setProperty("chunk", Long.toString(4L*M)); p.setProperty("sha256", "00".repeat(32));
            BitSet bits = new BitSet(); bits.set(0, (int)(hashing.size/(4L*M))); p.setProperty("done", Base64.getEncoder().encodeToString(bits.toByteArray()));
            try (OutputStream out = Files.newOutputStream(Path.of(hf + ".part.meta"))) { p.store(out, "test"); }
            AtomicBoolean verifying = new AtomicBoolean(); AtomicReference<SegmentedDownloader> hr = new AtomicReference<>();
            var ho = options(4); ho.expectedSha256 = "00".repeat(32);
            d = downloader(hashing, hf, ho, (c,t,s,state) -> { if (state.equals("verifying")) { verifying.set(true); hr.get().cancel(); } }); hr.set(d);
            run = new Run(d); run.finish(); require(verifying.get() && run.failure instanceof IOException, "hash cancellation");
            require(!Files.exists(hf) && Files.exists(Path.of(hf + ".part")), "hash cancellation preserves part"); noWorkers(); pass("hash-stage cancellation + no leaked downloader threads");
            Files.deleteIfExists(Path.of(hf + ".part"));
            System.out.println("ALL " + passed + " TESTS PASSED; artifacts=" + root);
        } finally { server.stop(0); serverThreads.shutdownNow(); serverThreads.awaitTermination(5, TimeUnit.SECONDS); }
    }
}
