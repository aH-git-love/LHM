#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
ntfs.py — NTFS 卷远程解析与文件级提取
=====================================
所有读取通过底层 img.read(offset, length) 的 Range 请求完成。
支持: BPB 解析 -> $MFT 定位 -> 文件记录(FILE) -> 属性遍历
      -> 目录($INDEX_ROOT/$INDEX_ALLOCATION) -> 按路径定位文件
      -> $DATA data runs 映射 -> 按需读取文件内容。
"""

import struct

SECTOR = 512

ATTR_STANDARD_INFORMATION = 0x10
ATTR_ATTRIBUTE_LIST = 0x20
ATTR_FILE_NAME = 0x30
ATTR_VOLUME_INFORMATION = 0x70
ATTR_DATA = 0x80
ATTR_INDEX_ROOT = 0x90
ATTR_INDEX_ALLOCATION = 0xA0
ATTR_BITMAP = 0xB0
ATTR_END = 0xFFFFFFFF


class NtfsError(Exception):
    pass


class Ntfs(object):
    def __init__(self, img, part_start_byte, part_size, part_index=0):
        self.img = img
        self.base = part_start_byte
        self.part_size = part_size
        self.part_index = part_index
        self._parse_bpb()

    # ---------- BPB ----------
    def _parse_bpb(self):
        b = self.img.read(self.base, 512)
        if len(b) < 512:
            raise NtfsError("分区首扇区读取失败")
        if b[3:11] != b"NTFS    ":
            raise NtfsError("分区不是 NTFS (OEM=%r)" % b[3:11])
        self.bytes_per_sector = struct.unpack("<H", b[11:13])[0]
        self.sectors_per_cluster = b[13]
        self.mft_lcn = struct.unpack("<Q", b[48:56])[0]      # $MFT 起始簇
        self.mftmirr_lcn = struct.unpack("<Q", b[56:64])[0]
        self.clusters_per_fr = struct.unpack("<b", b[64:65])[0]   # 有符号
        self.clusters_per_ib = struct.unpack("<b", b[68:69])[0]   # 有符号
        if self.bytes_per_sector not in (512, 1024, 2048, 4096):
            raise NtfsError("非法扇区大小: %d" % self.bytes_per_sector)
        if self.sectors_per_cluster <= 0:
            raise NtfsError("非法每簇扇区数: %d" % self.sectors_per_cluster)
        self.cluster_size = self.bytes_per_sector * self.sectors_per_cluster
        # 文件记录大小: 正=簇数*簇大小; 负=2^(-n) 字节
        if self.clusters_per_fr > 0:
            self.fr_size = self.clusters_per_fr * self.cluster_size
        else:
            self.fr_size = 2 ** -self.clusters_per_fr
        if self.clusters_per_ib > 0:
            self.ib_size = self.clusters_per_ib * self.cluster_size
        else:
            self.ib_size = 2 ** -self.clusters_per_ib
        self.mft_off = self.base + self.mft_lcn * self.cluster_size

    # ---------- 文件记录 ----------
    def _fixup(self, data):
        """应用 USA(更新序列) 修复: 扇区末尾两字节替换为 USA 数组值。"""
        if len(data) < 6 or data[0:4] != b"FILE":
            return data
        usa_off = struct.unpack("<H", data[4:6])[0]
        usa_cnt = struct.unpack("<H", data[6:8])[0]
        if usa_off + usa_cnt * 2 > len(data):
            return data
        usa = data[usa_off:usa_off + usa_cnt * 2]
        out = bytearray(data)
        for i in range(1, usa_cnt):
            sec_end = (i * self.bytes_per_sector) - 2
            if sec_end + 2 <= len(out):
                out[sec_end:sec_end + 2] = usa[i * 2:(i + 1) * 2]
        return bytes(out)

    def read_file_record(self, rec_no):
        """读取第 rec_no 个文件记录并修复 USA。"""
        off = self.mft_off + rec_no * self.fr_size
        data = self.img.read(off, self.fr_size)
        if len(data) < 42 or data[0:4] != b"FILE":
            raise NtfsError("文件记录 %d 读取失败/签名错误" % rec_no)
        return self._fixup(data)

    def parse_record(self, rec_no, data=None):
        """解析文件记录: 返回 {'rec': n, 'attrs': [...], 'flags': ..}"""
        if data is None:
            data = self.read_file_record(rec_no)
        if len(data) < 42 or data[0:4] != b"FILE":
            raise NtfsError("记录 %d 非有效 FILE" % rec_no)
        attrs_off = struct.unpack("<H", data[20:22])[0]
        flags = struct.unpack("<H", data[22:24])[0]
        attrs = []
        pos = attrs_off
        while pos + 8 <= len(data):
            atype = struct.unpack("<I", data[pos:pos + 4])[0]
            if atype == ATTR_END:
                break
            alen = struct.unpack("<I", data[pos + 4:pos + 8])[0]
            if alen < 16 or pos + alen > len(data):
                break
            a = self._parse_attr(data[pos:pos + alen], atype)
            attrs.append(a)
            pos += alen
        return {"rec": rec_no, "flags": flags, "attrs": attrs}

    def _parse_attr(self, a, atype):
        non_res = a[8]
        name_len = a[9]
        name_off = struct.unpack("<H", a[10:12])[0]
        flags = struct.unpack("<H", a[12:14])[0]
        name = ""
        if name_len > 0 and name_off + name_len * 2 <= len(a):
            name = a[name_off:name_off + name_len * 2].decode("utf-16-le", errors="replace")
        d = {"type": atype, "non_resident": bool(non_res), "name": name, "flags": flags}
        if non_res:
            lowest_vcn = struct.unpack("<Q", a[16:24])[0]
            highest_vcn = struct.unpack("<Q", a[24:32])[0]
            map_off = struct.unpack("<H", a[32:34])[0]
            alloc = struct.unpack("<Q", a[40:48])[0] if len(a) >= 48 else 0
            data_size = struct.unpack("<Q", a[48:56])[0] if len(a) >= 56 else 0
            init = struct.unpack("<Q", a[56:64])[0] if len(a) >= 64 else 0
            runs = self._parse_runs(a[map_off:])
            d.update({"lowest_vcn": lowest_vcn, "highest_vcn": highest_vcn,
                      "allocated": alloc, "data_size": data_size,
                      "initialized": init, "runs": runs})
        else:
            content_off = struct.unpack("<H", a[16:18])[0]
            content_size = struct.unpack("<I", a[20:24])[0]
            d.update({"content_offset": content_off, "content_size": content_size})
            d["data"] = a[content_off:content_off + content_size]
        return d

    @staticmethod
    def _parse_runs(raw):
        """解析 data runs: [(start_lcn, length_clusters), ...] 相对VCN累计。"""
        runs = []
        pos = 0
        vcn = 0
        while pos < len(raw):
            h = raw[pos]
            if h == 0:
                break
            pos += 1
            len_bytes = h & 0x0F
            off_bytes = (h >> 4) & 0x0F
            if pos + len_bytes > len(raw):
                break
            length = int.from_bytes(raw[pos:pos + len_bytes], "little")
            pos += len_bytes
            if off_bytes == 0:
                # 稀疏 run: 只推进 VCN, 无物理分配
                runs.append((None, length))
                vcn += length
                continue
            if pos + off_bytes > len(raw):
                break
            delta = int.from_bytes(raw[pos:pos + off_bytes], "little", signed=True)
            pos += off_bytes
            vcn += delta
            runs.append((vcn, length))
        return runs

    # ---------- 属性工具 ----------
    def get_attr(self, rec, atype, name=""):
        for a in rec["attrs"]:
            if a["type"] == atype and (not name or a["name"] == name):
                return a
        return None

    def read_nonresident(self, attr, offset, length):
        """按 data runs 读取非驻留属性内容。offset/length 为逻辑字节。"""
        if not attr["non_resident"]:
            return attr.get("data", b"")[offset:offset + length]
        # 展开为 (物理起点 或 None=稀疏, 绝对起点, 绝对终点) 段
        segments = []
        abs_pos = 0
        for (start_lcn, nclusters) in attr["runs"]:
            span = nclusters * self.cluster_size
            if start_lcn is None:
                segments.append((None, abs_pos, abs_pos + span))
            else:
                segments.append((self.base + start_lcn * self.cluster_size, abs_pos, abs_pos + span))
            abs_pos += span
        out = bytearray()
        want_end = offset + length
        for (phys, s, e) in segments:
            if offset >= e:
                continue
            if want_end <= s:
                break
            take_start = max(offset, s)
            take_end = min(want_end, e)
            n = take_end - take_start
            if n <= 0:
                continue
            if phys is None:
                out += b"\x00" * n
            else:
                out += self.img.read(phys + (take_start - s), n)
        return bytes(out)

    def read_attr_all(self, attr):
        if not attr["non_resident"]:
            return attr.get("data", b"")
        size = attr.get("data_size", 0) or attr.get("initialized", 0)
        return self.read_nonresident(attr, 0, size)

    # ---------- 目录 ----------
    def _parse_index_entries(self, buf, header_off):
        """解析索引条目缓冲(INDEX_ROOT 内容 或 INDX 缓冲)。
        entries_offset 字段位于 INDEX_HEADER 起点(header_off)处。
        """
        entries = []
        if len(buf) < header_off + 4:
            return entries
        try:
            ents_off = struct.unpack("<I", buf[header_off:header_off + 4])[0]
        except Exception:
            ents_off = 0x18
        pos = ents_off
        while pos + 0x10 <= len(buf):
            file_ref = struct.unpack("<Q", buf[pos:pos + 8])[0]
            if file_ref == 0:
                break
            e_len = struct.unpack("<H", buf[pos + 8:pos + 10])[0]
            s_len = struct.unpack("<H", buf[pos + 10:pos + 12])[0]
            flags = struct.unpack("<H", buf[pos + 12:pos + 14])[0]
            if e_len < 0x10 or pos + e_len > len(buf):
                break
            # file reference 低 48 位是记录号
            rec_no = file_ref & 0xFFFFFFFFFFFF
            name = ""
            # stream 从 0x10 起, 是 FILE_NAME 属性内容: name_len@0x40, name@0x42
            if s_len >= 0x44:
                stream = buf[pos + 0x10: pos + 0x10 + s_len]
                nlen = stream[0x40] if len(stream) > 0x40 else 0
                if nlen > 0 and 0x42 + nlen * 2 <= len(stream):
                    name = stream[0x42:0x42 + nlen * 2].decode("utf-16-le", errors="replace")
            entries.append({"rec": rec_no, "name": name, "flags": flags,
                            "has_subnode": bool(flags & 0x01), "last": bool(flags & 0x02),
                            "size": self._entry_size(stream) if s_len >= 0x44 else 0})
            if flags & 0x02:
                break
            pos += e_len
        return entries

    @staticmethod
    def _entry_size(stream):
        """从索引条目 stream(FILE_NAME 内容)取文件大小(real size @0x30)。"""
        if len(stream) >= 0x38:
            return struct.unpack("<Q", stream[0x30:0x38])[0]
        return 0

    def list_dir(self, rec_no):
        """列出目录 rec_no 的直接子项。"""
        rec = self.parse_record(rec_no)
        names = []
        # 1) INDEX_ROOT (常驻): 内容布局 = [attr... 0x10] + INDEX_HEADER(0x10) + entries
        ir = self.get_attr(rec, ATTR_INDEX_ROOT)
        if ir and not ir["non_resident"]:
            data = ir.get("data", b"")
            names.extend(self._parse_index_entries(data, 0x10))
        # 2) INDEX_ALLOCATION (非常驻, 0x1000 缓冲): 缓冲内 INDEX_HEADER 在 0x18
        ia = self.get_attr(rec, ATTR_INDEX_ALLOCATION)
        if ia and ia["non_resident"]:
            raw = self.read_attr_all(ia)
            for off in range(0, len(raw) - 0x18, self.ib_size):
                buf = self._fixup(raw[off:off + self.ib_size])
                if len(buf) < 0x20 or buf[0:4] != b"INDX":
                    continue
                names.extend(self._parse_index_entries(buf, 0x18))
        return names

    def find(self, path):
        """按路径定位文件记录号。返回 (rec_no, parsed_record) 或 None。"""
        path = path.replace("\\", "/").strip()
        parts = [p for p in path.split("/") if p and p != "."]
        cur_rec = 5  # $Root
        for want in parts:
            want_u = want.upper()
            found = None
            for e in self.list_dir(cur_rec):
                if e["name"].upper() == want_u:
                    found = e
                    break
            if found is None:
                return None
            cur_rec = found["rec"]
        return cur_rec, self.parse_record(cur_rec)

    def read_file(self, rec):
        """读取普通文件内容($DATA 默认流)。"""
        a = self.get_attr(rec, ATTR_DATA)
        if a is None:
            raise NtfsError("记录 %d 无 $DATA 属性" % rec["rec"])
        return self.read_attr_all(a)

    def display(self, rec):
        """显示记录的主要信息。"""
        fn = self.get_attr(rec, ATTR_FILE_NAME)
        name = ""
        if fn and not fn["non_resident"]:
            d = fn.get("data", b"")
            # FILE_NAME 内容: parent_ref@0, ..., name_len@0x40, name@0x42
            if len(d) >= 0x42:
                nlen = d[0x40]
                name = d[0x42:0x42 + nlen * 2].decode("utf-16-le", errors="replace")
        is_dir = bool(rec["flags"] & 0x02)
        return name, is_dir
