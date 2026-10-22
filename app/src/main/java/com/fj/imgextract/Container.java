package com.fj.imgextract;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * VHD / VHDX 容器随机访问层。
 * 把容器包装成 Disk, 上层 MBR/GPT/文件系统解析完全透明。
 */
public class Container {

    /** VHD 视图: 固定(fixed)直读 / 动态(dynamic) BAT 映射。 */
    public static class VhdView implements RangeClient.Disk {
        private final RangeClient.Disk img;
        private final int type;          // 2=fixed 3=dynamic
        private final long size;         // 逻辑大小
        private final int blockSize;
        private final long batOffset;
        private final int maxEntries;
        private final int bitmapBytes;
        private final long[] bat;

        private VhdView(RangeClient.Disk img, byte[] footer) throws IOException {
            this.img = img;
            this.type = be32(footer, 60);
            this.size = be64(footer, 48);
            long dataOff = be64(footer, 16);
            if (type == 3) {
                byte[] hdr = img.read(dataOff, 1024);
                this.blockSize = be32(hdr, 32);
                this.batOffset = be64(hdr, 16);
                this.maxEntries = be32(hdr, 28);
                this.bat = new long[maxEntries];
                byte[] raw = img.read(batOffset, (long) maxEntries * 4);
                for (int i = 0; i < maxEntries; i++) bat[i] = be32(raw, i * 4) & 0xFFFFFFFFL;
                int spb = blockSize / 512;
                this.bitmapBytes = ((spb / 8 + 511) / 512) * 512;
            } else {
                this.blockSize = 0;
                this.batOffset = 0;
                this.maxEntries = 0;
                this.bat = null;
                this.bitmapBytes = 0;
            }
        }

        public static VhdView detect(RangeClient.Disk img) throws IOException {
            long total = img.size();
            if (total < 512) return null;
            byte[] footer = img.read(total - 512, 512);
            if (!new String(footer, 0, 8).equals("conectix")) return null;
            int t = be32(footer, 60);
            if (t != 2 && t != 3) return null;
            return new VhdView(img, footer);
        }

        private long blockPhys(int idx) throws IOException {
            if (bat == null || idx >= bat.length) return -1;
            long v = bat[idx];
            if (v == 0xFFFFFFFFL) return -1;
            return v * 512;
        }

        @Override public long size() { return size; }
        public int type() { return type; }

        @Override
        public byte[] read(long offset, int length) throws IOException {
            if (type == 2) return img.read(offset, length);
            byte[] out = new byte[length];
            int filled = 0;
            long pos = offset;
            int remaining = length;
            while (remaining > 0) {
                int blockIdx = (int) (pos / blockSize);
                int inBlock = (int) (pos % blockSize);
                long phys = blockPhys(blockIdx);
                int n = Math.min(blockSize - inBlock, remaining);
                if (phys < 0) {
                    System.arraycopy(new byte[n], 0, out, filled, n); // 全零
                } else {
                    long dataOff = phys + bitmapBytes;
                    byte[] chunk = img.read(dataOff + inBlock, n);
                    System.arraycopy(chunk, 0, out, filled, chunk.length);
                }
                filled += n;
                pos += n;
                remaining -= n;
            }
            return out;
        }

        @Override
        public byte[] read(long offset, long length) throws IOException {
            if (length > Integer.MAX_VALUE) throw new IOException("read too big");
            return read(offset, (int) length);
        }
    }

    /** VHDX 视图: region table -> BAT(1MB 单位) -> metadata。 */
    public static class VhdxView implements RangeClient.Disk {
        private final RangeClient.Disk img;
        private long size;
        private int blockSize;
        private final long batOffset;
        private final int batEntries;
        private final int bitmapBytes;
        private final long[] bat;

        private VhdxView(RangeClient.Disk img, byte[] fh, long batOff, int batLen, long metaOff) throws IOException {
            this.img = img;
            this.blockSize = 32 * 1024 * 1024;
            this.size = 0;
            this.batOffset = batOff;
            this.batEntries = batLen / 8;
            // metadata: FileParameters + VirtualDiskSize
            byte[] md = img.read(metaOff, 36864);
            int count = le16(md, 10);
            for (int i = 0; i < Math.min(count, 64); i++) {
                int off = 32 + i * 32;
                byte[] guid = new byte[16];
                System.arraycopy(md, off, guid, 0, 16);
                int itemOff = le32(md, off + 16);
                int itemLen = le32(md, off + 20);
                if (guidMatch(guid, "CAA167DEFC014DA080623509CF2AA4A1")) {
                    byte[] d = img.read(metaOff + itemOff, Math.min(itemLen, 8));
                    if (d.length >= 4) blockSize = le32(d, 0);
                } else if (guidMatch(guid, "2FA5424CCD1B4876B2115DBED83BF4B8")) {
                    byte[] d = img.read(metaOff + itemOff, Math.min(itemLen, 8));
                    if (d.length >= 8) size = le64(d, 0);
                }
            }
            if (blockSize <= 0 || size <= 0) throw new IOException("VHDX metadata 解析失败");
            byte[] raw = img.read(batOff, (long) batEntries * 8);
            bat = new long[batEntries];
            for (int i = 0; i < batEntries; i++) bat[i] = le64(raw, i * 8);
            int spb = blockSize / 512;
            this.bitmapBytes = ((spb / 8 + 511) / 512) * 512;
        }

