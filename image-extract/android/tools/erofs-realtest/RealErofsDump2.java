package com.fj.imgextract;

/** dump erofs inode 表区, 对照内核布局逆向。 */
public class RealErofsDump2 {
    public static void main(String[] args) throws Exception {
        String img = args[0];
        long base = Long.parseLong(args[1]);
        SparseImage sp = new SparseImage(new RangeClient.FileDisk(img));
        // inode 表从 base 起始 (meta_blkaddr=0), v1 inode 32B
        byte[] area = sp.read(base, 8192);
        System.out.println("=== base+0..8192 inode 区 ===");
        for (int i = 0; i < 8192; i += 16) {
            StringBuilder h = new StringBuilder();
            for (int j = 0; j < 16; j++) h.append(String.format("%02x ", area[i + j] & 0xFF));
            System.out.printf("%04x  %s%n", i, h);
        }
        // root inode @ nid 43: 43*32=1376
        int[] probe = {0, 1024, 1376, 2048, 4096};
        for (int off : probe) {
            byte[] io = sp.read(base + off, 64);
            int fmt = le16(io, 0) & 0xFF;
            int mode = (int) le32(io, 4);
            long size = le32(io, 16);
            System.out.printf("probe %d: fmt=%d mode=%o size=%d%n", off, fmt, mode, size);
        }
    }
    static int le16(byte[] b, int o) { return (b[o] & 0xFF) | ((b[o+1] & 0xFF) << 8); }
    static long le32(byte[] b, int o) { return (b[o] & 0xFFL) | ((b[o+1] & 0xFFL) << 8) | ((b[o+2] & 0xFFL) << 16) | ((b[o+3] & 0xFFL) << 24); }
}