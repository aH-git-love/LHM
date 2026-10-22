package com.fj.imgextract;

/** 定位 erofs root inode 并解析 v1/v2 布局。 */
public class RealErofsDump3 {
    public static void main(String[] args) throws Exception {
        String img = args[0];
        long base = Long.parseLong(args[1]);
        SparseImage sp = new SparseImage(new RangeClient.FileDisk(img));
        // erofs v1 inode 32B, 顺序存放; nid 43 -> 43*32
        long off = base + 43L * 32;
        byte[] io = sp.read(off, 128);
        System.out.println("root inode @ " + off + ":");
        for (int i = 0; i < 64; i += 16) {
            StringBuilder h = new StringBuilder();
            for (int j = 0; j < 16; j++) h.append(String.format("%02x ", io[i + j] & 0xFF));
            System.out.printf("%04x  %s%n", i, h);
        }
        int fmt = le16(io, 0);
        int xattr = le16(io, 2);
        long mode = le32(io, 4);
        int nlink = le16(io, 8);
        long size = le32(io, 16);
        long u = le32(io, 20);
        long ino = le64(io, 24);
        System.out.printf("fmt=0x%04x xattr=%d mode=%o nlink=%d size=%d u=%d ino=%d%n",
                fmt, xattr, mode, nlink, size, u, ino);
    }
    static int le16(byte[] b, int o) { return (b[o] & 0xFF) | ((b[o+1] & 0xFF) << 8); }
    static long le32(byte[] b, int o) { return (b[o] & 0xFFL) | ((b[o+1] & 0xFFL) << 8) | ((b[o+2] & 0xFFL) << 16) | ((b[o+3] & 0xFFL) << 24); }
    static long le64(byte[] b, int o) { long v=0; for (int i=7;i>=0;i--) v=(v<<8)|(b[o+i]&0xFF); return v; }
}