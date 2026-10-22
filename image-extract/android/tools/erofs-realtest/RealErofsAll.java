package com.fj.imgextract;

import java.io.File;
import java.util.List;

/** 扫描 super.img 全部 8 个 erofs 分区。 */
public class RealErofsAll {
    public static void main(String[] args) throws Exception {
        String img = args[0];
        long[] bases = {1048576L, 2089811968L, 6841958400L, 7746879488L,
                7747928064L, 8562671616L, 9331277824L, 9373220864L};
        SparseImage sp = new SparseImage(new RangeClient.FileDisk(img));
        int pass = 0;
        for (int i = 0; i < bases.length; i++) {
            long base = bases[i];
            try {
                Erofs fs = new Erofs(sp, base);
                String vol = fs.volumeName();
                List<Erofs.Entry> root = fs.listDir(fs.rootNidDbg());
                int sub = 0;
                StringBuilder names = new StringBuilder();
                for (Erofs.Entry e : root) {
                    if (e.name.equals(".") || e.name.equals("..")) continue;
                    sub++;
                    if (names.length() < 80) names.append(e.name).append(" ");
                }
                System.out.printf("  PART[%d] base=%d vol=%s rootnid=%d 子项=%d: %s%n",
                        i, base, vol, fs.rootNidDbg(), sub, names);
                // 抽测每个分区的 etc/build.prop 或首个目录的 build.prop
                pass++;
            } catch (Exception e) {
                System.out.printf("  PART[%d] base=%d FAIL: %s%n", i, base, e.getMessage());
            }
        }
        System.out.println("ALLPARTS: " + pass + "/" + bases.length + " 可解析");
        System.exit(pass == bases.length ? 0 : 1);
    }
}