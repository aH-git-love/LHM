#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
fat32.py — 直链镜像内 FAT32 文件系统的远程解析与文件级提取
=============================================================
所有读取都通过 HTTP Range 落在远端镜像的分区内部, 不下载整个镜像。
支持: 根目录/子目录遍历、按路径定位文件、跟随簇链按需提取文件内容。
"""

import struct

SECTOR = 512


class FatError(Exception):
    pass


ATTR_DIR = 0x10
ATTR_LONG_NAME = 0x0F
ATTR_VOLUME_ID = 0x08


class Fat32(object):
    """FAT32 文件系统远程视图。img 需提供 read(offset, length) 能力。"""

    def __init__(self, img, part_start_byte, part_size, part_index=0):
        self.img = img
        self.base = part_start_byte          # 分区在镜像内的字节偏移
        self.part_size = part_size
        self.part_index = part_index
        self._parse_bpb()

    # ---------- BPB ----------
    def _parse_bpb(self):
        b = self.img.read(self.base, 512)
        if len(b) < 512:
            raise FatError("分区首扇区读取失败")
        if b[510:512] != b"\x55\xaa":
            raise FatError("分区无 0x55AA 引导签名, 不是 FAT32")
        self.bytes_per_sector = struct.unpack("<H", b[11:13])[0]
        self.sectors_per_cluster = b[13]
        self.reserved_sectors = struct.unpack("<H", b[14:16])[0]
        self.num_fats = b[16]
        self.root_entry_count = struct.unpack("<H", b[17:19])[0]
        self.fat_size_16 = struct.unpack("<H", b[22:24])[0]
        self.fat_size_32 = struct.unpack("<I", b[36:40])[0]
        self.root_cluster = struct.unpack("<I", b[44:48])[0]

        if self.bytes_per_sector not in (512, 1024, 2048, 4096):
            raise FatError("非法扇区大小: %d" % self.bytes_per_sector)
        if self.sectors_per_cluster == 0:
            raise FatError("非法簇大小")
        # FAT32 没有 root_entry_count 概念, 根目录是普通簇链
        if self.fat_size_32 == 0:
            if self.fat_size_16 == 0:
                raise FatError("FAT 表大小为 0, 不是 FAT32")
            self.fat_size = self.fat_size_16
        else:
            self.fat_size = self.fat_size_32

        self.cluster_bytes = self.bytes_per_sector * self.sectors_per_cluster
        self.fat_offset = self.base + self.reserved_sectors * self.bytes_per_sector
        self.data_offset = self.fat_offset + self.num_fats * self.fat_size * self.bytes_per_sector
        self.max_cluster = (self.fat_size * self.bytes_per_sector) // 4
        if self.root_cluster < 2:
            raise FatError("根目录簇号非法: %d" % self.root_cluster)

    # ---------- 底层读取 ----------
    def _cluster_offset(self, cluster):
        return self.data_offset + (cluster - 2) * self.cluster_bytes

    def read_cluster(self, cluster):
        return self.img.read(self._cluster_offset(cluster), self.cluster_bytes)

    def fat_entry(self, cluster):
        """读 FAT 表中某簇的下一簇。"""
        off = self.fat_offset + cluster * 4
        raw = self.img.read(off, 4)
        if len(raw) < 4:
            raise FatError("FAT 表读取失败 @ cluster %d" % cluster)
        val = struct.unpack("<I", raw)[0]
        return val & 0x0FFFFFFF

    def cluster_chain(self, start_cluster, max_clusters=1 << 20):
        """跟随簇链, 返回簇号列表。"""
        chain = []
        c = start_cluster
        seen = set()
        while c >= 2 and c < 0x0FFFFFF8 and len(chain) < max_clusters:
            if c in seen:
                raise FatError("FAT 簇链成环 @ %d" % c)
            seen.add(c)
            chain.append(c)
            c = self.fat_entry(c)
        return chain

    def read_cluster_range(self, start_cluster, byte_len):
        """从 start_cluster 开始读取 byte_len 字节(跟随簇链)。"""
        out = bytearray()
        c = start_cluster
        while c >= 2 and c < 0x0FFFFFF8 and len(out) < byte_len:
            data = self.read_cluster(c)
            if not data:
                break
            out += data
            c = self.fat_entry(c)
        return bytes(out[:byte_len])

    # ---------- 目录 ----------
    @staticmethod
    def _dec_name(raw):
        """8.3 短名 -> 字符串。填充符可能是空格(0x20)或 0x00, 都要容忍。"""
        base = raw[0:8].decode("latin-1", errors="replace").rstrip(" \x00")
        ext = raw[8:11].decode("latin-1", errors="replace").rstrip(" \x00")
        if base.startswith("\x05"):
            base = "\xe5" + base[1:]
        if base in ("", ".", "..") and ext == "":
            return ""
        return base + ("." + ext if ext else "")

    def _read_dir_entries(self, cluster):
        """读取一个目录簇的所有 32 字节目录项, 合并 LFN(长文件名)条目。"""
        data = self.read_cluster(cluster)
        entries = []
        lfn_parts = {}          # seq -> utf-16 片段
        for i in range(0, len(data) - 31, 32):
            e = data[i:i + 32]
            if e[0] == 0x00:
                break
            if e[0] == 0xE5:
                lfn_parts.clear()
                continue
            attr = e[11]
            if attr == ATTR_LONG_NAME:
                # LFN 条目: 顺序号在前, 名字拆成 5+6+2 个 UTF-16LE 字符
                seq = e[0] & 0x1F
                chunk = (e[1:11].decode("utf-16-le", errors="replace") +
                         e[14:26].decode("utf-16-le", errors="replace") +
                         e[28:32].decode("utf-16-le", errors="replace"))
                lfn_parts[seq] = chunk
                continue
            # 正常条目(8.3 短名), 承接之前的 LFN
            long_name = None
            if lfn_parts:
                full = "".join(lfn_parts[s] for s in sorted(lfn_parts))
                z = full.find("\x00")
                if z >= 0:
                    full = full[:z]
                long_name = full
                lfn_parts.clear()
            name = self._dec_name(e[0:11])
            if not name:
                continue
            if attr & ATTR_VOLUME_ID:
                continue
            if name in (".", ".."):
                continue
            first = (struct.unpack("<H", e[20:22])[0] << 16) | struct.unpack("<H", e[26:28])[0]
            size = struct.unpack("<I", e[28:32])[0]
            entries.append({
                "name": name,
                "long_name": long_name,
                "attr": attr,
                "is_dir": bool(attr & ATTR_DIR),
                "cluster": first,
                "size": size,
            })
        return entries

    def read_dir(self, cluster):
        """读整个目录(含子目录的簇链), 返回条目列表。"""
        entries = []
        chain = self.cluster_chain(cluster) if cluster >= 2 else []
        for c in chain:
            entries.extend(self._read_dir_entries(c))
        return entries

    def list_root(self):
        return self.read_dir(self.root_cluster)

    def list_dir_at(self, cluster):
        return self.read_dir(cluster)

    def display_name(self, e):
        """优先显示长文件名, 无 LFN 时回退 8.3 短名。"""
        return e["long_name"] or e["name"]

    def find(self, path):
        """按路径定位文件/目录。path 形如 '/Windows/System32' 或 'boot.wim'。"""
        path = path.replace("\\", "/").strip()
        parts = [p for p in path.split("/") if p and p != "."]
        if not parts:
            return {"name": "/", "is_dir": True, "cluster": self.root_cluster, "size": 0}
        entries = self.list_root()
        cur = None
        for want in parts:
            want_u = want.upper()
            found = None
            for e in entries:
                # 优先匹配长文件名(不区分大小写), 其次 8.3 短名
                if e["long_name"] and e["long_name"].upper() == want_u:
                    found = e
                    break
                if e["name"].upper() == want_u:
                    found = e
                    break
            if found is None:
                return None
            cur = found
            if found["is_dir"]:
                entries = self.list_dir_at(found["cluster"])
        return cur

    def read_file(self, entry):
        """按目录项读取文件内容(跟随簇链)。"""
        if entry["is_dir"]:
            raise FatError("目标是目录, 不是文件")
        if entry["size"] == 0:
            return b""
        if entry["cluster"] < 2:
            raise FatError("文件无簇链(可能是 0 字节或损坏)")
        return self.read_cluster_range(entry["cluster"], entry["size"])
