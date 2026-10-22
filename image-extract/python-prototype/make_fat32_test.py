#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""在 mbr_test.img 的 FAT32 分区里构建真实文件系统, 验证远程文件级提取。"""
import os
import struct

S = 512
DIR = os.path.dirname(os.path.abspath(__file__))

BPB_RESERVED = 32
BPB_NUM_FATS = 2
ROOT_CLUSTER = 2


def dir_entry(name, attr, first_cluster, size):
    n = name.upper()
    b, _, e = n.partition(".")
    raw = bytearray(b" " * 32)          # 8.3 短名按规范用空格(0x20)填充
    raw[0:len(b)] = b.encode("latin-1")[:8]
    if e:
        raw[8:8 + len(e)] = e.encode("latin-1")[:3]
    raw[11] = attr
    raw[20:22] = struct.pack("<H", (first_cluster >> 16) & 0xFFFF)
    raw[26:28] = struct.pack("<H", first_cluster & 0xFFFF)
    raw[28:32] = struct.pack("<I", size)
    return bytes(raw)


def build_fat32(part_bytes, root_entries):
    """
    root_entries: [(name, attr, data_bytes_or_None_for_dir, child_entries)]
    统一分配簇, 写 BPB/FAT/根目录/数据。返回分区字节。
    """
    total_sectors = part_bytes // S
    fat_sectors = 1
    for _ in range(64):
        data_sectors = total_sectors - BPB_RESERVED - BPB_NUM_FATS * fat_sectors
        clusters = data_sectors // 1
        need = max(1, (clusters * 4 + S - 1) // S)
        if need == fat_sectors:
            break
        fat_sectors = need

    part = bytearray(part_bytes)

    # BPB
    b = part
    b[0:3] = b"\xEB\x58\x90"
    b[3:11] = b"MSDOS5.0"
    b[11:13] = struct.pack("<H", S)
    b[13] = 1
    b[14:16] = struct.pack("<H", BPB_RESERVED)
    b[16] = BPB_NUM_FATS
    b[17:19] = struct.pack("<H", 0)
    b[19:21] = struct.pack("<H", 0)
    b[21] = 0xF8
    b[22:24] = struct.pack("<H", 0)
    b[24:26] = struct.pack("<H", 0)
    b[26:28] = struct.pack("<H", 63)
    b[28:30] = struct.pack("<H", 255)
    b[30:32] = struct.pack("<H", 0)
    b[32:36] = struct.pack("<I", 0)
    b[36:40] = struct.pack("<I", fat_sectors)
    b[40:42] = struct.pack("<H", 0)
    b[42:44] = struct.pack("<H", 0)
    b[44:48] = struct.pack("<I", ROOT_CLUSTER)
    b[48:50] = struct.pack("<H", 1)
    b[50:52] = struct.pack("<H", 6)
    b[64] = 0x80
    b[66] = 0x29
    b[67:71] = struct.pack("<I", 0x12345678)
    b[71:82] = b"NO NAME    "
    b[82:90] = b"FAT32   "
    b[510:512] = b"\x55\xAA"

    fat_off = BPB_RESERVED * S
    data_off = fat_off + BPB_NUM_FATS * fat_sectors * S
    nclusters = (part_bytes - data_off) // S
    fat = bytearray(fat_sectors * S)
    fat[0:4] = struct.pack("<I", 0x0FFFFFF8)
    fat[4:8] = struct.pack("<I", 0x0FFFFFFF)

    def cluster_off(c):
        return data_off + (c - 2) * S

    def set_chain(start, count):
        for i in range(count):
            fat[(start + i) * 4:(start + i) * 4 + 4] = struct.pack(
                "<I", (start + i + 1) if i < count - 1 else 0x0FFFFFFF)

    allocator = {"next": 3}

    def alloc(n):
        c = allocator["next"]
        allocator["next"] += n
        set_chain(c, n)
        return c

    # 根目录簇
    root_cluster = ROOT_CLUSTER
    set_chain(root_cluster, 1)

    def build_dir(entries):
        """返回 (目录簇, 条目字节)。子目录递归。"""
        out = bytearray()
        for (name, attr, data, children) in entries:
            if attr & 0x10:  # 目录
                sub = build_dir(children)
                c = alloc(1)
                part[cluster_off(c):cluster_off(c) + len(sub)] = sub
                out += dir_entry(name, attr, c, 0)
            else:
                if data is None:
                    c, sz = 0, 0
                else:
                    n = max(1, (len(data) + S - 1) // S)
                    c = alloc(n)
                    part[cluster_off(c):cluster_off(c) + len(data)] = data
                    sz = len(data)
                out += dir_entry(name, attr, c, sz)
        return bytes(out)

    root = build_dir(root_entries)
    part[cluster_off(root_cluster):cluster_off(root_cluster) + len(root)] = root

    # 两份 FAT
    part[fat_off:fat_off + len(fat)] = fat
    part[fat_off + fat_sectors * S:fat_off + 2 * fat_sectors * S] = fat
    return bytes(part)


def main():
    path = os.path.join(DIR, "mbr_test.img")
    with open(path, "rb") as f:
        img = bytearray(f.read())
    part_off = 2048 * S
    part_len = 40960 * S

    big = bytes(((i * 7 + 13) % 251) for i in range(300000))       # 300KB 跨 586 簇
    small = b"hello-from-direct-remote-extract\r\n" * 100
    drv = bytes(range(256)) * 16                                  # 4096 字节
    ini = b"[config]\r\nverbose=1\r\nlang=zh-CN\r\n"

    root_entries = [
        ("BIGFILE.BIN", 0x20, big, None),
        ("README.TXT", 0x20, small, None),
        ("TOOLS", 0x10, None, [
            ("DRIVER1.TXT", 0x20, drv, None),
            ("SETUP.INI", 0x20, ini, None),
        ]),
    ]
    fs = build_fat32(part_len, root_entries)
    img[part_off:part_off + part_len] = fs
    with open(path, "wb") as f:
        f.write(img)
    print("已构建 FAT32 文件系统 -> mbr_test.img 分区 0")
    print("  BIGFILE.BIN 300000 B / README.TXT %d B / TOOLS/DRIVER1.TXT 4096 B / TOOLS/SETUP.INI %d B"
          % (len(small), len(ini)))


if __name__ == "__main__":
    main()
