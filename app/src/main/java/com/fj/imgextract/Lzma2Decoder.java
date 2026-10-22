package com.fj.imgextract;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * LZMA2 解码器 (纯 Java)。7z folder / XZ 流内的 LZMA2 数据。
 *
 * chunk 格式 (xz liblzma lzma2_decoder.c 权威):
 *   control 0x00            = 流结束
 *   control 0x01            = uncompressed chunk + dict reset
 *   control 0x02            = uncompressed chunk
 *   control 0x03..0x7F      = 非法
 *   control 0x80..0xFF      = LZMA chunk:
 *       usize = (control & 0x1F) << 16 | (b1 << 8) | (b2 + 1)
 *       csize = (b3 << 8) | (b4 + 1)
 *       if control >= 0xC0: props(1B lclppb) 并完整 reset
 *       else if control >= 0xA0: state reset (保留 props)
 *       else: 无 reset
 *       control >= 0xE0 还隐含 dict reset
 *   每个 LZMA chunk 内部是独立 LZMA1 流 (5B range init + 数据)。
 *
 * 复用 LzmaDecoder 单实例跨 chunk: 窗口/概率按 control 控制保留或重置。
 */
final class Lzma2Decoder {

    private final LzmaDecoder lzma;
    private long totalOut = 0;
    /** 最近一次 decode() 实际消费的输入字节数 (XZ 多块定位用)。 */
    long consumedInput = 0;

    /** @param dictSize 字典大小(决定窗口)。7z 场景传合理默认, XZ 场景由 props 解析。 */
    Lzma2Decoder(long dictSize) throws IOException {
        // 占位 props, 实际 lclppb 由 chunk 控制
        lzma = new LzmaDecoder(0, 0, 0, dictSize, 0);
        lzma.setSolidHistory(true, null, 0);
    }

    /** 解码整段 LZMA2 流, 返回输出总字节。 */
    long decode(InputStream in, OutputStream out) throws IOException {
        return decode(in, out, -1);
    }

    /**
     * 解码 LZMA2 流, 输出至多 maxOut 字节后提前停止(不再读取输入)。
     * maxOut &lt; 0 表示解到底。
     */
    long decode(InputStream in, OutputStream out, long maxOut) throws IOException {
        CountingInputStream cin = new CountingInputStream(in);
        consumedInput = 0;
        while (true) {
            if (maxOut >= 0 && totalOut >= maxOut) break;
            int ctrl = cin.read();
            if (ctrl < 0) break;                    // EOF: 视为结束(容错)
            if (ctrl == 0x00) break;                // end marker
            if (ctrl > 0x02 && ctrl < 0x80)
                throw new IOException("LZMA2 非法 control 0x" + Integer.toHexString(ctrl));

            if (ctrl == 0x01 || ctrl >= 0xE0) {
                // dict reset
                lzma.resetWindow();
            }

            if (ctrl >= 0x80) {
                // ---- LZMA chunk ----
                long usize = ((long) (ctrl & 0x1F)) << 16;
                int b1 = cin.read();
                int b2 = cin.read();
                if (b1 < 0 || b2 < 0) throw new IOException("LZMA2 截断(usize)");
                usize |= ((long) b1) << 8;
                usize += b2 + 1L;

                int b3 = cin.read();
                int b4 = cin.read();
                if (b3 < 0 || b4 < 0) throw new IOException("LZMA2 截断(csize)");
                long csize = ((long) b3) << 8;
                csize += b4 + 1L;

                if (ctrl >= 0xC0) {
                    // 新 props + 完整 reset
                    int props = cin.read();
                    if (props < 0) throw new IOException("LZMA2 截断(props)");
                    lzma.setProps(new byte[]{(byte) props});
                    lzma.resetProbsOnly();
                } else if (ctrl >= 0xA0) {
                    // state reset, 保留 props
                    lzma.resetProbsOnly();
                }

                byte[] comp = readN(cin, csize);
                lzma.setBasePos(totalOut);
                long want = maxOut >= 0 ? Math.min(usize, maxOut - totalOut) : usize;
                long n = lzma.decodeChunk(new ByteArrayInputStream(comp), out, want);
                totalOut += n;
                if (n < usize && maxOut >= 0) break;   // 提前停止
            } else {
                // ---- uncompressed chunk (ctrl 1 或 2) ----
                int b1 = cin.read();
                int b2 = cin.read();
                if (b1 < 0 || b2 < 0) throw new IOException("LZMA2 截断(ucopy)");
                long size = ((long) b1) << 8;
                size += b2 + 1L;
                if (maxOut >= 0 && totalOut + size > maxOut) {
                    // 只取需要的部分
                    long take = maxOut - totalOut;
                    byte[] raw = readN(cin, size);
                    out.write(raw, 0, (int) take);
                    lzma.appendRawToWindow(raw);
                    totalOut += take;
                    break;
                }
                byte[] raw = readN(cin, size);
                out.write(raw);              // 输出明文
                lzma.appendRawToWindow(raw); // 同时写入字典窗口(solid)
                totalOut += size;
            }
        }
        consumedInput = cin.count;
        out.flush();
        return totalOut;
    }

    /** 计数包装流: 统计实际消费字节 (仅统计本次 decode 起始点起)。 */
    private static final class CountingInputStream extends InputStream {
        private final InputStream in;
        long count = 0;
        CountingInputStream(InputStream in) { this.in = in; }
        @Override public int read() throws IOException {
            int v = in.read();
            if (v >= 0) count++;
            return v;
        }
        @Override public int read(byte[] b, int off, int len) throws IOException {
            int n = in.read(b, off, len);
            if (n > 0) count += n;
            return n;
        }
    }

    private static byte[] readN(InputStream in, long n) throws IOException {
        byte[] b = new byte[(int) n];
        int off = 0;
        while (off < b.length) {
            int r = in.read(b, off, b.length - off);
            if (r < 0) throw new IOException("LZMA2 数据截断");
            off += r;
        }
        return b;
    }
}