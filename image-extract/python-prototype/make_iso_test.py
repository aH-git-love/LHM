#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""生成 ISO9660 测试镜像 iso_test.img(纯卷描述符, 无分区表)。"""
import os
import struct

S = 2048
DIR = os.path.dirname(os.path.abspath(__file__))
ISO_SIZE = 8 * 1024 * 1024          # 8MB


def build_iso():
    img = bytearray(ISO_SIZE)
    # 系统区(16 扇区)置零, LBA16 起放卷描述符
    # Primary Volume Descriptor @ LBA 16
    pvd = bytearray(S)
    pvd[0] = 1                       # type 1 = PVD
    pvd[1:6] = b"CD001"
    pvd[6] = 1                       # version
    pvd[7:11] = b"\x00" * 4
    pvd[8:40] = b"\x00" * 32
    pvd[40:72] = b"ISO_TEST_VOLUME".ljust(32, b"\x00")   # volume identifier
    pvd[80:84] = struct.pack(">I", ISO_SIZE // S)        # volume space size (both-endian)
    pvd[84:88] = struct.pack("<I", ISO_SIZE // S)
    pvd[120:124] = struct.pack(">H", 1)                  # logical block size
    pvd[124:126] = struct.pack("<H", 1)
    img[16 * S:17 * S] = pvd
    # Terminator Volume Descriptor @ LBA 17
    tvd = bytearray(S)
    tvd[0] = 255                     # type 255 = terminator
    tvd[1:6] = b"CD001"
    tvd[6] = 1
    img[17 * S:18 * S] = tvd
    with open(os.path.join(DIR, "iso_test.img"), "wb") as f:
        f.write(img)
    print("iso_test.img: %d bytes" % len(img))


if __name__ == "__main__":
    build_iso()
