package com.fj.imgextract;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 统一文件系统视图: 把 erofs / ext4 / fat32 / ntfs 都套成"目录 + 条目 + 读文件"。
 * 桌面端靠它做到和手机端一样的文件级浏览; 分区表 (GPT/MBR/VHD/VHDX) 也在这里识别。
 */
public class FsBrowser {

    /** 一个可浏览的目录条目。 */
    public static class FsEntry {
        public String name;
        public String path;      // 分区内完整路径
        public boolean dir;
        public long size;
        public int type;         // FS 原始 type
        public Object handle;    // 各 FS 自己的 Entry/Inode 句柄

        public FsEntry(String name, String path, boolean dir, long size, int type, Object h) {
            this.name = name;
            this.path = path;
            this.dir = dir;
            this.size = size;
            this.type = type;
            this.handle = h;
        }
    }

    /** 已打开的文件系统实例。 */
    public static class Fs {
        public final String kind;         // erofs / ext4 / fat32 / ntfs
        public final RangeClient.Disk disk;
        public final long base;
        public final String label;
        private final Object impl;

        Fs(String kind, RangeClient.Disk disk, long base, String label, Object impl) {
            this.kind = kind;
            this.disk = disk;
            this.base = base;
            this.label = label;
            this.impl = impl;
        }

        /** 读软链接目标 (非软链返回 null)。 */
        public String readLink(String path) throws IOException {
            if ("erofs".equals(kind)) {
                Erofs fs = (Erofs) impl;
                Erofs.Entry e = fs.find(path);
                if (e == null || e.type != 3) return null;
                return new String(fs.readFile(fs.readInode(e.nid))).trim();
            } else if ("ext4".equals(kind)) {
                Ext4 fs = (Ext4) impl;
                Ext4.Entry e = fs.find(path);
                if (e == null || e.type != 7) return null;
                return new String(fs.readFile(e)).trim();
            }
            return null;   // fat32/ntfs 暂不解析
        }

        /**
         * 把路径里的软链接全部展开 (Android system 里 /etc -> /system/etc 这种很常见)。
         * 最多 8 层, 防环。
         */
        public String resolve(String path) throws IOException {
            if (path == null || path.isEmpty()) return "";
            String cur = path.startsWith("/") ? path.substring(1) : path;
            for (int guard = 0; guard < 8; guard++) {
                String[] parts = cur.split("/");
                StringBuilder acc = new StringBuilder();
                boolean jumped = false;
                for (int i = 0; i < parts.length; i++) {
                    if (parts[i].isEmpty()) continue;
                    String probe = acc.length() == 0 ? parts[i] : acc + "/" + parts[i];
                    String target = readLink(probe);
                    if (target == null) {
                        acc.setLength(0);
                        acc.append(probe);
                        continue;
                    }
                    // 拼接剩余部分
                    StringBuilder nb = new StringBuilder(target);
                    for (int j = i + 1; j < parts.length; j++) {
                        if (parts[j].isEmpty()) continue;
                        if (nb.length() > 0 && nb.charAt(nb.length() - 1) != '/') nb.append('/');
                        nb.append(parts[j]);
                    }
                    String nt = nb.toString();
                    cur = nt.startsWith("/") ? nt.substring(1) : nt;
                    jumped = true;
                    break;
                }
                if (!jumped) return acc.toString();
            }
            return cur;
        }

