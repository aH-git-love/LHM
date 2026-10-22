package com.fj.imgextract;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * 极简 protobuf wire-format 读取器 (纯 Java)。
 * 只解析需要字段: varint / 64-bit / length-delimited / 32-bit, 支持嵌套 message。
 */
final class ProtoReader {
    private final byte[] b;
    private int pos;
    private final int end;

    ProtoReader(byte[] b) { this(b, 0, b.length); }

    ProtoReader(byte[] b, int off, int len) {
        this.b = b;
        this.pos = off;
        this.end = off + len;
    }

    boolean hasNext() { return pos < end; }

    /** (fieldNumber, wireType)。返回 -1 表示结束。 */
    int nextTag() throws IOException {
        if (!hasNext()) return -1;
        long tag = readVarint();
        if (tag < 0 || tag > 0xFFFFFFFFL) throw new IOException("proto tag 越界");
        return (int) tag;
    }

    static int fieldNum(int tag) { return tag >>> 3; }
    static int wireType(int tag) { return tag & 7; }

    long readVarint() throws IOException {
        long v = 0;
        int shift = 0;
        for (;;) {
            if (pos >= end) throw new IOException("varint 截断");
            int c = b[pos++] & 0xFF;
            if (shift == 63 && (c & 0xFE) != 0) throw new IOException("varint overflow");
            v |= (long) (c & 0x7F) << shift;
            if ((c & 0x80) == 0) return v;
            shift += 7;
        }
    }

    long readFixed64() throws IOException {
        if (pos + 8 > end) throw new IOException("fixed64 截断");
        long v = 0;
        for (int i = 0; i < 8; i++) v |= ((long) (b[pos + i] & 0xFF)) << (8 * i);
        pos += 8;
        return v;
    }

    int readFixed32() throws IOException {
        if (pos + 4 > end) throw new IOException("fixed32 截断");
        int v = (b[pos] & 0xFF) | ((b[pos + 1] & 0xFF) << 8)
                | ((b[pos + 2] & 0xFF) << 16) | ((b[pos + 3] & 0xFF) << 24);
        pos += 4;
        return v;
    }

    byte[] readBytes() throws IOException {
        long len = readVarint();
        // 先算剩余长度再比较，避免 pos + len 溢出 int
        long remain = (long) end - pos;
        if (len < 0 || len > remain || len > Integer.MAX_VALUE)
            throw new IOException("length-delimited 越界 len=" + len + " 剩 " + remain);
        byte[] r = new byte[(int) len];
        System.arraycopy(b, pos, r, 0, (int) len);
        pos += (int) len;
        return r;
    }

    String readString() throws IOException {
        return new String(readBytes(), java.nio.charset.StandardCharsets.UTF_8);
    }

    ProtoReader readMessage() throws IOException {
        byte[] sub = readBytes();
        return new ProtoReader(sub);
    }

    /** 跳过当前字段 (按 wire type)。 */
    void skip(int wireType) throws IOException {
        switch (wireType) {
            case 0: readVarint(); break;
            case 1: readFixed64(); break;
            case 2: readBytes(); break;
            case 5: readFixed32(); break;
            default: throw new IOException("不支持 wire type " + wireType);
        }
    }

    // ---- 通用字段提取辅助 (供业务代码逐字段遍历) ----

    static final class Field {
        int num;
        int wire;
        long vint;         // wire 0
        long f64;          // wire 1
        byte[] bytes;      // wire 2
        int f32;           // wire 5
    }

    /** 读下一个字段 (含原始数据)。 */
    Field nextField() throws IOException {
        int tag = nextTag();
        if (tag < 0) return null;
        Field f = new Field();
        f.num = fieldNum(tag);
        f.wire = wireType(tag);
        switch (f.wire) {
            case 0: f.vint = readVarint(); break;
            case 1: f.f64 = readFixed64(); break;
            case 2: f.bytes = readBytes(); break;
            case 5: f.f32 = readFixed32(); break;
            default: throw new IOException("坏 wire type " + f.wire);
        }
        return f;
    }

    /** 迭代解析某个字段编号的所有 length-delimited 子消息。 */
    static List<ProtoReader> collectSub(byte[] msg, int wantedNum) throws IOException {
        List<ProtoReader> out = new ArrayList<>();
        ProtoReader r = new ProtoReader(msg);
        Field f;
        int[] depth = {0};
        while ((f = r.nextField()) != null) {
            if (f.num == wantedNum && f.wire == 2) out.add(new ProtoReader(f.bytes));
            if (depth[0] > 4) throw new IOException("proto 嵌套过深");
        }
        return out;
    }
}