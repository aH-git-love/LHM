package com.fj.imgextract;

/** dump NOTICE.xml.gz 原始 inode 字节。 */
public class RealErofsNotice2 {
    public static void main(String[] args) throws Exception {
        String img = args[0];
        long base = Long.parseLong(args[1]);
        SparseImage sp = new SparseImage(new RangeClient.FileDisk(img));
        Erofs fs = new Erofs(sp, base);
        Erofs.Entry e = fs.find("etc/NOTICE.xml.gz");
        System.out.println("nid=" + e.nid);
        long loc = base + (e.nid << 5);
        byte[] io = sp.read(loc, 32);
        for (int i = 0; i < 32; i += 16) {
            StringBuilder h = new StringBuilder();
            for (int j = 0; j < 16; j++) h.append(String.format("%02x ", io[i + j] & 0xFF));
            System.out.printf("%04x  %s%n", i, h);
        }
        int fmt = Erofs.le16(io, 0);
        System.out.println("fmt=0x" + Integer.toHexString(fmt) + " version=" + (fmt & 1)
                + " layout=" + ((fmt >> 1) & 7) + " xa=" + Erofs.le16(io, 2)
                + " size=" + Erofs.le32(io, 8) + " iu=" + Erofs.le32(io, 16));
        System.exit(0);
    }
}