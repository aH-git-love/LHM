package com.fj.imgextract;

/** dump lib64 目录块原始字节。 */
public class RealErofsL64b {
    public static void main(String[] args) throws Exception {
        String img = args[0];
        long base = Long.parseLong(args[1]);
        SparseImage sp = new SparseImage(new RangeClient.FileDisk(img));
        Erofs fs = new Erofs(sp, base);
        Erofs.Entry lib64 = fs.find("lib64");
        Erofs.Inode in = fs.readInode(lib64.nid);
        System.out.println("nid=" + lib64.nid + " size=" + in.size + " layout=" + in.datalayout
                + " rawBlk=" + in.rawBlkAddr + " xattr=" + in.xattrIsize);
        byte[] d = fs.readFile(in);
        System.out.println("data len=" + d.length);
        // 块 0 前 64B
        for (int i = 0; i < 64; i += 16) {
            StringBuilder h = new StringBuilder();
            for (int j = 0; j < 16; j++) h.append(String.format("%02x ", d[i + j] & 0xFF));
            System.out.printf("%04x  %s%n", i, h);
        }
        // 名字区边界: dirent[0].nameoff
        System.out.println("block0 dirent[0].nameoff @8 = " + Erofs.le16(d, 8));
        System.out.println("block1 offset=" + Math.min(4096, d.length) + " dirent[0].nameoff = " + Erofs.le16(d, 4096 + 8));
        System.exit(0);
    }
}