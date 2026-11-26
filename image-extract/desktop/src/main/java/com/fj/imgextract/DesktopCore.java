package com.fj.imgextract;

import java.io.File;
import java.util.Locale;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 桌面端共享内核: 把一个镜像源 (直链或本地文件) 展开成可提取条目清单。
 * Android 端和桌面端走同一套 LpMetadata / OtaPayload / TarGz / ZipArchive / SparseImage。
 */
public class DesktopCore implements AutoCloseable {

    /** 一条可提取条目。 */
    public static class Entry {
        public final String name;      // 显示名 (含容器前缀)
        public final String group;     // payload / super / zip / tar / 7z / disk
        public final long size;
        public final boolean dir;
        public final String note;      // fs 类型 / ops 数 / extent 说明
        private final Writer writer;
        // Populated only for gzip tar entries; the extraction engine replays each archive once.
        TarGz batchArchive;
        TarGz.Entry batchEntry;
        public int index = -1;

        public interface Writer {
            void writeTo(File out) throws Exception;
        }

        Entry(String name, String group, long size, boolean dir, String note, Writer w) {
            this.name = name;
            this.group = group;
            this.size = size;
            this.dir = dir;
            this.note = note == null ? "" : note;
            this.writer = w;
        }

        static java.nio.file.Path createStage(File target) throws IOException {
            java.nio.file.Path parent = target.getAbsoluteFile().toPath().getParent();
            java.nio.file.Files.createDirectories(parent);
            return java.nio.file.Files.createTempFile(parent, ".imgextract-", ".part");
        }

        void writeStage(java.nio.file.Path temporary) throws Exception {
            writer.writeTo(temporary.toFile());
            validateStage(temporary);
        }

        void validateStage(java.nio.file.Path temporary) throws IOException {
            long actual = java.nio.file.Files.size(temporary);
            if (size >= 0 && actual != size)
                throw new IOException("提取长度不符: 期望 " + size + "，实际 " + actual);
        }

