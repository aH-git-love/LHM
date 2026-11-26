package com.fj.imgextract;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/**
 * ZIP 归档解析器 —— 按需拉取版 (纯 Java)。
 *
 * 结构 (PKWARE APPNOTE):
 *   文件尾部 EOCD (0x06054b50, 22B): cdOffset/cdSize/entryCount
 *   EOCD 中字段为 0xFFFFFFFF 时走 ZIP64:
 *     ZIP64 EOCD Locator (0x07064b50) -> ZIP64 EOCD (0x06064b50)
 *   Central Directory entry (0x02014b50, 46B + name + extra + comment)
 *   Local File Header (0x04034b50) 定位压缩数据
 *
 * 压缩方法: 0=stored, 8=deflate (java.util.zip.Inflater)。
 * 支持 streaming 文件 (Local header 无尺寸, 尺寸在 data descriptor / central dir)。
 */
final class ZipArchive {

    static final long EOCD_SIG = 0x06054b50L;
    static final long ZIP64_EOCD_SIG = 0x06064b50L;
    static final long ZIP64_LOC_SIG = 0x07064b50L;
    static final long CD_SIG = 0x02014b50L;
    static final long LFH_SIG = 0x04034b50L;

    static final class ZEntry {
        String name = "";
        long size;          // 解压后大小 (central dir)
        long csize;         // 压缩大小
        int method;         // 0 stored, 8 deflate
        long crc;
        long localOff;      // local header 在文件中的偏移
        boolean zip64;      // 尺寸来自 zip64 extra
    }

    final RangeClient.Disk disk;
    final long fileSize;
    final List<ZEntry> entries = new ArrayList<>();

    ZipArchive(RangeClient.Disk disk) throws IOException {
        this.disk = disk;
        this.fileSize = disk.size();
        parse();
    }

    // ================= 读取 =================
    private byte[] read(long off, long len) throws IOException {
        if (len <= 0) return new byte[0];
        if (off < 0 || off + len > fileSize)
            throw new IOException("越界 off=" + off + " len=" + len + " size=" + fileSize);
        byte[] d = disk.read(off, (int) len);
        if (d.length != len) throw new IOException("Disk 返回不足");
        return d;
    }

    static long le32(byte[] b, int off) {
        return (b[off] & 0xFFL) | ((b[off + 1] & 0xFFL) << 8)
                | ((b[off + 2] & 0xFFL) << 16) | ((b[off + 3] & 0xFFL) << 24);
    }

    static long le64(byte[] b, int off) {
        long v = 0;
        for (int i = 0; i < 8; i++) v |= ((long) (b[off + i] & 0xFF)) << (8 * i);
        return v;
    }

