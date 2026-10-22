package com.fj.imgextract;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * 基于 HTTP Range 的远程随机读客户端。
 * 只拉取需要的字节区间(206 Partial Content), 绝不下载整个文件。
 */
public class RangeClient {

    public interface Disk {
        long size();
        byte[] read(long offset, int length) throws IOException;
        byte[] read(long offset, long length) throws IOException;
    }

    /** 远程直链镜像: HEAD + Range 探测, 每次 read 发一个 Range 请求。 */
    public static class RemoteDisk implements Disk {
        private final String url;
        private final long size;
        private boolean rangeOk = true;
        private static final int RETRIES = 3;
        private static final String UA =
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                        + "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";

        public RemoteDisk(String url) throws IOException {
            this(url, null, null);
        }

        public RemoteDisk(String url, String cookie, String referer) throws IOException {
            this.url = url;
            // HEAD 探测大小; 403(服务器禁 HEAD) 时回退 GET Range:0-0 取 Content-Range 总长
            long s = -1;
            boolean headTried = false;
            try {
                HttpURLConnection c = open(url, cookie, referer);
                c.setRequestMethod("HEAD");
                headTried = true;
                int code = c.getResponseCode();
                if (code == 401) throw new IOException("鉴权过期/拒绝 (HTTP " + code + ")");
                if (code == 404) throw new IOException("直链不存在: HTTP 404");
                if (code == 200 || code == 206) {
                    s = c.getContentLengthLong();
                    String accept = c.getHeaderField("Accept-Ranges");
                    if (accept != null && accept.equalsIgnoreCase("none")) rangeOk = false;
                }
                c.disconnect();
            } catch (IOException e) {
                // HEAD 403/网络异常: 走 GET Range 探测大小(下方 s<0 分支)
            }
            if (s < 0) {
                byte[] b = readRange(0, 0, cookie, referer);   // 206, 1 字节
                String cr = contentRange;
                if (cr != null && cr.contains("/")) {
                    try {
                        s = Long.parseLong(cr.substring(cr.indexOf('/') + 1).trim());
                    } catch (NumberFormatException nfe) {
                        s = b.length;
                    }
                } else {
                    s = b.length;
                }
                this.size = s;
                return;
            }
            this.size = s;
        }

        private static HttpURLConnection open(String url, String cookie, String referer) throws IOException {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", UA);
            if (cookie != null && !cookie.isEmpty())
                c.setRequestProperty("Cookie", cookie);
            if (referer != null && !referer.isEmpty())
                c.setRequestProperty("Referer", referer);
            else
                c.setRequestProperty("Referer", url);
            return c;
        }

        private long contentLength = -1;
        private String contentRange = null;
        private byte[] readRange(long start, long end, String cookie, String referer) throws IOException {
            IOException last = null;
            for (int i = 0; i < RETRIES; i++) {
                try {
                    HttpURLConnection c = open(url, cookie, referer);
                    c.setRequestProperty("Range", "bytes=" + start + "-" + end);
                    int code = c.getResponseCode();
                    if (code == 403 || code == 401) throw new IOException("鉴权过期/拒绝 (HTTP " + code + ")");
                    if (code == 404) throw new IOException("直链不存在: HTTP 404");
                    if (code == 416) throw new IOException("Range 越界(文件被截断?)");
                    if (code == 206) {
                        contentLength = c.getContentLengthLong();
                        contentRange = c.getHeaderField("Content-Range");
                        InputStream in = c.getInputStream();
                        byte[] buf = new byte[(int) (end - start + 1)];
                        int off = 0;
                        while (off < buf.length) {
                            int n = in.read(buf, off, buf.length - off);
                            if (n < 0) break;
                            off += n;
                        }
                        in.close();
                        c.disconnect();
                        if (off < buf.length) throw new IOException("响应不完整: 期望" + buf.length + "实收" + off);
                        return buf;
                    } else {
                        // 服务器不支持 Range, 返回 200 全量
                        rangeOk = false;
                        throw new IOException("服务器不支持 Range (HTTP " + code + "), 拒绝全量下载");
                    }
                } catch (IOException e) {
                    last = e;
                    try { Thread.sleep(800L * (i + 1)); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
                }
            }
            throw last != null ? last : new IOException("GET 请求失败");
        }

        @Override public long size() { return size; }
        public boolean rangeOk() { return rangeOk; }

        @Override
        public byte[] read(long offset, int length) throws IOException {
            if (offset < 0 || length < 0) throw new IOException("非法 Range 参数");
            long end = offset + length - 1;
            if (end >= size) end = size - 1;
            if (end < offset) return new byte[0];
            return readRange(offset, end, null, null);
        }

        @Override
        public byte[] read(long offset, long length) throws IOException {
            if (length > Integer.MAX_VALUE) throw new IOException("单次读取过大: " + length);
            return read(offset, (int) length);
        }
    }

