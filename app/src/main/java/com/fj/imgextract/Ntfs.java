package com.fj.imgextract;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * NTFS 卷远程解析(Java 移植)。
 * BPB -> $MFT -> 文件记录(FILE + USA 修复) -> 属性($FILE_NAME/$DATA/$INDEX_ROOT/$INDEX_ALLOCATION)
 * -> data runs 映射 -> 目录/文件按路径提取。
 */
public class Ntfs {

    public static class Entry {
        public String name;
        public long recNo;
        public boolean isDir;
        public long size;
    }

    private final RangeClient.Disk img;
    private final long base;
    private final int bytesPerSec;
    private final int clusterSize;
    private final long mftLcn;
    private final int frSize;

    private static final int ATTR_SI = 0x10;
    private static final int ATTR_FN = 0x30;
    private static final int ATTR_DATA = 0x80;
    private static final int ATTR_INDEX_ROOT = 0x90;
    private static final int ATTR_INDEX_ALLOC = 0xA0;

    public Ntfs(RangeClient.Disk img, long base) throws IOException {
        this.img = img;
        this.base = base;
        byte[] b = img.read(base, 512);
        bytesPerSec = le16(b, 11);
        int spc = b[13] & 0xFF;
        clusterSize = bytesPerSec * spc;
        mftLcn = le64(b, 0x30);
        int cpr = b[0x40];
        if (cpr > 0) frSize = clusterSize * cpr;
        else frSize = 1 << (-cpr);        // 负值: 字节数 2^-n
        if (bytesPerSec <= 0 || frSize <= 0) throw new IOException("NTFS BPB 解析失败");
    }

    private byte[] readRecord(long recNo) throws IOException {
        long off = base + mftLcn * clusterSize + recNo * frSize;
        byte[] raw = img.read(off, frSize);
        if (raw.length < frSize || !new String(raw, 0, 4).equals("FILE")) {
            throw new IOException("文件记录 " + recNo + " 无效");
        }
        // USA 修复: usa[0]=USN, usa[i](i>=1) 对应扇区 (i-1) 的末尾 2 字节
        int usaOff = le16(raw, 4);
        int usaCnt = le16(raw, 6);
        if (usaCnt > 0 && usaOff + usaCnt * 2 <= frSize) {
            int usn = le16(raw, usaOff);
            for (int i = 1; i < usaCnt; i++) {
                int sector = (i - 1) * 512;
                if (sector + 511 >= frSize) break;
                int fix = le16(raw, usaOff + i * 2);
                raw[sector + 510] = (byte) (fix & 0xFF);
                raw[sector + 511] = (byte) ((fix >> 8) & 0xFF);
            }
        }
        return raw;
    }

    private int attrsOff(byte[] rec) { return le16(rec, 20); }
    private int flags(byte[] rec) { return le16(rec, 22); }

    /** 取指定属性: 返回 [属性头偏移, 内容起始, 内容长度, 是否非驻留] */
    private long[] getAttr(byte[] rec, int type) {
        int off = attrsOff(rec);
        while (off + 8 <= rec.length) {
            int t = le32(rec, off);
            if (t == 0xFFFFFFFF) break;
            int len = le16(rec, off + 4);
            if (len < 24) break;
            boolean nonRes = (rec[off + 8] & 0xFF) != 0;
            if (t == type) {
                if (nonRes) {
                    int mapOff = le16(rec, off + 0x20);
                    long alloc = le64(rec, off + 0x28);
                    long dataSize = le64(rec, off + 0x30);
                    return new long[]{off, mapOff, dataSize, 1, alloc};
                } else {
                    int contentOff = le16(rec, off + 0x10);
                    int contentSize = le32(rec, off + 0x14);
                    return new long[]{off, off + contentOff, contentSize, 0, 0};
                }
            }
            off += len;
        }
        return null;
    }

    /** data runs: 返回 [(lcn, count)] 列表, 稀疏洞用 lcn=-1。起始位置 = 属性头偏移 + map_off(相对)。 */
    private List<long[]> parseRuns(byte[] rec, long attrOff, int mapOff) throws IOException {
        List<long[]> runs = new ArrayList<>();
        long lcn = 0;
        int p = (int) (attrOff + mapOff);
        while (true) {
            if (p >= rec.length) break;
            int h = rec[p] & 0xFF;
            if (h == 0) break;
            int lenBytes = h & 0x0F;
            int offBytes = (h >> 4) & 0x0F;
            if (lenBytes == 0 || lenBytes > 8 || offBytes > 8) break;
            if (p + 1 + lenBytes + offBytes > rec.length) break;
            long cnt = 0;
            for (int i = 0; i < lenBytes; i++) cnt |= ((long) (rec[p + 1 + i] & 0xFF)) << (8 * i);
            long delta = 0;
            boolean neg = (offBytes > 0) && ((rec[p + 1 + lenBytes + offBytes - 1] & 0x80) != 0);
            for (int i = 0; i < offBytes; i++) delta |= ((long) (rec[p + 1 + lenBytes + i] & 0xFF)) << (8 * i);
            if (neg && offBytes < 8) delta |= -1L << (8 * offBytes);
            lcn += delta;
            runs.add(new long[]{lcn, cnt});
            p += 1 + lenBytes + offBytes;
        }
        return runs;
    }

