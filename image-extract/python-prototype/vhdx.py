#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
vhdx.py — VHDX 镜像远程随机访问层
=================================
支持动态 VHDX(分区 BAT 块表映射)。VHDX 布局:
  - 文件头 @0: "vhdxfile" (参考结构)
  - Region Table0 @0x10000: 指向 BAT / Metadata 区域
  - BAT: 每块 8 字节条目, 高比特=存在, 低63位=物理偏移(单位 1MB)
  - Metadata: FileParameters(块大小) / VirtualDiskSize(逻辑大小)
对外暴露 read(offset, length), 与 RemoteImage 接口一致。
"""

import struct

SECTOR = 512
MB = 1024 * 1024
REGION_GUID_BAT = bytes.fromhex("2DC27766F62342009D64115E9BFD4A08")
REGION_GUID_METADATA = bytes.fromhex("8B7CA20647904B9AB8FE575F050F886E")
GUID_FILE_PARAMS = bytes.fromhex("CAA167DEFC014DA080623509CF2AA4A1")
GUID_VIRTUAL_DISK_SIZE = bytes.fromhex("2FA5424CCD1B4876B2115DBED83BF4B8")


class VhdxError(Exception):
    pass


def _be_guid(b):
    """VHDX 中 GUID 按 'GUID1' 格式存储(前3字段小端, 后2字段大端), 比较时转成标准。"""
    if len(b) != 16:
        return b
    return struct.pack("<IHH", *struct.unpack(">IHH", b[:8])) + b[8:16]


class VhdxView(object):
    def __init__(self, img, file_hdr, bat_off, bat_len, metadata_off):
        self.img = img
        self.url = getattr(img, "url", "")
        self.ranges = getattr(img, "ranges", True)
        log_len = struct.unpack("<I", file_hdr[12:16])[0]
        log_off = struct.unpack("<Q", file_hdr[16:24])[0]
        self.log_len = log_len
        self.log_off = log_off
        # Metadata: 读 FileParameters + VirtualDiskSize
        self.block_size = 32 * MB          # 默认 32MB
        self.size = 0
        self._read_metadata(metadata_off)
        if self.block_size <= 0:
            raise VhdxError("VHDX 块大小非法: %d" % self.block_size)
        self.bat_off = bat_off
        self.bat_len = bat_len // 8        # 条目数
        self.bat = self._read_bat()
        # 块内扇区位图字节数(每扇区1 bit, 按扇区对齐)
        spb = self.block_size // SECTOR
        self.bitmap_bytes = ((spb + 7) // 8 + SECTOR - 1) // SECTOR * SECTOR

    def _read_metadata(self, meta_off):
        # Metadata region: header 32KB 起步, 条目表在 header 之后
        # 简化: 直接扫描 32KB 内的条目(每个条目 32B: guid(16) + offset(4) + len(4) + isUser(4) + reserved(4))
        raw = self.img.read(meta_off, 36864)
        # metadata header: signature 'metadata'(8) + reserved(2) + entry_count(2) + reserved(20)
        if len(raw) < 32 or raw[0:8] != b"metadata":
            raise VhdxError("VHDX metadata 区域签名错误")
        entry_count = struct.unpack("<H", raw[10:12])[0]
        for i in range(min(entry_count, 64)):
            off = 32 + i * 32
            if off + 32 > len(raw):
                break
            guid = _be_guid(raw[off:off + 16])
            item_off = struct.unpack("<I", raw[off + 16:off + 20])[0]
            item_len = struct.unpack("<I", raw[off + 20:off + 24])[0]
            data = self.img.read(meta_off + item_off, min(item_len, 16))
            if guid == GUID_FILE_PARAMS and len(data) >= 8:
                self.block_size = struct.unpack("<I", data[0:4])[0]
            elif guid == GUID_VIRTUAL_DISK_SIZE and len(data) >= 8:
                self.size = struct.unpack("<Q", data[0:8])[0]

    def _read_bat(self):
        raw = self.img.read(self.bat_off, self.bat_len * 8)
        bat = []
        for i in range(self.bat_len):
            v = struct.unpack("<Q", raw[i * 8:(i + 1) * 8])[0]
            bat.append(v)
        return bat

    def _block_info(self, idx):
        """返回 (物理起始字节, 扇区位图字节数) 或 None(未分配)。"""
        if idx >= len(self.bat):
            return None
        v = self.bat[idx]
        present = (v >> 63) & 1
        if not present:
            return None
        phys_mb = v & ((1 << 63) - 1)
        return phys_mb * MB, self.bitmap_bytes

    def read(self, offset, length):
        out = bytearray()
        pos = offset
        remaining = length
        while remaining > 0:
            block_idx = pos // self.block_size
            in_block = pos % self.block_size
            info = self._block_info(block_idx)
            if info is None:
                n = min(self.block_size - in_block, remaining)
                out += b"\x00" * n
                pos += n
                remaining -= n
                continue
            phys, bitmap = info
            # 数据区 = 块物理起点 + 扇区位图大小
            data_off = phys + bitmap
            phys_pos = data_off + in_block
            n = min(self.block_size - in_block, remaining)
            chunk = self.img.read(phys_pos, n)
            if not chunk:
                chunk = b"\x00" * n
            out += chunk
            pos += n
            remaining -= n
        return bytes(out)

    def read_sector(self, lba, count=1):
        return self.read(lba * SECTOR, count * SECTOR)


def detect_vhdx(img):
    """检测直链是否为 VHDX 并返回 VhdxView。非 VHDX 返回 None。"""
    try:
        total = img.size
        if total is None or total < 0x10000 + 4096:
            return None
        fh = img.read(0, 512)
        if len(fh) < 512 or fh[0:8] != b"vhdxfile":
            return None
        # Region Table 0 在 64KB 处(header1 之后 1MB 内首个 region table, 实际在 0x10000)
        rt = img.read(0x10000, 65536)
        if len(rt) < 16 or rt[0:4] != b"regi":
            return None
        entry_count = struct.unpack("<I", rt[8:12])[0]
        bat_off = bat_len = meta_off = None
        for i in range(min(entry_count, 16)):
            e = rt[16 + i * 32: 16 + i * 32 + 32]
            if len(e) < 32:
                break
            guid = _be_guid(e[0:16])
            off = struct.unpack("<Q", e[16:24])[0]
            length = struct.unpack("<I", e[24:28])[0]
            if guid == REGION_GUID_BAT:
                bat_off, bat_len = off, length
            elif guid == REGION_GUID_METADATA:
                meta_off = off
        if bat_off is None or meta_off is None:
            return None
        return VhdxView(img, fh, bat_off, bat_len, meta_off)
    except Exception:
        return None