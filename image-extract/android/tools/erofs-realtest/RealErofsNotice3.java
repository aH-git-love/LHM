package com.fj.imgextract;

/** 定位 NOTICE.xml.gz 真实数据 (inline 区 vs 块 4297)。 */
public class RealErofsNotice3 {
    public static void main(String[] args) throws Exception {
        String img = args[0];
        long base = Long.parseLong(args[1]);
        SparseImage sp = new SparseImage(new RangeClient.FileDisk(img));
        Erofs fs = new Erofs(sp, base);
        Erofs.Entry e = fs.find("etc/NOTICE.xml.gz");
        long loc = base + (e.nid << 5);
        // 1) inode 后内联区 (xattr 16B + 数据)
        byte[] inline = sp.read(loc + 48, 4096);
        System.out.println("inline[0:16]=" + hex(inline, 0, 16));
        // 2) 假设数据从 iu=4297 块开始
        byte[] blk = sp.read(base + 4297L * 4096, 4096);
        System.out.println("blk4297[0:32]=" + hex(blk, 0, 32));
        // 找 1f 8b gzip 头
        for (int scan = 0; scan + 2 <= 4096; scan++) {
            if ((inline[scan] & 0xFF) == 0x1F && (inline[scan + 1] & 0xFF) == 0x8B) {
                System.out.println("inline 内 gzip 头 @ " + scan);
                break;
            }
            if ((blk[scan] & 0xFF) == 0x1F && (blk[scan + 1] & 0xFF) == 0x8B) {
                System.out.println("blk4297 内 gzip 头 @ " + scan);
                break;
            }
        }
        System.exit(0);
    }
    static String hex(byte[] b, int o, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = o; i < Math.min(o + n, b.length); i++) sb.append(String.format("%02x", b[i] & 0xFF));
        return sb.toString();
    }
}