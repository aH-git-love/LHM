package com.fj.imgextract;

import java.util.Arrays;

/** 逐步诊断 build.prop 的压缩映射与 LZ4 解压。 */
public class RealErofsDbg {
    public static void main(String[] args) throws Exception {
        String img = args[0];
        long base = Long.parseLong(args[1]);
        SparseImage sp = new SparseImage(new RangeClient.FileDisk(img));
        Erofs fs = new Erofs(sp, base);
        Erofs.Entry e = fs.find("etc/build.prop");
        Erofs.Inode in = fs.readInode(e.nid);
        System.out.println("size=" + in.size + " layout=" + in.datalayout + " rawBlk=" + in.rawBlkAddr);
        long inodeEnd = fs.ilocOf(e.nid) + 32 + in.xattrIsize;
        long mhOff = (inodeEnd + 7) & ~7L;
        byte[] mh = sp.read(mhOff, 8);
        System.out.println("map header: " + hex(mh));
        int hAdvise = Erofs.le16(mh, 4);
        int hAlg = mh[6] & 0xFF;
        int hCl = mh[7] & 0x0F;
        System.out.println("advise=0x" + Integer.toHexString(hAdvise) + " alg=" + hAlg + " clusterlo=" + hCl);
        long ebase = 8 + ((inodeEnd + 7) & ~7L);
        System.out.println("ebase=" + ebase);
        // 手动 map lcn 0,1,2
        for (long la : new long[]{0, 4096, 8192}) {
            try {
                long[] ext = fs.mapBlocksDbg(in, la, ebase, 12, (hAdvise & 1) != 0, (hAdvise & 2) != 0);
                System.out.println("la=" + la + " -> la0=" + ext[0] + " llen=" + ext[1] + " pblk=" + ext[2] + " plen=" + ext[3]);
            } catch (Exception ex) {
                System.out.println("la=" + la + " ERR: " + ex.getMessage());
            }
        }
        // LZ4 直接解码测试: pblk=12108? 先读一块看看
        System.exit(0);
    }
    static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(b.length, 64); i++) sb.append(String.format("%02x", b[i] & 0xFF)).append(' ');
        return sb.toString();
    }
}