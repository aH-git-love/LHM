package com.fj.imgextract;

import java.util.List;

/** 诊断: lib64 目录 116 项内找 libxmi 文件, 测 lookup。 */
public class RealErofsL64 {
    public static void main(String[] args) throws Exception {
        String img = args[0];
        long base = Long.parseLong(args[1]);
        SparseImage sp = new SparseImage(new RangeClient.FileDisk(img));
        Erofs fs = new Erofs(sp, base);
        Erofs.Entry lib64 = fs.find("lib64");
        System.out.println("lib64 nid=" + lib64.nid + " size=" + lib64.size);
        List<Erofs.Entry> list = fs.listDir(lib64.nid);
        System.out.println("listDir 项数: " + list.size());
        int hits = 0;
        for (Erofs.Entry e : list) {
            if (e.name.contains("libxmi") || e.name.contains("sqlite")) {
                System.out.println("  " + e.name + " (" + e.size + ")");
                hits++;
            }
        }
        System.out.println("含 libxmi/sqlite 项: " + hits);
        // 直接测 lookup
        for (String want : new String[]{"libxmi_high_dynamic_range_cdsp.so", "sqlite3.so", "libxmi_hdr_bokeh.so"}) {
            long n = fs.lookupDbg(lib64.nid, want);
            System.out.println("lookup(" + want + ") -> " + n);
        }
        System.exit(0);
    }
}