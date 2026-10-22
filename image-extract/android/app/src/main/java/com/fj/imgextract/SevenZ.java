package com.fj.imgextract;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 7z 容器解析器 —— 按需拉取版 (纯 Java), 解析模型与 py7zr/7-Zip 完全一致。
 *
 * 关键点:
 * 1. 签名头 32B: NextHeaderOffset 是相对 afterheader(32) 的相对偏移。
 * 2. 文本流属性 (NextHeader/Header/StreamsInfo 内的 PackInfo/UnpackInfo 等)
 *    是 "id + 裸数据, END(0x00) 终止", 没有 size 字段。
 * 3. FilesInfo 内的子属性 (Name/EmptyStream 等) 是 "id + size + data"。
 * 4. 整数用 7-Zip UINT64 变长编码 (首字节高位前缀)。
 * 5. EncodedHeader(0x17): 其 PackInfo.packpos 相对文件首(32 处读), 解压后是真正的 Header。
 * 6. 布尔向量: 每字节 8 bit, 高位在前。
 */
final class SevenZ {

    static final byte[] MAGIC = {(byte) 0x37, 0x7a, (byte) 0xbc, (byte) 0xaf, 0x27, 0x1c};

    // 属性 id
    static final int END = 0x00;
    static final int HEADER = 0x01;
    static final int MAIN_STREAMS_INFO = 0x04;
    static final int FILES_INFO = 0x05;
    static final int PACK_INFO = 0x06;
    static final int UNPACK_INFO = 0x07;
    static final int SUBSTREAMS_INFO = 0x08;
    static final int SIZE = 0x09;
    static final int CRC = 0x0a;
    static final int FOLDER = 0x0b;
    static final int CODERS_UNPACK_SIZE = 0x0c;
    static final int NUM_UNPACK_STREAM = 0x0d;
    static final int EMPTY_STREAM = 0x0e;
    static final int EMPTY_FILE = 0x0f;
    static final int NAME = 0x11;
    static final int ENCODED_HEADER = 0x17;
    static final int DUMMY = 0x19;

    final RangeClient.Disk disk;
    final long fileSize;
    final long startPos;   // = 32 (afterheader)

    // 主 streams
    long mainPackPos;
    long[] packsizes = new long[0];
    List<Folder> folders = new ArrayList<>();
    // 子流信息
    int[] numUnpackstreamsFolders = new int[0];
    long[] subUnpacksizes = new long[0];
    boolean[] subDigestDefined = new boolean[0];
    long[] subDigests = new long[0];

    // 文件表
    final List<FEntry> files = new ArrayList<>();

    static final class Coder {
        byte[] method;
        int numinstreams = 1;
        int numoutstreams = 1;
        byte[] properties;
    }

    static final class Folder {
        List<Coder> coders = new ArrayList<>();
        List<int[]> bindpairs = new ArrayList<>();   // {in, out}
        List<Integer> packedIndices = new ArrayList<>();
        List<Long> unpacksizes = new ArrayList<>();
        long packpos;      // 相对 startPos
        boolean digestDefined;
        long crc;

        long getUnpackSize() {
            if (unpacksizes.isEmpty()) return 0;
            return unpacksizes.get(unpacksizes.size() - 1);
        }
    }

    static final class FEntry {
        String name = "";
        boolean emptystream;
        long size;
        long crc;
        boolean crcDefined;
        int folderIndex = -1;   // 非空文件: 所在 folder
        int substreamIndex = -1;
    }

