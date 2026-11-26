package com.fj.imgextract;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * LZMA1 解码器 —— LZMA SDK 官方 Java 版 (Igor Pavlov, Public Domain) 1:1 内联移植。
 * 概率表布局、range decoder、len/literal/posSlot 解码逻辑与官方
 * Java/SevenZip/Compression/LZMA/Decoder.java 完全一致, 仅合并为单文件并改包名。
 *
 * 输入: LZMA1 原始流 (7z folder / EncodedHeader, 无 5 字节属性头, props 单独传)。
 * props[0] = lc + lp*9 + pb*45, props[1..4] = 字典大小 LE。
 */
final class LzmaDecoder {

    // ================= Base (官方常量与状态机) =================
    static final class Base {
        static final int kNumRepDistances = 4;
        static final int kNumStates = 12;
        static final int StateInit() { return 0; }
        static final int StateUpdateChar(int index) {
            if (index < 4) return 0;
            if (index < 10) return index - 3;
            return index - 6;
        }
        static final int StateUpdateMatch(int index) { return (index < 7 ? 7 : 10); }
        static final int StateUpdateRep(int index) { return (index < 7 ? 8 : 11); }
        static final int StateUpdateShortRep(int index) { return (index < 7 ? 9 : 11); }
        static final boolean StateIsCharState(int index) { return index < 7; }
        static final int kNumPosSlotBits = 6;
        static final int kNumLenToPosStatesBits = 2;
        static final int kNumLenToPosStates = 1 << kNumLenToPosStatesBits;   // 4
        static final int kMatchMinLen = 2;
        static final int GetLenToPosState(int len) {
            len -= kMatchMinLen;
            if (len < kNumLenToPosStates) return len;
            return (int) (kNumLenToPosStates - 1);
        }
        static final int kNumAlignBits = 4;
        static final int kAlignTableSize = 1 << kNumAlignBits;   // 16
        static final int kAlignMask = (kAlignTableSize - 1);
        static final int kStartPosModelIndex = 4;
        static final int kEndPosModelIndex = 14;
        static final int kNumPosModels = kEndPosModelIndex - kStartPosModelIndex;
        static final int kNumFullDistances = 1 << (kEndPosModelIndex / 2);  // 128
        static final int kNumLitPosStatesBitsEncodingMax = 4;
        static final int kNumLitContextBitsMax = 8;
        static final int kNumPosStatesBitsMax = 4;
        static final int kNumPosStatesMax = (1 << kNumPosStatesBitsMax);    // 16
        static final int kNumPosStatesBitsEncodingMax = 4;
        static final int kNumPosStatesEncodingMax = (1 << kNumPosStatesBitsEncodingMax);
        static final int kNumLowLenBits = 3;
        static final int kNumMidLenBits = 3;
        static final int kNumHighLenBits = 8;
        static final int kNumLowLenSymbols = 1 << kNumLowLenBits;
        static final int kNumMidLenSymbols = 1 << kNumMidLenBits;
        static final int kNumLenSymbols = kNumLowLenSymbols + kNumMidLenSymbols + (1 << kNumHighLenBits);
        static final int kMatchMaxLen = kMatchMinLen + kNumLenSymbols - 1;
    }

    // ================= RangeCoder.Decoder (官方) =================
    static final class RangeDecoder {
        static final int kTopMask = ~((1 << 24) - 1);
        static final int kNumBitModelTotalBits = 11;
        static final int kBitModelTotal = (1 << kNumBitModelTotalBits);
        static final int kNumMoveBits = 5;
        int Range;
        int Code;
        InputStream Stream;

        final void SetStream(InputStream stream) { Stream = stream; }
        final void ReleaseStream() { Stream = null; }

        final void Init() throws IOException {
            Code = 0;
            Range = -1;
            for (int i = 0; i < 5; i++) {
                int b = Stream.read();
                if (b < 0) throw new IOException("LZMA 范围解码初始化时流提前结束");
                Code = (Code << 8) | b;
            }
        }

