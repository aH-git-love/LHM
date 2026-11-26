package com.fj.imgextract;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;

/**
 * TAR / TGZ (tar.gz) 容器按需提取。
 * tar 为 512B 定长记录头的顺序流; gzip 包装后保持顺序可读。
 * 索引 = 顺序扫一遍 tar 头 (数据体跳过), 提取 = 从 tar 流起点重放到目标数据体。
 * Range 直链场景: 只需顺序读, 天然支持; 随机访问由上层按需重放完成。
 */
public class TarGz {
    private static final int REC = 512;

    /** tar 条目。 */
    public static class Entry {
        public String name;        // 完整路径 (已去尾部 '/')
        public long size;
        public long dataOff;       // 数据体在(未压缩)tar 流中的偏移
        public boolean dir;
        public int mode;
        public byte type;          // '0'/0=普通 '5'=目录 'L'=长名
        public String linkTarget;
    }

    private final RangeClient.Disk img;
    private final boolean gzip;
    private final List<Entry> entries = new ArrayList<>();
    private long tarSize;          // 未压缩 tar 逻辑大小

    /** @param gzip 是否为 .tar.gz / .tgz */
    public TarGz(RangeClient.Disk img, boolean gzip) throws IOException {
        this(img, gzip, null);
    }

    /** 带进度回调：gzip 顺序扫描必须在构造期就能上报，否则大包看起来像卡死。 */
    public TarGz(RangeClient.Disk img, boolean gzip, Progress p) throws IOException {
        this(img, gzip, p, null);
    }

    /** 带进度 + 边扫边推。 */
    public TarGz(RangeClient.Disk img, boolean gzip, Progress p, Sink s) throws IOException {
        this.img = img;
        this.gzip = gzip;
        this.progress = p;
        this.sink = s;
        if (gzip) scanStream();
        else scanRandom();
    }

    /**
     * 非压缩 tar 的随机访问扫描: 每个头一次 512B 读取, 数据体只跳过不读。
     * 远程直链场景下请求数 = 条目数, 而不是整卷流式读完 (9GB tar 从 ~9GB 下载降到几十 KB)。
     */
    private void scanRandom() throws IOException {
        long off = 0;
        long fileSize = img.size();
        String longName = null;
        String paxPath = null;
        long paxSize = -1;
        java.util.Map<String, String> pax = new java.util.HashMap<>();
        while (off + REC <= fileSize) {
            byte[] hdr = img.read(off, REC);
            if (hdr.length < REC) break;
            if (isZero(hdr)) break;                    // 零块 = tar 结束
            if (checksum(hdr) < 0) {                   // 坏头: 512 步进重同步
                off += REC;
                continue;
            }
            String name = str(hdr, 0, 100);
            int mode = (int) parseOctal(hdr, 100, 8);
            long size = parseSize(hdr, 124, 12);
            byte type = hdr[156];
            String link = str(hdr, 157, 100);
            String prefix = str(hdr, 345, 155);
            if (!prefix.isEmpty()) name = prefix + "/" + name;
            off += REC;
            long pad = (REC - (size % REC)) % REC;

            if (type == 'L' || type == 'K') {
                long want = Math.min(size, 1 << 16);
                byte[] nb = want > 0 ? img.read(off, (int) want) : new byte[0];
                if (type == 'L') {
                    int z = 0;
                    while (z < nb.length && nb[z] != 0) z++;
                    longName = new String(nb, 0, z, "UTF-8");
                }
                off += size + pad;
                if (off > fileSize) break;
                continue;
            }
            if (type == 'x' || type == 'X') {
                int cap = (int) Math.min(size, 1 << 20);
                byte[] body = cap > 0 ? img.read(off, cap) : new byte[0];
                applyPax(new String(body, 0, body.length, "UTF-8"), "", pax);
                paxPath = pax.get("path");
                String ps = pax.get("size");
                if (ps != null) {
                    try { paxSize = Long.parseLong(ps.trim()); } catch (NumberFormatException ignored) { }
                }
                String lp = pax.get("linkpath");
                if (lp != null) link = lp;
                off += size + pad;
                if (off > fileSize) break;
                continue;
            }
            if (type == 'g') {
                off += size + pad;
                if (off > fileSize) break;
                continue;
            }

            if (paxPath != null) name = paxPath;
            if (paxSize >= 0) size = paxSize;
            if (longName != null) name = longName;
            longName = null;
            paxPath = null;
            paxSize = -1;
            pax.clear();

            Entry e = new Entry();
            e.name = name;
            e.size = size;
            e.dataOff = off;
            e.dir = (type == '5') || name.endsWith("/");
            e.mode = mode;
            e.type = type;
            e.linkTarget = link;
            if (e.name.endsWith("/")) e.name = e.name.substring(0, e.name.length() - 1);

            if (off + size > fileSize) break;          // 数据体被截断 -> 不收录
            entries.add(e);
            off += size + pad;
            tarSize = off;
            if (entries.size() > 100000) break;
        }
    }

