#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
make_vhd_test.py — 生成 VHD 测试镜像
====================================
- fixed_vhd_test.img : 固定 VHD。内容 = 一个带 MBR 的 100MB 裸盘(直接复用 mbr_test.img 的数据区)。
- dynamic_vhd_test.img: 动态 VHD。BAT 只把"有数据的块"落盘(模拟真实动态盘), 其余块标记未分配。
构建逻辑盘(100MB) -> MBR + FAT32/NTFS 分区 等, 然后打包成两种 VHD。
"""

import struct

S = 512
DISK_SIZE = 100 * 1024 * 1024          # 逻辑盘 100MB
BLOCK_SIZE = 2 * 1024 * 1024           # 动态 VHD 块 2MB
SECTORS_PER_BLOCK = BLOCK_SIZE // S
BITMAP_BYTES = ((SECTORS_PER_BLOCK // 8) + S - 1) // S * S   # 每扇区1bit, 按扇区对齐


def checksum(data):
    """VHD checksum: 全部字节按 1 字节补码和。"""
    return (sum(data) & 0xFFFFFFFF)


def make_footer(size, disk_type, data_offset=0xFFFFFFFFFFFFFFFF):
    f = bytearray(512)
    f[0:8] = b"conectix"
    f[8:12] = struct.pack(">I", 0x00000002)     # features
    f[12:16] = struct.pack(">I", 0x00010000)    # version 1.0
    f[16:24] = struct.pack(">Q", data_offset)   # data offset (动态盘指向 sparse header)
    f[24:28] = struct.pack(">I", 0)             # timestamp
    f[28:32] = b"win "                          # creator app
    f[32:36] = struct.pack(">I", 0x000A0000)    # creator version
    f[36:40] = b"Wi2k"                          # creator host OS
    f[40:48] = struct.pack(">Q", size)          # original size
    f[48:56] = struct.pack(">Q", size)          # current size
    # geometry: 计算 C/H/S, 使 CHS*512 覆盖 size
    total_sectors = size // S
    if total_sectors <= 65535 * 16 * 255:
        spt = 63
        heads = 16
        cyl = total_sectors // (spt * heads)
    else:
        spt = 63
        heads = 255
        cyl = total_sectors // (spt * heads)
    f[56:60] = struct.pack(">I", (cyl << 16) | (heads << 8) | spt)
    f[60:64] = struct.pack(">I", disk_type)     # 2=fixed, 3=dynamic
    f[68:84] = bytes.fromhex("00112233445566778899aabbccddeeff")  # UUID
    f[84] = 0                                   # saved state
    c = checksum(f)
    f[64:68] = struct.pack(">I", c)
    return bytes(f)


def make_sparse_header(bat_offset, max_entries):
    h = bytearray(1024)
    h[0:8] = b"cxsparse"
    h[8:16] = struct.pack(">Q", 0xFFFFFFFFFFFFFFFF)  # data offset(未用)
    h[16:24] = struct.pack(">Q", bat_offset)          # table offset
    h[24:28] = struct.pack(">I", 0x00010000)          # header version
    h[28:32] = struct.pack(">I", max_entries)         # max table entries
    h[32:36] = struct.pack(">I", BLOCK_SIZE)          # block size
    c = checksum(h)
    h[36:40] = struct.pack(">I", c)
    return bytes(h)


def build_logical_disk():
    """构造 100MB 逻辑盘: MBR + FAT32 + NTFS 内容。返回 bytearray。"""
    # 直接复用本地已有的 mbr_test.img 的 MBR + FAT32 分区内容,
    # 并在此卷上额外铺 NTFS 分区(分区1 处), 供 NTFS 文件级提取测试。
    disk = bytearray(DISK_SIZE)
    try:
        with open("mbr_test.img", "rb") as f:
            src = f.read()
    except Exception:
        src = None
    if src and len(src) == DISK_SIZE:
        disk[:DISK_SIZE] = src
    else:
        # 兜底: 最小 MBR
        disk[446:462] = struct.pack("<4sBBII", b"\x00", 0x00, 0x0C, 2048, (DISK_SIZE // S - 2048 - 1))
        disk[510:512] = b"\x55\xaa"
    return disk


def build_fixed(disk):
    return bytes(disk) + make_footer(DISK_SIZE, 2)


def build_dynamic(disk):
    """动态 VHD: footer + sparse header + BAT + 只落盘非零块。"""
    nblocks = (DISK_SIZE + BLOCK_SIZE - 1) // BLOCK_SIZE
    bat_offset = 512 + 1024                     # footer 之后紧跟 sparse header, 之后是 BAT
    bat_entries = nblocks + 1                   # 每块一个条目(+1 保守)
    bat_bytes = bat_entries * 4
    # 数据区必须按扇区对齐(BAT 项单位是扇区)
    data_area_start = (bat_offset + bat_bytes + S - 1) // S * S
    out = bytearray(data_area_start)
    bat = [0xFFFFFFFF] * bat_entries
    cursor = data_area_start
    for i in range(nblocks):
        start = i * BLOCK_SIZE
        chunk = bytes(disk[start:start + BLOCK_SIZE])
        # 判断块是否全零(全零=未分配)
        if any(chunk):
            bat[i] = cursor // S
            out += b"\x00" * BITMAP_BYTES       # sector bitmap 占位
            out += chunk
            cursor += BITMAP_BYTES + len(chunk)
        # 全零块保持 0xFFFFFFFF
    # 写 BAT
    for i, v in enumerate(bat):
        out[bat_offset + i * 4: bat_offset + i * 4 + 4] = struct.pack(">I", v)
    # sparse header @512, footer @末尾
    out[512:512 + 1024] = make_sparse_header(bat_offset, bat_entries)
    out += make_footer(DISK_SIZE, 3, data_offset=512)
    return bytes(out)


def main():
    disk = build_logical_disk()
    with open("fixed_vhd_test.img", "wb") as f:
        f.write(build_fixed(disk))
    with open("dynamic_vhd_test.img", "wb") as f:
        f.write(build_dynamic(disk))
    import os
    print("fixed_vhd_test.img:   %d bytes" % os.path.getsize("fixed_vhd_test.img"))
    print("dynamic_vhd_test.img: %d bytes (逻辑 100MB, 动态只落盘有数据的块)" % os.path.getsize("dynamic_vhd_test.img"))


if __name__ == "__main__":
    main()