        final int DecodeDirectBits(int numTotalBits) throws IOException {
            int result = 0;
            for (int i = numTotalBits; i != 0; i--) {
                Range >>>= 1;
                int t = ((Code - Range) >>> 31);
                Code -= Range & (t - 1);
                result = (result << 1) | (1 - t);
                if ((Range & kTopMask) == 0) {
                    int b = Stream.read();
                    if (b < 0) throw new IOException("LZMA 直接位解码流提前结束");
                    Code = (Code << 8) | b;
                    Range <<= 8;
                }
            }
            return result;
        }

        final int DecodeBit(short[] probs, int index) throws IOException {
            int prob = probs[index];
            int newBound = (Range >>> kNumBitModelTotalBits) * prob;
            if ((Code ^ 0x80000000) < (newBound ^ 0x80000000)) {
                Range = newBound;
                probs[index] = (short) (prob + ((kBitModelTotal - prob) >>> kNumMoveBits));
                if ((Range & kTopMask) == 0) {
                    int b = Stream.read();
                    if (b < 0) throw new IOException("LZMA 位解码流提前结束");
                    Code = (Code << 8) | b;
                    Range <<= 8;
                }
                return 0;
            } else {
                Range -= newBound;
                Code -= newBound;
                probs[index] = (short) (prob - ((prob) >>> kNumMoveBits));
                if ((Range & kTopMask) == 0) {
                    int b = Stream.read();
                    if (b < 0) throw new IOException("LZMA 位解码流提前结束");
                    Code = (Code << 8) | b;
                    Range <<= 8;
                }
                return 1;
            }
        }

        static void InitBitModels(short[] probs) {
            for (int i = 0; i < probs.length; i++)
                probs[i] = (short) (kBitModelTotal >>> 1);
        }
    }

    // ================= RangeCoder.BitTreeDecoder (官方) =================
    static final class BitTreeDecoder {
        short[] Models;
        int NumBitLevels;

        BitTreeDecoder(int numBitLevels) {
            NumBitLevels = numBitLevels;
            Models = new short[1 << numBitLevels];
        }

        void Init() { RangeDecoder.InitBitModels(Models); }

        int Decode(RangeDecoder rangeDecoder) throws IOException {
            int m = 1;
            for (int bitIndex = NumBitLevels; bitIndex != 0; bitIndex--)
                m = (m << 1) + rangeDecoder.DecodeBit(Models, m);
            return m - (1 << NumBitLevels);
        }

        int ReverseDecode(RangeDecoder rangeDecoder) throws IOException {
            int m = 1;
            int symbol = 0;
            for (int bitIndex = 0; bitIndex < NumBitLevels; bitIndex++) {
                int bit = rangeDecoder.DecodeBit(Models, m);
                m <<= 1;
                m += bit;
                symbol |= (bit << bitIndex);
            }
            return symbol;
        }

        static int ReverseDecode(short[] Models, int startIndex, RangeDecoder rangeDecoder, int NumBitLevels) throws IOException {
            int m = 1;
            int symbol = 0;
            for (int bitIndex = 0; bitIndex < NumBitLevels; bitIndex++) {
                int bit = rangeDecoder.DecodeBit(Models, startIndex + m);
                m <<= 1;
                m += bit;
                symbol |= (bit << bitIndex);
            }
            return symbol;
        }
    }

    // ================= LZ.OutWindow (官方) =================
    static final class OutWindow {
        byte[] _buffer;
        int _pos;
        int _windowSize = 0;
        int _streamPos;
        OutputStream _stream;

        void Create(int windowSize) {
            if (_buffer == null || _windowSize != windowSize)
                _buffer = new byte[windowSize];
            _windowSize = windowSize;
            _pos = 0;
            _streamPos = 0;
        }

        void SetStream(OutputStream stream) throws IOException {
            ReleaseStream();
            _stream = stream;
        }

        void ReleaseStream() throws IOException {
            Flush();
            _stream = null;
        }

        void Init(boolean solid) {
            if (!solid) {
                _streamPos = 0;
                _pos = 0;
            }
        }

