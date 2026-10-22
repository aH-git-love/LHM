#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""本地直读验证: ext4 文件级提取 + VHDX 容器。"""
import sys, struct
sys.path.insert(0, ".")

class FileImg(object):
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

print("===== ext4 文件级提取(分区3) =====")
from ext4 import Ext4
img = FileImg("mbr_test.img")
fs = Ext4(img, 126976 * 512, 19 * 1024 * 1024)
print("块大小=%d inode大小=%d inodes/组=%d" % (fs.block_size, fs.inode_size, fs.inodes_per_group))
print("根目录:", [(e["ino"], e["name"], e["type"]) for e in fs.list_dir(2)])
f = fs.find("/HELLO.TXT")
print("find /HELLO.TXT:", f["ino"] if f else None)
if f: print("  HELLO.TXT:", fs.read_file(f))
f = fs.find("/SUB/INNER.TXT")
print("find /SUB/INNER.TXT:", f["ino"] if f else None)
if f: print("  INNER.TXT:", fs.read_file(f))
f = fs.find("/BIG.BIN")
if f:
    d = fs.read_file(f)
    e = bytes(((i * 5 + 11) % 251) for i in range(5000))
    print("BIG.BIN: %d 字节, 一致=%s" % (len(d), d == e))

print("")
print("===== VHDX 容器(本地直读) =====")
from vhdx import detect_vhdx
v = FileImg("dynamic_vhdx_test.img")
vhdx = detect_vhdx(v)
print("VHDX: size=%s block=%s bat_len=%d bitmap=%d" % (
    vhdx.size, vhdx.block_size, vhdx.bat_len, vhdx.bitmap_bytes))
# MBR
mbr = vhdx.read(0, 512)
print("MBR 55AA:", mbr[510:512].hex())
# 逻辑盘与参考对比
with open("mbr_test.img", "rb") as f:
    ref = f.read()
for off in (0, 512, 2048*512, 1048576, 43008*512, 126976*512, 60*1024*1024):
    got = vhdx.read(off, 16)
    exp = ref[off:off+16]
    print("  off=%d match=%s" % (off, got == exp))
# VHDX 内文件提取
from fat32 import Fat32
fs32 = Fat32(vhdx, 2048*512, 20*1024*1024, 0)
ent = fs32.find("/BIGFILE.BIN")
if ent:
    d = fs32.read_file(ent)
    e = bytes(((i*7+13)%251) for i in range(300000))
    print("VHDX内 FAT32 BIGFILE.BIN: %d 一致=%s" % (len(d), d == e))
from ntfs import Ntfs
fsn = Ntfs(vhdx, 43008*512, 40*1024*1024)
ff = fsn.find("/HELLO.TXT")
if ff:
    print("VHDX内 NTFS HELLO.TXT:", fsn.read_file(ff[1]))
from ext4 import Ext4
fse = Ext4(vhdx, 126976*512, 19*1024*1024)
fe = fse.find("/HELLO.TXT")
if fe:
    print("VHDX内 ext4 HELLO.TXT:", fse.read_file(fe))