package com.fj.imgextract;

/** 读取 erofs system 分区 etc/build.prop 并验证内容。 */
public class RealErofsProp {
    public static void main(String[] args) throws Exception {
        String img = args[0];
        long base = Long.parseLong(args[1]);
        SparseImage sp = new SparseImage(new RangeClient.FileDisk(img));
        Erofs fs = new Erofs(sp, base);

        Erofs.Entry e = fs.find("etc/build.prop");
        if (e == null) { System.out.println("FAIL: 找不到 etc/build.prop"); System.exit(1); }
        Erofs.Inode in = fs.readInode(e.nid);
        System.out.println("build.prop: size=" + e.size + " layout=" + in.datalayout
                + " rawBlk=" + in.rawBlkAddr + " mode=" + Integer.toOctalString(in.mode));
        byte[] d = fs.readFile(in);
        System.out.println("读取字节: " + d.length);
        String s = new String(d, java.nio.charset.StandardCharsets.UTF_8);
        int hits = 0;
        for (String line : s.split("\n")) {
            if (line.startsWith("ro.build.version.release") || line.startsWith("ro.product.model")
                    || line.startsWith("ro.build.display.id") || line.startsWith("ro.build.version.incremental")
                    || line.startsWith("ro.product.name") || line.startsWith("ro.build.version.sdk")) {
                System.out.println("  " + line.trim());
                hits++;
            }
        }
        System.out.println(hits > 0 ? "PROP: 内容读取成功" : "PROP: 内容为空/异常");
        // 校验文件头 16B
        System.out.println("头16B: " + hex(d, 0, 16));
        System.exit(hits > 0 ? 0 : 1);
    }
    static String hex(byte[] b, int o, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = o; i < Math.min(o + n, b.length); i++) sb.append(String.format("%02x", b[i] & 0xFF));
        return sb.toString();
    }
}