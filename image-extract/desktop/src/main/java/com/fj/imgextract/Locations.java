package com.fj.imgextract;

import java.io.File;

/**
 * 统一的可移植目录根：所有用户数据（偏好、缓存、工具下载）都落在这里，
 * 不再碰 user.home / %LOCALAPPDATA% / C:\Users\...。
 *
 * 优先级：
 *   1) 启动参数 -Dimgextract.home=<目录>  → 用户放 exe 的那一层（单文件 exe 会传这个）
 *   2) jar 所在目录的父目录（自带 JRE 的目录版：<app>/lib/ImgExtract.jar -> <app>）
 *   3) 当前工作目录
 * 最后一级叫 .ImgExtract，放在上面选出的根目录下。
 */
final class Locations {
    private static final File ROOT = resolveRoot();

    private Locations() { }

    private static File resolveRoot() {
        String home = System.getProperty("imgextract.home", "").trim();
        if (!home.isEmpty()) {
            File h = new File(home);
            if (h.isDirectory()) return h;
        }
        try {
            String p = DesktopGui.class.getProtectionDomain()
                    .getCodeSource().getLocation().toURI().getPath();
            File here = new File(p).getParentFile();
            if (here != null && here.isDirectory()) return here;
        } catch (Exception ignored) { }
        return new File(".");
    }

    /** 数据根目录：<根>/.ImgExtract */
    static File dataDir() {
        return new File(ROOT, ".ImgExtract");
    }

    /** UI 偏好：<根>/.ImgExtract/ui.properties */
    static File uiConfigFile() {
        return new File(dataDir(), "ui.properties");
    }

    /** 工具缓存（yt-dlp / ffmpeg）：<根>/.ImgExtract/tools */
    static File toolsDir() {
        return new File(dataDir(), "tools");
    }

    /** 解析/中转临时文件：<根>/.ImgExtract/tmp */
    static File tmpDir() {
        File d = new File(dataDir(), "tmp");
        d.mkdirs();
        return d;
    }

    /**
     * 进程启动时调用：把 JVM 的 java.io.tmpdir 也指到可移植目录，
     * 免得解压/JAR 缓存之类偷偷写 %TEMP%。
     */
    static void adoptTempDir() {
        try {
            File d = tmpDir();
            if (d.isDirectory()) System.setProperty("java.io.tmpdir", d.getAbsolutePath());
        } catch (Exception ignored) { }
    }
}
