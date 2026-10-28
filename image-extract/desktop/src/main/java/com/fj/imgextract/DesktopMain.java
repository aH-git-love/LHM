package com.fj.imgextract;

/**
 * 桌面版入口: 无参数或 gui -> 图形界面; 有参数 -> 命令行。
 */
public class DesktopMain {
    public static void main(String[] args) {
        // 在任何文件操作前，把临时目录迁到可移植位置（不再写 %TEMP% / C 盘）
        Locations.adoptTempDir();
        if (args.length == 0) {
            DesktopGui.main(args);
            return;
        }
        if ("gui".equalsIgnoreCase(args[0]) || "--gui".equalsIgnoreCase(args[0])) {
            String[] rest = new String[args.length - 1];
            System.arraycopy(args, 1, rest, 0, rest.length);
            DesktopGui.main(rest);
            return;
        }
        // --dir <目录> 一定进图形界面（命令行版用 --lsdir/--copydir）
        for (String a : args) {
            if ("--dir".equals(a)) {
                DesktopGui.main(args);
                return;
            }
        }
        int code = DesktopCli.run(args);
        if (code != 0) System.exit(code);
    }
}
