package com.fj.imgextract;

/** 诊断: dump etc inode 原始字节 + inline 数据区。 */
public class RealErofsDump4 {
    public static void main(String[] args) throws Exception {
        String img = args[0];
        long base = Long.parseLong(args[1]);
        SparseImage sp = new SparseImage(new RangeClient.FileDisk(img));
        // etc nid=128 (从 Java 侧 root 列表拿到的 nid)
        long nid = Long.parseLong(args[2]);
        Erofs fs = new Erofs(sp, base);
        Erofs.Inode in = fs.readInode(nid);
        System.out.println("inode: nid=" + nid + " layout=" + in.datalayout + " size=" + in.size
                + " rawBlk=" + in.rawBlkAddr + " version=" + in.version + " xattrIsize=" + in.xattrIsize
                + " mode=" + Integer.toOctalString(in.mode));
        long loc = base + (nid << 5);
        System.out.println("iloc=" + loc);
        byte[] io = sp.read(loc, 96);
        dump("inode区96B", io, 0);
        // inline 数据: compact inode 32B + xattr
        long doff = loc + 32 + in.xattrIsize;
        System.out.println("inline data @ " + doff);
        byte[] d = sp.read(doff, 64);
        dump("inline前64B", d, 0);
        // 完整读 2261B 验证
        byte[] full = fs.readFile(in);
        System.out.println("readFile len=" + full.length + " head=" + hex(full, 0, 48));
    }
    static void dump(String label, byte[] b, int o) {
        System.out.println("=== " + label + " ===");
        for (int i = 0; i < Math.min(b.length, 64); i += 16) {
            StringBuilder h = new StringBuilder();
            for (int j = 0; j < 16 && i + j < b.length; j++) h.append(String.format("%02x ", b[i + j] & 0xFF));
            System.out.printf("%04x  %s%n", i, h);
        }
    }
    static String hex(byte[] b, int o, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = o; i < Math.min(o + n, b.length); i++) {
            char c = (char) (b[i] & 0xFF);
            sb.append(c >= 32 && c < 127 ? c : '.');
        }
        return sb.toString();
    }
}