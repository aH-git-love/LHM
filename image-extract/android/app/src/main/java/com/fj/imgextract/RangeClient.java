package com.fj.imgextract;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URI;
import java.lang.reflect.InvocationTargetException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.nio.ByteBuffer;
import java.util.Iterator;
import java.util.Collections;
import java.lang.reflect.Proxy;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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

    /** 单次 HTTP 响应的进度；offset 为请求起点，received 从 0 累计至 requested。
     * 回调在读取线程执行；抛出 IOException 原样结束本次读取，不重试。 */
    public interface ReadObserver {
        void onProgress(long offset, long received, long requested) throws IOException;
    }

    /** 远程直链镜像: HEAD + Range 探测, 每次 read 发一个 Range 请求。 */
    public static class RemoteDisk implements Disk {
        private final String url;
        private final String cookie;
        private final String referer;
        private final long size;
        private volatile boolean rangeOk = true;
        private volatile boolean cancelled;
        private volatile ReadObserver readObserver;
        private final Object requestLock = new Object();
        private final Set<Request> activeRequests = new HashSet<Request>();
        private int activeReads;
        private long knownSize = -1;
        private long responseTotal = -1;
        private static final int RETRIES = 3;
        private static final int BODY_BLOCK = 64 * 1024;
        private static final long READ_IDLE_NS = 30000000000L;
        private static final Pattern CONTENT_RANGE = Pattern.compile(
                "bytes ([0-9]+)-([0-9]+)/(?:([0-9]+)|\\*)", Pattern.CASE_INSENSITIVE);

        private static final class Request {
            volatile HttpURLConnection connection;
            volatile InputStream stream;
            volatile Future<?> future;
        }

        private static final class Response {
            final int code;
            final String contentRange;
            final long contentLength;
            Response(int code, String contentRange, long contentLength) {
                this.code = code; this.contentRange = contentRange; this.contentLength = contentLength;
            }
        }

        /** A single HTTP publisher item is requested at a time. Unlike JDK's default
         * ofInputStream handler, this stream preserves interrupts and enforces body idle timeout. */
        private static final class DesktopBody extends InputStream {
            private static final List<ByteBuffer> END = Collections.emptyList();
            private final BlockingQueue<List<ByteBuffer>> queue = new LinkedBlockingQueue<List<ByteBuffer>>(2);
            private volatile Object subscription;
            private volatile boolean closed;
            private volatile Throwable failure;
            private Iterator<ByteBuffer> buffers = Collections.<ByteBuffer>emptyList().iterator();
            private ByteBuffer current;
            private boolean haveItem;
            private boolean eof;

            private void demand(long n) throws ReflectiveOperationException {
                Object s = subscription;
                if (s != null) Class.forName("java.util.concurrent.Flow$Subscription")
                        .getMethod("request", long.class).invoke(s, n);
            }

            void subscribe(Object s) throws ReflectiveOperationException {
                subscription = s;
                if (closed) close(); else demand(1);
            }
            void next(List<ByteBuffer> item) {
                if (closed) return;
                List<ByteBuffer> copy = new java.util.ArrayList<ByteBuffer>(item.size());
                for (ByteBuffer source : item) {
                    ByteBuffer bytes = ByteBuffer.allocate(source.remaining());
                    bytes.put(source.duplicate()); bytes.flip(); copy.add(bytes);
                }
                if (!queue.offer(copy)) fail(new IOException("HTTP body publisher exceeded demand"));
            }
            void fail(Throwable cause) { failure = cause; queue.offer(END); }
            void complete() { queue.offer(END); }

            @Override public int read() throws IOException {
                byte[] one = new byte[1];
                return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
            }
            @Override public int read(byte[] b, int off, int len) throws IOException {
                if (b == null) throw new NullPointerException();
                if (off < 0 || len < 0 || len > b.length - off) throw new IndexOutOfBoundsException();
                if (len == 0) return 0;
                while (true) {
                    if (closed) throw new IOException("HTTP body closed");
                    if (current != null && current.hasRemaining()) {
                        int count = Math.min(len, current.remaining());
                        current.get(b, off, count);
                        return count;
                    }
                    if (buffers.hasNext()) { current = buffers.next(); continue; }
                    if (eof) {
                        if (failure != null) throw new IOException("HTTP body failed", failure);
                        return -1;
                    }
                    try {
                        if (haveItem) { haveItem = false; demand(1); }
                        List<ByteBuffer> item = queue.poll(30, TimeUnit.SECONDS);
                        if (item == null) { close(); throw new SocketTimeoutException("HTTP body idle for 30 seconds"); }
                        if (closed) throw new IOException("HTTP body closed");
                        if (item == END) { eof = true; continue; }
                        buffers = item.iterator(); haveItem = true;
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        InterruptedIOException interrupted = new InterruptedIOException("HTTP body read interrupted");
                        interrupted.initCause(e);
                        throw interrupted;
                    } catch (ReflectiveOperationException e) {
                        throw new IOException("HTTP body demand failed", e);
                    }
                }
            }
            @Override public void close() {
                closed = true;
                queue.clear(); queue.offer(END);
                Object s = subscription;
                if (s != null) {
                    try { Class.forName("java.util.concurrent.Flow$Subscription").getMethod("cancel").invoke(s); }
                    catch (ReflectiveOperationException ignored) { }
                }
            }
        }

        /** Android retains HttpURLConnection. On JDK 11+, use the standard cancellable
         * HTTP transport without a static java.net.http dependency in Android bytecode. */
        private static final class DesktopHttp {
            static final Class<?> CLIENT;
            static final Object INSTANCE;
            static {
                Class<?> client = null;
                Object instance = null;
                try {
                    client = Class.forName("java.net.http.HttpClient");
                    Class<?> builderType = Class.forName("java.net.http.HttpClient$Builder");
                    Class<?> duration = Class.forName("java.time.Duration");
                    Object builder = client.getMethod("newBuilder").invoke(null);
                    builderType.getMethod("connectTimeout", duration).invoke(builder,
                            duration.getMethod("ofSeconds", long.class).invoke(null, 15L));
                    Class<?> redirect = Class.forName("java.net.http.HttpClient$Redirect");
                    Object always = redirect.getField("ALWAYS").get(null);
                    builderType.getMethod("followRedirects", redirect).invoke(builder, always);
                    instance = builderType.getMethod("build").invoke(builder);
                } catch (ReflectiveOperationException | LinkageError ignored) {
                    client = null;
                }
                CLIENT = client; INSTANCE = instance;
            }

            private static Object duration(long seconds) throws ReflectiveOperationException {
                return Class.forName("java.time.Duration").getMethod("ofSeconds", long.class).invoke(null, seconds);
            }

            private static String header(Map<String, List<String>> headers, String name) {
                for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
                    if (entry.getKey().equalsIgnoreCase(name) && !entry.getValue().isEmpty()) {
                        return entry.getValue().get(0);
                    }
                }
                return null;
            }

            @SuppressWarnings("unchecked")
            static Response open(RemoteDisk disk, Request request, long start, long end) throws IOException {
                try {
                    Class<?> requestType = Class.forName("java.net.http.HttpRequest");
                    Class<?> builderType = Class.forName("java.net.http.HttpRequest$Builder");
                    Object builder = requestType.getMethod("newBuilder", URI.class).invoke(null, URI.create(disk.url));
                    builderType.getMethod("timeout", Class.forName("java.time.Duration")).invoke(builder, duration(30));
                    String[][] headers = {
                        {"User-Agent", UA}, {"Accept", "*/*"},
                        {"Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8"},
                        {"Range", "bytes=" + start + "-" + end},
                        {"Referer", disk.referer == null || disk.referer.isEmpty() ? disk.url : disk.referer}
                    };
                    for (String[] h : headers) builderType.getMethod("header", String.class, String.class)
                            .invoke(builder, h[0], h[1]);
                    if (disk.cookie != null && !disk.cookie.isEmpty()) {
                        builderType.getMethod("header", String.class, String.class).invoke(builder, "Cookie", disk.cookie);
                    }
                    Object message = builderType.getMethod("build").invoke(builder);
                    Class<?> handlerType = Class.forName("java.net.http.HttpResponse$BodyHandler");
                    Class<?> subscriberType = Class.forName("java.net.http.HttpResponse$BodySubscriber");
                    final DesktopBody body = new DesktopBody();
                    final CompletableFuture<InputStream> bodyFuture = CompletableFuture.<InputStream>completedFuture(body);
                    Object subscriber = Proxy.newProxyInstance(subscriberType.getClassLoader(), new Class<?>[]{subscriberType},
                            (proxy, method, args) -> {
                                String name = method.getName();
                                if ("getBody".equals(name)) return bodyFuture;
                                if ("onSubscribe".equals(name)) body.subscribe(args[0]);
                                else if ("onNext".equals(name)) body.next((List<ByteBuffer>) args[0]);
                                else if ("onError".equals(name)) body.fail((Throwable) args[0]);
                                else if ("onComplete".equals(name)) body.complete();
                                else if ("toString".equals(name)) return "RangeClient body subscriber";
                                else if ("hashCode".equals(name)) return System.identityHashCode(proxy);
                                else if ("equals".equals(name)) return proxy == args[0];
                                return null;
                            });
                    Object handler = Proxy.newProxyInstance(handlerType.getClassLoader(), new Class<?>[]{handlerType},
                            (proxy, method, args) -> {
                                if ("apply".equals(method.getName())) return subscriber;
                                if ("toString".equals(method.getName())) return "RangeClient body handler";
                                if ("hashCode".equals(method.getName())) return System.identityHashCode(proxy);
                                if ("equals".equals(method.getName())) return proxy == args[0];
                                return null;
                            });
                    request.stream = body;
                    Future<?> future = (Future<?>) CLIENT.getMethod("sendAsync", requestType, handlerType)
                            .invoke(INSTANCE, message, handler);
                    request.future = future;
                    disk.checkCancelled();
                    Object response = future.get();
                    Class<?> responseType = Class.forName("java.net.http.HttpResponse");
                    InputStream stream = (InputStream) responseType.getMethod("body").invoke(response);
                    request.stream = stream;
                    disk.checkCancelled();
                    int code = (Integer) responseType.getMethod("statusCode").invoke(response);
                    Object headerObject = responseType.getMethod("headers").invoke(response);
                    Map<String, List<String>> values = (Map<String, List<String>>) Class.forName("java.net.http.HttpHeaders")
                            .getMethod("map").invoke(headerObject);
                    String length = header(values, "Content-Length");
                    long count = -1;
                    if (length != null) {
                        try { count = Long.parseLong(length); }
                        catch (NumberFormatException badLength) { throw new InvalidRange("非法 Content-Length: " + length); }
                    }
                    return new Response(code, header(values, "Content-Range"), count);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    disk.checkCancelled();
                    throw new InterruptedIOException("远程读取线程已中断");
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause();
                    if (cause instanceof IOException) throw (IOException) cause;
                    throw new IOException("HTTP 请求失败", cause);
                } catch (InvocationTargetException e) {
                    Throwable cause = e.getCause();
                    if (cause instanceof IOException) throw (IOException) cause;
                    throw new IOException("HTTP 传输初始化失败", cause);
                } catch (ReflectiveOperationException | java.util.concurrent.CancellationException e) {
                    disk.checkCancelled();
                    throw new IOException("HTTP 传输失败", e);
                }
            }
        }

        private static final class ObserverFailure extends IOException {
            final IOException original;
            ObserverFailure(IOException original) { super(original); this.original = original; }
        }

        private static final class InvalidRange extends IOException {
            InvalidRange(String message) { super(message); }
        }
        // 反爬经验：中科大等镜像站对"浏览器 UA + Range"会拦(403/异常体)，
        // 对 curl/wget 这类下载器 UA 放行 206。用 curl 风格 UA 最稳。
        private static final String UA = "curl/8.5.0 (mirror-export; +https://github.com/aH-git-love/LHM)";

        public RemoteDisk(String url) throws IOException {
            this(url, null, null);
        }

        public RemoteDisk(String url, String cookie, String referer) throws IOException {
            this.url = url;
            this.cookie = cookie;
            this.referer = referer;
            // 构造期尚未返回对象；HEAD 无法由调用方 cancel，保留原 15s 连接 / 30s 读取超时。
            // 线程中断在探测前后检查，阻止后续 GET 探测或重试。
            long s = -1;
            boolean headTried = false;
            IOException headErr = null;
            Request head = beginRequest();
            try {
                HttpURLConnection c = connect(head);
                c.setRequestMethod("HEAD");
                headTried = true;
                int code = c.getResponseCode();
                checkCancelled();
                if (code == 200 || code == 206) {
                    s = c.getContentLengthLong();
                    String accept = c.getHeaderField("Accept-Ranges");
                    if (accept != null && accept.equalsIgnoreCase("none")) rangeOk = false;
                } else if (code != 403 && code != 405 && code != 501) {
                    headErr = httpFail(code, c, url);
                }
            } catch (IOException e) {
                checkCancelled();
                headErr = e;
            } finally {
                finishRequest(head);
            }
            if (s < 0) {
                try {
                    readRange(0, 0);   // 206, 1 字节
                    s = responseTotal;
                    if (s < 0) throw new IOException("Content-Range 缺少远程文件总长度");
                    this.size = s;
                    this.knownSize = s;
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
            this.knownSize = s;
        }

        public void setReadObserver(ReadObserver observer) { this.readObserver = observer; }

        /** 永久取消当前对象，直到无活动请求后显式 resetCancellation；本方法立即返回。 */
        public void cancel() {
            final Request[] requests;
            synchronized (requestLock) {
                if (cancelled) return;
                cancelled = true;
                requestLock.notifyAll();
                requests = activeRequests.toArray(new Request[activeRequests.size()]);
            }
            if (requests.length == 0) return;
            Thread closer = new Thread(new Runnable() {
                @Override public void run() {
                    for (Request request : requests) closeRequest(request);
                }
            }, "remote-disk-cancel");
            closer.setDaemon(true);
            closer.start();
        }

        /** 桌面复用对象时，必须等待原读取线程退出；活动请求期间拒绝清除取消标记。 */
        public void resetCancellation() {
            synchronized (requestLock) {
                if (activeReads != 0 || !activeRequests.isEmpty()) throw new IllegalStateException("远程读取仍在执行");
                cancelled = false;
            }
        }

        private void checkCancelled() throws InterruptedIOException {
            if (cancelled) throw new InterruptedIOException("远程读取已取消");
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("远程读取线程已中断");
        }

        private Request beginRequest() throws IOException {
            synchronized (requestLock) {
                checkCancelled();
                Request request = new Request();
                activeRequests.add(request);
                return request;
            }
        }

        private HttpURLConnection connect(Request request) throws IOException {
            HttpURLConnection c = open(url, cookie, referer);
            synchronized (requestLock) {
                request.connection = c;
                checkCancelled();
            }
            return c;
        }

        private static void closeRequest(Request request) {
            Future<?> future = request.future;
            if (future != null && !future.isDone()) future.cancel(true);
            // Android disconnect 取消底层调用；桌面流的 close 唤醒等待 body 的读线程。
            HttpURLConnection c = request.connection;
            try {
                if (c != null) c.disconnect();
            } finally {
                InputStream in = request.stream;
                if (in != null) try { in.close(); } catch (IOException ignored) { }
            }
        }

        private void finishRequest(Request request) {
            try { closeRequest(request); }
            finally {
                synchronized (requestLock) { activeRequests.remove(request); }
            }
        }

        private Response openRange(Request request, long start, long end) throws IOException {
            if (DesktopHttp.CLIENT != null) return DesktopHttp.open(this, request, start, end);
            HttpURLConnection c = connect(request);
            c.setRequestProperty("Range", "bytes=" + start + "-" + end);
            int code = c.getResponseCode();
            checkCancelled();
            request.stream = code == 206 ? c.getInputStream() : c.getErrorStream();
            return new Response(code, c.getHeaderField("Content-Range"), c.getContentLengthLong());
        }

        private void progress(long offset, long received, long requested) throws IOException {
            checkCancelled();
            ReadObserver observer = readObserver;
            if (observer != null) {
                try { observer.onProgress(offset, received, requested); }
                catch (IOException e) { throw new ObserverFailure(e); }
            }
            checkCancelled();
        }

        private static HttpURLConnection open(String url, String cookie, String referer) throws IOException {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setInstanceFollowRedirects(true);   // 跟随 302 到镜像站
            c.setRequestProperty("User-Agent", UA);
            // 关键：部分镜像站（中科大等）对 Java 默认 UA 的 Range 请求返回 403，
            // 伪成常规浏览器 UA + Accept 头才能拿到 206，不影响链接合法性，纯反爬。
            c.setRequestProperty("Accept", "*/*");
            c.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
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

        private void validateRange(Response response, long start, long end) throws IOException {
            String value = response.contentRange;
            Matcher match = value == null ? null : CONTENT_RANGE.matcher(value);
            if (match == null || !match.matches()) throw new InvalidRange("非法 Content-Range: " + value);
            try {
                long first = Long.parseLong(match.group(1));
                long last = Long.parseLong(match.group(2));
                long total = match.group(3) == null ? -1 : Long.parseLong(match.group(3));
                if (first != start || last != end || last < first || (total >= 0 && last >= total)
                        || (knownSize >= 0 && total >= 0 && total != knownSize)) {
                    throw new InvalidRange("Content-Range 与请求不一致: " + value);
                }
                long length = response.contentLength;
                if (length >= 0 && length != end - start + 1) {
                    throw new InvalidRange("Content-Length 与 Range 长度不一致: " + length);
                }
                responseTotal = total;
            } catch (NumberFormatException e) {
                throw new InvalidRange("Content-Range 数值溢出: " + value);
            }
        }

        private byte[] readRange(long start, long end) throws IOException {
            IOException last = null;
            for (int i = 0; i < RETRIES; i++) {
                Request request = beginRequest();
                try {
                    Response response = openRange(request, start, end);
                    int code = response.code;
                    checkCancelled();
                    if (code == 403 || code == 401 || code == 404 || code == 416) {
                        throw new IOException(describe(code, this.url, request.connection));
                    }
                    if (code != 206) {
                        rangeOk = false;
                        throw new IOException("服务器不支持 Range (HTTP " + code + "), 拒绝全量下载");
                    }
                    validateRange(response, start, end);
                    InputStream in = request.stream;
                    checkCancelled();
                    byte[] buf = new byte[(int) (end - start + 1)];
                    int off = 0;
                    long lastData = System.nanoTime();
                    progress(start, 0, buf.length);
                    while (off < buf.length) {
                        checkCancelled();
                        int n;
                        try {
                            n = in.read(buf, off, Math.min(BODY_BLOCK, buf.length - off));
                        } catch (SocketTimeoutException timeout) {
                            checkCancelled();
                            if (System.nanoTime() - lastData >= READ_IDLE_NS) throw timeout;
                            continue;
                        }
                        checkCancelled();
                        if (n < 0) break;
                        if (n == 0) continue;
                        off += n;
                        lastData = System.nanoTime();
                        progress(start, off, buf.length);
                    }
                    if (off < buf.length) throw new IOException("响应不完整: 期望" + buf.length + "实收" + off);
                    return buf;
                } catch (ObserverFailure e) {
                    throw e.original;
                } catch (IOException e) {
                    for (Throwable cause = e; cause != null; cause = cause.getCause()) {
                        if (cause instanceof InterruptedException) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                    checkCancelled();
                    if (e instanceof InterruptedIOException && !(e instanceof SocketTimeoutException)) throw e;
                    if (e instanceof InvalidRange) throw e;
                    last = e;
                } finally {
                    finishRequest(request);
                }
                if (i + 1 < RETRIES) {
                    synchronized (requestLock) {
                        checkCancelled();
                        try { requestLock.wait(800L * (i + 1)); }
                        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                        checkCancelled();
                    }
                }
            }
            throw last != null ? last : new IOException("GET 请求失败");
        }

        @Override public long size() { return size; }
        public boolean rangeOk() { return rangeOk; }

        @Override
        public byte[] read(long offset, int length) throws IOException {
            synchronized (requestLock) { checkCancelled(); activeReads++; }
            try {
                if (offset < 0 || length < 0) throw new IOException("非法 Range 参数");
                if (offset >= size || length == 0) return new byte[0];
                long end = offset + Math.min((long) length, size - offset) - 1;
                return readRange(offset, end);
            } finally {
                synchronized (requestLock) { activeReads--; }
            }
        }

        @Override
        public byte[] read(long offset, long length) throws IOException {
            if (length < 0 || length > Integer.MAX_VALUE) throw new IOException("非法单次读取长度: " + length);
            return read(offset, (int) length);
        }
    }

    /** 本地文件直读(测试用)。 */
    public static class FileDisk implements Disk, java.io.Closeable {
        private final java.io.RandomAccessFile f;
        private final long size;
        public FileDisk(String path) throws IOException {
            f = new java.io.RandomAccessFile(path, "r");
            size = f.length();
        }
        @Override public void close() throws IOException { f.close(); }
        @Override public long size() { return size; }
        @Override
        public byte[] read(long offset, int length) throws IOException {
            if (offset < 0 || length < 0) throw new IOException("Invalid file range");
            if (offset >= size || length == 0) return new byte[0];
            int want = (int) Math.min((long) length, size - offset);
            byte[] b = new byte[want];
            java.nio.ByteBuffer buffer = java.nio.ByteBuffer.wrap(b);
            java.nio.channels.FileChannel channel = f.getChannel();
            int received = 0;
            while (buffer.hasRemaining()) {
                int n = channel.read(buffer, offset + received);
                if (n < 0) break;
                if (n == 0) throw new IOException("File read made no progress");
                received += n;
            }
            if (received == want) return b;
            return java.util.Arrays.copyOf(b, received);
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