        public static VhdxView detect(RangeClient.Disk img) throws IOException {
            long total = img.size();
            if (total < 0x10000 + 4096) return null;
            byte[] fh = img.read(0, 512);
            if (!new String(fh, 0, 8).equals("vhdxfile")) return null;
            byte[] rt = img.read(0x10000, 4096);
            if (!new String(rt, 0, 4).equals("regi")) return null;
            int count = le32(rt, 8);
            long batOff = -1; int batLen = 0; long metaOff = -1;
            for (int i = 0; i < Math.min(count, 16); i++) {
                int e = 16 + i * 32;
                byte[] guid = new byte[16];
                System.arraycopy(rt, e, guid, 0, 16);
                long off = le64(rt, e + 16);
                int len = le32(rt, e + 24);
                if (guidMatch(guid, "2DC27766F62342009D64115E9BFD4A08")) { batOff = off; batLen = len; }
                else if (guidMatch(guid, "8B7CA20647904B9AB8FE575F050F886E")) metaOff = off;
            }
            if (batOff < 0 || metaOff < 0) return null;
            return new VhdxView(img, fh, batOff, batLen, metaOff);
        }

        @Override public long size() { return size; }

        @Override
        public byte[] read(long offset, int length) throws IOException {
            byte[] out = new byte[length];
            int filled = 0;
            long pos = offset;
            int remaining = length;
            while (remaining > 0) {
                long blockIdx = pos / blockSize;
                int inBlock = (int) (pos % blockSize);
                int n = Math.min(blockSize - inBlock, remaining);
                if (blockIdx >= bat.length) {
                    System.arraycopy(new byte[n], 0, out, filled, n);
                } else {
                    long v = bat[(int) blockIdx];
                    boolean present = ((v >>> 63) & 1) == 1;
                    if (!present) {
                        System.arraycopy(new byte[n], 0, out, filled, n);
                    } else {
                        long phys = (v & ((1L << 63) - 1)) * 1024 * 1024;
                        byte[] chunk = img.read(phys + bitmapBytes + inBlock, n);
                        System.arraycopy(chunk, 0, out, filled, chunk.length);
                    }
                }
                filled += n;
                pos += n;
                remaining -= n;
            }
            return out;
        }

        @Override
        public byte[] read(long offset, long length) throws IOException {
            if (length > Integer.MAX_VALUE) throw new IOException("read too big");
            return read(offset, (int) length);
        }
    }

    // ---------- 字节序工具 ----------
    static int be16(byte[] b, int o) {
        return ((b[o] & 0xFF) << 8) | (b[o + 1] & 0xFF);
    }
    static int be32(byte[] b, int o) {
        return ((b[o] & 0xFF) << 24) | ((b[o + 1] & 0xFF) << 16) | ((b[o + 2] & 0xFF) << 8) | (b[o + 3] & 0xFF);
    }
    static long be64(byte[] b, int o) {
        long v = 0;
        for (int i = 0; i < 8; i++) v = (v << 8) | (b[o + i] & 0xFF);
        return v;
    }
    static int le16(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8);
    }
    static int le32(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
    }
    static long le64(byte[] b, int o) {
        long v = 0;
        for (int i = 7; i >= 0; i--) v = (v << 8) | (b[o + i] & 0xFF);
        return v;
    }
    static String guidToHex(byte[] g) {
        // 前3字段小端还原为显示顺序
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("%08X", le32(g, 0))).append("-")
          .append(String.format("%04X", le16(g, 4))).append("-")
          .append(String.format("%04X", le16(g, 6))).append("-")
          .append(String.format("%02X", g[8] & 0xFF)).append(String.format("%02X", g[9] & 0xFF)).append("-");
        for (int i = 10; i < 16; i++) sb.append(String.format("%02X", g[i] & 0xFF));
        return sb.toString();
    }
    static boolean guidMatch(byte[] g, String hexUpper) {
        // hexUpper: 标准 GUID 大写无连字符(32字符), 与文件内存储(前3字段小端)比较
        // 先构造文件内格式再逐字节比
        byte[] f = new byte[16];
        int p = 0;
        String h = hexUpper;
        f[0] = (byte) Integer.parseInt(h.substring(6, 8), 16);
        f[1] = (byte) Integer.parseInt(h.substring(4, 6), 16);
        f[2] = (byte) Integer.parseInt(h.substring(2, 4), 16);
        f[3] = (byte) Integer.parseInt(h.substring(0, 2), 16);
        f[4] = (byte) Integer.parseInt(h.substring(10, 12), 16);
        f[5] = (byte) Integer.parseInt(h.substring(8, 10), 16);
        f[6] = (byte) Integer.parseInt(h.substring(14, 16), 16);
        f[7] = (byte) Integer.parseInt(h.substring(12, 14), 16);
        for (int i = 8; i < 16; i++) f[i] = (byte) Integer.parseInt(h.substring(i * 2, i * 2 + 2), 16);
        for (int i = 0; i < 16; i++) if (g[i] != f[i]) return false;
        return true;
    }
}