    /** gzip 包装的 tar 只能顺序流式扫描 (无法随机 seek 到解压点)。 */
    private void scanStream() throws IOException {
        InputStream in = stream();
        byte[] hdr = new byte[REC];
        long off = 0;
        String longName = null;
        String paxPath = null;
        long paxSize = -1;
        java.util.Map<String, String> pax = new java.util.HashMap<>();
        try {
            while (true) {
                int n = readFull(in, hdr);
                if (n < REC) break;                 // 结束或截断
                if (isZero(hdr)) break;             // 零块 = tar 结束
                if (checksum(hdr) < 0) {            // 坏头: 按 512 步进重同步
                    off += REC;
                    continue;
                }
                String name = str(hdr, 0, 100);
                int mode = (int) parseOctal(hdr, 100, 8);
                long size = parseSize(hdr, 124, 12);   // 支持 base-256 (>8GB)
                byte type = hdr[156];
                String link = str(hdr, 157, 100);
                String prefix = str(hdr, 345, 155);
                if (!prefix.isEmpty()) name = prefix + "/" + name;

                off += REC;
                long pad = (REC - (size % REC)) % REC;

                if (type == 'L' || type == 'K') {
                    // GNU 长名 / 长链接: 数据体是 \0 结尾字符串
                    long want = Math.min(size, 1 << 16);
                    byte[] nb = new byte[(int) want];
                    readFull(in, nb);
                    skip(in, size - want + pad);
                    off += size + pad;
                    if (type == 'L') {
                        int z = 0;
                        while (z < nb.length && nb[z] != 0) z++;
                        longName = new String(nb, 0, z, "UTF-8");
                    }
                    continue;
                }
                if (type == 'x' || type == 'X') {
                    // PAX 扩展头: 作用于下一条目, 自身不算文件
                    int cap = (int) Math.min(size, 1 << 20);
                    byte[] body = new byte[cap];
                    readFull(in, body);
                    skip(in, size - cap + pad);
                    off += size + pad;
                    applyPax(new String(body, 0, cap, "UTF-8"), "", pax);
                    paxPath = pax.get("path");
                    String ps = pax.get("size");
                    if (ps != null) {
                        try { paxSize = Long.parseLong(ps.trim()); } catch (NumberFormatException ignored) { }
                    }
                    String lp = pax.get("linkpath");
                    if (lp != null) link = lp;
                    continue;
                }
                if (type == 'g') {
                    // 全局 PAX 头: 跳过
                    skip(in, size + pad);
                    off += size + pad;
                    continue;
                }

                if (paxPath != null) name = paxPath;
                if (paxSize >= 0) size = paxSize;
                if (longName != null) name = longName;
                longName = null;
                paxPath = null;
                paxSize = -1;
                pax.clear();

                Entry e = new Entry();
                e.name = name;
                e.size = size;
                e.dataOff = off;
                e.dir = (type == '5') || name.endsWith("/");
                e.mode = mode;
                e.type = type;
                e.linkTarget = link;
                if (e.name.endsWith("/")) e.name = e.name.substring(0, e.name.length() - 1);

                // 头部一解析完就推送：条目立刻可见，不用等这坨数据跳完
                entries.add(e);
                if (sink != null) sink.entry(e);

                long skipped = skip(in, size + pad);
                off += size + pad;
                tarSize = off;
                if (skipped < size + pad) break;      // 数据体被截断 -> 停止
                if (entries.size() > 100000) break;   // 防爆
            }
        } finally {
            in.close();
        }
    }

    /** 解析 PAX 记录: "<len> key=value\n" 逐条, 忽略长度前缀。 */
    private static void applyPax(String body, String prefix, java.util.Map<String, String> out) {
        for (String rec : body.split("\n")) {
            if (rec.isEmpty()) continue;
            int sp = rec.indexOf(' ');
            String kv = rec;
            if (sp > 0) {
                boolean digits = true;
                for (int i = 0; i < sp; i++) if (!Character.isDigit(rec.charAt(i))) { digits = false; break; }
                if (digits) kv = rec.substring(sp + 1);
            }
            int eq = kv.indexOf('=');
            if (eq <= 0) continue;
            out.put(kv.substring(0, eq), kv.substring(eq + 1));
        }
    }

    public List<Entry> entries() { return entries; }
    public boolean isGzip() { return gzip; }

    /** 扫描进度回调：done=已消费的压缩字节，total=压缩总长。 */
    public interface Progress {
        void at(long done, long total) throws IOException;
    }

    /** 边扫边推：每解析出一个条目就回调一次，大包不必等全量扫完。 */
    public interface Sink {
        void entry(Entry e) throws IOException;
    }

