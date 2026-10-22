package com.fj.imgextract;

/** dump super.img 内 erofs superblock 完整字节 + root inode 区, 用于逆向布局。 */
public class RealErofsDump {
    public static void main(String[] args) throws Exception {
        String img = args[0];
        long base = Long.parseLong(args[1]);
        SparseImage sp = new SparseImage(new RangeClient.FileDisk(img));
        byte[] sb = sp.read(base + 1024, 128);
        System.out.println("=== superblock 128B @ base+" + base + " ===");
        for (int i = 0; i < 128; i += 16) {
            StringBuilder h = new StringBuilder();
            for (int j = 0; j < 16; j++) h.append(String.format("%02x ", sb[i + j] & 0xFF));
            System.out.printf("%04x  %s%n", i, h);
        }
        // 尝试几个候选字段
        int rootNid16 = le16(sb, 14);
        long packedNid = le64(sb, 88);
        long inos = le64(sb, 16);
        long blocks = le32(sb, 36);
        long metaBlk = le32(sb, 40);
        long xattrBlk = le32(sb, 44);
        System.out.println("root_nid(16bit@14)=" + rootNid16 + " packed_nid(@88)=" + packedNid
                + " inos=" + inos + " blocks=" + blocks + " metaBlk=" + metaBlk + " xattrBlk=" + xattrBlk);
        // dump meta 区前 256B (meta_blkaddr=0? 则看 base+0)
        byte[] meta = sp.read(base, 512);
        System.out.println("=== base 前 512B ===");
        for (int i = 0; i < 64; i += 16) {
            StringBuilder h = new StringBuilder();
            for (int j = 0; j < 16; j++) h.append(String.format("%02x ", meta[i + j] & 0xFF));
            System.out.printf("%04x  %s%n", i, h);
        }
    }
    static int le16(byte[] b, int o) { return (b[o] & 0xFF) | ((b[o+1] & 0xFF) << 8); }
    static long le32(byte[] b, int o) { return (b[o] & 0xFFL) | ((b[o+1] & 0xFFL) << 8) | ((b[o+2] & 0xFFL) << 16) | ((b[o+3] & 0xFFL) << 24); }
    static long le64(byte[] b, int o) { long v=0; for (int i=7;i>=0;i--) v=(v<<8)|(b[o+i]&0xFF); return v; }
}