        void Flush() throws IOException {
            int size = _pos - _streamPos;
            if (size == 0) return;
            _stream.write(_buffer, _streamPos, size);
            if (_pos >= _windowSize) _pos = 0;
            _streamPos = _pos;
        }

        void CopyBlock(int distance, int len) throws IOException {
            int pos = _pos - distance - 1;
            if (pos < 0) pos += _windowSize;
            for (; len != 0; len--) {
                if (pos >= _windowSize) pos = 0;
                _buffer[_pos++] = _buffer[pos++];
                if (_pos >= _windowSize) Flush();
            }
        }

        void PutByte(byte b) throws IOException {
            _buffer[_pos++] = b;
            if (_pos >= _windowSize) Flush();
        }

        byte GetByte(int distance) {
            int pos = _pos - distance - 1;
            if (pos < 0) pos += _windowSize;
            return _buffer[pos];
        }
    }

    // ================= 解码器主体 (官方 Decoder, 内联) =================
    static final class LenDecoder {
        short[] m_Choice = new short[2];
        BitTreeDecoder[] m_LowCoder = new BitTreeDecoder[Base.kNumPosStatesMax];
        BitTreeDecoder[] m_MidCoder = new BitTreeDecoder[Base.kNumPosStatesMax];
        BitTreeDecoder m_HighCoder = new BitTreeDecoder(Base.kNumHighLenBits);
        int m_NumPosStates = 0;
        int m_NumPosStatesMax;   // 每次 Create 时的上限(pb 决定), 用满 kNumPosStatesMax

        void Create(int numPosStates) {
            for (; m_NumPosStates < numPosStates; m_NumPosStates++) {
                m_LowCoder[m_NumPosStates] = new BitTreeDecoder(Base.kNumLowLenBits);
                m_MidCoder[m_NumPosStates] = new BitTreeDecoder(Base.kNumMidLenBits);
            }
        }

        void Init() {
            RangeDecoder.InitBitModels(m_Choice);
            for (int posState = 0; posState < m_NumPosStates; posState++) {
                m_LowCoder[posState].Init();
                m_MidCoder[posState].Init();
            }
            m_HighCoder.Init();
        }

        int Decode(RangeDecoder rangeDecoder, int posState) throws IOException {
            if (rangeDecoder.DecodeBit(m_Choice, 0) == 0)
                return m_LowCoder[posState].Decode(rangeDecoder);
            int symbol = Base.kNumLowLenSymbols;
            if (rangeDecoder.DecodeBit(m_Choice, 1) == 0)
                symbol += m_MidCoder[posState].Decode(rangeDecoder);
            else
                symbol += Base.kNumMidLenSymbols + m_HighCoder.Decode(rangeDecoder);
            return symbol;
        }
    }

    static final class LiteralDecoder {
        static final class Decoder2 {
            short[] m_Decoders = new short[0x300];
            void Init() { RangeDecoder.InitBitModels(m_Decoders); }
            byte DecodeNormal(RangeDecoder rangeDecoder) throws IOException {
                int symbol = 1;
                do {
                    int bit = rangeDecoder.DecodeBit(m_Decoders, symbol);
                    symbol = (symbol << 1) | bit;
                } while (symbol < 0x100);
                return (byte) symbol;
            }
            byte DecodeWithMatchByte(RangeDecoder rangeDecoder, byte matchByte) throws IOException {
                int symbol = 1;
                do {
                    int matchBit = (matchByte >> 7) & 1;
                    matchByte <<= 1;
                    int bit = rangeDecoder.DecodeBit(m_Decoders, ((1 + matchBit) << 8) + symbol);
                    symbol = (symbol << 1) | bit;
                    if (matchBit != bit) {
                        while (symbol < 0x100)
                            symbol = (symbol << 1) | rangeDecoder.DecodeBit(m_Decoders, symbol);
                        break;
                    }
                } while (symbol < 0x100);
                return (byte) symbol;
            }
        }

