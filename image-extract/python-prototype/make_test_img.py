#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""生成测试镜像: mbr_test.img(带扩展分区) + gpt_test.img。仅供本地 Range 服务验证。"""
import os
import struct

S = 512
DIR = os.path.dirname(os.path.abspath(__file__))

MBR_SIZE = 100 * 1024 * 1024        # 100MB


def mbr_entry(boot, ptype, start, sectors):
    return struct.pack("<B3sB3sII", boot, b"\x00\x00\x00", ptype, b"\x00\x00\x00",
                       start & 0xFFFFFFFF, sectors & 0xFFFFFFFF)


def build_mbr():
    img = bytearray(MBR_SIZE)
    # 分区布局
    p1_start, p1_sec = 2048, 40960          # 20MB  FAT32-LBA (0x0C)
    p2_start, p2_sec = 43008, 81920         # 40MB  NTFS (0x07)
    ext_start, ext_sec = 124928, 79872      # 39MB  扩展分区 (0x0F), 124928~204799
    # 扩展分区内部(标准链):
    #   EBR#1 @ ext_start
    #     逻辑分区1 @ ext_start+2048, 38912 扇区
    #     第二条目 -> EBR#2 相对偏移 40960
    #   EBR#2 @ ext_start+40960 = 165888
    #     逻辑分区2 @ 165888+2048 = 167936, 36864 扇区 (167936+36864-1 = 204799)
    log1_rel, log1_sec = 2048, 38912
    ebr2_rel = 40960
    log2_rel, log2_sec = 2048, 36864

    # 主分区表
    img[446:462] = mbr_entry(0x80, 0x0C, p1_start, p1_sec)
    img[462:478] = mbr_entry(0x00, 0x07, p2_start, p2_sec)
    img[478:494] = mbr_entry(0x00, 0x0F, ext_start, ext_sec)
    img[510:512] = b"\x55\xaa"

    # EBR#1 @ ext_start —— 分区条目在扇区内偏移 446(标准 MBR 布局)
    ebr1 = ext_start
    img[ebr1 * S + 446: ebr1 * S + 462] = mbr_entry(0x00, 0x83, log1_rel, log1_sec)
    img[ebr1 * S + 462: ebr1 * S + 478] = mbr_entry(0x00, 0x0F, ebr2_rel, 0)
    img[ebr1 * S + 510: ebr1 * S + 512] = b"\x55\xaa"

    # EBR#2 @ ext_start + ebr2_rel
    ebr2 = ext_start + ebr2_rel
    img[ebr2 * S + 446: ebr2 * S + 462] = mbr_entry(0x00, 0x83, log2_rel, log2_sec)
    img[ebr2 * S + 510: ebr2 * S + 512] = b"\x55\xaa"

    # 文件系统签名(供识别) —— FAT32 的 fsType 在 BPB 偏移 0x52
    img[p1_start * S + 0x52: p1_start * S + 0x5A] = b"FAT32   "
    img[p1_start * S + 510: p1_start * S + 512] = b"\x55\xaa"
    img[p2_start * S + 3: p2_start * S + 11] = b"NTFS    "
    # ext 超级块 magic 0xEF53 at 1024+0x38
    for lb in ((ext_start + log1_rel), (ext_start + ebr2_rel + log2_rel)):
        off = lb * S + 1024 + 0x38
        img[off: off + 2] = struct.pack("<H", 0xEF53)
        img[lb * S + 1024 + 0x48: lb * S + 1024 + 0x4C] = struct.pack("<I", 1)  # rev=1 -> ext3

    with open(os.path.join(DIR, "mbr_test.img"), "wb") as f:
        f.write(img)
    print("mbr_test.img: %d bytes" % len(img))


GPT_SIZE = 64 * 1024 * 1024         # 64MB


def gpt_guid(data):
    return struct.pack("<IHH", *struct.unpack(">IHH", data[:8])) + data[8:16]