    static int le16(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8);
    }

    // ================= 解析 =================
    private void parse() throws IOException {
        // 1. EOCD: 文件末尾 22B + comment(<=65535B)
        long tail = Math.min(fileSize, 22L + 65535L);
        byte[] tailData = read(fileSize - tail, tail);
        int eocd = findEocd(tailData);
        if (eocd < 0) throw new IOException("未找到 EOCD (非 ZIP?)");
        int eo = (int) (fileSize - tail) + eocd;

        long entryCount = le16(tailData, eocd + 10);
        long cdSize = le32(tailData, eocd + 12);
        long cdOff = le32(tailData, eocd + 16);

        // 2. ZIP64?
        if (entryCount == 0xFFFF || cdOff == 0xFFFFFFFFL || cdSize == 0xFFFFFFFFL) {
            // ZIP64 EOCD locator 在 EOCD 前 20B
            if (eocd >= 20) {
                long locSig = le32(tailData, eocd - 20);
                if (locSig == ZIP64_LOC_SIG) {
                    long z64Off = le64(tailData, eocd - 12);   // 相对文件首
                    byte[] z64 = read(z64Off, 56);
                    if (le32(z64, 0) == ZIP64_EOCD_SIG) {
                        entryCount = le64(z64, 32);
                        cdSize = le64(z64, 40);
                        cdOff = le64(z64, 48);
                    }
                }
            }
        }

        if (cdOff < 0 || cdOff + cdSize > fileSize)
            throw new IOException("中央目录越界 cdOff=" + cdOff + " cdSize=" + cdSize);

        // 3. 读全部 central directory entries
        byte[] cd = read(cdOff, cdSize);
        int p = 0;
        for (long i = 0; i < entryCount; i++) {
            if (p + 46 > cd.length) throw new IOException("中央目录截断 entry=" + i);
            long sig = le32(cd, p);
            if (sig != CD_SIG) throw new IOException("中央目录签名错误 @" + p);
            int method = u16(cd, p + 10);
            long crc = le32(cd, p + 16);
            long csize = le32(cd, p + 20);
            long size = le32(cd, p + 24);
            int nameLen = u16(cd, p + 28);
            int extraLen = u16(cd, p + 30);
            int commentLen = u16(cd, p + 32);
            long localOff = le32(cd, p + 42);
            p += 46;
            if (p + nameLen + extraLen + commentLen > cd.length)
                throw new IOException("中央目录截断(名称/扩展)");
            String name = new String(cd, p, nameLen, java.nio.charset.StandardCharsets.UTF_8);
            p += nameLen;

            ZEntry e = new ZEntry();
            e.name = name;
            e.method = method;
            e.crc = crc;
            e.csize = csize;
            e.size = size;
            e.localOff = localOff;

            // zip64 extra (0x0001): [size, csize, localOff] 按出现顺序补缺
            int ex = p;
            int exEnd = p + extraLen;
            while (ex + 4 <= exEnd) {
                int id = u16(cd, ex);
                int len = u16(cd, ex + 2);
                ex += 4;
                if (ex + len > exEnd) break;
                if (id == 0x0001) {
                    int q = ex;
                    if (size == 0xFFFFFFFFL && q + 8 <= ex + len) { e.size = le64(cd, q); q += 8; }
                    if (csize == 0xFFFFFFFFL && q + 8 <= ex + len) { e.csize = le64(cd, q); q += 8; }
                    if (localOff == 0xFFFFFFFFL && q + 8 <= ex + len) { e.localOff = le64(cd, q); }
                    e.zip64 = true;
                }
                ex += len;
            }
            p += extraLen + commentLen;
            entries.add(e);
        }
    }

    private int findEocd(byte[] b) {
        // 从后往前找完整 EOCD 签名 (签名后字段需在数据内)
        for (int i = b.length - 22; i >= 0; i--) {
            if ((b[i] & 0xFF) == 0x50 && i + 4 <= b.length && le32(b, i) == EOCD_SIG) return i;
        }
        return -1;
    }

    private static int u16(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8);
    }

    List<ZEntry> getEntries() { return entries; }

    // ================= 提取 =================
    /** 解压 entry, 输出到 out。 */
    /** 条目压缩数据在文件中的偏移 (解析 local header 得 name/extra 长度)。 */
    long dataOffset(int idx) throws IOException {
        ZEntry e = entries.get(idx);
        byte[] lfh = read(e.localOff, 30);
        if (le32(lfh, 0) != LFH_SIG) throw new IOException("Local header 签名错误");
        int nameLen = u16(lfh, 26);
        int extraLen = u16(lfh, 28);
        return e.localOff + 30L + nameLen + extraLen;
    }

    /** 条目是否 STORED (无压缩, 可直接 Slice 视图读, 无需解压落盘)。 */
    boolean isStored(int idx) { return entries.get(idx).method == 0; }

    void extract(int idx, OutputStream out) throws IOException {
        ZEntry e = entries.get(idx);
        if (e.name.endsWith("/")) return;      // 目录
        byte[] lfh = read(e.localOff, 30);
        if (le32(lfh, 0) != LFH_SIG) throw new IOException("Local header 签名错误");
        int nameLen = u16(lfh, 26);
        int extraLen = u16(lfh, 28);
        long dataOff = e.localOff + 30L + nameLen + extraLen;
        if (e.size < 0 || e.csize < 0 || dataOff < 0 || dataOff > fileSize
                || e.csize > fileSize - dataOff) throw new IOException("压缩数据越界");

        if (e.method == 0) {
            if (e.size != e.csize) throw new IOException("stored size/csize mismatch");
            // stored: 直接复制
            long done = 0;
            while (done < e.size) {
                int want = (int) Math.min(4 * 1024 * 1024, e.size - done);
                byte[] chunk = read(dataOff + done, want);
                out.write(chunk);
                done += want;
            }
            return;
        }
        if (e.method == 8) {
            // deflate
            Inflater inf = new Inflater(true);   // nowrap: ZIP raw deflate
            try {
                long done = 0;
                long pos = dataOff;
                while (done < e.size) {
                    int want = (int) Math.min(4 * 1024 * 1024, e.csize - (pos - dataOff));
                    if (want <= 0) break;
                    byte[] comp = read(pos, want);
                    inf.setInput(comp);
                    byte[] obuf = new byte[65536];
                    while (!inf.finished() && inf.getRemaining() > 0 && done < e.size) {
                        int n = inf.inflate(obuf);
                        if (n == 0) break;
                        out.write(obuf, 0, n);
                        done += n;
                    }
                    pos += want;
                }
            } catch (java.util.zip.DataFormatException dfe) {
                throw new IOException("deflate 数据损坏: " + dfe.getMessage());
            } finally {
                inf.end();
            }
            return;
        }
        throw new IOException("不支持的压缩方法: " + e.method);
    }

    /** 供测试: 解压整段流 (小文件)。 */
    static byte[] inflateAll(byte[] comp, long expected, boolean nowrap) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream((int) Math.min(expected, 1 << 26));
        InflaterInputStream iis = new InflaterInputStream(new java.io.ByteArrayInputStream(comp),
                new Inflater(nowrap));
        byte[] b = new byte[8192];
        int n;
        while ((n = iis.read(b)) > 0) bos.write(b, 0, n);
        iis.close();
        return bos.toByteArray();
    }
}