        Decoder2[] m_Coders;
        int m_NumPrevBits;
        int m_NumPosBits;
        int m_PosMask;

        void Create(int numPosBits, int numPrevBits) {
            if (m_Coders != null && m_NumPrevBits == numPrevBits && m_NumPosBits == numPosBits)
                return;
            m_NumPosBits = numPosBits;
            m_PosMask = (1 << numPosBits) - 1;
            m_NumPrevBits = numPrevBits;
            int numStates = 1 << (m_NumPrevBits + m_NumPosBits);
            m_Coders = new Decoder2[numStates];
            for (int i = 0; i < numStates; i++)
                m_Coders[i] = new Decoder2();
        }

        void Init() {
            int numStates = 1 << (m_NumPrevBits + m_NumPosBits);
            for (int i = 0; i < numStates; i++)
                m_Coders[i].Init();
        }

        Decoder2 GetDecoder(int pos, byte prevByte) {
            return m_Coders[((pos & m_PosMask) << m_NumPrevBits) + ((prevByte & 0xFF) >>> (8 - m_NumPrevBits))];
        }

        int idx(int pos, byte prevByte) {
            return ((pos & m_PosMask) << m_NumPrevBits) + ((prevByte & 0xFF) >>> (8 - m_NumPrevBits));
        }
    }

    // ---------- 实例 ----------
    OutWindow m_OutWindow = new OutWindow();
    RangeDecoder m_RangeDecoder = new RangeDecoder();

    short[] m_IsMatchDecoders = new short[Base.kNumStates << Base.kNumPosStatesBitsMax];
    short[] m_IsRepDecoders = new short[Base.kNumStates];
    short[] m_IsRepG0Decoders = new short[Base.kNumStates];
    short[] m_IsRepG1Decoders = new short[Base.kNumStates];
    short[] m_IsRepG2Decoders = new short[Base.kNumStates];
    short[] m_IsRep0LongDecoders = new short[Base.kNumStates << Base.kNumPosStatesBitsMax];

    BitTreeDecoder[] m_PosSlotDecoder = new BitTreeDecoder[Base.kNumLenToPosStates];
    short[] m_PosDecoders = new short[Base.kNumFullDistances - Base.kEndPosModelIndex];

    BitTreeDecoder m_PosAlignDecoder = new BitTreeDecoder(Base.kNumAlignBits);

    LenDecoder m_LenDecoder = new LenDecoder();
    LenDecoder m_RepLenDecoder = new LenDecoder();
    LiteralDecoder m_LiteralDecoder = new LiteralDecoder();

    int m_DictionarySize = -1;
    int m_DictionarySizeCheck = -1;
    int m_PosStateMask;

    // LZMA2 chunk 复用: solid 窗口 + 历史注入
    private boolean solid = false;
    private byte[] history;
    private int historyLen;

    public LzmaDecoder() {
        for (int i = 0; i < Base.kNumLenToPosStates; i++)
            m_PosSlotDecoder[i] = new BitTreeDecoder(Base.kNumPosSlotBits);
    }

    /** 7z 用法: props = 5 字节 [lc+lp*9+pb*45, dict LE32] */
    public LzmaDecoder(byte[] props, long outSize) {
        this();
        if (!SetDecoderProperties(props))
            throw new IllegalArgumentException("坏 LZMA props");
        this.outSize = outSize;
    }

    public LzmaDecoder(int lc, int lp, int pb, long dictSize, long outSize) {
        this();
        if (!SetLcLpPb(lc, lp, pb) || !SetDictionarySize((int) dictSize))
            throw new IllegalArgumentException("坏 LZMA 参数");
        this.outSize = outSize;
    }

    private long outSize;

    boolean SetDictionarySize(int dictionarySize) {
        if (dictionarySize < 0) return false;
        if (m_DictionarySize != dictionarySize) {
            m_DictionarySize = dictionarySize;
            m_DictionarySizeCheck = Math.max(m_DictionarySize, 1);
            m_OutWindow.Create(Math.max(m_DictionarySizeCheck, (1 << 12)));
        }
        return true;
    }