    /** 读取非驻留属性数据 [start, start+len) 字节。 */
    private byte[] readNonResident(byte[] rec, long[] attr, long start, int len) throws IOException {
        int mapOff = (int) attr[1];
        List<long[]> runs = parseRuns(rec, attr[0], mapOff); // attr[0]=属性头偏移, mapOff 相对它
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        long wantEnd = start + len;
        long absPos = 0; // 逻辑偏移(VCN 累计), 与物理 lcn 独立
        for (long[] run : runs) {
            long lcn = run[0];
            long cnt = run[1];
            long segStart = absPos;
            long segEnd = absPos + cnt * clusterSize;
            absPos = segEnd;
            if (lcn < 0) {
                // 稀疏洞: 补零
                long s0 = Math.max(start, segStart), e0 = Math.min(wantEnd, segEnd);
                if (e0 > s0) {
                    int n0 = (int) (e0 - s0);
                    out.write(new byte[n0]);
                }
                continue;
            }
            if (start >= segEnd || wantEnd <= segStart) continue;
            long takeStart = Math.max(start, segStart);
            long takeEnd = Math.min(wantEnd, segEnd);
            int n = (int) (takeEnd - takeStart);
            byte[] chunk = img.read(base + lcn * clusterSize + (takeStart - segStart), n);
            out.write(chunk);
        }
        byte[] result = out.toByteArray();
        if (result.length > len) {
            byte[] t = new byte[len];
            System.arraycopy(result, 0, t, 0, len);
            result = t;
        }
        return result;
    }

    /** 解析索引条目缓冲(INDEX_ROOT 内容 或 INDX 缓冲)。
     * entries_offset 位于 INDEX_HEADER 起点(headerOff)处, pos 相对 buf 起点。
     */
    private List<Entry> parseIndexRoot(byte[] buf, int headerOff) throws IOException {
        List<Entry> out = new ArrayList<>();
        if (buf == null || buf.length < headerOff + 4) return out;
        int eo;
        try {
            eo = le32(buf, headerOff);
        } catch (Exception e) {
            eo = 0x18;
        }
        int pos = eo;
        while (pos + 0x10 <= buf.length) {
            long fileRef = le64(buf, pos);
            if (fileRef == 0) break;
            int eLen = le16(buf, pos + 8);
            int sLen = le16(buf, pos + 10);
            int flags = le16(buf, pos + 12);
            if (eLen < 0x10 || pos + eLen > buf.length) break;
            long recNo = fileRef & 0xFFFFFFFFFFFFL;
            if (recNo != 0 && sLen >= 0x44) {
                int st = pos + 0x10;
                int nLen = buf[st + 0x40] & 0xFF;
                long size = le64(buf, st + 0x30);
                // name 是 UTF-16LE: nLen 个字符 = nLen*2 字节
                String name = "";
                if (st + 0x42 + nLen * 2 <= buf.length) {
                    name = new String(buf, st + 0x42, nLen * 2, StandardCharsets.UTF_16LE);
                }
                Entry e = new Entry();
                e.name = name;
                e.recNo = recNo;
                e.size = size;
                e.isDir = false;
                out.add(e);
            }
            if ((flags & 0x02) != 0) break;
            pos += eLen;
        }
        return out;
    }

    public List<Entry> listDir(long recNo) throws IOException {
        byte[] rec = readRecord(recNo);
        long[] ir = getAttr(rec, ATTR_INDEX_ROOT);
        List<Entry> out = new ArrayList<>();
        if (ir != null) {
            int co = (int) ir[1];
            int cs = (int) ir[2];
            if (cs >= 0x30 && co >= 0 && co + cs <= rec.length) {
                byte[] d = new byte[cs];
                System.arraycopy(rec, co, d, 0, cs);
                out.addAll(parseIndexRoot(d, 0x10)); // INDEX_HEADER 在 INDEX_ROOT 内容 0x10
            }
        }
        // 若目录条目太多会有 INDEX_ALLOCATION, 简化为也读一遍
        long[] ia = getAttr(rec, ATTR_INDEX_ALLOC);
        if (ia != null) {
            byte[] indx = readNonResident(rec, ia, 0, (int) Math.min(ia[2], 1 << 20));
            // INDX 缓冲: INDEX_HEADER @0x18
            if (indx.length >= 0x30 && indx.length >= 0x1C + 4
                    && new String(indx, 0, 4).equals("INDX")) {
                out.addAll(parseIndexRoot(indx, 0x18));
            }
        }
        return out;
    }

    public Entry find(String path) throws IOException {
        String p = path.replace('\\', '/');
        while (p.startsWith("/")) p = p.substring(1);
        String[] parts = p.split("/");
        long cur = 5; // $Root
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].isEmpty()) continue;
            boolean last = i == parts.length - 1;
            List<Entry> ents = listDir(cur);
            Entry hit = null;
            for (Entry e : ents) if (e.name.equalsIgnoreCase(parts[i])) { hit = e; break; }
            if (hit == null) return null;
            if (last) return hit;
            cur = hit.recNo;
        }
        return null;
    }

    /** 读取文件内容。 */
    public byte[] readFile(Entry e) throws IOException {
        byte[] rec = readRecord(e.recNo);
        long[] data = getAttr(rec, ATTR_DATA);
        if (data == null) return new byte[0];
        long size = data[2];
        if (data[3] == 0) {
            // 驻留
            byte[] d = new byte[(int) size];
            System.arraycopy(rec, (int) data[1], d, 0, (int) size);
            return d;
        }
        return readNonResident(rec, data, 0, (int) size);
    }

    static int le16(byte[] b, int o) { return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8); }
    static int le32(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
    }
    static long le64(byte[] b, int o) {
        long v = 0;
        for (int i = 7; i >= 0; i--) v = (v << 8) | (b[o + i] & 0xFF);
        return v;
    }
}