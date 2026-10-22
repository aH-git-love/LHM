package com.fj.imgextract;

import java.io.IOException;

/**
 * 子区间 Disk 视图: 把另一个 Disk 的 [base, base+len) 当成一个独立镜像。
 * 用途: ZIP 里 STORED 的 payload.bin / super.img 直接就地解析, 不必先落盘几个 GB。
 */
public class SliceDisk implements RangeClient.Disk {

    private final RangeClient.Disk parent;
    private final long base;
    private final long length;

    public SliceDisk(RangeClient.Disk parent, long base, long length) throws IOException {
        if (base < 0 || length < 0 || base + length > parent.size())
            throw new IOException("Slice 越界: base=" + base + " len=" + length + " parent=" + parent.size());
        this.parent = parent;
        this.base = base;
        this.length = length;
    }

    @Override
    public long size() { return length; }

    @Override
    public byte[] read(long offset, int len) throws IOException { return read(offset, (long) len); }

    @Override
    public byte[] read(long offset, long len) throws IOException {
        if (offset >= length || len <= 0) return new byte[0];
        long n = Math.min(len, length - offset);
        return parent.read(base + offset, n);
    }
}
