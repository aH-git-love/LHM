package com.fj.imgextract;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 流媒体音视频分离：通用方案，yt-dlp 负责拉流、ffmpeg 负责转封装/抽轨。
 *
 * 覆盖 YouTube / B站 / 网易云 / QQ音乐 / 抖音 等绝大多数带直链的站点；
 * 新站 yt-dlp 没内置就走 generic 提取器。
 *
 * mp3 这一步强制：无论原音频是 m4a/opus/webm，都用 ffmpeg 重编码成 mp3，
 * 绕开平台 VIP 限制（VIP 只限制在线播放鉴权，拿到流就是文件，转码不被锁）。
 *
 * 依赖探测：
 *  - python3 + 可 import yt_dlp：优先，不需要单独下 exe
 *  - 否则用 ./tools/yt-dlp.exe（打包时一起带）
 *  - ffmpeg 同理优先 PATH，其次 ./tools/ffmpeg.exe
 *  - 两者都没有时尝试自动下载到 ./tools（Windows 用 build 脚本的 7z 同款逻辑在桌面端由用户点按钮触发）
 */
final class MediaExtractor {

    /** 抽出来的媒体类型。 */
    enum Kind { AUDIO, VIDEO, AUTO }

    interface Reporter {
        void log(String s);
    }

    /** 工具缺失时的可读错误。 */
    static final class MissingTool extends Exception {
        MissingTool(String m) { super(m); }
    }

    private MediaExtractor() { }

    /**
     * 找到 yt-dlp 的调用参数数组；都找不到抛错。
     * 优先级：自带 exe（始终最新）> python -m yt_dlp。
     * 自带 exe 优先，避免系统旧的 yt_dlp 模块被 YouTube 等封锁。
     */
    static String[] ytDlpBin() throws MissingTool {
        File exe = localTool("yt-dlp.exe");
        if (exe != null) return new String[]{exe.getAbsolutePath()};
        String py = findExe("python3");
        if (py != null && hasModule(py, "yt_dlp")) return new String[]{py, "-m", "yt_dlp"};
        String py2 = findExe("python");
        if (py2 != null && hasModule(py2, "yt_dlp")) return new String[]{py2, "-m", "yt_dlp"};
        throw new MissingTool("需要 yt-dlp：点「下载组件」把 yt-dlp.exe 放进工具目录，或 `pip install yt-dlp`");
    }

    /** 找到 ffmpeg；PATH 优先，其次自带 exe。 */
    static String ffmpegBin() throws MissingTool {
        String p = findExe("ffmpeg");
        if (p != null) return p;
        File exe = localTool("ffmpeg.exe");
        if (exe != null) return exe.getAbsolutePath();
        throw new MissingTool("需要 ffmpeg：下载 ffmpeg 静态版，或点「下载组件」放进工具目录");
    }

    /**
     * 执行分离。同步跑，调用方自己包 SwingWorker。
     *
     * @param url   直链/分享链接
     * @param outDir 输出目录
     * @param kind  AUDIO 只出 mp3；VIDEO 出 mp4（视频+音频原画质重封装）；AUTO 由 yt-dlp 决定
     * @param r     日志回调
     * @return 生成的文件
     */
    static File extract(String url, File outDir, Kind kind, Reporter r) throws Exception {
        return extract(url, outDir, kind, null, r);
    }