def build_gpt():
    import zlib
    img = bytearray(GPT_SIZE)
    # 保护 MBR
    img[446:462] = mbr_entry(0x00, 0xEE, 1, (GPT_SIZE // S) - 1)
    img[510:512] = b"\x55\xaa"

    # GPT 头 @ LBA1 (CRC 字段先置 0, 最后回填)
    hdr = bytearray(512)
    hdr[0:8] = b"EFI PART"
    hdr[8:12] = struct.pack("<I", 0x00010000)     # rev 1.0
    hdr[12:16] = struct.pack("<I", 92)            # header size
    hdr[16:24] = b"\x00" * 8                      # crc32(part entries) 占位, 稍后填
    hdr[24:32] = struct.pack("<Q", 1)             # current LBA
    hdr[32:40] = struct.pack("<Q", (GPT_SIZE // S) - 1)  # backup LBA
    hdr[40:48] = struct.pack("<Q", 2)             # first usable LBA
    hdr[48:56] = struct.pack("<Q", (GPT_SIZE // S) - 34) # last usable
    hdr[56:72] = bytes(16)                        # disk GUID
    hdr[72:80] = struct.pack("<Q", 2)             # partition entries LBA
    hdr[80:84] = struct.pack("<I", 4)             # number of entries
    hdr[84:88] = struct.pack("<I", 128)           # entry size
    hdr[88:92] = b"\x00" * 4                      # crc32(header), 稍后填
    img[1 * S: 2 * S] = hdr

    # 分区条目 @ LBA2, 4 x 128
    entries = bytearray(4 * 128)
    # EFI System (C12A7328-F81F-11D2-BA4B-00A0C93EC93B)
    efi_guid = bytes.fromhex("C12A7328F81F11D2BA4B00A0C93EC93B")
    ent = bytearray(128)
    ent[0:16] = efi_guid
    ent[16:32] = bytes.fromhex("00000000000000000000000000000001")
    ent[32:40] = struct.pack("<Q", 2048)
    ent[40:48] = struct.pack("<Q", 2048 + 40960 - 1)
    ent[56:128] = "EFI-SYSTEM".encode("utf-16-le").ljust(72, b"\x00")
    entries[0:128] = ent
    # Linux filesystem (0FC63DAF-8483-4772-8E79-3D69D8477DE4)
    lin_guid = bytes.fromhex("0FC63DAF848347728E793D69D8477DE4")
    ent = bytearray(128)
    ent[0:16] = lin_guid
    ent[16:32] = bytes.fromhex("00000000000000000000000000000002")
    ent[32:40] = struct.pack("<Q", 43008)
    ent[40:48] = struct.pack("<Q", 43008 + 81920 - 1)
    ent[56:128] = "LINUX-DATA".encode("utf-16-le").ljust(72, b"\x00")
    entries[128:256] = ent
    img[2 * S: 2 * S + len(entries)] = entries

    # 回填 CRC32: 分区条目 CRC 在头偏移 88, 头 CRC 在偏移 16
    entries_crc = zlib.crc32(bytes(entries)) & 0xFFFFFFFF
    img[1 * S + 88: 1 * S + 92] = struct.pack("<I", entries_crc)
    h = bytearray(img[1 * S: 2 * S])
    h[16:20] = b"\x00" * 4            # 计算头 CRC 时, 偏移16的 header CRC 字段置零, 偏移88的 entries CRC 保留
    hdr_crc = zlib.crc32(bytes(h[:92])) & 0xFFFFFFFF
    img[1 * S + 16: 1 * S + 20] = struct.pack("<I", hdr_crc)

    # 签名供识别 —— FAT32 fsType @0x52
    img[2048 * S + 510: 2048 * S + 512] = b"\x55\xaa"
    img[2048 * S + 0x52: 2048 * S + 0x5A] = b"FAT32   "
    img[43008 * S + 3: 43008 * S + 11] = b"NTFS    "

    with open(os.path.join(DIR, "gpt_test.img"), "wb") as f:
        f.write(img)
    print("gpt_test.img: %d bytes" % len(img))


if __name__ == "__main__":
    build_mbr()
    build_gpt()
