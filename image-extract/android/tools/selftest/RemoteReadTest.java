package com.fj.imgextract;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Standalone JDK test: compile with RangeClient.java; run with jdk.httpserver. */
public final class RemoteReadTest {
    private static final int SIZE = 256 * 1024;
    private static int passed;

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
    private static byte value(int offset) { return (byte) (offset * 31 + 7); }
    private static void data(byte[] bytes, int offset) {
        for (int i = 0; i < bytes.length; i++) check(bytes[i] == value(offset + i), "body byte " + i);
    }
    private static void pass(String name) { passed++; System.out.println("PASS " + name); }
    private interface IoCall { void run() throws IOException; }
    private static IOException fails(IoCall call) {
        try { call.run(); throw new AssertionError("expected IOException"); }
        catch (IOException expected) { return expected; }
    }

    private static final class Fixture implements AutoCloseable {
        final HttpServer server;
        final AtomicInteger gets = new AtomicInteger();
        final AtomicInteger heads = new AtomicInteger();
        final AtomicInteger badAuth = new AtomicInteger();
        final CountDownLatch released = new CountDownLatch(1);
        final CountDownLatch getStarted = new CountDownLatch(1);
        volatile long headerDelay;
        volatile boolean slowFirstOnly;
        volatile String contentRange;
        volatile boolean missingRange;
        volatile boolean slow;
        volatile boolean fallback;
        volatile boolean shortFirst;
        volatile boolean chunked;
        volatile int responseCode = 206;
        volatile String expectedCookie;
        volatile String expectedReferer;
        Fixture() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(Executors.newCachedThreadPool(r -> {
                Thread t = new Thread(r, "remote-read-test-http"); t.setDaemon(true); return t;
            }));
            server.createContext("/disk", exchange -> {
                try { serve(exchange); }
                catch (IOException ignored) { }
                finally { exchange.close(); }
            });
            server.start();
        }
        String url() { return "http://127.0.0.1:" + server.getAddress().getPort() + "/disk"; }
        void serve(HttpExchange x) throws IOException {
            if ((expectedCookie != null && !expectedCookie.equals(x.getRequestHeaders().getFirst("Cookie")))
                    || (expectedReferer != null && !expectedReferer.equals(x.getRequestHeaders().getFirst("Referer")))) {
                badAuth.incrementAndGet(); x.sendResponseHeaders(403, -1); return;
            }
            if ("HEAD".equals(x.getRequestMethod())) {
                heads.incrementAndGet();
                if (fallback) x.sendResponseHeaders(405, -1);
                else {
                    x.getResponseHeaders().set("Content-Length", Integer.toString(SIZE));
                    x.getResponseHeaders().set("Accept-Ranges", "bytes");
                    x.sendResponseHeaders(200, -1);
                }
                return;
            }
            int request = gets.incrementAndGet();
            getStarted.countDown();
            if (headerDelay > 0) {
                try { Thread.sleep(headerDelay); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
            }
            String range = x.getRequestHeaders().getFirst("Range");
            check(range != null && range.startsWith("bytes="), "Range request header");
            String[] ends = range.substring(6).split("-");
            int start = Integer.parseInt(ends[0]), end = Integer.parseInt(ends[1]);
            if (!missingRange) x.getResponseHeaders().set("Content-Range", contentRange != null
                    ? contentRange : "bytes " + start + "-" + end + "/" + SIZE);
            int count = end - start + 1;
            x.sendResponseHeaders(responseCode, chunked ? 0 : count);
            OutputStream out = x.getResponseBody();
            if (slow && (!slowFirstOnly || request == 1)) {
                out.write(value(start)); out.flush();
                try { released.await(60, TimeUnit.SECONDS); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
                start++;
            }
            if (shortFirst && request == 1) {
                out.write(value(start)); out.flush(); return;
            }
            byte[] block = new byte[4096];
            while (start <= end) {
                int n = Math.min(block.length, end - start + 1);
                for (int i = 0; i < n; i++) block[i] = value(start + i);
                out.write(block, 0, n); start += n;
            }
            out.close();
        }
        @Override public void close() { released.countDown(); server.stop(0); }
    }

    private static Thread reader(RangeClient.RemoteDisk disk, AtomicReference<Throwable> failure) {
        Thread thread = new Thread(() -> {
            try { data(disk.read(0, SIZE), 0); }
            catch (Throwable e) { failure.set(e); }
        }, "remote-read-test-reader");
        thread.setDaemon(true); thread.start(); return thread;
    }

    private static void progressBeforeCompletion() throws Exception {
        try (Fixture f = new Fixture()) {
            f.slow = true;
            RangeClient.RemoteDisk disk = new RangeClient.RemoteDisk(f.url());
            CountDownLatch progress = new CountDownLatch(1);
            List<Long> events = Collections.synchronizedList(new ArrayList<Long>());
            disk.setReadObserver((offset, received, requested) -> {
                check(offset == 0 && requested == SIZE, "observer request coordinates");
                events.add(received);
                if (received > 0 && received < requested) progress.countDown();
            });
            AtomicReference<Throwable> failure = new AtomicReference<Throwable>();
            Thread read = reader(disk, failure);
            check(progress.await(3, TimeUnit.SECONDS), "progress before complete body");
            check(read.isAlive(), "read remains active while server stalls");
            try { disk.resetCancellation(); throw new AssertionError("active reset accepted"); }
            catch (IllegalStateException expected) { }
            // Exercise repeated socket polling without treating a slow body as a failed attempt.
            Thread.sleep(1400);
            f.released.countDown(); read.join(4000);
            check(!read.isAlive() && failure.get() == null, "slow read completed: " + failure.get());
            check(events.get(0) == 0 && events.get(events.size() - 1) == SIZE, "first/final progress");
            long previous = 0;
            for (long next : events) {
                check(next >= previous && next - previous <= 65536, "bounded progress step"); previous = next;
            }
            check(f.gets.get() == 1, "slow body retained same response");
        }
        pass("progress before completion, <=64KiB steps, first/final callbacks, slow body");
    }

    private static void cancelBlockedRead() throws Exception {
        try (Fixture f = new Fixture()) {
            f.slow = true;
            RangeClient.RemoteDisk disk = new RangeClient.RemoteDisk(f.url());
            CountDownLatch progress = new CountDownLatch(1);
            disk.setReadObserver((offset, received, requested) -> { if (received > 0) progress.countDown(); });
            AtomicReference<Throwable> failure = new AtomicReference<Throwable>();
            Thread read = reader(disk, failure);
            check(progress.await(3, TimeUnit.SECONDS), "cancel read started");
            long start = System.nanoTime(); disk.cancel();
            long callMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            check(callMs < 300, "cancel call should return quickly: " + callMs);
            read.join(3000);
            long exitMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            check(!read.isAlive() && failure.get() instanceof IOException, "cancel exits blocked read");
            check(f.gets.get() == 1, "cancel never retries");
            fails(() -> disk.read(0, 1));
            fails(() -> disk.read(0, 0));
            check(f.gets.get() == 1, "cancel remains set for subsequent calls");
            f.slow = false; f.released.countDown();
            disk.resetCancellation(); disk.setReadObserver(null);
            data(disk.read(17, 123), 17);
            check(f.gets.get() == 2, "idle reset permits next request");
            System.out.println("  cancel call=" + callMs + "ms; blocked read exit=" + exitMs + "ms");
        }
        pass("cancel blocks retries, releases hung read, remains set, reset only when idle");
    }

    private static void observerFailure() throws Exception {
        for (boolean initial : new boolean[]{true, false}) {
            try (Fixture f = new Fixture()) {
                RangeClient.RemoteDisk disk = new RangeClient.RemoteDisk(f.url());
                IOException marker = new IOException("observer cancellation marker");
                disk.setReadObserver((offset, received, requested) -> {
                    if (initial || received > 0) throw marker;
                });
                check(fails(() -> disk.read(0, SIZE)) == marker, "original observer exception returned");
                check(f.gets.get() == 1, "observer exception never retries");
                disk.setReadObserver(null); data(disk.read(2, 100), 2);
            }
        }
        pass("initial/body observer IOException preserved without retry; resources reusable");
    }

    private static void authAndFallback() throws Exception {
        for (boolean fallback : new boolean[]{false, true}) {
            try (Fixture f = new Fixture()) {
                f.expectedCookie = "session=remote-test; token=abc";
                f.expectedReferer = "https://example.test/download";
                f.fallback = fallback;
                RangeClient.RemoteDisk disk = new RangeClient.RemoteDisk(f.url(), f.expectedCookie, f.expectedReferer);
                check(disk.size() == SIZE, "probe total size");
                data(disk.read(41, 67), 41); data(disk.read(103, 120L), 103);
                check(f.badAuth.get() == 0, "cookie/referer retained for every request");
                check(f.gets.get() == (fallback ? 3 : 2), "all requests authenticated");
            }
        }
        pass("cookie/referer retained in HEAD, fallback probe, subsequent reads");
    }

    private static void invalidRanges() throws Exception {
        String[] invalid = { null, "bytes 1-9/262144", "bytes 0-8/262144", "bytes 0-9/9",
                "bytes 0-9/262145", "items 0-9/262144", "bytes 0-9/262144 junk",
                "bytes 0-9/9223372036854775808", "bytes 9-0/262144", "bytes 0-9/-1" };
        for (String header : invalid) {
            try (Fixture f = new Fixture()) {
                f.contentRange = header; f.missingRange = header == null;
                RangeClient.RemoteDisk disk = new RangeClient.RemoteDisk(f.url());
                IOException failure = fails(() -> disk.read(0, 10));
                check(failure.getMessage().contains("Content-Range"), "range error identified");
                check(f.gets.get() == 1, "invalid range rejected without retry: " + header);
            }
        }
        try (Fixture f = new Fixture()) {
            f.contentRange = "bytes 0-9/*";
            RangeClient.RemoteDisk disk = new RangeClient.RemoteDisk(f.url());
            data(disk.read(0, 10), 0);
        }
        pass("strict Content-Range syntax, start/end/total, missing and overflow rejection");
    }

    private static void interruptBlockedRead() throws Exception {
        try (Fixture f = new Fixture()) {
            f.slow = true;
            RangeClient.RemoteDisk disk = new RangeClient.RemoteDisk(f.url());
            CountDownLatch progress = new CountDownLatch(1);
            disk.setReadObserver((offset, received, requested) -> { if (received > 0) progress.countDown(); });
            AtomicReference<Throwable> failure = new AtomicReference<Throwable>();
            Thread read = reader(disk, failure);
            check(progress.await(3, TimeUnit.SECONDS), "interrupt read started");
            read.interrupt(); read.join(3000);
            check(!read.isAlive() && failure.get() instanceof IOException, "interrupt exits blocked read");
            check(read.isInterrupted(), "interrupt status retained");
            check(f.gets.get() == 1, "interrupted read never retries");
        }
        pass("thread interruption terminates blocked read and never retries");
    }

    private static void chunkedAndBounds() throws Exception {
        try (Fixture f = new Fixture()) {
            f.chunked = true;
            RangeClient.RemoteDisk disk = new RangeClient.RemoteDisk(f.url());
            data(disk.read(4, 130000), 4);
            data(disk.read(SIZE - 3, Integer.MAX_VALUE), SIZE - 3);
            check(disk.read(Long.MAX_VALUE, 100).length == 0, "offset overflow avoided");
            fails(() -> disk.read(0, -4294967295L));
        }
        pass("chunked response, EOF clamping, overflow and negative long lengths");
    }

    private static void slowHeadersAndChunks() throws Exception {
        try (Fixture f = new Fixture()) {
            f.headerDelay = 1400;
            RangeClient.RemoteDisk disk = new RangeClient.RemoteDisk(f.url());
            data(disk.read(5, 100), 5);
            check(f.gets.get() == 1, "slow headers stay on one request");
        }
        try (Fixture f = new Fixture()) {
            f.chunked = true; f.slow = true;
            RangeClient.RemoteDisk disk = new RangeClient.RemoteDisk(f.url());
            CountDownLatch progress = new CountDownLatch(1);
            disk.setReadObserver((offset, received, requested) -> { if (received > 0) progress.countDown(); });
            AtomicReference<Throwable> failure = new AtomicReference<Throwable>();
            Thread read = reader(disk, failure);
            check(progress.await(3, TimeUnit.SECONDS), "chunked progress before completion");
            Thread.sleep(1400); f.released.countDown(); read.join(4000);
            check(!read.isAlive() && failure.get() == null, "slow chunked body: " + failure.get());
            check(f.gets.get() == 1, "slow chunk does not poison/retry the response");
        }
        pass("slow response headers and slow chunked body preserve long timeout compatibility");
    }

    private static void cancelWhileHeadersPending() throws Exception {
        try (Fixture f = new Fixture()) {
            f.headerDelay = 10000;
            RangeClient.RemoteDisk disk = new RangeClient.RemoteDisk(f.url());
            AtomicReference<Throwable> failure = new AtomicReference<Throwable>();
            Thread read = reader(disk, failure);
            check(f.getStarted.await(3, TimeUnit.SECONDS), "request awaiting headers");
            long start = System.nanoTime(); disk.cancel(); read.join(3000);
            check(!read.isAlive() && failure.get() instanceof IOException, "header wait cancelled");
            check(f.gets.get() == 1, "cancelled headers never retried");
            check(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 3000, "header cancellation bounded");
        }
        pass("cancel pending response headers via request future without retry");
    }

    private static void bodyIdleTimeout() throws Exception {
        try (Fixture f = new Fixture()) {
            f.slow = true; f.slowFirstOnly = true;
            RangeClient.RemoteDisk disk = new RangeClient.RemoteDisk(f.url());
            long start = System.nanoTime();
            data(disk.read(0, 100), 0);
            long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            check(elapsed >= 29000 && elapsed < 40000, "30-second body idle timeout: " + elapsed);
            check(f.gets.get() == 2, "idle timeout closes first response then retries once");
            System.out.println("  30-second idle timeout and retry=" + elapsed + "ms");
        }
        pass("desktop body retains 30-second no-progress timeout and closes before retry");
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && "legacy".equals(args[0])) {
            progressBeforeCompletion(); observerFailure(); authAndFallback(); invalidRanges();
            chunkedAndBounds(); slowHeadersAndChunks();
            System.out.println("RemoteReadTest legacy: " + passed + " groups passed");
            return;
        }
        progressBeforeCompletion();
        cancelBlockedRead();
        observerFailure();
        authAndFallback();
        invalidRanges();
        interruptBlockedRead();
        chunkedAndBounds();
        slowHeadersAndChunks();
        cancelWhileHeadersPending();
        bodyIdleTimeout();
        System.out.println("RemoteReadTest: " + passed + " groups passed");
    }
}
