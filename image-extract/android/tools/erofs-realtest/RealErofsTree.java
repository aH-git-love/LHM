package com.fj.imgextract;

import java.util.List;

/** 探索 erofs system 分区目录树。 */
public class RealErofsTree {
    public static void main(String[] args) throws Exception {
        String img = args[0];
        long base = Long.parseLong(args[1]);
        SparseImage sp = new SparseImage(new RangeClient.FileDisk(img));
        Erofs fs = new Erofs(sp, base);
        String[] dirs = {"", "etc", "bin", "apex", "app", "lib", "lib64", "system", "system/etc"};
        for (String d : dirs) {
            try {
                Erofs.Entry e = d.isEmpty() ? null : fs.find(d);
                long nid = d.isEmpty() ? fs.getRootNid() : e.nid;
                List<Erofs.Entry> list = fs.listDir(nid);
                StringBuilder sb = new StringBuilder("/" + d + " (" + list.size() + "): ");
                int shown = 0;
                for (Erofs.Entry en : list) {
                    if (en.name.equals(".") || en.name.equals("..")) continue;
                    if (shown < 25) { sb.append(en.name).append("(").append(en.size).append(") "); shown++; }
                }
                System.out.println(sb);
            } catch (Exception ex) {
                System.out.println("/" + d + " ERROR: " + ex.getMessage());
            }
        }
    }
}