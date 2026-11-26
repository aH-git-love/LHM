package com.fj.imgextract;

import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.nio.channels.*;
import java.nio.file.*;
import java.security.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.concurrent.Flow;
import java.util.regex.*;

/** Java 17 HTTP(S) downloader. A downloader instance represents one invocation. */
public final class SegmentedDownloader {
    public interface Progress { void update(long completed, long total, long bytesPerSecond, String state); }
    public static final class Options {
        public int connections = 4;
        public long bytesPerSecond = 0;
        public String expectedSha256 = "";
        public String cookie = "";
        public String referer = "";
    }
    private static final long CHUNK = 4L * 1024 * 1024;
    private static final Pattern RANGE = Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)");
    private final String url, sha, cookie, referer;
    private final Path target, part, meta, lockPath;
    private final int connections;
    private final long rate;
    private final Progress progress;
    private final AtomicBoolean started = new AtomicBoolean();
    private final AtomicLong completed = new AtomicLong(), traffic = new AtomicLong();
    private final Set<CompletableFuture<?>> requests = ConcurrentHashMap.newKeySet();
    private final Set<Body> bodies = ConcurrentHashMap.newKeySet();
    private final Object gate = new Object(), checkpoint = new Object();
    private volatile boolean cancelled, stopping;
    private volatile String state = "pending";
    private volatile long total = -1;
    private volatile ExecutorService workers;
    private HttpClient client;
    private long nextPermit;
    private Properties identity;
    private BitSet done;
    private long chunkCount;

    public SegmentedDownloader(String url, File target, Options options, Progress progress) {
        Objects.requireNonNull(url); Objects.requireNonNull(target);
        Options o = options == null ? new Options() : options;
        URI uri = URI.create(url);
        if (!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme()))
            throw new IllegalArgumentException("HTTP(S) URL required");
        this.url = uri.toString(); this.target = target.toPath().toAbsolutePath().normalize();
        this.part = Path.of(this.target + ".part"); this.meta = Path.of(this.target + ".part.meta");
        this.lockPath = Path.of(this.target + ".part.lock");
        connections = Math.max(1, Math.min(8, o.connections));
        rate = Math.max(0, o.bytesPerSecond);
        sha = o.expectedSha256 == null ? "" : o.expectedSha256.trim().toLowerCase(Locale.ROOT);
        if (!sha.isEmpty() && !sha.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("SHA-256 must be 64 hex digits");
        cookie = o.cookie == null ? "" : o.cookie; referer = o.referer == null ? "" : o.referer;
        this.progress = progress;
    }

    /** Signals cancellation immediately; download() returns only after actual workers exit. */
    public void cancel() { cancelled = true; stopIO(); }

    public void download() throws IOException {
        if (!started.compareAndSet(false, true)) throw new IOException("Downloader already used");
        Files.createDirectories(target.getParent());
        // Keep the lock inode: deleting a lock file permits competing processes to lock different inodes.
        try (FileChannel channel = FileChannel.open(lockPath, StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
            FileLock lock;
            try { lock = channel.tryLock(); } catch (OverlappingFileLockException e) { throw new IOException("Target is locked", e); }
            if (lock == null) throw new IOException("Target is locked");
            try (lock) { runDownload(); }
        }
    }

    private void runDownload() throws IOException {
        ExecutorService transport = Executors.newFixedThreadPool(Math.min(8, connections + 1), factory("transport"));
        ScheduledExecutorService reporter = Executors.newSingleThreadScheduledExecutor(factory("progress"));
        long[] sample = {System.nanoTime(), 0};
        Runnable report = () -> {
            long now = System.nanoTime(), bytes = traffic.get();
            long speed = (long)((bytes - sample[1]) * 1_000_000_000.0 / Math.max(1, now - sample[0]));
            sample[0] = now; sample[1] = bytes;
            if (progress != null) try { progress.update(completed.get(), total, speed, state); } catch (RuntimeException ignored) { }
        };
        reporter.scheduleAtFixedRate(report, 0, 200, TimeUnit.MILLISECONDS);
        try {
            check(); state = "probing";
            client = HttpClient.newBuilder().executor(transport).connectTimeout(Duration.ofSeconds(15))
                    .followRedirects(HttpClient.Redirect.NORMAL).version(HttpClient.Version.HTTP_1_1).build();
            Source source = probe(); total = source.size;
            prepare(source);
            state = "downloading";
            if (source.ranges && total > 0) segmented(source); else single(source);
            check();
            if (!sha.isEmpty()) {
                state = "verifying";
                MessageDigest digest;
                try { digest = MessageDigest.getInstance("SHA-256"); } catch (NoSuchAlgorithmException e) { throw new IOException(e); }
                try (InputStream in = Files.newInputStream(part)) {
                    byte[] buffer = new byte[64 * 1024];
                    for (int n; (n = in.read(buffer)) >= 0;) { check(); digest.update(buffer, 0, n); }
                }
                check();
                if (!HexFormat.of().formatHex(digest.digest()).equals(sha)) {
                    // A failed digest invalidates all checkpoints, while retaining downloaded bytes for inspection.
                    synchronized (checkpoint) { done.clear(); saveMeta(); }
                    throw new IOException("SHA-256 mismatch");
                }
            }
            synchronized (gate) {
                check();
                Files.move(part, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                state = "completed";
            }
            // The target has committed; stale metadata cleanup must not turn success into failure.
            try { Files.deleteIfExists(meta); } catch (IOException | SecurityException ignored) { }
        } catch (IOException | RuntimeException e) {
            state = cancelled ? "cancelled" : "failed";
            if (e instanceof IOException) throw (IOException)e;
            throw new IOException(e);
        } finally {
            stopIO();
            ExecutorService w = workers;
            if (w != null) { w.shutdownNow(); await(w); }
            transport.shutdownNow(); await(transport);
            // Final state is delivered by the same non-EDT callback thread, with >=200 ms spacing.
            reporter.shutdown(); await(reporter);
            if (progress != null) {
                long wait = 200_000_000L - (System.nanoTime() - sample[0]);
                if (wait > 0) try { TimeUnit.NANOSECONDS.sleep(wait); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                ExecutorService last = Executors.newSingleThreadExecutor(factory("progress-final"));
                last.execute(report); last.shutdown(); await(last);
            }
        }
    }

    private Source probe() throws IOException {
        Source head = null;
        try (Response r = request("HEAD", null, null)) {
            if (r.code == 200) head = new Source(length(r), validator(r), false);
        } catch (IOException e) { check(); }
        try (Response r = request("GET", "bytes=0-0", null)) {
            if (r.code == 206) {
                long[] cr = contentRange(r);
                if (cr[0] != 0 || cr[1] != 0 || cr[2] <= 0) throw new ProtocolException("Invalid range probe");
                validateLength(r, 1);
                if (r.body.read() < 0 || r.body.read() != -1) throw new ProtocolException("Invalid probe body");
                return new Source(cr[2], validator(r), true);
            }
            if (r.code == 200) return new Source(length(r), validator(r), false);
            if (r.code == 416 && head != null && head.size == 0) return head;
            throw new ProtocolException("Probe HTTP " + r.code);
        }
    }

    private void prepare(Source source) throws IOException {
        identity = new Properties();
        identity.setProperty("version", "1"); identity.setProperty("url", url);
        identity.setProperty("size", Long.toString(source.size)); identity.setProperty("validator", source.validator);
        identity.setProperty("sha256", sha); identity.setProperty("chunk", Long.toString(CHUNK));
        chunkCount = source.size > 0 ? ((source.size - 1) / CHUNK + 1) : 0;
        if (chunkCount > Integer.MAX_VALUE) throw new IOException("File has too many chunks");
        done = new BitSet();
        if (source.ranges && (!source.validator.isEmpty() || !sha.isEmpty()) && Files.isRegularFile(meta) && Files.isRegularFile(part)) {
            try (InputStream in = Files.newInputStream(meta)) {
                Properties old = new Properties(); old.load(in);
                boolean same = true;
                for (String key : identity.stringPropertyNames()) if (!identity.getProperty(key).equals(old.getProperty(key))) same = false;
                if (same && Files.size(part) == source.size) {
                    BitSet found = BitSet.valueOf(Base64.getDecoder().decode(old.getProperty("done", "")));
                    if (found.length() <= chunkCount) done = found;
                }
            } catch (IllegalArgumentException | IOException ignored) { done.clear(); }
        }
        try (RandomAccessFile file = new RandomAccessFile(part.toFile(), "rw")) {
            if (done.isEmpty()) file.setLength(0);
            if (source.ranges && source.size >= 0) file.setLength(source.size);
        }
        for (int i = done.nextSetBit(0); i >= 0; i = done.nextSetBit(i + 1))
            completed.addAndGet(Math.min(CHUNK, source.size - i * CHUNK));
        saveMeta();
    }

    private void segmented(Source source) throws IOException {
        workers = Executors.newFixedThreadPool(connections, factory("worker"));
        AtomicLong next = new AtomicLong();
        AtomicReference<IOException> failure = new AtomicReference<>();
        List<Future<?>> jobs = new ArrayList<>();
        for (int w = 0; w < connections; w++) jobs.add(workers.submit(() -> {
            try (RandomAccessFile file = new RandomAccessFile(part.toFile(), "rw")) {
                for (long index; (index = next.getAndIncrement()) < chunkCount;) {
                    check();
                    synchronized (checkpoint) { if (done.get((int)index)) continue; }
                    long start = index * CHUNK, end = Math.min(total - 1, start + CHUNK - 1);
                    fetchChunk(file, start, end, source);
                    file.getChannel().force(false);
                    synchronized (checkpoint) {
                        check(); done.set((int)index);
                        try { saveMeta(); } catch (IOException e) { done.clear((int)index); throw e; }
                    }
                }
            } catch (IOException e) { if (failure.compareAndSet(null, e)) stopIO(); }
        }));
        workers.shutdown();
        boolean interrupted = false;
        for (Future<?> job : jobs) {
            for (;;) try { job.get(); break; }
            catch (InterruptedException e) { interrupted = true; cancel(); }
            catch (ExecutionException e) { failure.compareAndSet(null, new IOException(e.getCause())); stopIO(); break; }
            catch (CancellationException e) { break; }
        }
        await(workers);
        if (interrupted) Thread.currentThread().interrupt();
        if (failure.get() != null) throw failure.get();
        check();
    }

    private void fetchChunk(RandomAccessFile file, long start, long end, Source source) throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            check(); long written = 0;
            try (Response r = request("GET", "bytes=" + start + "-" + end, source.validator)) {
                if (r.code != 206) throw new ProtocolException("Expected 206; HTTP " + r.code + " (source changed or Range ignored)");
                long[] cr = contentRange(r);
                if (cr[0] != start || cr[1] != end || cr[2] != total) throw new ProtocolException("Content-Range mismatch");
                validateLength(r, end - start + 1);
                if (!source.validator.isEmpty() && !source.validator.equals(validator(r)))
                    throw new ProtocolException("Source validator changed");
                file.seek(start); byte[] buffer = new byte[64 * 1024]; long remaining = end - start + 1;
                while (remaining > 0) {
                    check(); int n = r.body.read(buffer, 0, (int)Math.min(buffer.length, remaining));
                    if (n < 0) throw new EOFException("Short range body");
                    throttle(n); check(); file.write(buffer, 0, n);
                    written += n; remaining -= n; completed.addAndGet(n); traffic.addAndGet(n);
                }
                if (r.body.read() != -1) throw new ProtocolException("Oversized range body");
                return;
            } catch (ProtocolException e) { completed.addAndGet(-written); throw e; }
            catch (IOException e) { completed.addAndGet(-written); check(); last = e; if (attempt < 2) pause(200L * (attempt + 1)); }
        }
        throw last;
    }

    private void single(Source source) throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            check(); completed.set(0);
            try (Response r = request("GET", null, null); RandomAccessFile file = new RandomAccessFile(part.toFile(), "rw")) {
                if (r.code != 200) throw new ProtocolException("Single stream HTTP " + r.code);
                if (!source.validator.isEmpty() && !source.validator.equals(validator(r))) throw new ProtocolException("Source changed");
                long len = length(r);
                if (total >= 0 && len >= 0 && total != len) throw new ProtocolException("Content-Length changed");
                file.setLength(0); byte[] buffer = new byte[64 * 1024];
                for (int n; (n = r.body.read(buffer)) >= 0;) {
                    throttle(n); check();
                    if (total >= 0 && completed.get() + n > total) throw new ProtocolException("Oversized body");
                    file.write(buffer, 0, n); completed.addAndGet(n); traffic.addAndGet(n);
                }
                if (total >= 0 && completed.get() != total) throw new EOFException("Short body");
                file.getChannel().force(false); return;
            } catch (ProtocolException e) { throw e; }
            catch (IOException e) { check(); last = e; if (attempt < 2) pause(200L * (attempt + 1)); }
        }
        throw last;
    }

    private void saveMeta() throws IOException {
        identity.setProperty("done", Base64.getEncoder().encodeToString(done.toByteArray()));
        Path temp = Path.of(meta + ".tmp");
        try (FileOutputStream out = new FileOutputStream(temp.toFile())) { identity.store(out, "SegmentedDownloader"); out.getFD().sync(); }
        Files.move(temp, meta, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    private Response request(String method, String range, String ifRange) throws IOException {
        check();
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30))
                .header("User-Agent", "curl/8.0").header("Accept-Encoding", "identity")
                .method(method, HttpRequest.BodyPublishers.noBody());
        if (!cookie.isEmpty()) b.header("Cookie", cookie);
        if (!referer.isEmpty()) b.header("Referer", referer);
        if (range != null) b.header("Range", range);
        if (ifRange != null && !ifRange.isEmpty()) b.header("If-Range", ifRange);
        CompletableFuture<HttpResponse<Flow.Publisher<List<ByteBuffer>>>> f = client.sendAsync(b.build(), HttpResponse.BodyHandlers.ofPublisher());
        requests.add(f);
        try {
            for (;;) {
                check();
                try {
                    HttpResponse<Flow.Publisher<List<ByteBuffer>>> r = f.get(100, TimeUnit.MILLISECONDS);
                    Body body = new Body(); bodies.add(body); r.body().subscribe(body);
                    if (cancelled || stopping) { body.close(); check(); }
                    String encoding = r.headers().firstValue("Content-Encoding").orElse("identity");
                    if (!encoding.equalsIgnoreCase("identity")) { body.close(); throw new ProtocolException("Encoded body rejected"); }
                    return new Response(r.statusCode(), r.headers(), body);
                } catch (TimeoutException ignored) { }
            }
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new InterruptedIOException("Interrupted"); }
        catch (ExecutionException | CancellationException e) { throw new IOException("HTTP request failed", e); }
        finally { requests.remove(f); if (!f.isDone()) f.cancel(true); }
    }

    private static long length(Response r) throws IOException {
        String value = r.headers.firstValue("Content-Length").orElse("");
        if (value.isEmpty()) return -1;
        try { long n = Long.parseLong(value); if (n < 0) throw new NumberFormatException(); return n; }
        catch (NumberFormatException e) { throw new ProtocolException("Invalid Content-Length"); }
    }
    private static void validateLength(Response r, long expected) throws IOException {
        long n = length(r); if (n >= 0 && n != expected) throw new ProtocolException("Content-Length mismatch");
    }
    private static String validator(Response r) {
        String etag = r.headers.firstValue("ETag").orElse("").trim();
        if (etag.startsWith("\"") && etag.endsWith("\"")) return etag;
        return r.headers.firstValue("Last-Modified").orElse("").trim();
    }
    private static long[] contentRange(Response r) throws IOException {
        Matcher m = RANGE.matcher(r.headers.firstValue("Content-Range").orElse(""));
        if (!m.matches()) throw new ProtocolException("Invalid Content-Range");
        try {
            long[] result = {Long.parseLong(m.group(1)), Long.parseLong(m.group(2)), Long.parseLong(m.group(3))};
            if (result[1] < result[0] || result[1] >= result[2]) throw new NumberFormatException();
            return result;
        } catch (NumberFormatException e) { throw new ProtocolException("Invalid Content-Range bounds"); }
    }
    private void throttle(int bytes) throws IOException {
        if (rate == 0) return;
        long wait;
        synchronized (gate) {
            check(); long now = System.nanoTime();
            nextPermit = Math.max(now, nextPermit) + (long)(bytes * 1_000_000_000.0 / rate);
            wait = nextPermit - now;
        }
        long end = System.nanoTime() + wait;
        while ((wait = end - System.nanoTime()) > 0) { check(); pause(Math.max(1, Math.min(100, TimeUnit.NANOSECONDS.toMillis(wait)))); }
    }
    private void pause(long millis) throws IOException {
        synchronized (gate) { check(); try { gate.wait(millis); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new InterruptedIOException("Interrupted"); } check(); }
    }
    private void check() throws IOException {
        if (cancelled || stopping || Thread.currentThread().isInterrupted()) throw new InterruptedIOException(cancelled ? "Cancelled" : "Stopped");
    }
    private void stopIO() {
        stopping = true;
        synchronized (gate) { gate.notifyAll(); }
        for (CompletableFuture<?> f : requests) f.cancel(true);
        for (Body body : bodies) body.close();
        // Keep queued tasks runnable: cancelling a Future is not proof of worker termination.
    }
    private static void await(ExecutorService service) {
        boolean interrupted = false;
        for (;;) try { if (service.awaitTermination(100, TimeUnit.MILLISECONDS)) break; }
        catch (InterruptedException e) { interrupted = true; }
        if (interrupted) Thread.currentThread().interrupt();
    }
    private static ThreadFactory factory(String role) {
        return r -> { Thread t = new Thread(r, "segmented-downloader-" + role); t.setDaemon(true); return t; };
    }
    private record Source(long size, String validator, boolean ranges) { }
    private static final class ProtocolException extends IOException { ProtocolException(String message) { super(message); } }
    private final class Response implements AutoCloseable {
        final int code; final HttpHeaders headers; final Body body;
        Response(int code, HttpHeaders headers, Body body) { this.code = code; this.headers = headers; this.body = body; }
        public void close() { body.close(); }
    }

    /** One outstanding publisher item at a time; no blocking close/read monitor interaction. */
    private final class Body extends InputStream implements Flow.Subscriber<List<ByteBuffer>> {
        private final BlockingQueue<Object> queue = new LinkedBlockingQueue<>(2);
        private final Object end = new Object();
        private volatile Flow.Subscription subscription;
        private volatile boolean closed;
        private Iterator<ByteBuffer> buffers = Collections.emptyIterator();
        private ByteBuffer current = ByteBuffer.allocate(0);
        private boolean demand = true, eof;
        public void onSubscribe(Flow.Subscription s) { subscription = s; if (closed) s.cancel(); else s.request(1); }
        public void onNext(List<ByteBuffer> item) {
            if (closed) return;
            List<ByteBuffer> copy = new ArrayList<>(item.size());
            for (ByteBuffer b : item) { ByteBuffer c = ByteBuffer.allocate(b.remaining()); c.put(b.duplicate()).flip(); copy.add(c); }
            queue.offer(copy);
        }
        public void onError(Throwable error) { queue.offer(error); }
        public void onComplete() { queue.offer(end); }
        @SuppressWarnings("unchecked")
        public int read(byte[] b, int offset, int len) throws IOException {
            Objects.checkFromIndexSize(offset, len, b.length); if (len == 0) return 0;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            for (;;) {
                check(); if (closed) throw new IOException("Body closed");
                if (current.hasRemaining()) { int n = Math.min(len, current.remaining()); current.get(b, offset, n); return n; }
                if (buffers.hasNext()) { current = buffers.next(); continue; }
                if (eof) return -1;
                if (!demand) { demand = true; Flow.Subscription s = subscription; if (s != null) s.request(1); }
                Object item;
                try { item = queue.poll(100, TimeUnit.MILLISECONDS); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new InterruptedIOException("Interrupted body"); }
                if (item == null) {
                    if (System.nanoTime() > deadline) { close(); throw new java.net.SocketTimeoutException("Body idle timeout (30s)"); }
                    continue;
                }
                if (item == end) { eof = true; return -1; }
                if (item instanceof Throwable) throw new IOException("Body transfer failed", (Throwable)item);
                buffers = ((List<ByteBuffer>)item).iterator(); demand = false;
            }
        }
        public int read() throws IOException { byte[] one = new byte[1]; return read(one, 0, 1) < 0 ? -1 : one[0] & 255; }
        public void close() {
            closed = true; Flow.Subscription s = subscription; if (s != null) s.cancel();
            queue.clear(); queue.offer(end); bodies.remove(this);
        }
    }
}