    private Progress progress;
    private Sink sink;

    public void setProgress(Progress p) { this.progress = p; }

    /** 找条目 (按完整路径, 容忍 "./" 前缀)。 */
    public Entry find(String path) {
        String p = path.startsWith("./") ? path.substring(2) : path;
        for (Entry e : entries) {
            if (e.name.equals(p)) return e;
            if (e.name.equals("./" + p)) return e;
        }
        // 前缀模糊: /a/b 命中 a/b 结尾
        for (Entry e : entries) if (e.name.endsWith("/" + p) || e.name.endsWith(p)) return e;
        return null;
    }

    /** 顺序流 (gzip 则包一层)。按 4MB 块预取，避免每 64KB 发一次 HTTP 请求。 */
    private InputStream stream() throws IOException {
        final long total = img.size();
        final int BLOCK = 4 * 1024 * 1024;
        final long[] consumed = {0};
        final InputStream raw = new java.io.BufferedInputStream(new InputStream() {
            private long pos = 0;              // 已从块里交出去的绝对偏移
            private byte[] block = new byte[0];
            private int blockOff = 0;           // 当前块内已消费字节
            private long blockStart = -1;       // 当前块起始绝对偏移
            private long lastReport = 0;

            private boolean fill() throws IOException {
                if (blockOff < block.length) return true;
                if (total > 0 && pos >= total) return false;
                int want = (int) Math.min(BLOCK, total > 0 ? total - pos : BLOCK);
                if (want <= 0) return false;
                byte[] got = img.read(pos, want);
                if (got.length == 0) return false;
                block = got;
                blockOff = 0;
                blockStart = pos;
                if (progress != null && pos - lastReport >= 4L * 1024 * 1024) {
                    lastReport = pos;
                    progress.at(pos, total);
                }
                return true;
            }

            @Override public int read() throws IOException {
                byte[] b = new byte[1];
                int n = read(b, 0, 1);
                return n < 0 ? -1 : (b[0] & 0xFF);
            }

            @Override public int read(byte[] b, int off, int len) throws IOException {
                if (len <= 0) return 0;
                if (!fill()) return -1;
                int avail = block.length - blockOff;
                int n = Math.min(len, avail);
                System.arraycopy(block, blockOff, b, off, n);
                blockOff += n;
                pos += n;
                consumed[0] = pos;
                return n;
            }

            @Override public void close() throws IOException {
                if (progress != null) progress.at(pos, total);
                super.close();
            }
        }, 1 << 16);
        if (!gzip) return raw;
        InputStream decoded = new GZIPInputStream(raw, 1 << 16);
        return new java.io.FilterInputStream(decoded) {
            private long nextCheck = System.nanoTime();
            private void checkProgress() throws IOException {
                long now = System.nanoTime();
                if (progress != null && now - nextCheck >= 0) {
                    nextCheck = now + 10_000_000L;
                    progress.at(consumed[0], total);
                }
            }
            @Override public int read(byte[] b, int off, int len) throws IOException {
                checkProgress();
                return in.read(b, off, len);
            }
            @Override public int read() throws IOException {
                checkProgress();
                return in.read();
            }
        };
    }

    /**
     * 提取条目到输出流。
     * 非 gzip: 直接按 dataOff 随机读, 远程直链只拉取该条目的字节。
     * gzip: 从头重放流 (gzip 无法随机 seek), 只解码到目标位置为止。
     */
    public void extract(Entry e, OutputStream out) throws IOException {
        if (e.dir || e.size <= 0) return;
        if (!gzip) {
            long done = 0;
            while (done < e.size) {
                int want = (int) Math.min(4 << 20, e.size - done);
                byte[] chunk = img.read(e.dataOff + done, want);
                if (chunk.length == 0) throw new IOException("提取中断: 少读 " + (e.size - done) + " 字节");
                out.write(chunk, 0, chunk.length);
                done += chunk.length;
            }
            out.flush();
            return;
        }
        byte[] buf = new byte[1 << 16];
        InputStream in = stream();
        try {
            long remain = e.dataOff;
            while (remain > 0) {
                int want = (int) Math.min(remain, buf.length);
                int n = readFull(in, buf, 0, want);
                if (n <= 0) throw new IOException("重放失败: 流在 dataOff 前结束");
                remain -= n;
            }
            long left = e.size;
            while (left > 0) {
                int want = (int) Math.min(left, buf.length);
                int n = readFull(in, buf, 0, want);
                if (n <= 0) throw new IOException("提取中断: 少读 " + left + " 字节");
                out.write(buf, 0, n);
                left -= n;
            }
            out.flush();
        } finally {
            in.close();
        }
    }