    boolean SetLcLpPb(int lc, int lp, int pb) {
        if (lc > Base.kNumLitContextBitsMax || lp > 4 || pb > Base.kNumPosStatesBitsMax)
            return false;
        m_LiteralDecoder.Create(lp, lc);
        int numPosStates = 1 << pb;
        m_LenDecoder.Create(numPosStates);
        m_RepLenDecoder.Create(numPosStates);
        m_PosStateMask = numPosStates - 1;
        return true;
    }

    void Init() throws IOException {
        m_OutWindow.Init(solid);
        RangeDecoder.InitBitModels(m_IsMatchDecoders);
        RangeDecoder.InitBitModels(m_IsRep0LongDecoders);
        RangeDecoder.InitBitModels(m_IsRepDecoders);
        RangeDecoder.InitBitModels(m_IsRepG0Decoders);
        RangeDecoder.InitBitModels(m_IsRepG1Decoders);
        RangeDecoder.InitBitModels(m_IsRepG2Decoders);
        RangeDecoder.InitBitModels(m_PosDecoders);
        m_LiteralDecoder.Init();
        for (int i = 0; i < Base.kNumLenToPosStates; i++)
            m_PosSlotDecoder[i].Init();
        m_LenDecoder.Init();
        m_RepLenDecoder.Init();
        m_PosAlignDecoder.Init();
        m_RangeDecoder.Init();
        // 注入历史(先前的 solid 输出)作为字典
        if (solid && history != null && historyLen > 0) {
            int win = m_OutWindow._windowSize;
            int keep = Math.min(historyLen, win);
            System.arraycopy(history, historyLen - keep, m_OutWindow._buffer, 0, keep);
            m_OutWindow._pos = keep;
            m_OutWindow._streamPos = keep;
        }
    }

    /** 设置 solid 模式与历史字典(LZMA2 chunk 复用)。 */
    void setSolidHistory(boolean solid, byte[] history, int historyLen) {
        this.solid = solid;
        this.history = history;
        this.historyLen = historyLen;
    }

    /** 供 LZMA2 每 chunk 更换 props(不重建窗口)。 */
    void setProps(byte[] props) throws IOException {
        if (props == null || props.length == 0)
            throw new IOException("LZMA props 为空");
        int p = props[0] & 0xFF;
        if (p >= 9 * 5 * 5) throw new IOException("bad lclppb: " + p);
        int lc = p % 9;
        int lp = (p / 9) % 5;
        int pb = p / (9 * 5);
        if (!SetLcLpPb(lc, lp, pb))
            throw new IOException("bad lc/lp/pb");
    }

    /** LZMA2 chunk 模式: 只重置概率表, 窗口/历史保留。RangeDecoder 由 decodeChunk 负责。 */
    void resetProbsOnly() {
        RangeDecoder.InitBitModels(m_IsMatchDecoders);
        RangeDecoder.InitBitModels(m_IsRep0LongDecoders);
        RangeDecoder.InitBitModels(m_IsRepDecoders);
        RangeDecoder.InitBitModels(m_IsRepG0Decoders);
        RangeDecoder.InitBitModels(m_IsRepG1Decoders);
        RangeDecoder.InitBitModels(m_IsRepG2Decoders);
        RangeDecoder.InitBitModels(m_PosDecoders);
        m_LiteralDecoder.Init();
        for (int i = 0; i < Base.kNumLenToPosStates; i++)
            m_PosSlotDecoder[i].Init();
        m_LenDecoder.Init();
        m_RepLenDecoder.Init();
        m_PosAlignDecoder.Init();
        // state reset: LZMA2 的 state reset 重置匹配状态
        state = Base.StateInit();
        rep0 = rep1 = rep2 = rep3 = 0;
        // State reset preserves the dictionary, including the previous literal byte.
        // A raw chunk followed by control 0xC0..0xDF still uses that byte as context.
    }

