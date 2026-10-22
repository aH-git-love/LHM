#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""本地直接文件验证: NTFS 解析 + VHD 视图(不走 HTTP)。"""
import sys, struct

class FileImg(object):
    """本地文件模拟 RemoteImage.read(offset,length)。"""
    def __init__(self, path):
        self.f = open(path, "rb")
        import os
        self.size = os.path.getsize(path)
        self.url = "file://" + path
        self.ranges = True
    def read(self, offset, length):
        self.f.seek(offset)
        return self.f.read(length)
    def read_sector(self, lba, count=1):
        return self.read(lba * 512, count * 512)

sys.path.insert(0, ".")
from ntfs import Ntfs, NtfsError

print("===== NTFS 文件级提取(本地文件直读) =====")
img = FileImg("mbr_test.img")
BASE = 43008 * 512
fs = Ntfs(img, BASE, 40 * 1024 * 1024)
print("BPB: sector=%d spc=%d cluster=%d mft_lcn=%d fr_size=%d" % (
    fs.bytes_per_sector, fs.sectors_per_cluster, fs.cluster_size, fs.mft_lcn, fs.fr_size))

# 根目录
print("根目录:", [(e["rec"], e["name"]) for e in fs.list_dir(5)])
# 按路径找 HELLO.TXT
found = fs.find("/HELLO.TXT")
print("find /HELLO.TXT:", found[0] if found else None)
if found:
    data = fs.read_file(found[1])
    print("  HELLO.TXT 内容: %r (期望 hello from ntfs)" % data)
# SUB/INNER.TXT
print("SUB 目录:", [(e["rec"], e["name"]) for e in fs.list_dir(7)])
found = fs.find("/SUB/INNER.TXT")
print("find /SUB/INNER.TXT:", found[0] if found else None)
if found:
    print("  INNER.TXT 内容: %r (期望 inner file)" % fs.read_file(found[1]))
# BIG.BIN 非驻留
found = fs.find("/BIG.BIN")
if found:
    data = fs.read_file(found[1])
    exp = bytes(((i * 3 + 7) % 251) for i in range(200 * 1024))
    print("BIG.BIN: %d 字节, 一致=%s" % (len(data), data == exp))

print("")
print("===== VHD 视图(本地文件直读) =====")
from vhd import detect_vhd
for name in ("fixed_vhd_test.img", "dynamic_vhd_test.img"):
    v = FileImg(name)
    vhd = detect_vhd(v)
    if not vhd:
        print("%s: 未识别为 VHD!" % name)
        continue
    print("%s: type=%d size=%s sectors=%d block=%d bitmap=%d" % (
        name, vhd.type, vhd.size, vhd.sectors,
        vhd.block_size, vhd.bitmap_bytes if hasattr(vhd, "bitmap_bytes") else 0))
    # 读 MBR
    mbr = vhd.read(0, 512)
    print("  MBR 55AA: %s" % mbr[510:512].hex())
    print("  分区0条目: type=%02x start=%d sectors=%d" % (
        mbr[446 + 4], struct.unpack("<I", mbr[446 + 8:446 + 12])[0],
        struct.unpack("<I", mbr[446 + 12:446 + 16])[0]))
    # 读 FAT32 分区头(BPB)
    bpb_off = 2048 * 512
    bpb = vhd.read(bpb_off, 512)
    print("  FAT32 BPB fsType@0x52: %r" % bpb[0x52:0x5A])
    # 读 NTFS 分区(43008*512)
    n = vhd.read(43008 * 512 + 3, 8)
    print("  NTFS OEM: %r" % n)
    # 读文件根目录
    from fat32 import Fat32
    fs32 = Fat32(vhd, 2048 * 512, 20 * 1024 * 1024, 0)
    ent = fs32.find("/BIGFILE.BIN")
    if ent:
        data = fs32.read_file(ent)
        exp = bytes(((i * 7 + 13) % 251) for i in range(300000))
        print("  VHD内 FAT32 BIGFILE.BIN: %d 字节 一致=%s" % (len(data), data == exp))
    # NTFS via VHD
    fsn = Ntfs(vhd, 43008 * 512, 40 * 1024 * 1024)
    f = fsn.find("/HELLO.TXT")
    if f:
        print("  VHD内 NTFS HELLO.TXT: %r" % fsn.read_file(f[1]))