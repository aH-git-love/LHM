#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
make_vhdx_test.py — 生成动态 VHDX 测试镜像
==========================================
逻辑盘 100MB(复用 mbr_test.img 内容), 块大小 2MB(存储端可自定)。
布局:
  0x000000: 文件头 "vhdxfile" (日志全0)
  0x010000: Region Table 0: BAT + Metadata 两项
  0x020000: BAT(每块8字节: 高bit=存在, 低63位=物理偏移/1MB)
  0x030000: Metadata: FileParameters(块大小) + VirtualDiskSize(逻辑大小)
  数据块: 非零块落盘, 各块前有扇区位图(每扇区1bit, 对齐512)
"""

import struct, os

S = 512
MB = 1024 * 1024
DISK_SIZE = 100 * MB
BLOCK_SIZE = 2 * MB
SECTORS_PER_BLOCK = BLOCK_SIZE // S
BITMAP_BYTES = ((SECTORS_PER_BLOCK // 8) + S - 1) // S * S

GUID_BAT = bytes.fromhex("2DC27766F62342009D64115E9BFD4A08")
GUID_META = bytes.fromhex("8B7CA20647904B9AB8FE575F050F886E")
GUID_FILE_PARAMS = bytes.fromhex("CAA167DEFC014DA080623509CF2AA4A1")
GUID_VDS = bytes.fromhex("2FA5424CCD1B4876B2115DBED83BF4B8")


def guid_be(b):
    """标准 GUID -> VHDX 文件内格式(前3字段小端)。"""
    if len(b) != 16:
        return b
    return struct.pack("<IHH", *struct.unpack(">IHH", b[:8])) + b[8:16]


def make_file_header():
    h = bytearray(512)
    h[0:8] = b"vhdxfile"
    h[8:12] = struct.pack("<I", 1)          # version 1.0
    h[12:16] = struct.pack("<I", 0)         # log length
    h[16:24] = struct.pack("<Q", 0)         # log offset
    return bytes(h)


def make_region_table(bat_off, bat_len, meta_off):
    rt = bytearray(4096)
    rt[0:4] = b"regi"
    rt[8:12] = struct.pack("<I", 2)         # entry count
    # entry 0: BAT
    e0 = 16
    rt[e0:e0 + 16] = guid_be(GUID_BAT)
    rt[e0 + 16:e0 + 24] = struct.pack("<Q", bat_off)
    rt[e0 + 24:e0 + 28] = struct.pack("<I", bat_len)
    rt[e0 + 28:e0 + 32] = struct.pack("<I", 0)   # required
    # entry 1: Metadata
    e1 = e0 + 32
    rt[e1:e1 + 16] = guid_be(GUID_META)
    rt[e1 + 16:e1 + 24] = struct.pack("<Q", meta_off)
    rt[e1 + 24:e1 + 28] = struct.pack("<I", 32768)
    rt[e1 + 28:e1 + 32] = struct.pack("<I", 0)
    return bytes(rt)


def make_metadata():
    """Metadata region: header + 2 条目 + 数据(块大小/逻辑大小)。"""
    md = bytearray(32768)
    md[0:8] = b"metadata"
    md[10:12] = struct.pack("<H", 2)        # entry count
    # 条目表 @32
    e0 = 32
    md[e0:e0 + 16] = guid_be(GUID_FILE_PARAMS)
    md[e0 + 16:e0 + 20] = struct.pack("<I", 4096)   # 数据偏移(region内)
    md[e0 + 20:e0 + 24] = struct.pack("<I", 8)      # 长度
    e1 = e0 + 32
    md[e1:e1 + 16] = guid_be(GUID_VDS)
    md[e1 + 16:e1 + 20] = struct.pack("<I", 4096 + 8)
    md[e1 + 20:e1 + 24] = struct.pack("<I", 8)
    # 数据
    md[4096:4096 + 4] = struct.pack("<I", BLOCK_SIZE)
    md[4096 + 4:4096 + 8] = struct.pack("<I", 0)    # flags
    md[4096 + 8:4096 + 16] = struct.pack("<Q", DISK_SIZE)
    return bytes(md)


def build():
    # 逻辑盘内容
    with open("mbr_test.img", "rb") as f:
        disk = f.read()
    disk = disk.ljust(DISK_SIZE, b"\x00")[:DISK_SIZE]

    nblocks = (DISK_SIZE + BLOCK_SIZE - 1) // BLOCK_SIZE
    bat_off = 0x30000
    bat_len = nblocks * 8
    meta_off = bat_off + bat_len
    # 数据区起点对齐 1MB(VHDX 的 BAT 偏移单位是 1MB)
    data_start = ((meta_off + 32768 + MB - 1) // MB) * MB
    out = bytearray(data_start)
    out[0:512] = make_file_header()
    out[0x10000:0x10000 + 4096] = make_region_table(bat_off, bat_len, meta_off)
    out[meta_off:meta_off + 32768] = make_metadata()

    bat = []
    cursor = data_start
    for i in range(nblocks):
        chunk = disk[i * BLOCK_SIZE:(i + 1) * BLOCK_SIZE]
        if any(chunk):
            # 物理块起点必须 1MB 对齐(先对齐再登记)
            if cursor % MB:
                cursor = ((cursor + MB - 1) // MB) * MB
                pad = cursor - len(out)
                if pad > 0:
                    out += b"\x00" * pad
            # BAT 条目: 高bit=1 存在, 低63位 = 物理偏移 / 1MB
            v = (1 << 63) | (cursor // MB)
            bat.append(v)
            # 块内: 扇区位图 + 数据
            out += b"\x00" * BITMAP_BYTES
            out += chunk
            cursor = len(out)
        else:
            bat.append(0)
    # 写 BAT
    for i, v in enumerate(bat):
        out[bat_off + i * 8: bat_off + i * 8 + 8] = struct.pack("<Q", v)
    return bytes(out)


def main():
    data = build()
    with open("dynamic_vhdx_test.img", "wb") as f:
        f.write(data)
    print("dynamic_vhdx_test.img: %d bytes (逻辑 100MB)" % os.path.getsize("dynamic_vhdx_test.img"))


if __name__ == "__main__":
    main()