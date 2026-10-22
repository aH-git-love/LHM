#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
ext4.py — ext2/3/4 卷远程解析与文件级提取
=========================================
所有读取通过底层 img.read(offset, length) 的 Range 请求完成。
支持: 超级块 -> 块组描述符 -> inode 表 -> inode(extent 树)
      -> 目录条目解析 -> 按路径定位文件 -> extent 映射读取内容。
只做读取, 不写。ext4 文件系统结构参考 kernel 文档与 e2fsprogs。
"""

import struct

SECTOR = 512
MAGIC_EXT = 0xEF53
EXTENT_MAGIC = 0xF30A
INO_ROOT = 2          # 根目录 inode 号


class Ext4Error(Exception):
    pass


class Ext4(object):
    def __init__(self, img, part_start_byte, part_size, part_index=0):
        self.img = img
        self.base = part_start_byte
        self.part_size = part_size
        self.part_index = part_index
        self._parse_superblock()

    # ---------- 超级块 ----------
    def _parse_superblock(self):
        sb = self.img.read(self.base + 1024, 1024)
        if len(sb) < 1024 or struct.unpack("<H", sb[56:58])[0] != MAGIC_EXT:
            raise Ext4Error("分区不是 ext2/3/4 (魔数 0xEF53 未找到)")
        log_blk = struct.unpack("<I", sb[24:28])[0]
        self.block_size = 1024 << log_blk
        self.inodes_per_group = struct.unpack("<I", sb[40:44])[0]
        self.blocks_per_group = struct.unpack("<I", sb[32:36])[0]
        self.total_blocks = struct.unpack("<Q", sb[0x20:0x28])[0]  # 64 位块数(ext4)
        self.total_inodes = struct.unpack("<I", sb[0x00:0x04])[0]
        self.first_data_block = struct.unpack("<I", sb[20:24])[0]
        self.inode_size = struct.unpack("<H", sb[0x58:0x5A])[0]
        if self.inode_size < 128:
            self.inode_size = 256
        # 块组数量
        bg_count = (self.total_blocks + self.blocks_per_group - 1) // self.blocks_per_group
        self.group_count = max(1, bg_count)
        # 块组描述符表位置: 若块大小=1024 则从块 2 起, 否则从块 1 起
        if self.block_size == 1024:
            self.gdt_block = 2
        else:
            self.gdt_block = 1
        # 读取块组描述符(每个 64 字节 ext4 格式)
        gdt_bytes = self.group_count * 64
        gdt = self.img.read(self.base + self.gdt_block * self.block_size, gdt_bytes)
        self.groups = []
        for i in range(self.group_count):
            off = i * 64
            # ext4 块组描述符: inode 表起始块 @8(4B 低32), 高 32 位 @0x20
            inode_tbl_lo = struct.unpack("<I", gdt[off + 8: off + 12])[0]
            inode_tbl_hi = struct.unpack("<I", gdt[off + 0x20: off + 0x24])[0]
            self.groups.append({"inode_table": (inode_tbl_hi << 32) | inode_tbl_lo})
        super_cache = self.img.read(self.base + 1024 + 0x100, 16)  # 严格算, 仅是提示
        self.fs_string = super_cache[0:16].decode("latin-1", errors="replace").rstrip("\x00")

    # ---------- inode ----------
    def _group_of_inode(self, ino):
        return (ino - 1) // self.inodes_per_group

    def _inode_offset(self, ino):
        g = self._group_of_inode(ino)
        if g >= len(self.groups):
            raise Ext4Error("inode %d 超出块组范围" % ino)
        ino_in_group = (ino - 1) % self.inodes_per_group
        tbl = self.groups[g]["inode_table"]
        return self.base + tbl * self.block_size + ino_in_group * self.inode_size

    def read_inode(self, ino):
        off = self._inode_offset(ino)
        raw = self.img.read(off, self.inode_size)
        if len(raw) < self.inode_size:
            raise Ext4Error("inode %d 读取不完整" % ino)
        mode = struct.unpack("<H", raw[0:2])[0]
        size = struct.unpack("<I", raw[4:8])[0]
        size_hi = struct.unpack("<I", raw[0x60:0x64])[0]
        size = (size_hi << 32) | size
        blocks = struct.unpack("<I", raw[0x1C:0x20])[0]
        flags = struct.unpack("<I", raw[0x20:0x24])[0]
        # extent 树在 block[0] (@0x28), 或传统 12 直接块
        i_block = raw[0x28:0x28 + 60]
        d = {
            "ino": ino, "mode": mode, "size": size, "blocks": blocks,
            "flags": flags, "i_block": i_block,
            "is_dir": (mode & 0xF000) == 0x4000,
            "is_file": (mode & 0xF000) == 0x8000,
            "is_symlink": (mode & 0xF000) == 0xA000,
        }
        return d

    # ---------- extent 树 ----------
    def _parse_extent(self, i_block):
        """解析 extent 树(可能多级), 返回 {逻辑块: (物理块, 长度)}。"""
        if len(i_block) < 12 or struct.unpack("<H", i_block[0:2])[0] != EXTENT_MAGIC:
            return None
        depth = struct.unpack("<H", i_block[6:8])[0]
        entries = struct.unpack("<H", i_block[2:4])[0]
        if depth == 0:
            # 叶子: 16 字节 entry: ee_block(4) ee_len(2) ee_start_hi(2) ee_start_lo(4)
            ext = {}
            pos = 12
            for i in range(entries):
                if pos + 12 > len(i_block):
                    break
                ee_block, ee_len, start_hi, start_lo = struct.unpack("<IHHI", i_block[pos:pos + 12])
                start = (start_hi << 32) | start_lo
                if start != 0:
                    ext.setdefault(ee_block, []).append((start, ee_len))
                pos += 12
            return ext
        # 内部节点: 12 字节 entry: ei_block(4) ei_leaf_lo(4) ei_leaf_hi(2) ei_unused(2)
        ext = {}
        pos = 12
        for i in range(entries):
            if pos + 12 > len(i_block):
                break
            ei_block, leaf_lo, leaf_hi, _ = struct.unpack("<IIHH", i_block[pos:pos + 12])
            leaf_blk = (leaf_hi << 32) | leaf_lo
            node = self.img.read(self.base + leaf_blk * self.block_size, self.block_size)
            sub = self._parse_extent(node[:60])
            if sub:
                for blk, runs in sub.items():
                    ext.setdefault(blk, []).extend(runs)
            pos += 12
        return ext

    def read_inode_data(self, ino, offset=0, length=None):
        """读取 inode 数据的指定字节区间。"""
        ino_d = self.read_inode(ino)
        size = ino_d["size"]
        if length is None:
            length = size - offset
        if offset >= size:
            return b""
        length = min(length, size - offset)
        if ino_d["is_symlink"] and size <= 60:
            # 快速符号链接: 内容直接存 i_block
            return ino_d["i_block"][offset:offset + length]
        ext = self._parse_extent(ino_d["i_block"])
        if ext is None:
            raise Ext4Error("inode %d 不使用 extent 树(传统块映射暂不支持)" % ino)
        # 把 extent 展开为段
        segments = []  # (物理块, 逻辑块, 长度)
        for lba, runs in sorted(ext.items()):
            for (pblk, cnt) in runs:
                segments.append((pblk, lba, cnt))
        out = bytearray()
        want_end = offset + length
        for (pblk, lba, cnt) in segments:
            seg_start = lba * self.block_size
            seg_end = seg_start + cnt * self.block_size
            if offset >= seg_end or want_end <= seg_start:
                continue
            take_start = max(offset, seg_start)
            take_end = min(want_end, seg_end)
            in_seg = take_start - seg_start
            n = take_end - take_start
            phys = self.base + (pblk + in_seg // self.block_size) * self.block_size + (in_seg % self.block_size)
            out += self.img.read(phys, n)
        return bytes(out)

    # ---------- 目录 ----------
    def list_dir(self, ino=INO_ROOT):
        """列出目录 inode 的直接子项。返回 [{'ino','name','type','size'}]"""
        data = self.read_inode_data(ino)
        entries = []
        pos = 0
        while pos + 8 <= len(data):
            ino_e, rec_len, name_len, ftype = struct.unpack("<IHBB", data[pos:pos + 8])
            if rec_len == 0:
                break
            if ino_e != 0 and name_len > 0:
                name = data[pos + 8: pos + 8 + name_len].decode("utf-8", errors="replace")
                size = 0
                if ftype in (1, 2) and ino_e:
                    try:
                        ch = self.read_inode(ino_e)
                        size = ch["size"]
                    except Exception:
                        pass
                entries.append({"ino": ino_e, "name": name, "type": ftype, "size": size})
            pos += rec_len
        return entries

    @staticmethod
    def _type_name(t):
        return {1: "文件", 2: "目录", 3: "字符设备", 4: "块设备",
                5: "FIFO", 6: "套接字", 7: "符号链接"}.get(t, "未知(%d)" % t)

    def find(self, path):
        """按路径定位 inode。返回 inode dict 或 None。"""
        path = path.replace("\\", "/").strip()
        parts = [p for p in path.split("/") if p and p != "."]
        cur = INO_ROOT
        for want in parts:
            found = None
            for e in self.list_dir(cur):
                if e["name"] == want:
                    found = e
                    break
            if found is None:
                return None
            cur = found["ino"]
        return self.read_inode(cur)

    def read_file(self, ino_d):
        return self.read_inode_data(ino_d["ino"])