    /** 清空窗口(LZMA2 dict reset)。 */
    void resetWindow() {
        m_OutWindow._pos = 0;
        m_OutWindow._streamPos = 0;
        prevByte = 0;
    }

    /**
     * LZMA2 uncompressed chunk: 数据已由调用方写出, 这里只把字节写入字典窗口(solid)。
     * 不触发 Flush 输出(调用方已输出), 回绕时同步 _streamPos 防止重复输出。
     *
     * 关键: liblzma 的 literal context 取 window[pos-1] (dict_get0), 所以 COPY 块
     * append 后必须同步 prevByte = 最后一个字节, 否则下一 chunk 首个 literal 的
     * litIdx 用错 prevByte 导致整 chunk 解错 (y700 folder0 实测)。
     */
    void appendRawToWindow(byte[] raw) {
        int win = m_OutWindow._windowSize;
        int pos = m_OutWindow._pos;
        for (byte x : raw) {
            m_OutWindow._buffer[pos] = x;
            pos++;
            if (pos >= win) pos = 0;
        }
        m_OutWindow._pos = pos;
        m_OutWindow._streamPos = pos;
        if (raw.length > 0) prevByte = raw[raw.length - 1];
    }

    /** 解码 LZMA1 原始流, 输出恰好 outSize 字节(构造时给定)。 */
    public void decode(InputStream inStream, OutputStream outStream) throws IOException {
        if (!encode(outSize, inStream, outStream))
            throw new IOException("LZMA 解码失败: 数据损坏或距离越界");
    }

    // ---- LZMA2 chunk 支持 ----
    private long basePos = 0;      // 先前 chunk 累计输出字节
    private boolean windowReady = false;
    // LZMA2 chunk 间保留的 LZMA1 状态 (no-reset chunk 必须保留!)
    private int state = Base.StateInit();
    private int rep0 = 0, rep1 = 0, rep2 = 0, rep3 = 0;
    private byte prevByte = 0;

    /** LZMA2: 设置历史基准(先前所有 chunk 的输出字节数)。 */
    void setBasePos(long basePos) {
        this.basePos = basePos;
    }

