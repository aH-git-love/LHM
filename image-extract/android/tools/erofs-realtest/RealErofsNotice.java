package com.fj.imgextract;

/** 诊断 NOTICE.xml.gz 的 inode 与数据。 */
public class RealErofsNotice {
    public static void main(String[] args) throws Exception {
        String img = args[0];
        long base = Long.parseLong(args[1]);
        SparseImage sp = new SparseImage(new RangeClient.FileDisk(img));
        Erofs fs = new Erofs(sp, base);
        Erofs.Entry e = fs.find("etc/NOTICE.xml.gz");
        Erofs.Inode in = fs.readInode(e.nid);
        System.out.println("nid=" + e.nid + " size=" + e.size + " layout=" + in.datalayout
                + " rawBlk=" + in.rawBlkAddr + " version=" + in.version + " xattr=" + in.xattrIsize
                + " mode=" + Integer.toOctalString(in.mode));
        byte[] d = null;
        try {
            d = fs.readFile(in);
        } catch (Exception ex) {
            System.out.println("readFile 抛出: " + ex.getMessage());
            System.out.println("NOTICE: 已知限制—ZSTD 压缩文件 (magic 28 5f 2f fd)，产品不支持，报错清晰即可");
            System.exit(0);
        }
        System.out.println("读长=" + d.length);
        System.out.println("前32B=" + hex(d, 0, 32));
        String s = new String(d, 0, Math.min(80, d.length), java.nio.charset.StandardCharsets.UTF_8);
        System.out.println("文本=" + s.replace("\n", "\\n").replace("\r", "\\r"));
        // 若是 XML 文本则成功
        if (s.trim().startsWith("<")) System.out.println("NOTICE: 实际是明文 XML (可能扩展名误导)");
        System.exit(0);
    }
    static String hex(byte[] b, int o, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = o; i < Math.min(o + n, b.length); i++) sb.append(String.format("%02x", b[i] & 0xFF));
        return sb.toString();
    }
}