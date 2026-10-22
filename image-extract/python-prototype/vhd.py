#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
vhd.py — VHD 镜像远程随机访问层
================================
支持固定 VHD(数据线性) 与 动态 VHD(通过 BAT 块表映射)，
对外暴露与 RemoteImage 相同的 read(offset, length) 接口，
使上层 MBR/GPT 解析、分区提取、文件系统读取全部透明可用。
"""

import struct


class VhdError(Exception):
    pass


class VhdView(object):
    """把远端 VHD 文件包装成逻辑磁盘视图(字节偏移 -> 物理偏移)。"""

    def __init__(self, img, footer, header=None):
        """
        img: 提供 read(offset, length) 的底层对象(RemoteImage)
        footer: VHD footer 512 字节
        header: 动态 VHD 的 sparse header(动态/差分 VHD 才有)
        """
        self.img = img
        self.url = getattr(img, "url", "")
        self.ranges = getattr(img, "ranges", True)
        if len(footer) < 512:
            raise VhdError("VHD footer 不完整")
        # 对照 MS VHD 规范:
        #  0-7  cookie, 8-11 features, 12-15 version
        #  16-23 data_offset, 24-27 timestamp, 28-31 creator_app
        #  32-35 creator_ver, 36-39 creator_os
        #  40-47 original_size, 48-55 current_size
        #  56-59 geometry, 60-63 disk_type, 64-67 checksum, 68-83 uuid
        self.footer = footer
        self.type = struct.unpack(">I", footer[60:64])[0]
        geo = struct.unpack(">I", footer[56:60])[0]
        self.cyl = (geo >> 16) & 0xFFFF
        self.heads = (geo >> 8) & 0xFF
        self.spt = geo & 0xFF
        self.orig_size = struct.unpack(">Q", footer[40:48])[0]
        self.cur_size = struct.unpack(">Q", footer[48:56])[0]
        self.data_offset = struct.unpack(">Q", footer[16:24])[0]

        if self.type == 2:
            # Fixed VHD: 数据直接从头开始
            self.block_size = 0
            self.bat = None
            self.size = self.cur_size or self.orig_size
        elif self.type == 3:
            # Dynamic VHD: sparse header -> BAT
            if not header or len(header) < 256:
                raise VhdError("动态 VHD 缺少 sparse header")
            # sparse header: 0-7 cookie, 8-15 data_offset(保留)
            #  16-23 table_offset(BAT), 24-27 header_ver
            #  28-31 max_table_entries, 32-35 block_size
            self.bat_offset = struct.unpack(">Q", header[16:24])[0]
            self.max_entries = struct.unpack(">I", header[28:32])[0]
            self.block_size = struct.unpack(">I", header[32:36])[0]
            if self.block_size <= 0:
                raise VhdError("非法 block_size: %d" % self.block_size)
            self.size = self.cur_size or self.orig_size
            self.bat = self._read_bat()
        else:
            raise VhdError("不支持的 VHD 类型: %d (仅固定=2/动态=3)" % self.type)

        self.sectors = (self.size + 511) // 512
        self.sectors_per_block = self.block_size // 512 if self.block_size else 0
        # 每块头部 bitmap: 每扇区 1 bit, 按扇区向上取整(对齐 512)
        self.bitmap_bytes = (((self.sectors_per_block + 7) // 8) + 511) // 512 * 512 if self.sectors_per_block else 0

    def _read_bat(self):
        """读取 BAT 表(每项 4 字节, 值为块在文件中的绝对偏移/扇区)。"""
        bat_bytes = self.max_entries * 4
        raw = self.img.read(self.bat_offset, bat_bytes)
        if len(raw) < bat_bytes:
            raise VhdError("BAT 读取不完整: 需要 %d 字节, 得到 %d" % (bat_bytes, len(raw)))
        bat = []
        for i in range(self.max_entries):
            bat.append(struct.unpack(">I", raw[i * 4:(i + 1) * 4])[0])
        return bat

    def _block_phys(self, block_idx):
        """BAT 项 -> 块在文件中的绝对字节偏移。0xFFFFFFFF 表示未分配。"""
        if self.bat is None or block_idx >= len(self.bat):
            return None
        val = self.bat[block_idx]
        if val == 0xFFFFFFFF:
            return None
        return val * 512  # BAT 项单位是扇区

    def read(self, offset, length):
        """读取逻辑 offset 起 length 字节。固定 VHD 直读, 动态 VHD 逐块映射。"""
        if self.type == 2:
            return self.img.read(offset, length)
        # 动态 VHD
        out = bytearray()
        pos = offset
        remaining = length
        while remaining > 0:
            block_idx = pos // self.block_size
            in_block = pos % self.block_size
            if block_idx >= len(self.bat):
                out += b"\x00" * remaining
                break
            phys_block = self._block_phys(block_idx)
            # 未分配块 -> 全零
            if phys_block is None:
                n = min(self.block_size - in_block, remaining)
                out += b"\x00" * n
                pos += n
                remaining -= n
                continue
            # 块内数据区 = 块物理偏移 + bitmap 大小, 数据按逻辑偏移原样存储
            data_off = phys_block + self.bitmap_bytes
            phys = data_off + in_block
            n = min(self.block_size - in_block, remaining)
            chunk = self.img.read(phys, n)
            if not chunk:
                chunk = b"\x00" * n
            out += chunk
            pos += n
            remaining -= n
        return bytes(out)

    def read_sector(self, lba, count=1):
        return self.read(lba * 512, count * 512)


def detect_vhd(img):
    """检测直链是否为 VHD 并返回 VhdView。非 VHD 返回 None。"""
    try:
        total = img.size
        if total is None or total < 512:
            return None
        footer = img.read(total - 512, 512)
        if len(footer) < 8 or footer[0:8] != b"conectix":
            return None
        ftype = struct.unpack(">I", footer[60:64])[0]
        if ftype not in (2, 3):
            return None
        header = None
        if ftype == 3:
            # sparse header 在 footer.data_offset (通常 512)
            d_off = struct.unpack(">Q", footer[16:24])[0]
            if d_off > 0 and d_off + 1024 <= total:
                header = img.read(d_off, 1024)
        return VhdView(img, footer, header)
    except Exception:
        return None
