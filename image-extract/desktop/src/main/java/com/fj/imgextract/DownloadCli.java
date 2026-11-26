package com.fj.imgextract;

import java.io.File;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Isolated CLI download mode; --out means a file in this mode. */
final class DownloadCli {
    static int run(String[] args) {
        if (args.length < 2 || !"--download".equals(args[0])) {
            System.err.println("用法: ImgExtract --download <HTTP(S)直链> --out <文件> [--connections 4] [--limit-kib 0] [--sha256 HASH]");
            return 2;
        }
        SegmentedDownloader.Options options = new SegmentedDownloader.Options();
        String source = args[1], output = null;
        try {
            for (int i = 2; i < args.length; i++) {
                String key = args[i];
                if (i + 1 >= args.length) throw new IllegalArgumentException("参数缺少值: " + key);
                String value = args[++i];
                switch (key) {
                    case "--out": case "-o": output = value; break;
                    case "--connections": options.connections = Integer.parseInt(value); break;
                    case "--limit-kib": options.bytesPerSecond = Math.multiplyExact(Long.parseLong(value), 1024L); break;
                    case "--sha256": options.expectedSha256 = value; break;
                    case "--referer": options.referer = value; break;
                    case "--cookie": options.cookie = value; break;
                    default: throw new IllegalArgumentException("未知下载参数: " + key);
                }
            }
            if (options.connections < 1 || options.connections > 8 || options.bytesPerSecond < 0)
                throw new IllegalArgumentException("连接数范围 1–8，限速需为非负整数");
            if (source.startsWith("--") || output == null || output.trim().isEmpty())
                throw new IllegalArgumentException("请填写直链和 --out 目标文件");
            final File target = new File(output).getAbsoluteFile();
            if (target.exists()) throw new IllegalArgumentException("目标文件已存在，请使用新文件名");
            final long[] last = {0};
            SegmentedDownloader downloader = new SegmentedDownloader(source, target, options,
                    (done, total, speed, state) -> {
                        synchronized (last) {
                            long now = System.nanoTime();
                            if (now - last[0] < 1_000_000_000L && !"completed".equals(state)) return;
                            last[0] = now;
                            System.out.println(state + " " + RangeClient.humanSize(done)
                                    + (total > 0 ? "/" + RangeClient.humanSize(total) : "")
                                    + " " + RangeClient.humanSize(Math.max(0, speed)) + "/s");
                        }
                    });
            CountDownLatch ended = new CountDownLatch(1);
            Thread hook = new Thread(() -> {
                downloader.cancel();
                try { ended.await(5, TimeUnit.SECONDS); }
                catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
            }, "download-cli-stop");
            Runtime.getRuntime().addShutdownHook(hook);
            try { downloader.download(); }
            finally {
                ended.countDown();
                try { Runtime.getRuntime().removeShutdownHook(hook); }
                catch (IllegalStateException ignored) { }
            }
            System.out.println("下载完成: " + target);
            return 0;
        } catch (Exception ex) {
            System.err.println("下载失败: " + ex.getMessage());
            return ex instanceof IllegalArgumentException || ex instanceof ArithmeticException ? 2 : 1;
        }
    }
}
