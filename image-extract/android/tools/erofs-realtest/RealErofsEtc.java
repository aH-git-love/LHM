package com.fj.imgextract;

import java.util.List;

/** 诊断: 列出 etc 目录所有 dirent 名字与 nid, 定位 build.prop。 */
public class RealErofsEtc {
    public static void main(String[] args) throws Exception {
        String img = args[0];
        long base = Long.parseLong(args[1]);
        SparseImage sp = new SparseImage(new RangeClient.FileDisk(img));
        Erofs fs = new Erofs(sp, base);
        Erofs.Entry etc = fs.find("etc");
        if (etc == null) { System.out.println("无 etc"); System.exit(1); }
        Erofs.Inode ei = fs.readInode(etc.nid);
        System.out.println("etc nid=" + etc.nid + " size=" + ei.size + " layout=" + ei.datalayout
                + " rawBlk=" + ei.rawBlkAddr + " version=" + ei.version);
        // 读原始目录数据
        byte[] data = fs.readFile(ei);
        System.out.println("etc 数据长度=" + data.length);
        // dirent 结构直接解析
        int firstOff = Erofs.le16(data, 8);
        int nd = firstOff / 12;
        System.out.println("first nameoff=" + firstOff + " ndirents=" + nd);
        int found = 0;
        for (int i = 0; i < nd; i++) {
            int e = i * 12;
            long nid = Erofs.le64(data, e);
            int nameoff = Erofs.le16(data, e + 8);
            int ft = data[e + 10] & 0xFF;
            int nextOff = (i + 1 < nd) ? Erofs.le16(data, (i + 1) * 12 + 8) : data.length;
            if (nextOff <= nameoff) nextOff = data.length;
            String nm = new String(data, nameoff, nextOff - nameoff, java.nio.charset.StandardCharsets.UTF_8);
            if (nm.contains("build.prop") || nm.contains(".prop") || nm.contains("NOTICE") || i < 8) {
                System.out.printf("  [%d] nid=%d nameoff=%d ft=%d name=%s%n", i, nid, nameoff, ft, nm);
                found++;
            }
        }
        System.out.println("已显示 dirent: " + found);
    }
}