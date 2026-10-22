#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
make_ext4_test.py — 在 mbr_test.img 分区3(19MB, LBA 126976 起)手工构造最小 ext4 卷
=============================================================================
结构:
  块大小 1024B, 1 块组, inode 表, extent 树格式 inode
  - 超级块 @1024
  - 块组描述符 @2048
  - 块位图 @64, inode位图 @65, inode表 @66(每 inode 256B)
  - 根目录 inode=2 (目录块 @128)
  - 条目: HELLO.TXT(inode 11, 内容 "hello from ext4\n")
          SUB(inode 12, 目录块 @129) -> INNER.TXT(inode 13, "inner ext\n")
          BIG.BIN(inode 14, 5000B 非驻留 extent, 数据 @160)
"""

import struct

S = 512
PART_START_LBA = 126976
PART_SIZE = 19 * 1024 * 1024
BLK = 1024
INO_SIZE = 256
INODES_PER_GROUP = 128
BLOCKS_PER_GROUP = 1024     # 1MB/1KB

# inode 字段偏移
I_MODE = 0
I_SIZE = 4
I_BLOCKS = 0x1C
I_FLAGS = 0x20
I_BLOCK = 0x28
I_GENERATION = 0x64
EXTENT_MAGIC = 0xF30A


def make_superblock():
    sb = bytearray(1024)
    sb[0x38:0x3E] = b"LXFS01"                       # 卷名
    sb[24:28] = struct.pack("<I", 0)                 # log_block_size=0 -> 1024B
    sb[0x00:0x04] = struct.pack("<I", 2048)          # 总 inode 数
    sb[0x20:0x28] = struct.pack("<Q", 19456)         # 总块数(19MB/1024)
    sb[32:36] = struct.pack("<I", BLOCKS_PER_GROUP)
    sb[40:44] = struct.pack("<I", INODES_PER_GROUP)
    sb[20:24] = struct.pack("<I", 1)                 # first_data_block(块大小>1KB时为1)
    sb[56:58] = struct.pack("<H", 0xEF53)            # magic
    sb[0x4C:0x50] = struct.pack("<I", 0)             # last mounted dir
    sb[0x58:0x5A] = struct.pack("<H", INO_SIZE)      # inode size
    sb[0x5C:0x60] = struct.pack("<I", 0xEF53 ^ 0x51) # feature_compat(带 extent: bit)
    # feature_incompat @0x60: 位 0x40 = EXT4_FEATURE_INCOMPAT_EXTENTS
    sb[0x60:0x64] = struct.pack("<I", 0x40)
    sb[0x94:0x98] = struct.pack("<I", 0)             # journal_inum
    sb[0x100:0x110] = b"ext4test-volume".ljust(16, b"\x00")
    # 校验和字段留 0(本地解析不校验)
    return sb


def make_gdt():
    gdt = bytearray(64)
    gdt[8:12] = struct.pack("<I", 66)                # inode 表起始块
    return gdt


def make_inode(ino, mode, size, blocks_extents, extent_entries=None, dir_block=None):
    """构造 inode。extent_entries: [(logical_blk, phys_blk, count)]"""
    raw = bytearray(INO_SIZE)
    raw[I_MODE:I_MODE + 2] = struct.pack("<H", mode)
    raw[I_SIZE:I_SIZE + 4] = struct.pack("<I", size)
    raw[0x60:0x64] = struct.pack("<I", 0)            # size_hi
    raw[I_BLOCKS:I_BLOCKS + 4] = struct.pack("<I", blocks_extents)
    raw[I_FLAGS:I_FLAGS + 4] = struct.pack("<I", 0x80000)  # EXTENTS_FL
    # i_block 区: extent 树头(12B) + 条目(12B each)
    ib = bytearray(60)
    if extent_entries:
        ib[0:2] = struct.pack("<H", EXTENT_MAGIC)
        ib[2:4] = struct.pack("<H", len(extent_entries))
        ib[4:6] = struct.pack("<H", 4)               # 最大条目数
        ib[6:8] = struct.pack("<H", 0)               # depth(叶子)
        ib[8:12] = struct.pack("<I", 0)              # generation
        pos = 12
        for (lblk, pblk, cnt) in extent_entries:
            ib[pos:pos + 12] = struct.pack("<IHHI", lblk, cnt, 0, pblk)
            pos += 12
    elif dir_block is not None:
        # 目录: 数据块由 extent 记录
        pass
    raw[I_BLOCK:I_BLOCK + len(ib)] = ib
    return bytes(raw)


def dir_block(entries):
    """构造目录块: [(inode, name, ftype)]"""
    buf = bytearray()
    first = True
    for i, (ino, name, ftype) in enumerate(entries):
        nm = name.encode("utf-8")
        rec_len = 8 + len(nm)
        rec_len = (rec_len + 3) // 4 * 4
        if first:
            # '.' 和 '..' 合并到第一条记录(标准 ext4 从 inode=ino 起)
            pass
        e = struct.pack("<IHBB", ino, rec_len, len(nm), ftype)
        buf += e + nm
        # 补 padding 到 rec_len
        buf += b"\x00" * (rec_len - 8 - len(nm))
        first = False
    # 尾部填充, 使最后一条记录的 rec_len 延伸到块尾
    if buf:
        # 调整最后一条 rec_len 占满剩余
        used = len(buf)
        pad = BLK - used
        # 把最后一条的 rec_len 加 pad: 简单做法: 找最后一条位置
        # 简化: 直接补一个空条目占用剩余
        if pad >= 8:
            buf += struct.pack("<IHBB", 0, pad, 0, 0)
        else:
            buf += b"\x00" * pad
    return bytes(buf).ljust(BLK, b"\x00")[:BLK]


def main():
    with open("mbr_test.img", "r+b") as f:
        part = bytearray(PART_SIZE)
        base = PART_START_LBA * S
        f.seek(base)
        f.readinto(part)

        # ---- 元数据布局 ----
        sb = make_superblock()
        gdt = make_gdt()
        part[1024:2048] = sb
        part[2048:2048 + 64] = gdt
        # 块位图 @64: 用前若干块, 简化全零 + 标记已用(只影响一致性, 不影响读取)
        part[64 * BLK: 64 * BLK + 1] = b"\xff"
        # inode 位图 @65: 标记 inode 2..14 已用
        part[65 * BLK: 65 * BLK + 2] = b"\xff\x3f"
        # inode 表 @66, 每 256B
        ino_base = 66 * BLK
        # inode1 保留, inode2 根目录(数据块128)
        part[ino_base:ino_base + INO_SIZE] = b"\x00" * INO_SIZE   # inode1 占位
        ino2 = make_inode(2, 0x41ED, BLK, 2, extent_entries=[(0, 128, 1)])
        part[ino_base + 1 * INO_SIZE: ino_base + 2 * INO_SIZE] = ino2
        # inode11 HELLO.TXT(驻留小文件用块160)
        hello = b"hello from ext4\n"
        ino11 = make_inode(11, 0x81A4, len(hello), 2, extent_entries=[(0, 160, 1)])
        part[ino_base + 10 * INO_SIZE: ino_base + 11 * INO_SIZE] = ino11
        # inode12 SUB 目录(数据块129)
        ino12 = make_inode(12, 0x41ED, BLK, 2, extent_entries=[(0, 129, 1)])
        part[ino_base + 11 * INO_SIZE: ino_base + 12 * INO_SIZE] = ino12
        # inode13 INNER.TXT(数据块161)
        inner = b"inner ext\n"
        ino13 = make_inode(13, 0x81A4, len(inner), 2, extent_entries=[(0, 161, 1)])
        part[ino_base + 12 * INO_SIZE: ino_base + 13 * INO_SIZE] = ino13
        # inode14 BIG.BIN 5000B, 跨5个块 @162-166
        big = bytes(((i * 5 + 11) % 251) for i in range(5000))
        ino14 = make_inode(14, 0x81A4, len(big), 12, extent_entries=[(0, 162, 5)])
        part[ino_base + 13 * INO_SIZE: ino_base + 14 * INO_SIZE] = ino14

        # ---- 目录块 ----
        part[128 * BLK: 129 * BLK] = dir_block([
            (2, ".", 2), (2, "..", 2),
            (11, "HELLO.TXT", 1), (12, "SUB", 2), (14, "BIG.BIN", 1),
        ])
        part[129 * BLK: 130 * BLK] = dir_block([
            (12, ".", 2), (2, "..", 2), (13, "INNER.TXT", 1),
        ])

        # ---- 文件数据 ----
        part[160 * BLK: 160 * BLK + len(hello)] = hello
        part[161 * BLK: 161 * BLK + len(inner)] = inner
        part[162 * BLK: 162 * BLK + len(big)] = big

        f.seek(base)
        f.write(bytes(part))
    print("ext4 卷已写入 mbr_test.img 分区3 (LBA %d)" % PART_START_LBA)
    print("  块大小 1024B, inode2 根目录, HELLO.TXT/SUB/INNER.TXT/BIG.BIN(5000B 多块 extent)")


if __name__ == "__main__":
    main()