package com.fj.imgextract;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Reads actual local archive backing files from independent CPU workers. */
public final class FileDiskConcurrencyTest {
    public static void main(String[] args) throws Exception {
        Path path = Files.createTempFile("filedisk-parallel-", ".bin");
        byte[] expected = new byte[16 * 1024 * 1024]; new Random(115).nextBytes(expected);
        Files.write(path, expected);
        ExecutorService workers = Executors.newFixedThreadPool(8);
        try (RangeClient.FileDisk disk = new RangeClient.FileDisk(path.toString())) {
            CyclicBarrier start = new CyclicBarrier(8);
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                final int seed = i;
                futures.add(workers.submit(() -> {
                    start.await(); Random random = new Random(seed);
                    for (int n = 0; n < 128; n++) {
                        int offset = random.nextInt(expected.length - 65536);
                        byte[] actual = disk.read(offset, 65536);
                        if (actual.length != 65536) throw new AssertionError("short local read");
                        for (int j = 0; j < actual.length; j++)
                            if (actual[j] != expected[offset + j]) throw new AssertionError("shared seek race at " + offset);
                    }
                    return null;
                }));
            }
            for (Future<?> future : futures) future.get(20, TimeUnit.SECONDS);
            if (disk.read(expected.length - 10, 65536).length != 10 || disk.read(expected.length, 1).length != 0)
                throw new AssertionError("EOF handling");
            try { disk.read(-1, 1); throw new AssertionError("negative offset"); }
            catch (java.io.IOException expectedError) { }
            System.out.println("FILEDISKCONCURRENCY: 8 workers, 1024 exact 64KiB random reads, EOF and invalid offset passed");
        } finally {
            workers.shutdownNow(); workers.awaitTermination(3, TimeUnit.SECONDS); Files.deleteIfExists(path);
        }
    }
}