        public List<FsEntry> list(String dir) throws IOException {
            dir = resolve(dir);
            List<FsEntry> out = new ArrayList<>();
            String prefix = dir.isEmpty() ? "" : (dir.endsWith("/") ? dir : dir + "/");
            if ("erofs".equals(kind)) {
                Erofs fs = (Erofs) impl;
                long nid;
                if (dir.isEmpty()) {
                    nid = fs.rootNidDbg();
                } else {
                    Erofs.Entry de = fs.find(dir);
                    if (de == null) throw new IOException("目录不存在: " + dir);
                    nid = de.nid;
                }
                for (Erofs.Entry e : fs.listDir(nid)) {
                    if (e.name.equals(".") || e.name.equals("..")) continue;
                    out.add(new FsEntry(e.name, prefix + e.name, e.type == 2, e.size, e.type, e));
                }
            } else if ("ext4".equals(kind)) {
                Ext4 fs = (Ext4) impl;
                long ino;
                if (dir.isEmpty()) {
                    ino = 2;
                } else {
                    Ext4.Entry de = fs.find(dir);
                    if (de == null) throw new IOException("目录不存在: " + dir);
                    ino = de.ino;
                }
                for (Ext4.Entry e : fs.listDir(ino)) {
                    if (e.name.equals(".") || e.name.equals("..")) continue;
                    out.add(new FsEntry(e.name, prefix + e.name, e.type == 2, e.size, e.type, e));
                }
            } else if ("fat32".equals(kind)) {
                Fat32 fs = (Fat32) impl;
                long cl;
                if (dir.isEmpty()) {
                    cl = fs.rootCluster();
                } else {
                    Fat32.DirEntry de = fs.find(dir);
                    if (de == null) throw new IOException("目录不存在: " + dir);
                    cl = de.firstCluster;
                }
                for (Fat32.DirEntry e : fs.listDir(cl)) {
                    if (e.name.equals(".") || e.name.equals("..")) continue;
                    out.add(new FsEntry(e.name, prefix + e.name, e.isDir, e.size, e.isDir ? 2 : 1, e));
                }
            } else if ("ntfs".equals(kind)) {
                Ntfs fs = (Ntfs) impl;
                long rec;
                if (dir.isEmpty()) {
                    rec = 5;
                } else {
                    Ntfs.Entry de = fs.find(dir);
                    if (de == null) throw new IOException("目录不存在: " + dir);
                    rec = de.recNo;
                }
                for (Ntfs.Entry e : fs.listDir(rec)) {
                    if (e.name.equals(".") || e.name.equals("..")) continue;
                    out.add(new FsEntry(e.name, prefix + e.name, e.isDir, e.size, e.isDir ? 2 : 1, e));
                }
            }
            return out;
        }

        /** 按分区内路径读整个文件内容。 */
        public byte[] readFile(String pathIn) throws IOException {
            String path = resolve(pathIn);
            if ("erofs".equals(kind)) {
                Erofs fs = (Erofs) impl;
                Erofs.Entry e = fs.find(path);
                if (e == null) throw new IOException("不存在: " + path);
                return fs.readFile(fs.readInode(e.nid));
            } else if ("ext4".equals(kind)) {
                Ext4 fs = (Ext4) impl;
                Ext4.Entry e = fs.find(path);
                if (e == null) throw new IOException("不存在: " + path);
                return fs.readFile(e);
            } else if ("fat32".equals(kind)) {
                Fat32 fs = (Fat32) impl;
                Fat32.DirEntry e = fs.find(path);
                if (e == null) throw new IOException("不存在: " + path);
                return fs.readFile(e);
            } else {
                Ntfs fs = (Ntfs) impl;
                Ntfs.Entry e = fs.find(path);
                if (e == null) throw new IOException("不存在: " + path);
                return fs.readFile(e);
            }
        }

        public void readFileTo(String path, OutputStream os) throws IOException {
            byte[] d = readFile(path);
            os.write(d);
            os.flush();
        }
    }

    /** 分区表 / 容器里的一个"可提取单元"。 */
    public static class Unit {
        public String name;
        public String kind;      // partition / vhd / vhdx
        public long start;       // 字节偏移 (vhd/vhdx 为 0, 逻辑视图就是内容)
        public long size;
        public String fsType;    // erofs/ext4/fat32/ntfs/unknown
        public String note;

        public Unit(String name, String kind, long start, long size, String fsType, String note) {
            this.name = name;
            this.kind = kind;
            this.start = start;
            this.size = size;
            this.fsType = fsType;
            this.note = note == null ? "" : note;
        }
    }

    // ==================== 打开 FS ====================

    public static Fs open(RangeClient.Disk disk, long base, String kind, String label) throws IOException {
        switch (kind) {
            case "erofs":
                return new Fs("erofs", disk, base, label, new Erofs(disk, base));
            case "ext4":
                return new Fs("ext4", disk, base, label, new Ext4(disk, base));
            case "fat32":
                return new Fs("fat32", disk, base, label, new Fat32(disk, base));
            case "ntfs":
                return new Fs("ntfs", disk, base, label, new Ntfs(disk, base));
            default:
                throw new IOException("不支持的文件系统: " + kind);
        }
    }

