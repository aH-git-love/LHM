package com.fj.imgextract;

import java.util.ArrayList;
import java.util.List;

/** 读取 super.img 内 erofs 分区 superblock 字段。 */
public class RealErofsSb {
    public static void main(String[] args) throws Exception {
        String img = args[0];
        SparseImage sp = new SparseImage(new RangeClient.FileDisk(img));
        long[] bases = {1048576L, 2089811968L, 6841958400L, 7746879488L, 7747928064L, 8562671616L, 9331277824L, 9373220864L};
        for (long base : bases) {
            byte[] sb = sp.read(base + 1024, 128);
            int magic = le32(sb, 0);
            int blkszbits = sb[12] & 0xFF;
            int roCompat = le32(sb, 80);
            long inos = le64(sb, 16);
            long blocks = le32(sb, 36);
            long metaBlk = le32(sb, 40);
            System.out.printf("base=%d magic=0x%08x blkszbits=%d inos=%d blocks=%d metaBlk=%d roCompat=0x%08x%n",
                    base, magic, blkszbits, inos, blocks, metaBlk, roCompat);
        }
    }
    static int le32(byte[] b, int o) { return (b[o] & 0xFF) | ((b[o+1] & 0xFF) << 8) | ((b[o+2] & 0xFF) << 16) | ((b[o+3] & 0xFF) << 24); }
    static long le64(byte[] b, int o) { long v=0; for (int i=7;i>=0;i--) v=(v<<8)|(b[o+i]&0xFF); return v; }
}