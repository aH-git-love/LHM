package com.fj.imgextract;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/**
 * xz 容器解码器 (纯 Java) —— 解析 stream header / block header / filters,
 * 用 Lzma2Decoder 解压数据, 支持 LZMA2 单 filter 与 LZMA2+BCJ(x86) 链。
 *
 * 容器结构 (xz 格式规范):
 *   Stream Header: magic fd 37 7a 58 5a 00 (6B) + flags(2B) + CRC32(4B)
 *     flags 低 4 bit = check type (0 none, 1 crc32, 4 crc64, 10 sha256...)
 *   Block(s):
 *     Block Header: 1B size((real/4)-1) + flags + [csize][usize] + filters + pad + CRC32
 *       flags: bit0-1 = filter 数-1; bit6 = csize 存在; bit7 = usize 存在
 *       filter: id(varint) + propsSize(varint) + props
 *         0x21 LZMA2  (props = dict size 1-5B 小端变长)
 *         0x04 x86 BCJ (props = 1B start offset)
 *     数据区: LZMA2 流 (完整, 以 0x00 end marker 结束) + pad(4对齐) + check
 *   Index: 0x00 + count varint + 每块 (unpadded, uncompressed) + pad + CRC32
 *   Stream Footer: 4B backward size + 2B flags + 4B CRC32 + "YZ"
 */
final class XzDecoder {
    private static final long CRC32_POLY = 0xEDB88320L;

    /** 解压完整 xz 文件。 */
    static byte[] decodeAll(byte[] comp) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(16, comp.length * 2));
        decodeToStream(new ByteArrayInputStream(comp), comp.length, out);
        return out.toByteArray();
    }

    static void decodeToStream(ByteArrayInputStream in, int total, OutputStream out)
            throws IOException {
        // ---- Stream Header ----
        byte[] h = new byte[6];
        readN(in, h);
        if (!(h[0] == (byte) 0xfd && h[1] == 0x37 && h[2] == 0x7a && h[3] == 0x58
                && h[4] == 0x5a && h[5] == 0x00))
            throw new IOException("非 xz magic");
        byte[] flags = new byte[2];
        readN(in, flags);
        // xz 规范: Stream Flags 的 check type 在第二字节低 4 位
        int checkType = flags[1] & 0x0F;
        int checkSize = checkSize(checkType);
        byte[] crc = new byte[4];
        readN(in, crc);

        // ---- Blocks ----
        long[] bcjState = new long[]{0, -5};
        long nowPos = 0;
        for (;;) {
            int b0 = in.read();
            if (b0 < 0) throw new IOException("xz 截断(无 footer)");
            if (b0 == 0x00) break;              // Index 开始
            int headerReal = (b0 + 1) * 4;
            byte[] bh = new byte[headerReal - 1];
            readN(in, bh);

            int bf = bh[0] & 0xFF;
            int nFilters = (bf & 0x03) + 1;
            int[] p = {1};
            boolean hasCsize = (bf & 0x40) != 0;
            boolean hasUsize = (bf & 0x80) != 0;
            if (hasCsize) skipVarint(bh, p);
            if (hasUsize) skipVarint(bh, p);

            long dictSize = 0;
            boolean hasBcj = false;
            for (int fi = 0; fi < nFilters; fi++) {
                long fid = readVarint(bh, p);
                long ps = readVarint(bh, p);
                if (fid == 0x21) {                       // LZMA2 (props=1B 字典编码, 同 7z)
                    if (ps != 1 || p[0] >= bh.length) throw new IOException("LZMA2 props 异常");
                    dictSize = decodeDictSize(bh[p[0]] & 0xFF);
                } else if (fid == 0x04) {                // x86 BCJ
                    hasBcj = true;
                } else {
                    throw new IOException("xz 不支持的 filter id=" + fid);
                }
                p[0] += (int) ps;
            }
            if (dictSize <= 0) dictSize = 1 << 23;
            dictSize = Math.min(dictSize, 1L << 33);

            // ---- 解压 LZMA2 数据 (直到 end marker) ----
            Lzma2Decoder dec = new Lzma2Decoder(dictSize);
            ByteArrayOutputStream blockOut = new ByteArrayOutputStream();
            dec.decode(in, blockOut, -1);
            long used = dec.consumedInput;    // 包括 end marker 前的全部 LZMA2 流字节
            // 跳过 end marker 本身(已含在 consumed 中) 后的 pad 到 4 对齐
            long readTotal = used;
            // Lzma2Decoder 从 in 消费了 readTotal 字节; 之后 pad 使 4 对齐 (block 起点对齐)
            long aligned = (readTotal + 3) & ~3L;
            long pad = aligned - readTotal;
            for (long i = 0; i < pad; i++) {
                int v = in.read();
                if (v < 0) throw new IOException("xz pad 截断");
            }
            // check
            for (int i = 0; i < checkSize; i++) {
                int v = in.read();
                if (v < 0) throw new IOException("xz check 截断");
            }

            byte[] data = blockOut.toByteArray();
            if (hasBcj) {
                data = SevenZ.x86Filter(data, nowPos, bcjState);
                nowPos += data.length;
            }
            out.write(data);
        }
        out.flush();
    }

    static int checkSize(int type) {
        switch (type) {
            case 0x00: return 0;
            case 0x01: return 4;    // crc32
            case 0x04: return 8;    // crc64
            case 0x0A: return 32;   // sha256
            case 0x0B: return 48;   // sha384
            case 0x0C: return 64;   // sha512
            default: return 0;
        }
    }

    // ---- 迷你读取辅助 (对 bytes 不越界) ----
    private static void readN(ByteArrayInputStream in, byte[] b) throws IOException {
        int off = 0;
        while (off < b.length) {
            int r = in.read(b, off, b.length - off);
            if (r < 0) throw new IOException("xz 截断");
            off += r;
        }
    }

    private static long readVarint(byte[] b, int[] pos) throws IOException {
        long v = 0;
        for (int i = 0; i < 9; i++) {
            if (pos[0] >= b.length) throw new IOException("varint 越界");
            int c = b[pos[0]++] & 0xFF;
            v |= (long) (c & 0x7F) << (7 * i);
            if ((c & 0x80) == 0) return v;
        }
        throw new IOException("varint 过长");
    }

    private static void skipVarint(byte[] b, int[] pos) throws IOException {
        readVarint(b, pos);
    }

    /** xz LZMA2 filter props: 1 字节, 同 7z LZMA2 props 编码。 */
    private static long decodeDictSize(int p) {
        if (p == 40) return 0xFFFFFFFFL;    // 2^32-1
        long d = (2 | (p & 1)) << (p / 2 + 11);
        return d;
    }
}