    /**
     * LZMA2 chunk 解码: 输入 = 单个 chunk 的压缩数据(5B range init + LZMA1 流)。
     * 概率表与窗口由外部按 reset 类型管理, 这里不解概率/窗口 reset。
     * state/rep/prevByte 跨 chunk 保留 (no-reset chunk 语义)。
     * 返回该 chunk 实际输出字节数。失败抛 IOException。
     */
    public long decodeChunk(InputStream inStream, OutputStream outStream, long chunkOutSize) throws IOException {
        m_OutWindow.SetStream(outStream);
        if (!windowReady) {
            m_OutWindow.Init(true);
            windowReady = true;
        }
        // 注入历史(首次)
        if (history != null && historyLen > 0) {
            int win = m_OutWindow._windowSize;
            int keep = Math.min(historyLen, win);
            System.arraycopy(history, historyLen - keep, m_OutWindow._buffer, 0, keep);
            m_OutWindow._pos = keep;
            m_OutWindow._streamPos = keep;
            history = null;
        }
        m_RangeDecoder.SetStream(inStream);
        m_RangeDecoder.Init();

        long nowPos64 = 0;
        while (nowPos64 < chunkOutSize) {
            long absPos = nowPos64 + basePos;
            int posState = (int) absPos & m_PosStateMask;
            if (m_RangeDecoder.DecodeBit(m_IsMatchDecoders, (state << Base.kNumPosStatesBitsMax) + posState) == 0) {
                LiteralDecoder.Decoder2 decoder2 = m_LiteralDecoder.GetDecoder((int) absPos, prevByte);
                if (!Base.StateIsCharState(state))
                    prevByte = decoder2.DecodeWithMatchByte(m_RangeDecoder, m_OutWindow.GetByte(rep0));
                else
                    prevByte = decoder2.DecodeNormal(m_RangeDecoder);
                m_OutWindow.PutByte(prevByte);
                state = Base.StateUpdateChar(state);
                nowPos64++;
            } else {
                int len;
                if (m_RangeDecoder.DecodeBit(m_IsRepDecoders, state) == 1) {
                    len = 0;
                    if (m_RangeDecoder.DecodeBit(m_IsRepG0Decoders, state) == 0) {
                        if (m_RangeDecoder.DecodeBit(m_IsRep0LongDecoders, (state << Base.kNumPosStatesBitsMax) + posState) == 0) {
                            state = Base.StateUpdateShortRep(state);
                            len = 1;
                        }
                    } else {
                        int distance;
                        if (m_RangeDecoder.DecodeBit(m_IsRepG1Decoders, state) == 0)
                            distance = rep1;
                        else {
                            if (m_RangeDecoder.DecodeBit(m_IsRepG2Decoders, state) == 0)
                                distance = rep2;
                            else {
                                distance = rep3;
                                rep3 = rep2;
                            }
                            rep2 = rep1;
                        }
                        rep1 = rep0;
                        rep0 = distance;
                    }
                    if (len == 0) {
                        len = m_RepLenDecoder.Decode(m_RangeDecoder, posState) + Base.kMatchMinLen;
                        state = Base.StateUpdateRep(state);
                    }
                } else {
                    rep3 = rep2;
                    rep2 = rep1;
                    rep1 = rep0;
                    len = Base.kMatchMinLen + m_LenDecoder.Decode(m_RangeDecoder, posState);
                    state = Base.StateUpdateMatch(state);
                    int posSlot = m_PosSlotDecoder[Base.GetLenToPosState(len)].Decode(m_RangeDecoder);
                    if (posSlot >= Base.kStartPosModelIndex) {
                        int numDirectBits = (posSlot >> 1) - 1;
                        rep0 = ((2 | (posSlot & 1)) << numDirectBits);
                        if (posSlot < Base.kEndPosModelIndex)
                            rep0 += BitTreeDecoder.ReverseDecode(m_PosDecoders,
                                    rep0 - posSlot - 1, m_RangeDecoder, numDirectBits);
                        else {
                            rep0 += (m_RangeDecoder.DecodeDirectBits(
                                    numDirectBits - Base.kNumAlignBits) << Base.kNumAlignBits);
                            rep0 += m_PosAlignDecoder.ReverseDecode(m_RangeDecoder);
                            if (rep0 < 0) {
                                if (rep0 == -1) {
                                    // end marker: 提前结束
                                    m_OutWindow.Flush();
                                    m_OutWindow.ReleaseStream();
                                    m_RangeDecoder.ReleaseStream();
                                    basePos += nowPos64;
                                    return nowPos64;
                                }
                                throw new IOException("LZMA2 非法距离");
                            }
                        }
                    } else
                        rep0 = posSlot;
                }
                if (rep0 >= absPos || rep0 >= m_DictionarySizeCheck) {
                    throw new IOException("LZMA2 距离越界: rep0=" + rep0 + " absPos=" + absPos);
                }
                m_OutWindow.CopyBlock(rep0, len);
                nowPos64 += len;
                prevByte = m_OutWindow.GetByte(0);
            }
        }
        m_OutWindow.Flush();
        m_OutWindow.ReleaseStream();
        m_RangeDecoder.ReleaseStream();
        basePos += nowPos64;
        return nowPos64;
    }