    /**
     * 一次流式扫描提取多个条目 (gzip 尤其重要: 否则每个条目都要从头解压一遍)。
     * 非 gzip 时退化为逐条目随机读。
     *
     * @param targets 条目 -> 输出流, 键顺序无关 (内部按 dataOff 排序)
     */
    public void extractMany(java.util.Map<Entry, java.io.OutputStream> targets) throws IOException {
        if (targets == null || targets.isEmpty()) return;
        if (!gzip) {
            for (java.util.Map.Entry<Entry, java.io.OutputStream> e : targets.entrySet())
                extract(e.getKey(), e.getValue());
            return;
        }
        // gzip: 单次顺序解码, 命中目标即分流写出
        java.util.List<Entry> sorted = new java.util.ArrayList<>(targets.keySet());
        java.util.Collections.sort(sorted, (a, b) -> Long.compare(a.dataOff, b.dataOff));
        java.util.Map<Entry, java.io.OutputStream> out = new java.util.HashMap<>(targets);
        InputStream in = stream();
        byte[] buf = new byte[1 << 16];
        long streamPos = 0;                 // 当前已解码到的 (未压缩) tar 流偏移
        int cursor = 0;
        try {
            while (cursor < sorted.size()) {
                Entry t = sorted.get(cursor);
                // 快进到 dataOff
                long skip = t.dataOff - streamPos;
                while (skip > 0) {
                    int want = (int) Math.min(skip, buf.length);
                    int n = readFull(in, buf, 0, want);
                    if (n <= 0) throw new IOException("快进失败: 流在 dataOff 前结束 (" + t.name + ")");
                    skip -= n;
                    streamPos += n;
                }
                java.io.OutputStream os = out.get(t);
                long left = t.size;
                while (left > 0) {
                    int want = (int) Math.min(left, buf.length);
                    int n = readFull(in, buf, 0, want);
                    if (n <= 0) throw new IOException("提取中断: " + t.name + " 少读 " + left + " 字节");
                    os.write(buf, 0, n);
                    left -= n;
                    streamPos += n;
                }
                os.flush();
                cursor++;
            }
        } finally {
            in.close();
            for (java.io.OutputStream o : out.values()) {
                try { o.flush(); } catch (IOException ignored) { }
            }
        }
    }

    public void extractToFile(Entry e, File f) throws IOException {
        f.getParentFile().mkdirs();
        try (FileOutputStream fos = new FileOutputStream(f)) {
            extract(e, fos);
        }
    }

    // ---------- tar 工具 ----------
    private static String str(byte[] b, int o, int len) {
        int e = o;
        while (e < o + len && b[e] != 0) e++;
        return new String(b, o, e - o, java.nio.charset.StandardCharsets.UTF_8).trim();
    }

    private static long parseOctal(byte[] b, int o, int len) {
        int i = o;
        while (i < o + len && (b[i] == ' ' || b[i] == 0)) i++;
        long v = 0;
        while (i < o + len && b[i] >= '0' && b[i] <= '7') { v = (v << 3) | (b[i] - '0'); i++; }
        return v;
    }

    /** 尺寸字段: 常规八进制, 或 GNU/base-256 (首字节 0x80)。 */
    private static long parseSize(byte[] b, int o, int len) {
        if ((b[o] & 0x80) != 0) {
            long v = b[o] & 0x7F;
            for (int i = 1; i < len; i++) v = (v << 8) | (b[o + i] & 0xFF);
            return v;
        }
        return parseOctal(b, o, len);
    }

    /** 校验和: 头部 148 起 8 字节空格, 全头有符号字节和。 */
    private static int checksum(byte[] h) {
        long stored = parseOctal(h, 148, 8);
        if (stored == 0) return -1;
        long sum = 0;
        for (int i = 0; i < REC; i++) {
            sum += (i >= 148 && i < 156) ? ' ' : (h[i] & 0xFF);
        }
        return sum == stored ? 0 : -1;
    }

    private static boolean isZero(byte[] b) {
        for (byte x : b) if (x != 0) return false;
        return true;
    }

    private static int readFull(InputStream in, byte[] b) throws IOException {
        return readFull(in, b, 0, b.length);
    }

    private static int readFull(InputStream in, byte[] b, int off, int len) throws IOException {
        int total = 0;
        while (total < len) {
            int n = in.read(b, off + total, len - total);
            if (n < 0) break;
            total += n;
        }
        return total;
    }

    /** 跳过 n 字节, 返回实际跳过数 (流提前结束则小于 n)。 */
    private static long skip(InputStream in, long n) throws IOException {
        long left = n;
        byte[] buf = new byte[1 << 16];
        while (left > 0) {
            int want = (int) Math.min(left, buf.length);
            int r = readFull(in, buf, 0, want);
            if (r <= 0) break;
            left -= r;
        }
        return n - left;
    }
}
