package com.fj.imgextract;

/** 诊断: dump build.prop 压缩 inode 及后部索引区。 */
public class RealErofsDump5 {
    public static void main(String[] args) throws Exception {
        String img = args[0];
        long base = Long.parseLong(args[1]);
        SparseImage sp = new SparseImage(new RangeClient.FileDisk(img));
        Erofs fs = new Erofs(sp, base);
        long nid = Long.parseLong(args[2]);
        Erofs.Inode in = fs.readInode(nid);
        System.out.println("build.prop inode: layout=" + in.datalayout + " size=" + in.size
                + " iu(compressed_blocks?)=" + in.rawBlkAddr + " version=" + in.version
                + " xattrIsize=" + in.xattrIsize);
        long loc = base + (nid << 5);
        System.out.println("iloc=" + loc);
        byte[] io = sp.read(loc, 96);
        dump("inode区96B", io);
        long idx = loc + (in.version == 1 ? 64 : 32) + in.xattrIsize;
        System.out.println("压缩索引区 @ " + idx);
        byte[] a = sp.read(idx, 128);
        dump("索引区前128B", a);
    }
    static void dump(String label, byte[] b) {
        System.out.println("=== " + label + " ===");
        for (int i = 0; i < Math.min(b.length, 96); i += 16) {
            StringBuilder h = new StringBuilder();
            for (int j = 0; j < 16 && i + j < b.length; j++) h.append(String.format("%02x ", b[i + j] & 0xFF));
            System.out.printf("%04x  %s%n", i, h);
        }
    }
}