    SevenZ(RangeClient.Disk disk) throws IOException {
        this.disk = disk;
        this.fileSize = disk.size();
        this.startPos = 32;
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

    // ================= 工具 =================
    static long le64(byte[] b, int off) {
        long v = 0;
        for (int i = 0; i < 8; i++) v |= ((long) (b[off + i] & 0xFF)) << (8 * i);
        return v;
    }

    // 7-Zip UINT64 变长编码
    static long readUInt64(byte[] b, int[] pos) {
        int b0 = b[pos[0]++] & 0xFF;
        if (b0 == 0xFF) {
            long v = le64(b, pos[0]);
            pos[0] += 8;
            return v;
        }
        int[] limits = {0x7F, 0xBF, 0xDF, 0xEF, 0xF7, 0xFB, 0xFD, 0xFE};
        int mask = 0x80, vlen = 8;
        for (int i = 0; i < 8; i++) {
            if (b0 <= limits[i]) { vlen = i; break; }
            mask >>= 1;
        }
        if (vlen == 0) return b0 & (mask - 1);
        long value = 0;
        for (int i = 0; i < vlen; i++)
            value |= ((long) (b[pos[0] + i] & 0xFF)) << (8 * i);
        pos[0] += vlen;
        long highpart = b0 & (mask - 1);
        return value + (highpart << (vlen * 8));
    }

    static long readUInt64F(InputStream in) throws IOException {
        int b0 = in.read();
        if (b0 < 0) throw new IOException("UINT64 EOF");
        if (b0 == 0xFF) {
            long v = 0;
            for (int i = 0; i < 8; i++) v |= ((long) in.read()) << (8 * i);
            return v;
        }
        int[] limits = {0x7F, 0xBF, 0xDF, 0xEF, 0xF7, 0xFB, 0xFD, 0xFE};
        int mask = 0x80, vlen = 8;
        for (int i = 0; i < 8; i++) {
            if (b0 <= limits[i]) { vlen = i; break; }
            mask >>= 1;
        }
        if (vlen == 0) return b0 & (mask - 1);
        long value = 0;
        for (int i = 0; i < vlen; i++) {
            int x = in.read();
            if (x < 0) throw new IOException("UINT64 EOF2");
            value |= ((long) x) << (8 * i);
        }
        long highpart = b0 & (mask - 1);
        return value + (highpart << (vlen * 8));
    }

    static long readUInt32F(InputStream in) throws IOException {
        long v = 0;
        for (int i = 0; i < 4; i++) {
            int x = in.read();
            if (x < 0) throw new IOException("UINT32 EOF");
            v |= ((long) x) << (8 * i);
        }
        return v;
    }

    // 布尔向量: 每字节 8 bit, 位序 MSB first (bitIndex = byteIdx*8+i)
    // checkall=true 时 (CRC defined 等): 先读 1 字节, 非 0 => 全部 true (不读位向量)
    static boolean[] readBooleans(InputStream in, int n) throws IOException {
        return readBooleans(in, n, false);
    }

    static boolean[] readBooleans(InputStream in, int n, boolean checkall) throws IOException {
        if (checkall) {
            int all = in.read();
            if (all < 0) throw new IOException("bool EOF");
            if (all != 0) {
                boolean[] r = new boolean[n];
                java.util.Arrays.fill(r, true);
                return r;
            }
            // all==0 => 位向量紧接其后
        }
        boolean[] r = new boolean[n];
        int nbytes = (n + 7) / 8;
        byte[] buf = new byte[nbytes];
        int off = 0;
        while (off < nbytes) {
            int x = in.read();
            if (x < 0) throw new IOException("bool EOF");
            buf[off++] = (byte) x;
        }
        for (int i = 0; i < n; i++)
            r[i] = ((buf[i >> 3] >> (7 - (i & 7))) & 1) != 0;
        return r;
    }

    // ================= 主流程 =================
    private void parse() throws IOException {
        if (fileSize < 32) throw new IOException("文件太小");
        byte[] sh = read(0, 32);
        for (int i = 0; i < 6; i++)
            if (sh[i] != MAGIC[i]) throw new IOException("不是 7z 签名");
        long rel = le64(sh, 12);
        long nhSize = le64(sh, 20);
        long nhOff = startPos + rel;
        if (nhOff < 0 || nhSize <= 0 || nhOff + nhSize > fileSize)
            throw new IOException("NextHeader 越界 off=" + nhOff + " size=" + nhSize);
        byte[] nh = read(nhOff, nhSize);
        ByteArrayInputStream buf = new ByteArrayInputStream(nh);
        parseNextHeader(buf);
        linkFiles();
    }

    /** 顶部: HEADER(0x01) 直接解析; ENCODED_HEADER(0x17) 解压后递归。 */
    private void parseNextHeader(InputStream buf) throws IOException {
        int pid = buf.read();
        if (pid < 0) return;                      // 空存档
        if (pid == HEADER) {
            extractHeaderInfo(buf);
            return;
        }
        if (pid != ENCODED_HEADER)
            throw new IOException("未知 header 类型 0x" + Integer.toHexString(pid));

        // ===== 解压 EncodedHeader =====
        // HeaderStreamsInfo: PackInfo + UnpackInfo (+SubStreamsInfo) + END
        long encPackPos = 0;
        long[] encPackSizes = null;
        int[] encFolderIdx = {-1}; // 每次应只有 1 folder
        // 先读 PackInfo
        pid = buf.read();
        if (pid != PACK_INFO) throw new IOException("EncodedHeader 缺 PackInfo");
        encPackPos = readUInt64F(buf);
        long numstreams = readUInt64F(buf);
        pid = buf.read();
        if (pid == SIZE) {
            encPackSizes = new long[(int) numstreams];
            for (int i = 0; i < numstreams; i++) encPackSizes[i] = readUInt64F(buf);
            pid = buf.read();
        }
        if (pid == CRC) {
            boolean[] defined = readBooleans(buf, (int) numstreams, true);
            for (int i = 0; i < numstreams; i++)
                if (defined[i]) readUInt32F(buf);
            pid = buf.read();
        }
        if (pid != END) throw new IOException("EncodedHeader PackInfo 缺 END");

        pid = buf.read();
        if (pid != UNPACK_INFO) throw new IOException("EncodedHeader 缺 UnpackInfo");
        pid = buf.read();
        if (pid != FOLDER) throw new IOException("EncodedHeader 缺 FOLDER");
        long numfolders = readUInt64F(buf);
        int external = buf.read();
        if (external != 0) throw new IOException("EncodedHeader 外部 folder 不支持");
        List<Folder> encFolders = new ArrayList<>();
        for (int i = 0; i < numfolders; i++) encFolders.add(readFolder(buf));
        // CODERS_UNPACK_SIZE
        pid = buf.read();
        if (pid != CODERS_UNPACK_SIZE) throw new IOException("EncodedHeader 缺 unpack size");
        for (Folder f : encFolders)
            for (Coder c : f.coders)
                for (int k = 0; k < c.numoutstreams; k++)
                    f.unpacksizes.add(readUInt64F(buf));
        pid = buf.read();
        if (pid == CRC) {
            // py7zr: read_boolean(numfolders, checkall=True) + read_crcs 读全部 numfolders 个
            readBooleans(buf, (int) numfolders, true);
            for (int i = 0; i < numfolders; i++) readUInt32F(buf);
            pid = buf.read();
        }
        if (pid != END) throw new IOException("EncodedHeader UnpackInfo 缺 END");

        // 读压缩数据并解压
        if (encPackSizes == null || encFolders.isEmpty())
            throw new IOException("EncodedHeader 无压缩流");
        Folder hf = encFolders.get(0);
        long srcStart = startPos + encPackPos;
        long csize = encPackSizes[0];
        long usize = hf.unpacksizes.get(hf.unpacksizes.size() - 1);
        byte[] comp = read(srcStart, csize);
        byte[] headerBytes = decompressFolder(hf, comp, usize);
        // 递归解析真正的 Header
        parseNextHeader(new ByteArrayInputStream(headerBytes));
    }

    /** 解析 HEADER 属性: 0x04=MainStreamsInfo, 0x05=FilesInfo, END。 */
    private void extractHeaderInfo(InputStream buf) throws IOException {
        while (true) {
            int pid = buf.read();
            if (pid < 0 || pid == END) break;
            if (pid == MAIN_STREAMS_INFO) {
                readStreamsInfo(buf);
            } else if (pid == FILES_INFO) {
                readFilesInfo(buf);
            } else {
                throw new IOException("Header 未知属性 0x" + Integer.toHexString(pid));
            }
        }
    }

    /** StreamsInfo: PackInfo? UnpackInfo? SubStreamsInfo? END (全部裸 id 无 size)。 */
    private void readStreamsInfo(InputStream buf) throws IOException {
        int pid = buf.read();
        if (pid == PACK_INFO) {
            readPackInfo(buf);
            pid = buf.read();
        }
        if (pid == UNPACK_INFO) {
            readUnpackInfo(buf);
            pid = buf.read();
        }
        if (pid == SUBSTREAMS_INFO) {
            readSubstreamsInfo(buf);
            pid = buf.read();
        }
        if (pid != END) throw new IOException("StreamsInfo 缺 END: 0x" + Integer.toHexString(pid));
    }

    private void readPackInfo(InputStream buf) throws IOException {
        mainPackPos = readUInt64F(buf);
        long numstreams = readUInt64F(buf);
        packsizes = new long[(int) numstreams];
        int pid = buf.read();
        if (pid == SIZE) {
            for (int i = 0; i < numstreams; i++) packsizes[i] = readUInt64F(buf);
            pid = buf.read();
        }
        if (pid == CRC) {
            boolean[] defined = readBooleans(buf, (int) numstreams, true);
            for (int i = 0; i < numstreams; i++)
                if (defined[i]) readUInt32F(buf);
            pid = buf.read();
        }
        if (pid != END) throw new IOException("PackInfo 缺 END");
    }

    private void readUnpackInfo(InputStream buf) throws IOException {
        int pid = buf.read();
        if (pid != FOLDER) throw new IOException("UnpackInfo 缺 FOLDER");
        long numfolders = readUInt64F(buf);
        int external = buf.read();
        if (external != 0) throw new IOException("外部 folder 不支持");
        folders = new ArrayList<>();
        for (int i = 0; i < numfolders; i++) folders.add(readFolder(buf));
        pid = buf.read();
        if (pid != CODERS_UNPACK_SIZE) throw new IOException("UnpackInfo 缺 unpack size");
        for (Folder f : folders)
            for (Coder c : f.coders)
                for (int k = 0; k < c.numoutstreams; k++)
                    f.unpacksizes.add(readUInt64F(buf));
        pid = buf.read();
        if (pid == CRC) {
            // py7zr: read_boolean(numfolders, checkall=True) + read_crcs 读全部
            boolean[] defined = readBooleans(buf, folders.size(), true);
            long[] crcs = new long[folders.size()];
            for (int i = 0; i < crcs.length; i++) crcs[i] = readUInt32F(buf);
            for (int i = 0; i < folders.size(); i++) {
                folders.get(i).digestDefined = defined[i];
                folders.get(i).crc = crcs[i];
            }
            pid = buf.read();
        }
        if (pid != END) throw new IOException("UnpackInfo 缺 END");
    }

    private Folder readFolder(InputStream buf) throws IOException {
        Folder f = new Folder();
        long numcoders = readUInt64F(buf);
        int totalin = 0, totalout = 0;
        for (int i = 0; i < numcoders; i++) {
            Coder c = new Coder();
            int b = buf.read();
            int methodsize = b & 0x0F;
            boolean iscomplex = (b & 0x10) != 0;
            boolean hasattrib = (b & 0x20) != 0;
            c.method = new byte[methodsize];
            for (int k = 0; k < methodsize; k++) c.method[k] = (byte) buf.read();
            if (methodsize == 0) c.method = new byte[]{0};
            if (iscomplex) {
                c.numinstreams = (int) readUInt64F(buf);
                c.numoutstreams = (int) readUInt64F(buf);
            }
            if (hasattrib) {
                long proplen = readUInt64F(buf);
                c.properties = new byte[(int) proplen];
                for (int k = 0; k < proplen; k++) c.properties[k] = (byte) buf.read();
            }
            f.coders.add(c);
            totalin += c.numinstreams;
            totalout += c.numoutstreams;
        }
        long numbinds = totalout - 1;
        for (int i = 0; i < numbinds; i++) {
            int bi = (int) readUInt64F(buf);
            int bo = (int) readUInt64F(buf);
            f.bindpairs.add(new int[]{bi, bo});
        }
        long numpacked = totalin - numbinds;
        if (numpacked == 1) {
            for (int i = 0; i < totalin; i++) {
                boolean bound = false;
                for (int[] bp : f.bindpairs) if (bp[0] == i) { bound = true; break; }
                if (!bound) { f.packedIndices.add(i); break; }
            }
        } else {
            for (int i = 0; i < numpacked; i++)
                f.packedIndices.add((int) readUInt64F(buf));
        }
        return f;
    }

    private void readSubstreamsInfo(InputStream buf) throws IOException {
        int nf = folders.size();
        numUnpackstreamsFolders = new int[nf];
        int pid = buf.read();
        if (pid == NUM_UNPACK_STREAM) {
            for (int i = 0; i < nf; i++)
                numUnpackstreamsFolders[i] = (int) readUInt64F(buf);
            pid = buf.read();
        } else {
            for (int i = 0; i < nf; i++) numUnpackstreamsFolders[i] = 1;
        }
        List<Long> sizes = new ArrayList<>();
        if (pid == SIZE) {
            for (int i = 0; i < nf; i++) {
                long total = folders.get(i).getUnpackSize();
                long acc = 0;
                for (int j = 1; j < numUnpackstreamsFolders[i]; j++) {
                    long sz = readUInt64F(buf);
                    sizes.add(sz);
                    acc += sz;
                }
                sizes.add(total - acc);
            }
            pid = buf.read();
        } else {
            for (int i = 0; i < nf; i++)
                for (int j = 0; j < numUnpackstreamsFolders[i]; j++)
                    sizes.add(folders.get(i).getUnpackSize());
        }
        subUnpacksizes = new long[sizes.size()];
        for (int i = 0; i < sizes.size(); i++) subUnpacksizes[i] = sizes.get(i);

        // CRC (py7zr: 读全部 ndigests 个 crc 值, 只取 defined 的)
        int ndigests = 0, ndigestsTotal = 0;
        for (int i = 0; i < nf; i++) {
            int ns = numUnpackstreamsFolders[i];
            if (ns != 1 || !folders.get(i).digestDefined) ndigests += ns;
            ndigestsTotal += ns;
        }
        boolean[] substreamDefined = new boolean[ndigestsTotal];
        long[] substreamCrcs = new long[ndigestsTotal];
        if (pid == CRC) {
            boolean[] defined = readBooleans(buf, ndigests, true);
            long[] crcs = new long[ndigests];
            for (int i = 0; i < ndigests; i++) crcs[i] = readUInt32F(buf);
            int didx = 0, oidx = 0;
            for (int i = 0; i < nf; i++) {
                Folder folder = folders.get(i);
                int ns = numUnpackstreamsFolders[i];
                if (ns == 1 && folder.digestDefined) {
                    substreamDefined[oidx] = true;
                    substreamCrcs[oidx] = folder.crc;
                    oidx++;
                } else {
                    for (int j = 0; j < ns; j++) {
                        substreamDefined[oidx] = defined[didx];
                        substreamCrcs[oidx] = crcs[didx];
                        didx++;
                        oidx++;
                    }
                }
            }
            pid = buf.read();
        }
        subDigestDefined = substreamDefined;
        subDigests = substreamCrcs;
        if (pid != END) throw new IOException("SubStreamsInfo 缺 END");
    }

    // ================= FilesInfo (id + size + data) =================
    private void readFilesInfo(InputStream buf) throws IOException {
        long numfiles = readUInt64F(buf);
        for (int i = 0; i < numfiles; i++) files.add(new FEntry());
        int numemptystreams = 0;
        while (true) {
            int pid = buf.read();
            if (pid < 0 || pid == END) break;
            long size = readUInt64F(buf);
            if (size < 0 || size > (16L << 20))
                throw new IOException("7z 头字段长度异常: " + size);
            byte[] data = new byte[(int) size];
            for (int i = 0; i < size; i++) {
                int v = buf.read();
                if (v < 0) throw new IOException("7z 头字段截断");
                data[i] = (byte) v;
            }
            ByteArrayInputStream d = new ByteArrayInputStream(data);
            if (pid == DUMMY) continue;
            if (pid == EMPTY_STREAM) {
                boolean[] b = readBooleans(d, (int) numfiles);
                for (int i = 0; i < numfiles; i++)
                    if (b[i]) { files.get(i).emptystream = true; numemptystreams++; }
            } else if (pid == EMPTY_FILE) {
                boolean[] b = readBooleans(d, numemptystreams);
                // 空文件标记(这里仅消费)
            } else if (pid == NAME) {
                int external = d.read();
                if (external == 1) throw new IOException("外部 name 不支持");
                readNames(d);
            } else if (pid == CRC) {
                boolean[] b = readBooleans(d, (int) numfiles);
            }
        }
    }

    // utf16le 字符串序列, 0x0000 结尾
    private void readNames(InputStream in) throws IOException {
        int[] fileIdx = {0};
        StringBuilder sb = new StringBuilder();
        boolean finished = false;
        List<String> names = new ArrayList<>();
        List<Byte> cur = new ArrayList<>();
        while (!finished) {
            int lo = in.read();
            if (lo < 0) { finished = true; break; }
            int hi = in.read();
            if (hi < 0) { finished = true; break; }
            if (lo == 0 && hi == 0) {
                StringBuilder n = new StringBuilder();
                for (int i = 0; i + 1 < cur.size(); i += 2)
                    n.append((char) (((cur.get(i) & 0xFF)) | ((cur.get(i + 1) & 0xFF) << 8)));
                if (n.length() > 0) names.add(n.toString());
                cur.clear();
                if (!finished) { /* 继续下一个 */ }
            } else {
                cur.add((byte) lo);
                cur.add((byte) hi);
            }
        }
        if (!cur.isEmpty()) {
            StringBuilder n = new StringBuilder();
            for (int i = 0; i + 1 < cur.size(); i += 2)
                n.append((char) (((cur.get(i) & 0xFF)) | ((cur.get(i + 1) & 0xFF) << 8)));
            if (n.length() > 0) names.add(n.toString());
        }
        for (int i = 0; i < names.size() && i < files.size(); i++)
            files.get(i).name = names.get(i);
    }

    // ================= 文件映射 =================
    private void linkFiles() {
        // 非空文件按顺序映射到 folder 的子流
        int folderIdx = 0, subIdx = 0, globalSub = 0;
        for (FEntry fe : files) {
            if (fe.emptystream) continue;
            while (folderIdx < folders.size()
                    && subIdx >= numUnpackstreamsFolders[folderIdx]) {
                folderIdx++;
                subIdx = 0;
            }
            if (folderIdx >= folders.size()) break;
            fe.folderIndex = folderIdx;
            fe.substreamIndex = subIdx;
            int idx = subIdx;
            for (int i = 0; i < folderIdx; i++) idx += numUnpackstreamsFolders[i];
            if (idx < subUnpacksizes.length) fe.size = subUnpacksizes[idx];
            if (idx < subDigestDefined.length && subDigestDefined[idx]) {
                fe.crc = subDigests[idx];
                fe.crcDefined = true;
            }
            subIdx++;
        }
    }

    // ================= 解压 folder (链式) =================
    byte[] decompressFolder(Folder f, byte[] comp, long outSize) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.min(outSize, 1 << 26));
        decompressFolder(f, comp, out, outSize);
        return out.toByteArray();
    }

    /** 按 coder 顺序逐个处理: pack -> coder0 -> coder1 -> ... -> 输出。 */
    void decompressFolder(Folder f, byte[] comp, OutputStream out, long outSize) throws IOException {
        if (f.coders.isEmpty()) { out.write(comp); return; }
        byte[] data = comp;
        long nowPos = 0;                 // BCJ 绝对位置 (本 folder 流从 0 起)
        long[] bcjState = new long[]{0, -5};   // prev_mask, prev_pos (xz 初值 prev_pos=-5)
        for (int ci = 0; ci < f.coders.size(); ci++) {
            Coder c = f.coders.get(ci);
            long coderOutSize = ci < f.unpacksizes.size() ? f.unpacksizes.get(ci) : outSize;
            int mid = c.method.length > 0 ? bytesToInt(c.method) : 0;
            switch (mid) {
                case 0x00:   // COPY
                    data = copyOf(data, (int) coderOutSize);
                    break;
                case 0x030101: {  // LZMA1
                    if (c.properties == null) throw new IOException("LZMA 缺 props");
                    LzmaDecoder dec = new LzmaDecoder(c.properties, coderOutSize);
                    ByteArrayOutputStream bos = new ByteArrayOutputStream((int) Math.min(coderOutSize, 1 << 26));
                    dec.decode(new ByteArrayInputStream(data), bos);
                    data = bos.toByteArray();
                    break;
                }
                case 0x21: {  // LZMA2
                    long dict = 1L << 24;
                    if (c.properties != null && c.properties.length > 0)
                        dict = lzma2DictSize(c.properties[0] & 0xFF);
                    if (dict > (1L << 30)) dict = 1L << 30;   // 上限 1GB 防内存爆
                    Lzma2Decoder dec = new Lzma2Decoder(dict);
                    ByteArrayOutputStream bos = new ByteArrayOutputStream((int) Math.min(coderOutSize, 1 << 26));
                    dec.decode(new ByteArrayInputStream(data), bos);
                    data = bos.toByteArray();
                    break;
                }
                case 0x03030103: {  // BCJ x86 filter (解码)
                    data = x86Filter(data, nowPos, bcjState);
                    nowPos += data.length;
                    break;
                }
                default:
                    throw new IOException("不支持的 coder method=" + toHex(mid));
            }
        }
        out.write(data);
        out.flush();
    }

    static byte[] copyOf(byte[] src, int len) {
        if (len > src.length) len = src.length;
        byte[] r = new byte[len];
        System.arraycopy(src, 0, r, 0, len);
        return r;
    }

    // ---- x86 BCJ filter (xz liblzma simple/x86.c 移植, 解码方向) ----
    private static final boolean[] X86_MASK_ALLOWED = {
            true, true, true, false, true, false, false, false};
    private static final int[] X86_MASK_BIT = {0, 1, 2, 2, 3, 3, 3, 3};

    private static boolean x86MsByte(int b) {
        return b == 0 || b == 0xFF;
    }

    /** 就地修改 data, 返回处理后数据。state[0]=prev_mask state[1]=prev_pos。 */
    static byte[] x86Filter(byte[] data, long nowPos, long[] state) {
        if (data.length < 5) return data;
        long prevMask = state[0];
        long prevPos = state[1];
        if (nowPos - prevPos > 5) prevPos = nowPos - 5;
        int limit = data.length - 5;
        int pos = 0;
        while (pos <= limit) {
            int b = data[pos] & 0xFF;
            if (b != 0xE8 && b != 0xE9) { pos++; continue; }
            long offset = nowPos + pos - prevPos;
            prevPos = nowPos + pos;
            if (offset > 5) {
                prevMask = 0;
            } else {
                for (long i = 0; i < offset; i++) {
                    prevMask &= 0x77;
                    prevMask <<= 1;
                }
            }
            b = data[pos + 4] & 0xFF;
            if (x86MsByte(b)
                    && X86_MASK_ALLOWED[(int) ((prevMask >> 1) & 7)]
                    && (prevMask >> 1) < 0x10) {
                long src = ((long) b << 24)
                        | ((long) (data[pos + 3] & 0xFF) << 16)
                        | ((long) (data[pos + 2] & 0xFF) << 8)
                        | (data[pos + 1] & 0xFF);
                long dest;
                while (true) {
                    dest = src - (nowPos + pos + 5);   // 解码方向
                    if (prevMask == 0) break;
                    int i = X86_MASK_BIT[(int) (prevMask >> 1)];
                    b = (int) (dest >> (24 - i * 8)) & 0xFF;
                    if (!x86MsByte(b)) break;
                    src = dest ^ ((1L << (32 - i * 8)) - 1);
                }
                data[pos + 4] = (byte) (~(((dest >> 24) & 1) - 1));
                data[pos + 3] = (byte) (dest >> 16);
                data[pos + 2] = (byte) (dest >> 8);
                data[pos + 1] = (byte) dest;
                pos += 5;
                prevMask = 0;
            } else {
                pos++;
                prevMask |= 1;
                if (x86MsByte(b)) prevMask |= 0x10;
            }
        }
        state[0] = prevMask;
        state[1] = prevPos;
        return data;
    }

    static int bytesToInt(byte[] b) {
        int v = 0;
        for (byte x : b) v = (v << 8) | (x & 0xFF);
        return v;
    }

    /** LZMA2 coder props(1B) = dict size 编码 (xz lzma2_decoder.c / 7-Zip Lzma2Register)。 */
    static long lzma2DictSize(int p) {
        if (p > 40) return (1L << 32) - 1;
        long d = 2 | (p & 1);
        return d << (p / 2 + 11);
    }

    static String toHex(int v) {
        StringBuilder sb = new StringBuilder();
        String h = Integer.toHexString(v);
        for (int i = h.length(); i < 8; i++) sb.append('0');
        sb.append(h);
        return sb.toString();
    }

    // ================= 对外 =================
    List<FEntry> getFiles() { return files; }

    /** 提取文件到 out。 */
    boolean extractFile(long fileIdx, OutputStream out) throws IOException {
        if (fileIdx >= files.size()) return false;
        FEntry fe = files.get((int) fileIdx);
        if (fe.emptystream) return false;
        if (fe.folderIndex < 0) return false;
        Folder f = folders.get(fe.folderIndex);
        // 包数据位置: 主 pack 数据从 startPos + mainPackPos 开始
        long packOff = startPos + mainPackPos;
        long acc = 0;
        for (int i = 0; i < fe.folderIndex; i++) acc += packsizes[i];
        int nPack = Math.max(1, f.packedIndices.size());
        long csize = 0;
        for (int i = 0; i < nPack; i++) {
            int pi = i < f.packedIndices.size() ? f.packedIndices.get(i) : fe.folderIndex;
            csize += packsizes[pi];
        }

        // 目标子流在 folder 输出流中的区间 [off, off+len)
        long off = 0;
        long len = fe.size;
        if (numUnpackstreamsFolders[fe.folderIndex] > 1) {
            int startSub = 0;
            for (int i = 0; i < fe.folderIndex; i++) startSub += numUnpackstreamsFolders[i];
            for (int i = 0; i < fe.substreamIndex; i++) off += subUnpacksizes[startSub + i];
        }

        // 纯 LZMA2 folder -> 流式按需解压: 只 Range 拉取需要的压缩字节, 只解到目标末尾
        if (isPlainLzma2(f)) {
            long dict = 1L << 24;
            if (f.coders.get(0).properties != null && f.coders.get(0).properties.length > 0)
                dict = lzma2DictSize(f.coders.get(0).properties[0] & 0xFF);
            if (dict > (1L << 30)) dict = 1L << 30;
            Lzma2Decoder dec = new Lzma2Decoder(dict);
            InputStream in = new RangeClient.RangeInputStream(disk, packOff + acc, csize);
            OutputStream slice = new SliceOutputStream(out, off, len);
            dec.decode(in, slice, off + len);
            out.flush();
            return true;
        }

        // 其他组合: 整解 folder 后切片(仅小 folder 可用)
        byte[] comp = read(packOff + acc, csize);
        long outSize = f.getUnpackSize();
        ByteArrayOutputStream bos = new ByteArrayOutputStream((int) Math.min(outSize, 1 << 26));
        decompressFolder(f, comp, bos, outSize);
        byte[] data = bos.toByteArray();
        if (numUnpackstreamsFolders[fe.folderIndex] == 1) {
            out.write(data, 0, data.length);
        } else {
            out.write(data, (int) off, (int) len);
        }
        out.flush();
        return true;
    }

    /** folder 只有一个 coder 且是 LZMA2(0x21) 时, 可以按输出区间流式解压。 */
    private static boolean isPlainLzma2(Folder f) {
        return f.coders.size() == 1 && f.coders.get(0).method.length == 1
                && (f.coders.get(0).method[0] & 0xFF) == 0x21;
    }

    /** 只向 target 写出 [skip, skip+keep) 区间的输出字节, 其余丢弃。 */
    static final class SliceOutputStream extends OutputStream {
        private final OutputStream target;
        private long skip;
        private long keep;
        SliceOutputStream(OutputStream t, long skip, long keep) {
            this.target = t;
            this.skip = skip;
            this.keep = keep;
        }
        @Override public void write(int b) throws IOException {
            if (skip > 0) { skip--; return; }
            if (keep > 0) { keep--; target.write(b); }
        }
        @Override public void write(byte[] b, int off, int len) throws IOException {
            if (len <= 0) return;
            if (skip > 0) {
                if (len <= skip) { skip -= len; return; }
                off += (int) skip;
                len -= (int) skip;
                skip = 0;
            }
            if (keep > 0) {
                int n = (int) Math.min(len, keep);
                target.write(b, off, n);
                keep -= n;
            }
        }
    }

    List<String> listFiles() {
        List<String> r = new ArrayList<>();
        for (FEntry fe : files)
            r.add(fe.name + (fe.emptystream ? " [空/目录]" : " [" + fe.size + "B]"));
        return r;
    }
}