    /** 按探测类型打开; 返回 null 表示类型不认识。 */
    public static Fs openAuto(RangeClient.Disk disk, long base, String fsType, String label) throws IOException {
        if (fsType == null) return null;
        String t = fsType.toLowerCase();
        if (t.startsWith("erofs")) return open(disk, base, "erofs", label);
        if (t.startsWith("ext")) return open(disk, base, "ext4", label);
        if (t.startsWith("fat")) return open(disk, base, "fat32", label);
        if (t.startsWith("ntfs")) return open(disk, base, "ntfs", label);
        return null;
    }

    // ==================== 分区表 / 容器 ====================

    /** 解析 GPT/MBR/VHD/VHDX, 返回可浏览单元列表。 */
    public static List<Unit> units(RangeClient.Disk disk) throws IOException {
        List<Unit> out = new ArrayList<>();
        PartitionTable.Result pt = PartitionTable.parse(disk);
        if (pt.parts != null && !pt.parts.isEmpty()) {
            for (PartitionTable.Part p : pt.parts) {
                String nm = (p.gptName != null && !p.gptName.isEmpty()) ? p.gptName : p.typeName();
                out.add(new Unit(nm, "partition", p.startByte(), p.size(), p.fsType,
                        "#" + p.idx + " " + p.typeName() + (p.logical ? " (逻辑)" : "")));
            }
            return out;
        }
        Container.VhdView vhd = Container.VhdView.detect(disk);
        if (vhd != null) {
            out.add(new Unit("VHD 内容", "vhd", 0, vhd.size(), probe(disk, 0), "动态/固定 VHD"));
            return out;
        }
        Container.VhdxView vhdx = Container.VhdxView.detect(disk);
        if (vhdx != null) {
            out.add(new Unit("VHDX 内容", "vhdx", 0, vhdx.size(), probe(disk, 0), "VHDX 逻辑视图"));
            return out;
        }
        return out;
    }

    /** 在 base 偏移处探测文件系统类型 (读超块)。 */
    public static String probe(RangeClient.Disk disk, long base) {
        try {
            byte[] b0 = disk.read(base, 512);
            if (b0.length >= 512) {
                String oem = new String(b0, 3, Math.min(8, b0.length - 3));
                if (oem.startsWith("NTFS")) return "ntfs";
                // FAT32: OEM 五花八门, 用 BPB 合法性 + 结尾 0x55AA 判断
                int bps = le16(b0, 11);
                int spc = b0[13] & 0xFF;
                int fatSz = (int) (le32(b0, 36) & 0xFFFFFFFFL);
                boolean bootSig = (b0[510] & 0xFF) == 0x55 && (b0[511] & 0xFF) == 0xAA;
                boolean bpbOk = (bps == 512 || bps == 1024 || bps == 2048 || bps == 4096)
                        && spc > 0 && fatSz > 0;
                if (bootSig && bpbOk && le32(b0, 0) != 0x464C457FL) return "fat32";
            }
            byte[] b = disk.read(base + 1024, 4);
            if (b.length == 4 && (b[0] & 0xFF) == 0xE2 && (b[1] & 0xFF) == 0xE1
                    && (b[2] & 0xFF) == 0xF5 && (b[3] & 0xFF) == 0xE0) return "erofs";
            byte[] e = disk.read(base + 1024 + 0x38, 2);
            if (e.length == 2 && (e[0] & 0xFF) == 0x53 && (e[1] & 0xFF) == 0xEF) return "ext4";
        } catch (IOException ignored) {
        }
        return "unknown";
    }

    private static int le16(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8);
    }

    private static long le32(byte[] b, int o) {
        return (b[o] & 0xFFL) | ((b[o + 1] & 0xFFL) << 8)
                | ((b[o + 2] & 0xFFL) << 16) | ((b[o + 3] & 0xFFL) << 24);
    }

    /** 把 FS 原始 type 转成中文说明。 */
    public static String typeName(int type) {
        switch (type) {
            case 1: return "文件";
            case 2: return "目录";
            case 3: return "软链";
            case 7: return "软链";
            default: return "";
        }
    }
}