    /** 官方 Code() 主流程, 返回是否成功。 */
    private boolean encode(long outSize_, InputStream inStream, OutputStream outStream) throws IOException {
        m_RangeDecoder.SetStream(inStream);
        m_OutWindow.SetStream(outStream);
        Init();

        int state = Base.StateInit();
        int rep0 = 0, rep1 = 0, rep2 = 0, rep3 = 0;

        long nowPos64 = 0;
        byte prevByte = 0;
        while (outSize_ < 0 || nowPos64 < outSize_) {
            int posState = (int) nowPos64 & m_PosStateMask;
            if (m_RangeDecoder.DecodeBit(m_IsMatchDecoders, (state << Base.kNumPosStatesBitsMax) + posState) == 0) {
                LiteralDecoder.Decoder2 decoder2 = m_LiteralDecoder.GetDecoder((int) nowPos64, prevByte);
                if (!Base.StateIsCharState(state))
                    prevByte = decoder2.DecodeWithMatchByte(m_RangeDecoder, m_OutWindow.GetByte(rep0));
                else
                    prevByte = decoder2.DecodeNormal(m_RangeDecoder);
                m_OutWindow.PutByte(prevByte);
                state = Base.StateUpdateChar(state);
                nowPos64++;
            } else {
                int len;
                if (m_RangeDecoder.DecodeBit(m_IsRepDecoders, state) == 1) {
                    len = 0;
                    if (m_RangeDecoder.DecodeBit(m_IsRepG0Decoders, state) == 0) {
                        if (m_RangeDecoder.DecodeBit(m_IsRep0LongDecoders, (state << Base.kNumPosStatesBitsMax) + posState) == 0) {
                            state = Base.StateUpdateShortRep(state);
                            len = 1;
                        }
                    } else {
                        int distance;
                        if (m_RangeDecoder.DecodeBit(m_IsRepG1Decoders, state) == 0)
                            distance = rep1;
                        else {
                            if (m_RangeDecoder.DecodeBit(m_IsRepG2Decoders, state) == 0)
                                distance = rep2;
                            else {
                                distance = rep3;
                                rep3 = rep2;
                            }
                            rep2 = rep1;
                        }
                        rep1 = rep0;
                        rep0 = distance;
                    }
                    if (len == 0) {
                        len = m_RepLenDecoder.Decode(m_RangeDecoder, posState) + Base.kMatchMinLen;
                        state = Base.StateUpdateRep(state);
                    }
                } else {
                    rep3 = rep2;
                    rep2 = rep1;
                    rep1 = rep0;
                    len = Base.kMatchMinLen + m_LenDecoder.Decode(m_RangeDecoder, posState);
                    state = Base.StateUpdateMatch(state);
                    int posSlot = m_PosSlotDecoder[Base.GetLenToPosState(len)].Decode(m_RangeDecoder);
                    if (posSlot >= Base.kStartPosModelIndex) {
                        int numDirectBits = (posSlot >> 1) - 1;
                        rep0 = ((2 | (posSlot & 1)) << numDirectBits);
                        if (posSlot < Base.kEndPosModelIndex)
                            rep0 += BitTreeDecoder.ReverseDecode(m_PosDecoders,
                                    rep0 - posSlot - 1, m_RangeDecoder, numDirectBits);
                        else {
                            rep0 += (m_RangeDecoder.DecodeDirectBits(
                                    numDirectBits - Base.kNumAlignBits) << Base.kNumAlignBits);
                            rep0 += m_PosAlignDecoder.ReverseDecode(m_RangeDecoder);
                            if (rep0 < 0) {
                                if (rep0 == -1)
                                    break;
                                return false;
                            }
                        }
                    } else
                        rep0 = posSlot;
                }
                if (rep0 >= nowPos64 || rep0 >= m_DictionarySizeCheck) {
                    return false;
                }
                m_OutWindow.CopyBlock(rep0, len);
                nowPos64 += len;
                prevByte = m_OutWindow.GetByte(0);
            }
        }
        m_OutWindow.Flush();
        m_OutWindow.ReleaseStream();
        m_RangeDecoder.ReleaseStream();
        return true;
    }

    boolean SetDecoderProperties(byte[] properties) {
        if (properties.length < 5) return false;
        int val = properties[0] & 0xFF;
        int lc = val % 9;
        int remainder = val / 9;
        int lp = remainder % 5;
        int pb = remainder / 5;
        int dictionarySize = 0;
        for (int i = 0; i < 4; i++)
            dictionarySize += ((int) (properties[1 + i]) & 0xFF) << (i * 8);
        if (!SetLcLpPb(lc, lp, pb)) return false;
        return SetDictionarySize(dictionarySize);
    }
}