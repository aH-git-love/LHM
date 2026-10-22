package com.fj.imgextract;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 纯 Java BZip2 解码器 (canonical Huffman + move-to-front + BWT 逆变换)。
 * 支持多 block, 输出完整解压数据。
 *
 * 格式 (bzip2-1.0.x):
 *   "BZh" + 级别(1-9)
 *   每个 block: 0x314159265359(48bit) + blockCRC(32) + random(1) + origPtr(24)
 *               + inUse16(16) + inUse 位图 + nGroups(3) + nSelectors(15)
 *               + selector MTF + 各组码长(delta 编码) + Huffman 数据
 *   EOF: 0x177245385090(48bit) + streamCRC(32)
 */
final class Bzip2Decoder {
    private static final int G_SIZE = 50;
    private static final int MAX_GROUPS = 6;
    private static final int MAX_SELECTORS = 0x7FFF;
    private static final long BLOCK_MAGIC = 0x314159265359L;
    private static final long EOF_MAGIC = 0x177245385090L;

    private final InputStream in;
    private int nBits = 0;
    private long bitBuf = 0;

    private Bzip2Decoder(InputStream in) { this.in = in; }

    static byte[] decodeAll(byte[] comp) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(16, comp.length * 4));
        decodeToStream(new java.io.ByteArrayInputStream(comp), out);
        return out.toByteArray();
    }

    static void decodeToStream(InputStream in, OutputStream out) throws IOException {
        Bzip2Decoder d = new Bzip2Decoder(in);
        d.run(out);
    }

    // ================= 位读取 =================
    private int bit() throws IOException {
        if (nBits == 0) {
            int v = in.read();
            if (v < 0) throw new IOException("BZip2 位流截断");
            bitBuf = v;
            nBits = 8;
        }
        nBits--;
        return (int) ((bitBuf >> nBits) & 1);
    }

    private int bits(int n) throws IOException {
        int v = 0;
        for (int i = 0; i < n; i++) v = (v << 1) | bit();
        return v;
    }

    private int u8() throws IOException {
        int v = in.read();
        if (v < 0) throw new IOException("BZip2 字节截断");
        return v;
    }

    // ================= 主流程 =================
    private void run(OutputStream out) throws IOException {
        // 整个 bzip2 文件是连续位流 (官方 BZ_GET_BITS/GET_UCHAR), 块间不字节对齐!
        if (bits(8) != 'B' || bits(8) != 'Z' || bits(8) != 'h') throw new IOException("非 BZip2 头");
        int level = bits(8) - '0';
        if (level < 1 || level > 9) throw new IOException("非法 BZip2 级别");

        for (;;) {
            long m = 0;
            for (int i = 0; i < 6; i++) m = (m << 8) | bits(8);
            if (m == BLOCK_MAGIC) {
                decodeBlock(out);
            } else if (m == EOF_MAGIC) {
                bits(32);   // streamCRC
                break;
            } else {
                throw new IOException("BZip2 block magic 错误: " + Long.toHexString(m));
            }
        }
        out.flush();
    }

    // ================= 单块解码 =================
    private void decodeBlock(OutputStream out) throws IOException {
        bits(32);                 // blockCRC (不校验, 正确性由调用方验证)
        bits(1);                  // randomised 标记 (解码时忽略)
        int origPtr = bits(24);

        // ---- 符号映射 (先读完 inUse16, 再按官方顺序读位图) ----
        boolean[] inUse = new boolean[256];
        int[] seqToUnseq = new int[256];
        int nInUse = 0;
        boolean[] inUse16 = new boolean[16];
        for (int i = 0; i < 16; i++) inUse16[i] = bits(1) == 1;
        for (int i = 0; i < 16; i++) {
            if (inUse16[i]) {
                for (int j = 0; j < 16; j++) {
                    if (bits(1) == 1) {
                        inUse[i * 16 + j] = true;
                        seqToUnseq[nInUse++] = i * 16 + j;
                    }
                }
            }
        }
        if (nInUse == 0) throw new IOException("BZip2 空符号映射");
        int alphaSize = nInUse + 2;

        int nGroups = bits(3);
        int nSelectors = bits(15);
        if (nGroups < 2 || nGroups > MAX_GROUPS) throw new IOException("非法 nGroups " + nGroups);
        if (nSelectors < 1 || nSelectors > MAX_SELECTORS) throw new IOException("非法 nSelectors " + nSelectors);

        // ---- selector (MTF 解码) ----
        byte[] selector = new byte[nSelectors];
        int[] mtfSel = new int[MAX_GROUPS];
        for (int i = 0; i < nGroups; i++) mtfSel[i] = i;
        for (int i = 0; i < nSelectors; i++) {
            int cur = 0;
            while (bit() == 1) {
                cur++;
                if (cur >= nGroups) throw new IOException("selector MTF 越界");
            }
            selector[i] = (byte) mtfSel[cur];
            for (int j = cur; j > 0; j--) mtfSel[j] = mtfSel[j - 1];
            mtfSel[0] = selector[i];
        }

        // ---- 各组码长 (delta 编码) ----
        int[][] len = new int[nGroups][alphaSize];
        for (int g = 0; g < nGroups; g++) {
            int cur = bits(5);
            for (int s = 0; s < alphaSize; s++) {
                while (bit() == 1) {
                    cur += bit() == 0 ? 1 : -1;
                    if (cur < 1 || cur > 20) throw new IOException("码长越界 " + cur);
                }
                len[g][s] = cur;
            }
        }

        // ---- 构建 canonical Huffman 解码表 ----
        // 每组的桶: bucketSymbols[len][idx] = 符号, startCode[len] = 该长度起始 code
        int[][][] buckets = new int[nGroups][][];
        int[][] starts = new int[nGroups][];
        int[][] lensMinMax = new int[nGroups][2];
        for (int g = 0; g < nGroups; g++) {
            int minL = Integer.MAX_VALUE, maxL = 0;
            for (int s = 0; s < alphaSize; s++) {
                int l = len[g][s];
                if (l < minL) minL = l;
                if (l > maxL) maxL = l;
            }
            lensMinMax[g][0] = minL;
            lensMinMax[g][1] = maxL;
            int[][] bucket = new int[maxL + 2][];
            int[] cnt = new int[maxL + 2];
            for (int s = 0; s < alphaSize; s++) cnt[len[g][s]]++;
            int[] start = new int[maxL + 2];
            int nextCode = 0;
            for (int l = minL; l <= maxL; l++) {
                start[l] = nextCode;
                nextCode += cnt[l];
                nextCode <<= 1;
            }
            for (int l = minL; l <= maxL; l++) bucket[l] = new int[cnt[l]];
            for (int s = 0; s < alphaSize; s++) {
                int l = len[g][s];
                int idx = 0;
                for (int t = 0; t < alphaSize; t++) {   // 同长度按符号序填
                    if (len[g][t] == l && t < s) idx++;
                }
                bucket[l][idx] = s;
            }
            buckets[g] = bucket;
            starts[g] = start;
        }

        // ---- 符号流解码 ----
        // 官方符号域 (bzip2-1.0.x decompress.c):
        //   nextSym == nInUse+1 -> EOB (块结束)
        //   nextSym == 0        -> RUNA
        //   nextSym == 1        -> RUNB
        //   其他 (2..nInUse)    -> 字面符, MTF 索引 = nextSym-1
        byte[] mtfList = new byte[nInUse];
        for (int i = 0; i < nInUse; i++) mtfList[i] = (byte) i;

        ByteArrayOutputStream blockOut = new ByteArrayOutputStream();
        int nblock = 0;
        final int eob = nInUse + 1;
        final int RUNA = 0, RUNB = 1;
        // 组状态: {groupNo(当前组在 selector 中的序号, 下次读取用), groupPos(组内剩余)}
        int[] gstate = {0, G_SIZE};

        // 读入第一个符号
        int nextSym = nextSymbol(buckets, starts, lensMinMax, selector, nSelectors, gstate);

        while (true) {
            if (nextSym == eob) break;

            if (nextSym == RUNA || nextSym == RUNB) {
                // ---- run: es = sum(bit_i * N), 输出 es+1 个列表头字符 ----
                int es = -1;
                int N = 1;
                do {
                    if (N >= 2 * 1024 * 1024) throw new IOException("run 过长");
                    if (nextSym == RUNA) es = es + N; else es = es + 2 * N;
                    N <<= 1;
                    nextSym = nextSymbol(buckets, starts, lensMinMax, selector, nSelectors, gstate);
                } while (nextSym == RUNA || nextSym == RUNB);
                es++;
                // 列表头字符 (run 不移动 MTF 列表), 经 seqToUnseq 转真实字节
                byte uc = (byte) seqToUnseq[mtfList[0] & 0xFF];
                byte[] r = new byte[es];
                java.util.Arrays.fill(r, uc);
                blockOut.write(r);
                nblock += es;
                // continue;  nextSym 已是字面符或 EOB, 直接进下轮
            } else {
                // ---- 字面符: MTF 索引 = nextSym-1 ----
                if (nblock >= 100000 * 9 * 2) throw new IOException("nblock 超限");
                int nn = nextSym - 1;
                if (nn < 0 || nn >= nInUse) throw new IOException("MTF 索引越界 " + nn);
                byte uc = mtfList[nn];
                // 前移
                System.arraycopy(mtfList, 0, mtfList, 1, nn);
                mtfList[0] = uc;
                blockOut.write(seqToUnseq[uc & 0xFF]);
                nblock++;
                nextSym = nextSymbol(buckets, starts, lensMinMax, selector, nSelectors, gstate);
            }
        }
        if (nblock <= 0) return;

        byte[] zblock = blockOut.toByteArray();

        // ---- BWT 逆变换 ----
        int[] cnt = new int[256];
        for (byte b : zblock) cnt[b & 0xFF]++;
        int[] cf = new int[257];
        for (int i = 0; i < 256; i++) cf[i + 1] = cf[i] + cnt[i];
        int[] tt = new int[nblock];
        int[] cft = new int[257];
        System.arraycopy(cf, 0, cft, 0, 257);
        for (int i = 0; i < nblock; i++) {
            int c = zblock[i] & 0xFF;
            tt[cft[c]++] = i;
        }
        int pos = origPtr;
        byte[] outBuf = new byte[nblock];
        for (int i = 0; i < nblock; i++) {
            pos = tt[pos];
            outBuf[i] = zblock[pos];
        }
        // ---- RLE1 逆变换 (官方 bzlib.c BZ_X_OUTPUT): ----
        // 4 个连续相同字符后跟 1 个计数字节, 该 run 实际输出 (4+计数) 个字符。
        // "AAAAB" 这类 4+ 游程在编码端被写成 "AAAA"+计数, 计数可为 0x00。
        java.io.ByteArrayOutputStream rleOut = new java.io.ByteArrayOutputStream(nblock);
        int ii = 0;
        while (ii < nblock) {
            byte ch = outBuf[ii];
            int cnt2 = 1;
            while (cnt2 < 4 && ii + cnt2 < nblock && outBuf[ii + cnt2] == ch) cnt2++;
            if (cnt2 < 4) {
                rleOut.write(ch);
                ii++;
            } else {
                int n = (ii + 4 < nblock) ? (outBuf[ii + 4] & 0xFF) : 0;
                int total = 4 + n;
                for (int k = 0; k < total; k++) rleOut.write(ch);
                ii += 5;
            }
        }
        rleOut.writeTo(out);
    }

    /**
     * 读一个 Huffman 符号。组切换语义 (官方 GET_MTF_VAL):
     * groupPos == 0 时切换到下一组; 每组最多 50 个符号。
     * gstate = {groupNo, groupPos}。
     */
    private int nextSymbol(int[][][] buckets, int[][] starts, int[][] lensMinMax,
                           byte[] selector, int nSelectors, int[] gstate) throws IOException {
        if (gstate[1] == 0) {
            // 组用完, 切下一组
            gstate[0]++;
            if (gstate[0] >= nSelectors) throw new IOException("selector 用尽");
            gstate[1] = G_SIZE;
        }
        gstate[1]--;
        int g = selector[gstate[0]] & 0xFF;
        int[][] bucket = buckets[g];
        int[] start = starts[g];
        int minL = lensMinMax[g][0];
        int maxL = lensMinMax[g][1];

        int code = 0;
        for (int l = 1; l <= maxL; l++) {
            code = (code << 1) | bit();
            if (l >= minL) {
                int[] bkt = bucket[l];
                if (bkt != null) {
                    int s = start[l];
                    if (code >= s && code < s + bkt.length) {
                        return bkt[code - s];
                    }
                }
            }
        }
        throw new IOException("Huffman 解码失败");
    }
}