    /** 本地文件直读(测试用)。 */
    public static class FileDisk implements Disk {
        private final java.io.RandomAccessFile f;
        private final long size;
        public FileDisk(String path) throws IOException {
            f = new java.io.RandomAccessFile(path, "r");
            size = f.length();
        }
        @Override public long size() { return size; }
        @Override
        public byte[] read(long offset, int length) throws IOException {
            if (offset >= size) return new byte[0];
            if (offset + length > size) length = (int) (size - offset);
            f.seek(offset);
            byte[] b = new byte[length];
            int n = f.read(b);
            if (n < length) { byte[] t = new byte[n]; System.arraycopy(b, 0, t, 0, n); return t; }
            return b;
        }
        @Override
        public byte[] read(long offset, long length) throws IOException {
            if (length > Integer.MAX_VALUE) throw new IOException("read too big");
            return read(offset, (int) length);
        }
    }

    public static String humanSize(long n) {
        if (n < 1024) return n + " B";
        double d = n;
        String[] u = {"B", "KB", "MB", "GB", "TB"};
        int i = 0;
        while (d >= 1024 && i < u.length - 1) { d /= 1024; i++; }
        return String.format(Locale.US, "%.2f %s", d, u[i]);
    }

    /**
     * 按需拉取的只读流: 从 Disk 顺序读取 [offset, offset+length), 内部按块缓存。
     * 只拉取真正消费到的字节, 供 Lzma2Decoder 等流式解码器读取大段压缩数据。
     */
    public static final class RangeInputStream extends InputStream {
        private final Disk disk;
        private final long base;      // 流在文件中的起始偏移
        private final long length;    // 流总长度
        private long pos = 0;         // 流内已消费字节
        private byte[] buf;           // 当前块
        private int bufOff = 0;       // 块内读位置
        private int bufLen = 0;       // 块内有效字节
        private static final int BLOCK = 1 << 16;   // 64KB/次

        public RangeInputStream(Disk disk, long base, long length) {
            this.disk = disk;
            this.base = base;
            this.length = length;
        }

        @Override
        public int read() throws IOException {
            if (pos >= length) return -1;
            if (buf == null || bufOff >= bufLen) fill();
            if (bufLen == 0) return -1;
            pos++;
            return buf[bufOff++] & 0xFF;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (pos >= length) return -1;
            if (buf == null || bufOff >= bufLen) fill();
            if (bufLen == 0) return -1;
            int n = Math.min(len, bufLen - bufOff);
            System.arraycopy(buf, bufOff, b, off, n);
            bufOff += n;
            pos += n;
            return n;
        }

        private void fill() throws IOException {
            long remaining = length - pos;
            if (remaining <= 0) { bufLen = 0; return; }
            int want = (int) Math.min(BLOCK, remaining);
            buf = disk.read(base + pos, want);
            bufOff = 0;
            bufLen = buf.length;
        }
    }
}