        static void commitStage(java.nio.file.Path temporary, File target, boolean replace) throws IOException {
            if (!replace && java.nio.file.Files.exists(target.toPath()))
                throw new IOException("目标文件已存在: " + target.getName());
            try {
                if (replace) java.nio.file.Files.move(temporary, target.toPath(),
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                else java.nio.file.Files.move(temporary, target.toPath(),
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException ex) {
                if (replace) java.nio.file.Files.move(temporary, target.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                else java.nio.file.Files.move(temporary, target.toPath());
            }
        }

        public void extractTo(File out) throws Exception {
            File target = out.getAbsoluteFile();
            java.nio.file.Path temporary = createStage(target);
            try {
                writeStage(temporary);
                commitStage(temporary, target, true);
            } finally {
                java.nio.file.Files.deleteIfExists(temporary);
            }
        }

        /**
         * 落盘用的安全文件名。
         *
         * 镜像里的条目名是外部数据，可能是 "../../x"、"a\\b"、".."、"CON" 这类，
         * 直接 new File(dir, name) 在 Windows 上会被反斜杠拆成子路径（Zip Slip），
         * 也可能是 "." / ".." 指到父目录。这里统一收口：
         *   - 同时按 '/' 和 '\\' 取最后一段
         *   - 去掉控制字符 / 冒号等 Windows 不认的字符
         *   - "." ".." 空名 一律变 file
         *   - 结尾的点或空格补下划线（Windows 会自动吃掉）
         *   - 超长（>120 字符）截断但保留扩展名
         */
        private static final java.util.Set<String> WIN_RESERVED =
                new java.util.HashSet<>(java.util.Arrays.asList(
                        "CON", "PRN", "AUX", "NUL",
                        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
                        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9"));

        public String baseName() {
            int i = name.lastIndexOf('/');
            int j = name.lastIndexOf('\\');
            int k = Math.max(i, j);
            String b = k < 0 ? name : name.substring(k + 1);

            StringBuilder sb = new StringBuilder(b.length());
            for (int p = 0; p < b.length(); p++) {
                char c = b.charAt(p);
                if (c < 0x20 || c == 0x7F) continue;              // 控制字符
                if (c == ':' || c == '*' || c == '?' || c == '"'
                        || c == '<' || c == '>' || c == '|') continue;  // Windows 非法
                sb.append(c);
            }
            b = sb.toString().trim();

            if (b.isEmpty() || ".".equals(b) || "..".equals(b)) b = "file";
            if (WIN_RESERVED.contains(b.toUpperCase(Locale.ROOT))) b = "_" + b;
            if (b.endsWith(".") || b.endsWith(" ")) b = b + "_";
            if (b.length() > 120) {
                int dot = b.lastIndexOf('.');
                if (dot > 0 && b.length() - dot <= 16) {
                    b = b.substring(0, 120 - (b.length() - dot)) + b.substring(dot);
                } else {
                    b = b.substring(0, 120);
                }
            }
            return b;
        }
    }

    public interface Log {
        void log(String s);
        /** 进度上报：pct 0..100，note 是阶段说明。默认空实现，老调用方不用改。 */
        default void progress(int pct, String note) { }
        /** 边扫边出的条目（gzip 大包不必等全量扫完）。默认空实现。 */
        default void onEntry(DesktopCore.Entry e) { }
    }

    public final List<Entry> entries = new ArrayList<>();
    /** 可做文件级浏览的单元: 分区表分区 / LP 动态分区 / VHD / 整个镜像。 */
    public final List<FsBrowser.Unit> units = new ArrayList<>();
    /** 当前内容视图 (sparse 解包后; 供 LP 分区切片用)。 */
    public RangeClient.Disk viewDisk;
    public String kind = "";
    public volatile RangeClient.Disk source;
    public String sourceLabel = "";
    private volatile Log log;
    private final File tmpDir;
    /** 外部取消标记：gzip 长扫描时靠它中断。 */
    public volatile boolean aborted = false;
    /** 当前阶段的进度标签（扫描 / 提取某个文件）。 */
    public volatile String phaseLabel = "";

    /** 提取阶段换成另一个 Log，让进度回到提取 worker 而不是已结束的解析 worker。 */
    public void setLog(Log l) { if (l != null) this.log = l; }

    private volatile boolean gzipStream;
    private volatile SessionCacheDisk cacheDisk;
    private long lastNetworkReport;

    /** 清理当前内核持有的唯一 gzip 缓存目录；重复调用安全。 */
    public synchronized void closeCache() {
        SessionCacheDisk cache = cacheDisk;
        cacheDisk = null;
        if (cache != null) cache.close();
    }

    /** Release local source handles after the owning worker has finished. */
    @Override public synchronized void close() {
        closeCache();
        RangeClient.Disk previous = source;
        source = null;
        if (previous instanceof RangeClient.FileDisk) {
            try { ((RangeClient.FileDisk) previous).close(); }
            catch (IOException ignored) { }
        }
    }

    /** Signal the transport as well as the sequential parser. */
    public void cancel() {
        aborted = true;
        if (source instanceof RangeClient.RemoteDisk)
            ((RangeClient.RemoteDisk) source).cancel();
    }

    /** Called only after the previous worker has fully stopped. */
    public void prepareExtraction() {
        if (source instanceof RangeClient.RemoteDisk)
            ((RangeClient.RemoteDisk) source).resetCancellation();
        aborted = false;
        lastNetworkReport = 0;
    }

    private void observeNetwork(RangeClient.Disk disk) {
        if (!(disk instanceof RangeClient.RemoteDisk)) return;
        ((RangeClient.RemoteDisk) disk).setReadObserver((offset, received, requested) -> {
            if (aborted) throw new IOException("已取消");
            long now = System.nanoTime();
            if (received != requested && now - lastNetworkReport < 200_000_000L) return;
            lastNetworkReport = now;
            int pct;
            String note;
            if (gzipStream && disk.size() > 0) {
                long done = Math.min(disk.size(), offset + received);
                pct = (int) (5 + 90.0 * done / disk.size());
                note = (phaseLabel.isEmpty() ? "扫描 tgz" : phaseLabel) + " "
                        + RangeClient.humanSize(done) + "/" + RangeClient.humanSize(disk.size());
            } else {
                pct = requested > 0 ? (int) (100.0 * received / requested) : 0;
                note = "网络读取（本次请求） " + RangeClient.humanSize(received)
                        + "/" + RangeClient.humanSize(requested);
            }
            log.progress(Math.min(99, pct), note);
        });
    }

    public DesktopCore(Log log, File tmpDir) {
        this.log = log;
        this.tmpDir = tmpDir;
    }

    // ============ 打开 ============
    public static RangeClient.Disk open(String target) throws IOException {
        String t = target.trim();
        if (t.startsWith("http://") || t.startsWith("https://")) return new RangeClient.RemoteDisk(t);
        File f = new File(t);
        if (!f.isFile()) throw new IOException("文件不存在: " + t);
        return new RangeClient.FileDisk(f.getPath());
    }

    // ============ 展开 ============
    public void load(RangeClient.Disk d, String label) throws Exception {
        if (source != d) close();
        else closeCache();
        source = d;
        observeNetwork(d);
        sourceLabel = label;
        gzipStream = false;
        entries.clear();
        log.progress(3, "连接");
        log.log("镜像: " + label + "  " + RangeClient.humanSize(d.size()));
        log.progress(8, "识别");
        byte[] h = d.read(0, 6);
        if (isCrAU(h)) {
            kind = "payload";
            log.log("识别: OTA payload (CrAU)");
            expandPayload(d, "", true);
            return;
        }
        if (isSparse(h)) {
            kind = "sparse";
            log.log("识别: Android Sparse");
            SparseImage sp = new SparseImage(d);
            log.log("  逻辑大小 " + RangeClient.humanSize(sp.size()));
            viewDisk = sp;
            if (isLp(sp)) {
                expandLp(sp, "super/", true);
                collectLpUnits(sp);
            } else if (isErofs(sp)) {
                kind = "erofs";
                units.add(new FsBrowser.Unit("整个镜像", "whole", 0, sp.size(), "erofs", "sparse 内 erofs"));
            } else {
                collectDiskUnits(sp);
            }
            return;
        }
        if (isZip(h)) {
            kind = "zip";
            log.log("识别: ZIP");
            ZipArchive z = new ZipArchive(d);
            expandZip(z, d, "", true);
            return;
        }
        if (tarLike(d, h)) {
            kind = "tar";
            expandTar(d, "", true);
            return;
        }
        if (isLp(d)) {
            kind = "super";
            log.log("识别: LP super (未压缩)");
            viewDisk = d;
            expandLp(d, "super/", true);
            collectLpUnits(d);
            return;
        }
        if (isSevenZ(d)) {
            kind = "7z";
            log.log("识别: 7z");
            expand7z(d, "", true);
            return;
        }
        if (isErofs(d)) {
            kind = "erofs";
            viewDisk = d;
            log.log("识别: erofs (裸分区镜像)");
            units.add(new FsBrowser.Unit("整个镜像", "whole", 0, d.size(), "erofs", ""));
            return;
        }
        // 分区表 / VHD / VHDX / ext4 / fat32 / ntfs 裸镜像
        viewDisk = d;
        String fsProbe = FsBrowser.probe(d, 0);
        if (!"unknown".equals(fsProbe)) {
            kind = fsProbe;
            log.log("识别: " + fsProbe + " 裸镜像");
            units.add(new FsBrowser.Unit("整个镜像", "whole", 0, d.size(), fsProbe, ""));
            return;
        }
        collectDiskUnits(d);
        if (!units.isEmpty()) {
            for (FsBrowser.Unit u : units) {
                if ("partition".equals(u.kind) && (u.fsType == null || u.fsType.isEmpty()
                        || "unknown".equals(u.fsType))) {
                    u.fsType = FsBrowser.probe(d, u.start);
                }
            }
            kind = "disk";
            log.log("识别: 磁盘分区表, 分区 " + units.size() + " 个");
            for (int i = 0; i < units.size(); i++) {
                FsBrowser.Unit u = units.get(i);
                log.log("  [" + i + "] " + u.name + "  " + RangeClient.humanSize(u.size)
                        + "  " + u.fsType + "  " + u.note);
            }
            return;
        }
        // 最后兜底: 整盘当 FS 再试一次
        String t = FsBrowser.probe(d, 0);
        if (!"unknown".equals(t)) {
            kind = t;
            viewDisk = d;
            log.log("识别: " + t + " 裸镜像");
            units.add(new FsBrowser.Unit("整个镜像", "whole", 0, d.size(), t, ""));
            return;
        }
        log.log("识别: 未识别的容器 (前 6 字节 " + hex(h) + ")");
    }

    private void checkExtractionCancelled() throws IOException {
        if (aborted || Thread.currentThread().isInterrupted())
            throw new java.io.InterruptedIOException("已取消");
    }

    private OutputStream extractionOutput(File file) throws IOException {
        OutputStream buffered = new java.io.BufferedOutputStream(new FileOutputStream(file), 1 << 16);
        return new java.io.FilterOutputStream(buffered) {
            @Override public void write(int b) throws IOException {
                checkExtractionCancelled();
                out.write(b);
            }
            @Override public void write(byte[] b, int offset, int length) throws IOException {
                checkExtractionCancelled();
                out.write(b, offset, length);
            }
        };
    }

    private void expandPayload(RangeClient.Disk d, String prefix, boolean showLog) throws Exception {
        final long[] last = {0};
        OtaPayload p = new OtaPayload(d, (done, total) -> {
            checkExtractionCancelled();
            long now = System.nanoTime();
            if (done < total && now - last[0] < 200_000_000L) return;
            last[0] = now;
            int pct = total > 0 ? (int) Math.min(100, 100.0 * done / total) : 0;
            log.progress(pct, (phaseLabel.isEmpty() ? "提取 OTA" : phaseLabel)
                    + " " + RangeClient.humanSize(done) + "/" + RangeClient.humanSize(total));
        });
        if (showLog) log.log("  block_size=" + p.blockSize + ", 分区 " + p.partitions.size()
                + ", blobs " + RangeClient.humanSize(d.size() - p.blobsStart));
        for (OtaPayload.Partition pt : p.partitions) {
            final String n = pt.name;
            entries.add(new Entry(prefix + n + ".img", "payload", pt.size, false,
                    pt.ops.size() + " ops", out -> {
                java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
                try (OutputStream os = new java.security.DigestOutputStream(extractionOutput(out), digest)) {
                    p.extractPartition(n, os);
                }
                checkExtractionCancelled();
                if (pt.newHash != null && pt.newHash.length > 0) {
                    if (pt.newHash.length != 32 || !java.security.MessageDigest.isEqual(pt.newHash, digest.digest()))
                        throw new IOException("OTA 分区 SHA-256 校验失败: " + n);
                    log.log("SHA-256 校验通过: " + n);
                }
            }));

        }
    }

    private void expandLp(RangeClient.Disk view, String prefix, boolean showLog) throws Exception {
        LpMetadata lp = new LpMetadata(view, 0);
        if (showLog) log.log("  动态分区 " + lp.partitions.size());
        for (LpMetadata.DynamicPartition dp : lp.partitions) {
            final LpMetadata.DynamicPartition d0 = dp;
            String note = dp.fsType;
            if (!dp.isLinear()) note += (note.isEmpty() ? "" : " ") + dp.extentStart.length + " extent";
            entries.add(new Entry(prefix + dp.name + ".img", "super", dp.size, dp.size == 0, note, out -> {
                try (OutputStream os = extractionOutput(out)) {
                    if (d0.isLinear()) {
                        long done = 0;
                        while (done < d0.size) {
                            int want = (int) Math.min(1 << 20, d0.size - done);
                            byte[] b = view.read(d0.physOffset + done, want);
                            if (b.length == 0) break;
                            os.write(b);
                            done += b.length;
                        }
                    } else {
                        lp.extract(d0, os);
                    }
                }
            }));
        }
    }

    private void expandZip(ZipArchive z, RangeClient.Disk container, String prefix, boolean showLog) throws Exception {
        if (showLog) log.log("  条目 " + z.entries.size());
        for (int i = 0; i < z.entries.size(); i++) {
            ZipArchive.ZEntry ze = z.entries.get(i);
            final int idx = i;
            final ZipArchive zz = z;
            String lower = ze.name.toLowerCase();
            boolean isDir = ze.name.endsWith("/");
            String note = "";
            if (lower.endsWith("payload.bin")) note = "内嵌 payload";
            else if (lower.endsWith("super.img")) note = "内嵌 super";
            entries.add(new Entry(prefix + ze.name, "zip", ze.size, isDir, note, out -> {
                try (OutputStream os = extractionOutput(out)) {
                    zz.extract(idx, os);
                }
            }));
            if (showLog) log.progress(10 + 30 * i / Math.max(1, z.entries.size()), "解压 zip");
            // 只对 payload.bin / super.img 做一层内联展开, 避免无谓落盘
            if (z.isStored(i) && (lower.endsWith("payload.bin") || lower.endsWith("super.img"))) {
                try {
                    SliceDisk sl = new SliceDisk(container, z.dataOffset(i), ze.size);
                    if (lower.endsWith("payload.bin")) {
                        expandPayload(sl, prefix + ze.name + "/", false);
                    } else {
                        RangeClient.Disk v = isSparse(sl.read(0, 4)) ? new SparseImage(sl) : sl;
                        if (isLp(v)) expandLp(v, prefix + ze.name + "/", false);
                    }
                    log.log("  展开内嵌 " + ze.name + " (STORED 零落盘)");
                } catch (Exception e) {
                    log.log("  内嵌 " + ze.name + " 展开失败: " + e.getMessage());
                }
            }
        }
    }

    private void expandTar(RangeClient.Disk container, String prefix, boolean showLog) throws Exception {
        byte[] m = container.read(0, 2);
        boolean gz = m.length >= 2 && (m[0] & 0xFF) == 0x1F && (m[1] & 0xFF) == 0x8B;
        gzipStream = gz;
        if (showLog && gz) log.log("  gzip 顺序流: 边扫边列条目, 不用等全量扫完 (进度见进度条)");
        // 扫描进度：gzip 顺序流最耗时，按已消费压缩字节报 5%..95%
        TarGz.Progress pg = (done, total) -> {
            if (aborted) throw new IOException("已取消");
            if (total > 0) {
                int pct = (int) (5 + 90L * done / total);
                String label = phaseLabel.isEmpty() ? "扫描 tgz" : phaseLabel;
                log.progress(Math.min(95, pct), label + " "
                        + RangeClient.humanSize(done) + "/" + RangeClient.humanSize(total));
            }
        };
        // 边扫边推：条目一出现就能在表格里看到、能直接选
        final TarGz[] holder = new TarGz[1];
        final List<Entry> gzipEntries = new ArrayList<>();
        TarGz.Sink sink = te -> {
            final TarGz.Entry t0 = te;
            String lower = te.name.toLowerCase();
            String note = "";
            if (lower.endsWith("payload.bin")) note = "内嵌 payload";
            else if (lower.endsWith("super.img")) note = "内嵌 super";
            Entry en = new Entry(prefix + te.name, "tar", te.size, te.dir, note, out -> {
                try (OutputStream os = extractionOutput(out)) {
                    holder[0].extract(t0, os);
                }
            });
            if (gz) {
                en.batchEntry = t0;
                gzipEntries.add(en);
            }
            entries.add(en);
            if (showLog) log.onEntry(en);
        };
        RangeClient.Disk tarDisk = container;
        if (gz && container == source && container instanceof RangeClient.RemoteDisk) {
            synchronized (this) {
                if (cacheDisk == null) {
                    cacheDisk = new SessionCacheDisk(container, tmpDir, () -> aborted,
                            SessionCacheDisk.configuredLimit());
                }
                tarDisk = cacheDisk;
            }
        }
        TarGz tar = new TarGz(tarDisk, gz, pg, sink);
        holder[0] = tar;
        for (Entry en : gzipEntries) en.batchArchive = tar;
        if (showLog) log.log("  tar 条目 " + tar.entries().size() + (gz ? " (gzip 顺序流)" : ""));
        // 未压缩 tar 才能用切片零落盘展开内嵌镜像
        if (!gz) {
            for (int i = 0; i < tar.entries().size(); i++) {
                TarGz.Entry te = tar.entries().get(i);
                String lower = te.name.toLowerCase();
                if (!te.dir && (lower.endsWith("payload.bin") || lower.endsWith("super.img"))) {
                    try {
                        SliceDisk sl = new SliceDisk(container, te.dataOff, te.size);
                        if (lower.endsWith("payload.bin")) expandPayload(sl, prefix + te.name + "/", false);
                        else if (isLp(sl)) expandLp(sl, prefix + te.name + "/", false);
                        log.log("  展开内嵌 " + te.name + " (未压缩 tar 切片)");
                    } catch (Exception e) {
                        log.log("  内嵌 " + te.name + " 展开失败: " + e.getMessage());
                    }
                }
            }
        }
    }

    private void expand7z(RangeClient.Disk d, String prefix, boolean showLog) throws Exception {
        SevenZ sz = new SevenZ(d);
        int n = 0;
        List<SevenZ.FEntry> files = sz.getFiles();
        for (int i = 0; i < files.size(); i++) {
            SevenZ.FEntry fe = files.get(i);
            if (fe.emptystream) continue;
            final int idx = i;          // extractFile 按 getFiles() 下标取
            entries.add(new Entry(prefix + fe.name, "7z", fe.size, false, "", out -> {
                try (OutputStream os = extractionOutput(out)) {
                    sz.extractFile(idx, os);
                }
            }));
            n++;
        }
        if (showLog) log.log("  7z 文件 " + n);
    }

    // ============ 探测 ============
    private static boolean isCrAU(byte[] h) {
        return h.length >= 4 && h[0] == 'C' && h[1] == 'r' && h[2] == 'A' && h[3] == 'U';
    }

    private static boolean isSparse(byte[] h) {
        return h.length >= 4 && (h[0] & 0xFF) == 0x3A && (h[1] & 0xFF) == 0xFF
                && (h[2] & 0xFF) == 0x26 && (h[3] & 0xFF) == 0xED;
    }

    private static boolean isZip(byte[] h) {
        return h.length >= 4 && h[0] == 'P' && h[1] == 'K'
                && (h[2] == 0x03 || h[2] == 0x05 || h[2] == 0x07);
    }

    private static boolean isSevenZ(RangeClient.Disk d) throws IOException {
        byte[] m = d.read(0, 6);
        return m.length == 6 && m[0] == 0x37 && m[1] == 0x7A && m[2] == (byte) 0xBC
                && m[3] == (byte) 0xAF && m[4] == 0x27 && m[5] == 0x1C;
    }

    private static boolean tarLike(RangeClient.Disk d, byte[] h) throws IOException {
        if (h.length >= 2 && (h[0] & 0xFF) == 0x1F && (h[1] & 0xFF) == 0x8B) return true;
        byte[] m = d.read(257, 5);
        return m.length >= 5 && new String(m).equals("ustar");
    }

    public static boolean isLp(RangeClient.Disk d) {
        // LP geometry 可能不在 0 (super.img 常在 4096), 扫前 8MB 的 4096 对齐位置
        long[] offs = {0, 4096, 8192, 16384, 1048576};
        for (long o : offs) {
            try {
                byte[] b = d.read(o, 4);
                if (b.length == 4 && (b[0] & 0xFF) == 0x67 && (b[1] & 0xFF) == 0x44
                        && (b[2] & 0xFF) == 0x6C && (b[3] & 0xFF) == 0x61) return true;
            } catch (IOException ignored) {
            }
        }
        return false;
    }

    /** 当前磁盘视图 (LP 展开后指向 super 内容, 否则就是源)。 */
    public RangeClient.Disk activeDisk() { return viewDisk != null ? viewDisk : source; }

    /** LP 动态分区作为可浏览单元 (非连续分区标注不可浏览)。 */
    private void collectLpUnits(RangeClient.Disk view) {
        try {
            LpMetadata lp = new LpMetadata(view, 0);
            for (LpMetadata.DynamicPartition dp : lp.partitions) {
                if (dp.size == 0) continue;
                boolean ok = dp.isLinear();
                units.add(new FsBrowser.Unit(dp.name, "lp", ok ? dp.physOffset : 0, dp.size,
                        ok ? dp.fsType : "", ok ? "" : "非连续, 只能整体提取"));
            }
        } catch (Exception e) {
            log.log("  LP 单元收集失败: " + e.getMessage());
        }
    }

    /** 分区表 / VHD / VHDX。 */
    private void collectDiskUnits(RangeClient.Disk d) {
        try {
            PartitionTable.Result pt = PartitionTable.parse(d);
            if (pt == null || pt.parts == null || pt.parts.isEmpty()) return;
            for (PartitionTable.Part p : pt.parts) {
                String nm = (p.gptName != null && !p.gptName.isEmpty()) ? p.gptName : p.typeName();
                units.add(new FsBrowser.Unit(nm, "partition", p.startByte(), p.size(), p.fsType,
                        "#" + p.idx + " " + p.typeName() + (p.logical ? " (逻辑)" : "")));
            }
        } catch (Exception e) {
            log.log("  分区表解析: " + e.getMessage());
        }
    }

    /** 打开某个单元的文件系统 (不可浏览返回 null)。 */
    public FsBrowser.Fs openFs(FsBrowser.Unit u) throws Exception {
        if (u == null) return null;
        RangeClient.Disk disk = activeDisk();
        RangeClient.Disk view = disk;
        long base = 0;
        if ("vhd".equals(u.kind) || "vhdx".equals(u.kind)) {
            Container.VhdView v = Container.VhdView.detect(disk);
            if (v != null) { view = v; }
            else {
                Container.VhdxView vx = Container.VhdxView.detect(disk);
                if (vx != null) { view = vx; }
            }
        } else if ("partition".equals(u.kind)) {
            base = u.start;
        } else if ("lp".equals(u.kind)) {
            if ("非连续, 只能整体提取".equals(u.note)) return null;
            view = new SliceDisk(disk, u.start, u.size);
            base = 0;
        }
        String t = u.fsType;
        if (t == null || t.isEmpty() || "unknown".equals(t)) t = FsBrowser.probe(view, base);
        return FsBrowser.openAuto(view, base, t, u.name);
    }

    /** 整个镜像当 FS 打开 (erofs/ext4/...)。 */
    public FsBrowser.Fs openWholeFs() throws Exception {
        RangeClient.Disk d = activeDisk();
        String t = FsBrowser.probe(d, 0);
        if ("unknown".equals(t)) return null;
        return FsBrowser.openAuto(d, 0, t, sourceLabel);
    }

    private static boolean lsSafe(RangeClient.Disk d) {
        try { return isLp(d); } catch (Exception e) { return false; }
    }

    public static boolean isErofs(RangeClient.Disk d) {
        try {
            byte[] b = d.read(1024, 4);
            return b.length == 4 && (b[0] & 0xFF) == 0xE2 && (b[1] & 0xFF) == 0xE1
                    && (b[2] & 0xFF) == 0xF5 && (b[3] & 0xFF) == 0xE0;
        } catch (IOException e) {
            return false;
        }
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x ", x & 0xFF));
        return sb.toString().trim();
    }
}
