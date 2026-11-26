package com.fj.imgextract;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/** Bounded extraction workers, deterministic output planning and one replay per gzip tar.
 * Listener calls are serialized, run on worker threads, and must marshal GUI updates themselves.
 * A return guarantees that every worker has exited, including after cancellation.
 */
public final class ExtractionEngine {
    private ExtractionEngine() { }

    public interface Listener {
        void completed(DesktopCore.Entry entry, File output, Exception error,
                       long millis, int completed, int total);
    }

    public static final class Result {
        public int succeeded;
        public int failed;
        public boolean cancelled;
    }

    private static int memoryThreads() {
        return (int) Math.max(1, Math.min(16, Runtime.getRuntime().maxMemory() / (256L << 20)));
    }

    public static int defaultThreads() {
        return Math.max(1, Math.min(memoryThreads(),
                Math.min(4, Runtime.getRuntime().availableProcessors() - 1)));
    }

    public static Result extract(DesktopCore core, List<DesktopCore.Entry> entries, File dir,
                                 boolean keepLocalPaths, int threads, BooleanSupplier cancelled,
                                 Listener listener) throws IOException {
        if (threads < 0 || threads > 16) throw new IOException("线程数应为 0（自动）或 1..16");
        Objects.requireNonNull(entries, "entries");
        Objects.requireNonNull(dir, "dir");
        int workers = threads == 0 ? defaultThreads() : Math.min(threads, memoryThreads());
        if (core == null) workers = 1;
        else if (core.source instanceof RangeClient.RemoteDisk) workers = Math.min(workers, 4);
        State state = new State(core, cancelled, listener);
        if (state.stopping()) return state.result;
        List<Plan> plans = plan(entries, dir, keepLocalPaths, state);
        state.total = plans.size();
        List<List<Plan>> tasks = new ArrayList<>();
        IdentityHashMap<TarGz, List<Plan>> batches = new IdentityHashMap<>();
        List<Plan> serial = new ArrayList<>();
        for (Plan p : plans) {
            if (p.entry.batchArchive != null && p.entry.batchEntry != null) {
                List<Plan> group = batches.get(p.entry.batchArchive);
                if (group == null) {
                    group = new ArrayList<>();
                    batches.put(p.entry.batchArchive, group);
                    tasks.add(group);
                }
                group.add(p);
            } else if (parallelSafe(p.entry)) tasks.add(Collections.singletonList(p));
            else serial.add(p);
        }
        if (!serial.isEmpty()) tasks.add(serial);
        if (tasks.isEmpty() || state.stopping()) return state.result;
        workers = Math.min(workers, tasks.size());
        AtomicInteger cursor = new AtomicInteger();
        CountDownLatch done = new CountDownLatch(workers);
        Thread[] running = new Thread[workers];
        for (int n = 0; n < workers; n++) {
            running[n] = new Thread(() -> {
                try {
                    while (!state.stopping()) {
                        int next = cursor.getAndIncrement();
                        if (next >= tasks.size()) break;
                        List<Plan> task = tasks.get(next);
                        if (task.get(0).entry.batchArchive != null) batch(task, state);
                        else for (Plan p : task) {
                            if (state.stopping()) break;
                            single(p, state);
                        }
                    }
                } catch (Throwable error) {
                    state.fatal = error;
                    state.stop();
                } finally { done.countDown(); }
            }, "imgextract-worker-" + (n + 1));
            running[n].start();
        }
        boolean interrupted = false;
        try {
            while (done.getCount() > 0) {
                if (state.stopping() && (core == null || core.source == null))
                    for (Thread t : running) t.interrupt();
                try { done.await(40, TimeUnit.MILLISECONDS); }
                catch (InterruptedException ex) {
                    interrupted = true;
                    state.stop();
                    if (core == null || core.source == null)
                        for (Thread t : running) t.interrupt();
                }
            }
            // CountDownLatch reaches zero just before Thread.run returns; join the actual threads.
            for (Thread t : running) {
                for (;;) {
                    try { t.join(); break; }
                    catch (InterruptedException ex) { interrupted = true; state.stop(); }
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
        if (state.fatal != null) throw new IOException("提取工作线程异常结束，请减少线程数后重试", state.fatal);
        return state.result;
    }

    private static boolean parallelSafe(DesktopCore.Entry e) {
        return "zip".equals(e.group) || "payload".equals(e.group) || "super".equals(e.group)
                || ("tar".equals(e.group) && e.batchArchive == null);
    }

    private static final class Plan {
        final DesktopCore.Entry entry;
        final File output;
        final Exception error;
        Plan(DesktopCore.Entry entry, File output, Exception error) {
            this.entry = entry; this.output = output; this.error = error;
        }
    }

    private static String key(File f) throws IOException {
        return f.getCanonicalFile().toPath().normalize().toString().toLowerCase(Locale.ROOT);
    }

    private static File suffix(File file, int number) {
        String name = file.getName();
        int dot = name.lastIndexOf('.');
        if (dot <= 0) dot = name.length();
        return new File(file.getParentFile(), name.substring(0, dot) + "_" + number + name.substring(dot));
    }

    private static List<Plan> plan(List<DesktopCore.Entry> entries, File dir, boolean localPaths, State state)
            throws IOException {
        File root = dir.getCanonicalFile();
        Set<DesktopCore.Entry> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Set<String> files = new HashSet<>();
        Set<String> directories = new HashSet<>();
        Set<String> loadedParents = new HashSet<>();
        Map<String, Integer> nextSuffix = new HashMap<>();
        List<Plan> plans = new ArrayList<>();
        for (DesktopCore.Entry e : entries) {
            if (state.stopping()) break;
            if (e == null || e.dir || !seen.add(e)) continue;
            File output = root;
            try {
                File proposed = localPaths && LocalScan.GROUP.equals(e.group)
                        ? LocalScan.safeTarget(root, e.name) : new File(root, e.baseName());
                Path relative = root.toPath().relativize(proposed.getAbsoluteFile().toPath().normalize());
                File parent = root;
                for (int i = 0; i + 1 < relative.getNameCount(); i++) {
                    File folder = new File(parent, relative.getName(i).toString());
                    loadExisting(parent, files, directories, loadedParents);
                    File original = folder;
                    int n = 2;
                    while (files.contains(key(folder))) folder = suffix(original, n++);
                    directories.add(key(folder));
                    parent = folder;
                }
                loadExisting(parent, files, directories, loadedParents);
                output = new File(parent, proposed.getName());
                File original = output;
                int n = 2;
                while (files.contains(key(output)) || directories.contains(key(output)) || output.exists())
                    output = suffix(original, n++);
                if (!output.getCanonicalFile().toPath().startsWith(root.toPath()))
                    throw new IOException("输出路径超出目标目录: " + e.name);
                files.add(key(output));
                plans.add(new Plan(e, output, null));
            } catch (IOException ex) { plans.add(new Plan(e, output, ex)); }
        }
        return plans;
    }

    private static void loadExisting(File parent, Set<String> files, Set<String> dirs,
                                     Set<String> loaded) throws IOException {
        if (!loaded.add(key(parent))) return;
        File[] siblings = parent.listFiles();
        if (siblings != null) for (File f : siblings) {
            if (f.isDirectory()) dirs.add(key(f)); else files.add(key(f));
        }
    }

    private static final class State {
        final DesktopCore core;
        final BooleanSupplier cancel;
        final Listener listener;
        final Result result = new Result();
        volatile boolean stopped;
        volatile Throwable fatal;
        int total;
        State(DesktopCore core, BooleanSupplier cancel, Listener listener) {
            this.core = core; this.cancel = cancel; this.listener = listener;
        }
        void stop() {
            stopped = true;
            result.cancelled = true;
            if (core != null) core.cancel();
        }
        boolean stopping() {
            if (stopped || (core != null && core.aborted) || Thread.currentThread().isInterrupted()
                    || (cancel != null && cancel.getAsBoolean())) stop();
            return stopped;
        }
        void check() throws IOException {
            if (stopping()) throw new InterruptedIOException("已取消");
        }
        synchronized void report(Plan p, Exception error, long start) {
            if (error == null) result.succeeded++; else result.failed++;
            if (listener != null) {
                try { listener.completed(p.entry, p.output, error,
                        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start),
                        result.succeeded + result.failed, total); }
                catch (Exception ignored) { /* A UI callback never changes an extraction result. */ }
            }
        }
    }

    private static void single(Plan p, State state) {
        long start = System.nanoTime();
        Path stage = null;
        Exception error = null;
        try {
            state.check();
            if (p.error != null) throw p.error;
            stage = DesktopCore.Entry.createStage(p.output);
            p.entry.writeStage(stage);
            state.check();
            DesktopCore.Entry.commitStage(stage, p.output, false);
        } catch (Exception ex) { error = ex; }
        finally {
            if (stage != null) try { Files.deleteIfExists(stage); }
            catch (IOException ex) { if (error == null) error = ex; }
        }
        state.report(p, error, start);
    }

    /** Lazily opened, at most one gzip target descriptor stays open at a time. */
    private static final class BatchOutput extends OutputStream {
        final Path stage;
        final State state;
        OutputStream out;
        boolean closed;
        BatchOutput(Path stage, State state) { this.stage = stage; this.state = state; }
        private void open() throws IOException {
            state.check();
            if (closed) throw new IOException("暂存输出已结束");
            if (out == null) out = Files.newOutputStream(stage);
        }
        @Override public void write(int b) throws IOException { open(); out.write(b); }
        @Override public void write(byte[] b, int off, int len) throws IOException {
            while (len > 0) {
                open();
                int count = Math.min(1 << 16, len);
                out.write(b, off, count);
                off += count; len -= count;
            }
        }
        @Override public void flush() throws IOException { close(); }
        @Override public void close() throws IOException {
            if (!closed) {
                closed = true;
                if (out != null) out.close();
            }
        }
    }

    private static void batch(List<Plan> plans, State state) {
        long start = System.nanoTime();
        Map<TarGz.Entry, OutputStream> targets = new LinkedHashMap<>();
        List<Path> stages = new ArrayList<>();
        Exception error = null;
        int committed = 0;
        try {
            for (Plan p : plans) {
                state.check();
                if (p.error != null) throw p.error;
                Path stage = DesktopCore.Entry.createStage(p.output);
                stages.add(stage);
                targets.put(p.entry.batchEntry, new BatchOutput(stage, state));
            }
            plans.get(0).entry.batchArchive.extractMany(targets);
            for (OutputStream out : targets.values()) out.close();
            for (int i = 0; i < plans.size(); i++) plans.get(i).entry.validateStage(stages.get(i));
            for (int i = 0; i < plans.size(); i++) {
                state.check();
                DesktopCore.Entry.commitStage(stages.get(i), plans.get(i).output, false);
                committed++;
                state.report(plans.get(i), null, start);
            }
        } catch (Exception ex) { error = ex; }
        finally {
            for (OutputStream out : targets.values()) try { out.close(); }
            catch (IOException ex) { if (error == null) error = ex; }
            for (Path stage : stages) try { Files.deleteIfExists(stage); }
            catch (IOException ex) { if (error == null) error = ex; }
        }
        for (int i = committed; i < plans.size(); i++)
            state.report(plans.get(i), error == null ? new IOException("提取未完成") : error, start);
    }
}
