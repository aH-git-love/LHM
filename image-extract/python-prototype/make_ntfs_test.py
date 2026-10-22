#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
make_ntfs_test.py — 手工构建最小 NTFS 卷
========================================
在 mbr_test.img 的分区1(40MB, LBA 43008 起)内铺一个最小但结构真实的 NTFS 卷:
  - 引导扇区(BPB + OEM "NTFS   ")
  - $MFT: 记录0($MFT) ... 记录5($Root) 记录6(HELLO.TXT) 记录7(SUB 目录) 记录8(INNER.TXT)
  - 文件记录 1024B, 含 USA 修复, 属性: $FILE_NAME + $DATA(驻留) / $INDEX_ROOT
  - HELLO.TXT 内容 "hello from ntfs\n", INNER.TXT 内容 "inner file\n"
同一卷支持非驻留 $DATA 测试: 另放一个 200KB 文件 BIG.BIN(非驻留, runs 指向卷内簇)
"""

import struct

S = 512
PART_START_LBA = 43008
PART_SIZE = 40 * 1024 * 1024
CLUSTER = S            # 每簇 1 扇区
MFT_LCN = 4            # $MFT 起始簇
FR_SIZE = 1024         # 文件记录大小 1024B (=2^(-10) 扇区)
FR_PER_CLUSTER = CLUSTER // FR_SIZE  # 0.5 -> 每个簇放 0.5 个记录? 1024B/512B=2 簇/记录
# 实际: 一个 1024B 记录占 2 簇

ATTR_END = 0xFFFFFFFF
ATTR_SI = 0x10
ATTR_FN = 0x30
ATTR_DATA = 0x80
ATTR_IR = 0x90


def checksum_usa(record):
    """对 1024B 记录应用 USA 修复。"""
    if len(record) != FR_SIZE:
        record = record.ljust(FR_SIZE, b"\x00")[:FR_SIZE]
    r = bytearray(record)
    # 扇区 = 512B, 记录跨 2 扇区; usa_count = 2+1 = 3
    usn = 0x0001
    usa_off = 0x30
    r[4:6] = struct.pack("<H", usa_off)
    r[6:8] = struct.pack("<H", 3)
    r[usa_off:usa_off + 2] = struct.pack("<H", usn)
    for i in range(1, 3):
        sec_end = i * S - 2
        # 记录扇区末尾2字节 -> usa 数组
        r[usa_off + i * 2: usa_off + (i + 1) * 2] = r[sec_end:sec_end + 2]
        # 扇区末尾替换为 USN
        r[sec_end:sec_end + 2] = struct.pack("<H", usn)
    return bytes(r)


def attr_resident(atype, content, name=b""):
    nlen = len(name) // 2
    name_off = 24 if nlen else 0
    content_off = 24 if not nlen else 24 + len(name)
    total = content_off + len(content)
    a = bytearray(total)
    a[0:4] = struct.pack("<I", atype)
    a[4:8] = struct.pack("<I", total)
    a[8] = 0
    a[9] = nlen
    a[10:12] = struct.pack("<H", name_off if nlen else 0)
    a[12:14] = b"\x00\x00"
    a[14:16] = struct.pack("<H", 1)
    a[16:18] = struct.pack("<H", content_off)
    a[18] = 0
    a[20:24] = struct.pack("<I", len(content))
    if nlen:
        a[24:24 + len(name)] = name
    a[content_off:content_off + len(content)] = content
    return bytes(a)


def attr_nonresident(atype, start_lcn, nclusters, size, name=b""):
    """非驻留属性, 单 run。"""
    nlen = len(name) // 2
    map_off = 64 if not nlen else 64 + len(name)
    # mapping pairs: header=(off_bytes<<4)|len_bytes, 然后 len(1B), offset(1B signed)
    # run: 长度(簇数), 偏移(相对上一 LCN 增量)
    l = nclusters
    o = start_lcn
    if l < 0x100 and -128 <= o <= 127:
        run = bytes([0x11, l, o & 0xFF])
    else:
        lb = l.to_bytes(2, "little")
        ob = struct.pack("<q", o)
        run = bytes([(len(ob) << 4) | len(lb)]) + lb + ob
    total = map_off + len(run) + 8
    a = bytearray(total)
    a[0:4] = struct.pack("<I", atype)
    a[4:8] = struct.pack("<I", total)
    a[8] = 1
    a[9] = nlen
    a[10:12] = struct.pack("<H", map_off if nlen else 0)
    a[12:14] = b"\x00\x00"
    a[14:16] = struct.pack("<H", 1)
    a[16:24] = b"\x00" * 8                # lowest VCN
    a[24:32] = struct.pack("<Q", nclusters - 1)  # highest VCN
    a[32:34] = struct.pack("<H", map_off)
    a[40:48] = struct.pack("<Q", nclusters * CLUSTER)  # allocated
    a[48:56] = struct.pack("<Q", size)    # data size
    a[56:64] = struct.pack("<Q", size)    # initialized
    if nlen:
        a[64:64 + len(name)] = name
    a[map_off:map_off + len(run)] = run
    a[map_off + len(run)] = 0
    return bytes(a)


def file_record(rec_no, attrs, flags=1):
    """构造 1024B 文件记录。"""
    r = bytearray(FR_SIZE)
    r[0:4] = b"FILE"
    # 4-7 usa 稍后填
    r[8:16] = b"\x00" * 8                   # LSN
    r[16:18] = struct.pack("<H", 1)         # sequence
    r[18:20] = struct.pack("<H", len(attrs)) if False else struct.pack("<H", 1)
    r[20:22] = struct.pack("<H", 0x38)      # first attr offset
    r[22:24] = struct.pack("<H", flags)     # 1=inuse, 2=dir
    used = 0x38
    pos = 0x38
    for a in attrs:
        r[pos:pos + len(a)] = a
        pos += len(a)
    r[pos:pos + 4] = struct.pack("<I", 0xFFFFFFFF)  # end marker
    used = pos + 4
    used = (used + 7) // 8 * 8
    r[24:28] = struct.pack("<I", used)
    r[28:32] = struct.pack("<I", FR_SIZE)   # allocated
    r[32:40] = b"\x00" * 8                  # base record
    r[40:42] = struct.pack("<H", 2)         # next attr id
    r[44:48] = struct.pack("<I", rec_no)    # record number
    return checksum_usa(bytes(r))


def fn_content(parent_ref, name, is_dir=False, size=0):
    """$FILE_NAME 属性内容: 头 0x42 + name utf-16。"""
    n = name.encode("utf-16-le")
    c = bytearray(0x42 + len(n))
    c[0:8] = struct.pack("<Q", parent_ref)
    # times 留 0
    c[0x28:0x30] = struct.pack("<Q", size)   # allocated
    c[0x30:0x38] = struct.pack("<Q", size)   # real size
    c[0x38:0x3C] = struct.pack("<I", 0x10000000 if is_dir else 0)  # flags
    c[0x40] = len(n) // 2
    c[0x41] = 1                              # namespace
    c[0x42:0x42 + len(n)] = n
    return bytes(c)


def index_entry(file_ref, name, size=0, is_dir=False, last=False):
    """索引条目。stream = FILE_NAME 内容。"""
    stream = fn_content(5, name, is_dir, size)
    e_len = 0x10 + len(stream)
    e = bytearray(e_len + 8)  # + 对齐
    e[0:8] = struct.pack("<Q", file_ref)
    e[8:10] = struct.pack("<H", e_len)
    e[10:12] = struct.pack("<H", len(stream))
    e[12:14] = struct.pack("<H", 0x02 if last else 0x01)
    e[0x10:0x10 + len(stream)] = stream
    return bytes(e[:e_len])


def index_root_content(entries):
    """$INDEX_ROOT 常驻内容。"""
    ents = b"".join(entries)
    head = bytearray(0x20)
    head[0:4] = struct.pack("<I", 0x30)      # attr type (filename)
    head[4:8] = struct.pack("<I", 1)         # collation
    head[8:12] = struct.pack("<I", 4096)     # index block size
    head[12:16] = struct.pack("<I", 8)       # clusters per index block
    head[16:20] = struct.pack("<I", 0x20)    # entries offset
    head[20:24] = struct.pack("<I", 0)       # (index block size 已用)
    head[24:28] = struct.pack("<I", 0x20 + len(ents))  # allocated size
    head[28:32] = struct.pack("<I", 0)       # flags
    return bytes(head) + ents


def main():
    with open("mbr_test.img", "r+b") as f:
        part = bytearray(PART_SIZE)
        base = PART_START_LBA * S
        f.seek(base)
        f.readinto(part)

        # ---- 引导扇区 @ 0 ----
        boot = bytearray(S)
        boot[0:3] = b"\xeb\x52\x90"
        boot[3:11] = b"NTFS    "
        boot[11:13] = struct.pack("<H", S)             # bytes/sector
        boot[13] = 1                                    # sectors/cluster
        boot[14:16] = struct.pack("<H", 0)              # reserved
        boot[21] = 0xF8                                 # media
        boot[0x28:0x30] = struct.pack("<Q", PART_SIZE // S)  # total sectors
        boot[0x30:0x38] = struct.pack("<Q", MFT_LCN)    # $MFT LCN
        boot[0x38:0x40] = struct.pack("<Q", MFT_LCN)    # $MFTMirr LCN
        boot[0x40] = 0xF6                               # clusters/fr = -10 -> 1024B
        boot[0x44] = 8                                  # clusters/ib = 8 -> 4096B
        boot[0x48:0x50] = struct.pack("<Q", 0x14)       # volume serial
        boot[510:512] = b"\x55\xaa"
        part[0:S] = boot

        # ---- 文件记录构造 ----
        MFT_START = MFT_LCN * CLUSTER                   # 字节偏移(分区内)
        # 记录0 $MFT: $DATA 非驻留指向本 MFT 区(为了真实性)
        mft_size = 9 * FR_SIZE                          # 9 个记录
        rec0 = file_record(0, [
            attr_resident(ATTR_SI, b"\x00" * 0x48),
            attr_resident(ATTR_FN, fn_content(5, "$MFT", False, mft_size)),
            attr_nonresident(ATTR_DATA, MFT_LCN, mft_size // CLUSTER, mft_size),
        ])
        rec1 = file_record(1, [
            attr_resident(ATTR_SI, b"\x00" * 0x48),
            attr_resident(ATTR_FN, fn_content(5, "$MFTMirr", False, mft_size)),
        ])
        rec2 = file_record(2, [
            attr_resident(ATTR_SI, b"\x00" * 0x48),
            attr_resident(ATTR_FN, fn_content(5, "$LogFile", False, 0)),
        ])
        rec3 = file_record(3, [
            attr_resident(ATTR_SI, b"\x00" * 0x48),
            attr_resident(ATTR_FN, fn_content(5, "$Volume", False, 0)),
        ])
        rec4 = file_record(4, [
            attr_resident(ATTR_SI, b"\x00" * 0x48),
            attr_resident(ATTR_FN, fn_content(5, "$AttrDef", False, 0)),
        ])
        # 记录5 $Root(目录)
        # 非驻留大文件 BIG.BIN 200KB, 数据放卷内簇 64 起
        big = bytes(((i * 3 + 7) % 251) for i in range(200 * 1024))
        root_entries = index_root_content([
            index_entry(6, "HELLO.TXT", size=14),
            index_entry(7, "SUB", is_dir=True),
            index_entry(9, "BIG.BIN", size=len(big), last=True),
        ])
        rec5 = file_record(5, [
            attr_resident(ATTR_SI, b"\x00" * 0x48),
            attr_resident(ATTR_FN, fn_content(5, ".", True)),
            attr_resident(ATTR_IR, root_entries),
        ], flags=3)  # inuse|dir
        # 记录6 HELLO.TXT
        hello = b"hello from ntfs\n"
        rec6 = file_record(6, [
            attr_resident(ATTR_SI, b"\x00" * 0x48),
            attr_resident(ATTR_FN, fn_content(5, "HELLO.TXT", False, len(hello))),
            attr_resident(ATTR_DATA, hello),
        ])
        # 记录7 SUB 目录
        sub_entries = index_root_content([
            index_entry(8, "INNER.TXT", size=11),
        ])
        rec7 = file_record(7, [
            attr_resident(ATTR_SI, b"\x00" * 0x48),
            attr_resident(ATTR_FN, fn_content(5, "SUB", True)),
            attr_resident(ATTR_IR, sub_entries),
        ], flags=3)
        # 记录8 INNER.TXT
        inner = b"inner file\n"
        rec8 = file_record(8, [
            attr_resident(ATTR_SI, b"\x00" * 0x48),
            attr_resident(ATTR_FN, fn_content(5, "INNER.TXT", False, len(inner))),
            attr_resident(ATTR_DATA, inner),
        ])
        # 非驻留大文件 BIG.BIN 200KB @ 记录9, 数据放卷内簇 64 起
        rec9 = file_record(9, [
            attr_resident(ATTR_SI, b"\x00" * 0x48),
            attr_resident(ATTR_FN, fn_content(5, "BIG.BIN", False, len(big))),
            attr_nonresident(ATTR_DATA, 64, len(big) // CLUSTER, len(big)),
        ])
        records = [rec0, rec1, rec2, rec3, rec4, rec5, rec6, rec7, rec8, rec9]

        # ---- 写入 $MFT ----
        for i, r in enumerate(records):
            off = MFT_START + i * FR_SIZE
            part[off:off + FR_SIZE] = r

        # ---- 写入 BIG.BIN 数据(簇64起) ----
        part[64 * CLUSTER: 64 * CLUSTER + len(big)] = big

        # 备份 $Boot 拷贝(可选, 简化从略)

        f.seek(base)
        f.write(bytes(part))
    print("NTFS 卷已写入 mbr_test.img 分区1 (LBA %d)" % PART_START_LBA)
    print("  记录: $MFT..$Root, HELLO.TXT(rec6), SUB/INNER.TXT(rec7/8), BIG.BIN(rec9, 200KB 非驻留)")


if __name__ == "__main__":
    main()