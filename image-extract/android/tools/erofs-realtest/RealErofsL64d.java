package com.fj.imgextract;

/** 官方移植: 逐块遍历 lib64 目录, 打印全部名字+长度。 */
public class RealErofsL64d {
    public static void main(String[] args) throws Exception {
        String img = args[0];
        long base = Long.parseLong(args[1]);
        SparseImage sp = new SparseImage(new RangeClient.FileDisk(img));
        Erofs fs = new Erofs(sp, base);
        Erofs.Entry lib64 = fs.find("lib64");
        byte[] d = fs.readFile(fs.readInode(lib64.nid));
        int blk = 4096;
        System.out.println("data len=" + d.length);
        long offset = 0;
        int total = 0;
        while (offset < d.length) {
            long maxsize = Math.min(d.length - offset, blk);
            int b = (int) offset;
            int nameoff0 = Erofs.le16(d, b + 8);
            System.out.println("== 块 @" + offset + " maxsize=" + maxsize + " de0.nameoff=" + nameoff0);
            if (nameoff0 < 12 || nameoff0 >= maxsize) { System.out.println("  非法, 停止"); break; }
            int end = b + nameoff0;   // 块内 dirent 区上界
            int de = b;
            int idx = 0;
            while (de + 12 <= end) {
                long nid = Erofs.le64(d, de);
                int nameoff = Erofs.le16(d, de + 8);
                int ft = d[de + 10] & 0xFF;
                int namelen;
                if (de + 24 >= end) namelen = strnlen(d, b + nameoff, (int) maxsize - nameoff);
                else namelen = Erofs.le16(d, de + 12 + 8) - nameoff;
                if (nameoff + namelen > maxsize || namelen > 255) {
                    System.out.println("  [!] bogus @idx" + idx + " nameoff=" + nameoff + " namelen=" + namelen);
                    break;
                }
                String name = new String(d, b + nameoff, namelen, java.nio.charset.StandardCharsets.UTF_8);
                if (idx < 4 || name.contains("libxmi") || name.contains("sqlite"))
                    System.out.println("  [" + idx + "] nid=" + nid + " off=" + nameoff + " len=" + namelen + " ft=" + ft + " name=" + name);
                de += 12;
                idx++;
                total++;
                if (idx > 300) { System.out.println("  超限"); break; }
            }
            System.out.println("  块内项数=" + idx);
            offset += maxsize;
        }
        System.out.println("TOTAL dirent=" + total);
        System.exit(0);
    }
    static int strnlen(byte[] d, int start, int max) {
        int n = 0;
        while (n < max && d[start + n] != 0) n++;
        return n;
    }
}