    /**
     * @param cookiesBrowser 传 "chrome"/"edge"/"firefox" 就用该浏览器登录态取 cookies，
     *                       能拿到需要登录/VIP 才能听的高码率音轨；null 表示匿名。
     */
    static File extract(String url, File outDir, Kind kind, String cookiesBrowser, Reporter r) throws Exception {
        outDir.mkdirs();
        String[] ytdlp = ytDlpBin();
        String ff = ffmpegBin();

        // 文件名模板：标题 [id].ext，后面按实际产物 rename 成 .mp3/.mp4
        File tmpl = new File(outDir, "%(title)s [%(id)s].%(ext)s");

        List<String> cmd = new ArrayList<>();
        for (String s : ytdlp) cmd.add(s);
        cmd.add("--no-playlist");
        cmd.add("--ignore-errors");
        cmd.add("--no-warnings");
        if (url.toLowerCase().startsWith("file://")) cmd.add("--enable-file-urls");
        if (cookiesBrowser != null && !cookiesBrowser.isEmpty()) {
            cmd.add("--cookies-from-browser");
            cmd.add(cookiesBrowser);
            r.log("使用 " + cookiesBrowser + " 的登录态 cookies（可解需要登录/VIP 的音源）");
        }
        if (kind == Kind.VIDEO) {
            // 视频：选最好 mp4 合并流，下载后 ffmpeg 重封装成 mp4
            cmd.add("-f");
            cmd.add("bv*+ba/best");
            cmd.add("-o");
            cmd.add(tmpl.getAbsolutePath());
        } else {
            // 音频优先独立音轨，没有就下整个 best，后面 ffmpeg 抽音轨转 mp3
            cmd.add("-f");
            cmd.add("bestaudio/best");
            cmd.add("-o");
            cmd.add(tmpl.getAbsolutePath());
        }
        cmd.add(url);

        r.log("调用 yt-dlp 拉流...");
        // 只认本次新生成的文件，避免挑到目录里的旧产物
        long before = System.currentTimeMillis();
        java.util.Set<String> pre = snapshot(outDir);
        run(cmd, r);

        File got = latestNew(outDir, pre, before);
        if (got == null || !got.isFile()) {
            throw new IOException("没拿到任何文件，链接可能失效或需要登录(cookies)");
        }
        r.log("已下载: " + got.getName() + "  " + RangeClient.humanSize(got.length()));

        if (kind == Kind.VIDEO) {
            if (isExt(got, "mp4")) return got;   // 已经是 mp4，直接用
            File mp4 = renameExt(got, "mp4");
            run(List.of(ff, "-y", "-i", got.getAbsolutePath(),
                    "-c", "copy", mp4.getAbsolutePath()), r);
            if (!mp4.equals(got)) got.delete();
            r.log("完成: " + mp4.getName() + "  " + RangeClient.humanSize(mp4.length()));
            return mp4;
        }

        // 音频：统一转 mp3（128k 足够，体积友好）
        // 注意判断的是「下载到的文件」后缀，不是改名后的目标名
        if (isExt(got, "mp3")) {
            r.log("已经是 mp3，跳过转码");
            return got;
        }
        File mp3 = renameExt(got, "mp3");
        r.log("转 mp3 (ffmpeg)...");
        run(List.of(ff, "-y", "-i", got.getAbsolutePath(),
                "-vn", "-codec:a", "libmp3lame", "-b:a", "128k", mp3.getAbsolutePath()), r);
        if (!mp3.equals(got)) got.delete();
        r.log("完成: " + mp3.getName() + "  " + RangeClient.humanSize(mp3.length()));
        return mp3;
    }

    /** 弹幕/标题探测：用于 UI 预览，不下载。返回简短信息或 null。 */
    static String probe(String url, Reporter r) {
        try {
            String[] ytdlp = ytDlpBin();
            List<String> cmd = new ArrayList<>();
            for (String s : ytdlp) cmd.add(s);
            cmd.add("--no-warnings");
            cmd.add("--print");
            cmd.add("%(title)s||%(duration>%H:%M:%S)s||%(ext)s");
            cmd.add(url);
            String out = runCapture(cmd);
            return out.trim();
        } catch (Exception e) {
            return null;
        }
    }

    // ---------- 内部 ----------

    /** 记录目录现有文件名，用于事后判断哪些是新拉下来的。 */
    private static java.util.Set<String> snapshot(File dir) {
        java.util.Set<String> s = new java.util.HashSet<>();
        File[] fs = dir.listFiles();
        if (fs != null) for (File f : fs) s.add(f.getName());
        return s;
    }

    /** 本次运行新出现的、体积最大的媒体文件（yt-dlp 可能多文件，取主产物）。 */
    private static File latestNew(File dir, java.util.Set<String> before, long t0) {
        File[] fs = dir.listFiles((d, n) ->
                !n.startsWith("%") && !n.endsWith(".part") && !n.endsWith(".ytdl"));
        if (fs == null) return null;
        File best = null;
        long bestScore = -1;
        for (File f : fs) {
            boolean fresh = !before.contains(f.getName()) || f.lastModified() >= t0 - 2000;
            if (!fresh || !f.isFile() || f.length() == 0) continue;
            // 优先非缩略图/字幕，取最大
            String n = f.getName().toLowerCase();
            if (n.endsWith(".jpg") || n.endsWith(".webp") || n.endsWith(".vtt")
                    || n.endsWith(".srt") || n.endsWith(".json")) continue;
            if (f.length() > bestScore) { bestScore = f.length(); best = f; }
        }
        return best;
    }

    private static boolean isExt(File f, String ext) {
        return f != null && f.getName().toLowerCase().endsWith("." + ext.toLowerCase());
    }

    private static File renameExt(File f, String ext) {
        String name = f.getName();
        int dot = name.lastIndexOf('.');
        String stem = dot < 0 ? name : name.substring(0, dot);
        return new File(f.getParentFile(), stem + "." + ext);
    }

