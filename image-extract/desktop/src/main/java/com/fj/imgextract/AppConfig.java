package com.fj.imgextract;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Properties;

/**
 * 桌面端 UI 偏好持久化：背景图、字体家族、字号、毛玻璃强度、输出目录。
 *
 * 存在 <可移植根>/.ImgExtract/ui.properties（可移植根优先取 exe 同目录，
 * 见 Locations），不写 user.home / %LOCALAPPDATA%，换机器删这个目录即回默认。
 */
final class AppConfig {

    private static final File DIR = Locations.dataDir();
    private static final File FILE = Locations.uiConfigFile();
    private static final Properties P = new Properties();

    /** 背景图绝对路径；空串表示用内置渐变。 */
    static String bgImage = "";
    /** 字体家族名；空串表示用内置中文字体栈。 */
    static String fontFamily = "";
    /** 基础字号。 */
    static int fontSize = 13;
    /** 面板不透明度 0.35 ~ 1.0，越小越透。 */
    static float glassAlpha = 0.78f;
    /** 背景图模糊半径（0 = 不模糊）。 */
    static int bgBlur = 6;
    /** 上次选择的输出目录；空串表示用 exe/jar 同目录下的 ImgExtract_out。 */
    static String outDir = "";

    private AppConfig() { }

    static void load() {
        try {
            if (FILE.isFile()) {
                try (InputStream in = new FileInputStream(FILE)) {
                    P.load(in);
                }
            }
            bgImage = P.getProperty("bg.image", "");
            fontFamily = P.getProperty("font.family", "");
            fontSize = parseInt(P.getProperty("font.size"), 13);
            glassAlpha = parseFloat(P.getProperty("glass.alpha"), 0.78f);
            bgBlur = parseInt(P.getProperty("bg.blur"), 6);
            outDir = P.getProperty("out.dir", "");
        } catch (Exception ignored) {
            // 配置坏了就当默认，不能因为读配置失败起不来
        }
    }

    static void save() {
        try {
            DIR.mkdirs();
            P.setProperty("bg.image", bgImage == null ? "" : bgImage);
            P.setProperty("font.family", fontFamily == null ? "" : fontFamily);
            P.setProperty("font.size", String.valueOf(fontSize));
            P.setProperty("glass.alpha", String.valueOf(glassAlpha));
            P.setProperty("bg.blur", String.valueOf(bgBlur));
            P.setProperty("out.dir", outDir == null ? "" : outDir);
            try (OutputStream out = new FileOutputStream(FILE)) {
                P.store(out, "ImgExtract desktop UI prefs");
            }
        } catch (Exception ignored) {
        }
    }

    /** 背景图文件存在才返回，避免配置文件指向已删的图。 */
    static File bgFile() {
        if (bgImage == null || bgImage.isEmpty()) return null;
        File f = new File(bgImage);
        return f.isFile() ? f : null;
    }

    private static int parseInt(String s, int d) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return d; }
    }

    private static float parseFloat(String s, float d) {
        try { return Float.parseFloat(s.trim()); } catch (Exception e) { return d; }
    }
}
