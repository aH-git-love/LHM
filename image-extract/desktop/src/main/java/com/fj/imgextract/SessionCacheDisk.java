package com.fj.imgextract;

import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

/** Session-scoped cache for the aligned blocks read by desktop TGZ streams. */
final class SessionCacheDisk implements RangeClient.Disk, AutoCloseable {
    static final int BLOCK_SIZE = 4 * 1024 * 1024;
    static final String LIMIT_PROPERTY = "imgextract.tgz.cacheMiB";
    private static final long MIB = 1024L * 1024L;
    private static final long DEFAULT_LIMIT = 512L * MIB;

    private final RangeClient.Disk disk;
    private final File tmpDir;
    private final BooleanSupplier aborted;
    private final long limit;
    private final Map<Long, Path> blocks = new HashMap<>();
    private final Set<Path> ownedFiles = new HashSet<>();
    private Path directory;
    private Thread shutdownHook;
    private long cachedBytes;
    private boolean writesDisabled;
    private boolean closed;

    static long configuredLimit() {
        try {
            String value = System.getProperty(LIMIT_PROPERTY);
            if (value != null) {
                long mib = Long.parseLong(value.trim());
                if (mib >= 0 && mib <= Long.MAX_VALUE / MIB) return mib * MIB;
            }
        } catch (NumberFormatException | SecurityException ignored) { }
        return DEFAULT_LIMIT;
    }

    SessionCacheDisk(RangeClient.Disk disk, File tmpDir, BooleanSupplier aborted, long limit) {
        this.disk = disk;
        this.tmpDir = tmpDir;
        this.aborted = aborted;
        this.limit = Math.max(0, limit);
    }

    @Override public long size() { return disk.size(); }

    @Override public byte[] read(long offset, long length) throws IOException {
        if (length < 0 || length > Integer.MAX_VALUE) throw new IOException("非法单次读取长度: " + length);
        return read(offset, (int) length);
    }

    @Override public byte[] read(long offset, int length) throws IOException {
        checkCancelled();
        long size = size();
        if (offset < 0 || length <= 0 || offset >= size) return disk.read(offset, length);
        int actual = (int) Math.min((long) length, size - offset);
        long blockStart = offset - offset % BLOCK_SIZE;
        int blockLength = (int) Math.min((long) BLOCK_SIZE, size - blockStart);
        int within = (int) (offset - blockStart);
        byte[] cached = readCached(blockStart, blockLength, within, actual);
        checkCancelled();
        if (cached != null) return cached;

        // Preserve the caller's exact range. In particular, small magic reads stay small.
        byte[] data = disk.read(offset, length);
        checkCancelled();
        if (within == 0 && actual == blockLength && data.length == actual) save(blockStart, data);
        checkCancelled();
        return data;
    }

    private void checkCancelled() throws InterruptedIOException {
        if (aborted.getAsBoolean() || Thread.currentThread().isInterrupted())
            throw new InterruptedIOException("已取消");
    }

    private synchronized byte[] readCached(long start, int blockLength, int offset, int length) {
        Path path = blocks.get(start);
        if (path == null) return null;
        try (RandomAccessFile in = new RandomAccessFile(path.toFile(), "r")) {
            if (in.length() != blockLength) throw new IOException("cache block size mismatch");
            in.seek(offset);
            byte[] bytes = new byte[length];
            in.readFully(bytes);
            return bytes;
        } catch (IOException | SecurityException failure) {
            blocks.remove(start);
            writesDisabled = true;
            return null;
        }
    }

    private synchronized void save(long start, byte[] data) throws InterruptedIOException {
        checkCancelled();
        if (closed || writesDisabled || limit == 0 || blocks.containsKey(start)
                || data.length > limit - cachedBytes) return;
        Path file = null;
        try {
            if (directory == null) {
                Thread hook = new Thread(this::close, "tgz-cache-cleanup");
                Runtime.getRuntime().addShutdownHook(hook);
                shutdownHook = hook;
                Path root = Files.createDirectories(tmpDir.toPath());
                directory = Files.createTempDirectory(root, "tgz-session-");
            }
            file = Files.createTempFile(directory, "block-", ".bin");
            ownedFiles.add(file);
            Files.write(file, data);
        } catch (IOException | SecurityException | IllegalStateException failure) {
            writesDisabled = true;
            if (file != null && delete(file)) ownedFiles.remove(file);
            if (directory == null) removeShutdownHook();
            return; // Disk cache is an optimization; write errors fall through to the network result.
        }
        try {
            checkCancelled();
        } catch (InterruptedIOException cancelled) {
            if (delete(file)) ownedFiles.remove(file);
            else writesDisabled = true;
            throw cancelled;
        }
        blocks.put(start, file);
        cachedBytes += data.length;
    }

    @Override public synchronized void close() {
        closed = true;
        blocks.clear();
        ownedFiles.removeIf(SessionCacheDisk::delete);
        if (directory != null && delete(directory)) directory = null;
        if (directory == null) removeShutdownHook();
    }

    private void removeShutdownHook() {
        if (shutdownHook == null) return;
        try { Runtime.getRuntime().removeShutdownHook(shutdownHook); }
        catch (SecurityException | IllegalStateException ignored) { }
        shutdownHook = null;
    }

    private static boolean delete(Path path) {
        try {
            Files.deleteIfExists(path);
            return true;
        } catch (IOException | SecurityException ignored) {
            return false;
        }
    }
}
