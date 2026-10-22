package com.fj.imgextract;

/** dump lib64 目录数据各 4K 块开头。 */
public class RealErofsL64c {
    public static void main(String[] args) throws Exception {
        String img = args[0];
        long base = Long.parseLong(args[1]);
        SparseImage sp = new SparseImage(new RangeClient.FileDisk(img));
        Erofs fs = new Erofs(sp, base);
        Erofs.Entry lib64 = fs.find("lib64");
        byte[] d = fs.readFile(fs.readInode(lib64.nid));
        System.out.println("data len=" + d.length);
        for (int blk = 0; blk * 4096 < d.length; blk++) {
            int o = blk * 4096;
            int l = Math.min(4096, d.length - o);
            System.out.println("=== 块" + blk + " @ " + o + " (len " + l + ") ===");
            StringBuilder h = new StringBuilder();
            for (int j = 0; j < Math.min(l, 48); j++) h.append(String.format("%02x ", d[o + j] & 0xFF));
            System.out.println(h);
            int no = Erofs.le16(d, o + 8);
            System.out.println("dirent[0].nameoff=" + no + " => 假设ndirents=" + (no / 12));
        }
        // 直接统计: 整块0 的 dirent 数组区 (0..firstOff)
        int f0 = Erofs.le16(d, 8);
        System.out.println("块0 firstOff=" + f0 + " ndirents=" + (f0 / 12));
        // 名字区 1392.. data.length: 抓最后 300B
        System.out.println("名字区尾部: " + new String(d, d.length - 120, 120).replace("\n", "\\n"));
        System.exit(0);
    }
}