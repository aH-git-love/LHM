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
            IOException headErr = null;
            try {
                HttpURLConnection c = open(url, cookie, referer);
                c.setRequestMethod("HEAD");
                headTried = true;
                int code = c.getResponseCode();
                if (code == 200 || code == 206) {
                    s = c.getContentLengthLong();
                    String accept = c.getHeaderField("Accept-Ranges");
                    if (accept != null && accept.equalsIgnoreCase("none")) rangeOk = false;
                } else if (code != 403 && code != 405 && code != 501) {
                    // 403/405 常见于「禁 HEAD」，留给 GET 探测；其它非 200 直接判死
                    headErr = httpFail(code, c, url);
                }
                c.disconnect();
            } catch (IOException e) {
                // HEAD 403/网络异常: 走 GET Range 探测大小(下方 s<0 分支)
                headErr = e;
            }
            if (s < 0) {
                try {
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
                } catch (IOException ge) {
                    // GET 也失败：优先报 GET 的原因(GET 才是真正取数据的)，带上原始 HEAD 错误
                    String hint = httpHint(url, ge);
                    IOException fatal = new IOException(hint + (headTried && headErr != null
                            ? "  [HEAD: " + headErr.getMessage() + "]" : ""));
                    fatal.initCause(ge);
                    throw fatal;
                }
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

        /** HTTP 状态码 -> 人话错误，附带服务器返回的短文本。 */
        private static IOException httpFail(int code, HttpURLConnection c) {
            return httpFail(code, c, null);
        }

        private static IOException httpFail(int code, HttpURLConnection c, String url) {
            return new IOException(describe(code, url, c));
        }

        /** 把被包住的 403 之类翻成人话（GET 失败时用）。 */
        private static String httpHint(String url, IOException e) {
            String m = e == null ? "" : e.getMessage();
            if (m == null) m = "";
            if (m.startsWith("HTTP ")) return m;                 // 已经是人话
            if (m.contains("HTTP 403")) return describe(403, url, null);
            if (m.contains("HTTP 401")) return describe(401, url, null);
            if (m.contains("HTTP 404")) return describe(404, url, null);
            if (m.contains("HTTP 416")) return describe(416, url, null);
            // 连接级错误
            if (m.contains("Connection refused")) return "连不上服务器（Connection refused）";
            if (m.contains("timed out")) return "连接超时（服务器无响应/被墙），稍后重试";
            if (m.contains("UnknownHost") || m.contains("nodename")) return "域名解析失败（DNS 查不到）";
            if (m.contains("SSL") || m.contains("certificate")) return "TLS 握手失败（证书/中间人问题）";
            return m.isEmpty() ? "请求失败" : m;
        }

        /** 状态码 + 链接自身特征 -> 可操作的提示。 */
        private static String describe(int code, String url, HttpURLConnection c) {
            String why;
            switch (code) {
                case 403:
                    why = "HTTP 403 服务器拒绝（签名失效/过期、防盗链、或链接不完整）";
                    break;
                case 401:
                    why = "HTTP 401 需要鉴权（登录态失效）";
                    break;
                case 404:
                    why = "HTTP 404 文件不存在（链接已过期或被删）";
                    break;
                case 416:
                    why = "HTTP 416 Range 越界（文件被截断/大小变了）";
                    break;
                case 429:
                    why = "HTTP 429 请求太频繁，被限流";
                    break;
                default:
                    why = "HTTP " + code + " 服务器返回异常";
            }
            String extra = signHint(url);
            if (extra != null) why = why + "；" + extra;
            if (c != null) {
                String srv = c.getHeaderField("Server");
                String rid = c.getHeaderField("Request-Id");
                if (rid == null) rid = c.getHeaderField("X-Request-Id");
                if (rid != null) why = why + "（Request-Id " + rid + "）";
                else if (srv != null) why = why + "（Server " + srv + "）";
            }
            return why;
        }

        /** 识别小米 OTA 这类带 t/s 签名的链接：过期或签名被截断。 */
        private static String signHint(String url) {
            if (url == null) return null;
            int q = url.indexOf('?');
            if (q < 0) return null;
            String query = url.substring(q + 1);
            String sig = null, ts = null;
            for (String kv : query.split("&")) {
                int eq = kv.indexOf('=');
                if (eq <= 0) continue;
                String k = kv.substring(0, eq);
                String v = kv.substring(eq + 1);
                if ("s".equals(k) || "sign".equals(k) || "signature".equals(k)) sig = v;
                else if ("t".equals(k) || "ts".equals(k) || "expires".equals(k) || "e".equals(k)) ts = v;
            }
            StringBuilder sb = new StringBuilder();
            if (sig != null && sig.length() < 16) {
                sb.append("s= 只有 ").append(sig.length())
                  .append(" 位(通常 32 位)，复制时被截断了，请重新完整复制链接");
            }
            if (ts != null) {
                try {
                    long v = Long.parseLong(ts.trim());
                    if (v > 1000000000L && v < 4102444800L) {
                        long now = System.currentTimeMillis() / 1000L;
                        if (v < now) {
                            long h = (now - v) / 3600;
                            if (sb.length() > 0) sb.append("；");
                            sb.append("链接签名已过期约 ").append(h).append(" 小时(时间戳 ")
                              .append(new java.text.SimpleDateFormat("MM-dd HH:mm").format(new java.util.Date(v * 1000L)))
                              .append(")，重新获取一条新链接");
                        }
                    }
                } catch (NumberFormatException ignored) {
                }
            }
            return sb.length() == 0 ? null : sb.toString();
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
                    if (code == 403 || code == 401) throw new IOException(describe(code, this.url, c));
                    if (code == 404) throw new IOException(describe(404, this.url, c));
                    if (code == 416) throw new IOException(describe(416, this.url, c));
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