    private static void run(List<String> cmd, Reporter r) throws IOException, InterruptedException {
        r.log("> " + String.join(" ", cmd));
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (!line.isEmpty()) r.log(line);
            }
        }
        int code = p.waitFor();
        if (code != 0) throw new IOException("进程退出码 " + code);
    }

    private static String runCapture(List<String> cmd) throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append("\n");
        }
        p.waitFor();
        return sb.toString();
    }

    private static String findExe(String name) {
        String p = System.getenv("PATH");
        if (p == null) return null;
        for (String dir : p.split(File.pathSeparator)) {
            for (String cand : new String[]{name, name + ".exe"}) {
                File f = new File(dir, cand);
                if (f.isFile() && f.canExecute()) return f.getAbsolutePath();
            }
        }
        return null;
    }

    /** 组件目录：固定放用户目录，不随启动位置漂移。 */
    static File toolsDir() {
        return new File(System.getProperty("user.home"), ".imgextract" + File.separator + "tools");
    }

    private static File localTool(String name) {
        File f = new File(toolsDir(), name);
        if (f.isFile()) return f;
        // 兼容旧的手工放置：程序目录下 tools/
        File alt = new File(System.getProperty("user.dir"), "tools" + File.separator + name);
        return alt.isFile() ? alt : null;
    }

    private static boolean hasModule(String py, String mod) {
        try {
            Process p = new ProcessBuilder(py, "-c", "import " + mod).start();
            return p.waitFor() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    // ============ 组件自取（首次用） ============

    /** 需要下载的两个组件。ffmpeg 默认走国内可达的 npm 镜像（含 ffmpeg.exe 的 tgz），更快更稳。 */
    private static final String YTDLP_URL =
            "https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp.exe";
    private static final String FFMPEG_TGZ_URL =
            "https://registry.npmmirror.com/@ffmpeg-installer/win32-x64/-/win32-x64-4.1.0.tgz";

    /** 缺哪个下哪个；全部就绪返回 null，否则返回提示。 */
    static String ensureTools(Reporter r) throws IOException {
        File tools = toolsDir();
        tools.mkdirs();
        File ytdlp = new File(tools, "yt-dlp.exe");
        File ffmpeg = new File(tools, "ffmpeg.exe");

        if (!ytdlp.isFile()) {
            r.log("下载 yt-dlp.exe ...");
            download(YTDLP_URL, ytdlp, r);
        }
        if (!ffmpeg.isFile()) {
            r.log("下载 ffmpeg (npmmirror / @ffmpeg-installer) ...");
            File tgz = new File(tools, "ffmpeg-win.tgz");
            download(FFMPEG_TGZ_URL, tgz, r);
            r.log("解包 ffmpeg ...");
            untarFfmpeg(tgz, ffmpeg);
            tgz.delete();
        }
        return null;
    }

    private static void download(String url, File dest, Reporter r) throws IOException {
        java.net.HttpURLConnection c =
                (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(15000);
        c.setReadTimeout(120000);
        try (java.io.InputStream in = c.getInputStream();
             java.io.FileOutputStream out = new java.io.FileOutputStream(dest)) {
            byte[] buf = new byte[65536];
            int n;
            long total = 0;
            while ((n = in.read(buf)) > 0) { out.write(buf, 0, n); total += n; }
            r.log("  已保存 " + dest.getName() + "  " + RangeClient.humanSize(total));
        }
        if (c.getResponseCode() >= 400) dest.delete();
    }

    /** npm 包里是 package/ffmpeg.exe，从 tar.gz 里挑出来。 */
    private static void untarFfmpeg(File tgz, File out) throws IOException {
        try (java.io.InputStream fin = new java.io.FileInputStream(tgz);
             java.util.zip.GZIPInputStream gz = new java.util.zip.GZIPInputStream(fin, 65536)) {
            byte[] hdr = new byte[512];
            while (true) {
                int got = readFully(gz, hdr, 512);
                if (got < 512) break;
                boolean zero = true;
                for (byte b : hdr) if (b != 0) { zero = false; break; }
                if (zero) break;
                String name = tarString(hdr, 0, 100);
                long size = parseOctal(hdr, 124, 12);
                char type = (char) (hdr[156] & 0xff);
                String norm = name.replace('\\', '/');
                if ((type == '0' || type == 0) && norm.endsWith("ffmpeg.exe")) {
                    long remain = size;
                    try (java.io.FileOutputStream fos = new java.io.FileOutputStream(out)) {
                        byte[] buf = new byte[65536];
                        while (remain > 0) {
                            int n = gz.read(buf, 0, (int) Math.min(buf.length, remain));
                            if (n < 0) break;
                            fos.write(buf, 0, n);
                            remain -= n;
                        }
                    }
                    return;
                }
                // 跳过文件内容（512 对齐）
                long skip = ((size + 511) / 512) * 512;
                while (skip > 0) {
                    long s = gz.skip(skip);
                    if (s <= 0) { if (readFully(gz, hdr, 1) < 1) return; s = 1; }
                    skip -= s;
                }
            }
        }
        throw new IOException("ffmpeg 包里没找到 ffmpeg.exe");
    }

    private static int readFully(java.io.InputStream in, byte[] b, int len) throws IOException {
        int off = 0;
        while (off < len) {
            int n = in.read(b, off, len - off);
            if (n < 0) break;
            off += n;
        }
        return off;
    }

    private static String tarString(byte[] h, int off, int len) {
        int end = off;
        while (end < off + len && h[end] != 0) end++;
        return new String(h, off, end - off, java.nio.charset.StandardCharsets.UTF_8);
    }

    private static long parseOctal(byte[] h, int off, int len) {
        long v = 0;
        int i = off;
        while (i < off + len && (h[i] == ' ' || h[i] == 0)) i++;
        for (; i < off + len; i++) {
            byte b = h[i];
            if (b < '0' || b > '7') break;
            v = v * 8 + (b - '0');
        }
        return v;
    }
}
