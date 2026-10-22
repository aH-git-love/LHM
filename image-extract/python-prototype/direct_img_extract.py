#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
direct_img_extract.py — HTTP 直链镜像分区快速提取工具
=====================================================
只通过 HTTP Range 请求读取远端镜像文件的"分区表"和"目标分区数据"，
全程不下载整个镜像文件。支持 MBR / 扩展分区(EBR) / GPT / ISO9660 直链。

用法:
    python direct_img_extract.py <URL> list                 # 列出所有分区
    python direct_img_extract.py <URL> extract <分区号> -o out.img   # 提取分区(0起始)
    python direct_img_extract.py <URL> extract <分区号> --info-only  # 只看该分区信息
    python direct_img_extract.py <URL> iso                  # ISO 卷描述符

依赖: pip install requests
"""

import argparse
import math
import struct
import sys
import time

import requests

SECTOR = 512
CHUNK = 8 * 1024 * 1024          # 提取分区时分块大小(8MB)
BUF = 32 * 1024                  # 分块内部写入缓冲


class RemoteImageError(Exception):
    pass


class RemoteImage(object):
    """对远端直链镜像的随机访问视图(基于 HTTP Range)。"""

    def __init__(self, url, timeout=30, retries=3):
        self.url = url
        self.session = requests.Session()
        self.session.headers["User-Agent"] = "direct_img_extract/1.0"
        self.size = None
        self.ranges = None
        self.timeout = timeout
        self.retries = retries
        self._probe(timeout, retries)

    def _probe(self, timeout, retries):
        """探测: 文件大小 + 是否支持 Range(206)。HEAD 不可用时自动降级到 GET。"""
        head_ok = False
        try:
            r = self.session.head(self.url, timeout=timeout, allow_redirects=True)
            if r.status_code == 200:
                head_ok = True
                cl = r.headers.get("Content-Length")
                if cl is not None:
                    self.size = int(cl)
        except requests.RequestException:
            head_ok = False
        if not head_ok:
            # HEAD 被拒/不支持: 用 GET Range 也能拿到总长, 继续
            pass
        # Range 验证: 请求前 1 字节, 必须回 206
        last_err = None
        for attempt in range(retries):
            try:
                r = self.session.get(self.url, headers={"Range": "bytes=0-0"},
                                     timeout=timeout, allow_redirects=True)
                break
            except requests.RequestException as e:
                last_err = e
                time.sleep(0.5 * (attempt + 1))
        else:
            raise RemoteImageError("GET 请求失败(直链已过期或网络不通): %s" % last_err)
        if r.status_code == 206:
            self.ranges = True
            cr = r.headers.get("Content-Range", "")
            # Content-Range: bytes 0-0/123456
            m = cr.split("/")
            if len(m) == 2 and m[1].isdigit():
                self.size = int(m[1])
        elif r.status_code == 200:
            self.ranges = False
            if self.size is None:
                self.size = len(r.content)
            raise RemoteImageError(
                "服务器不支持 Range 请求(直链返回了完整文件)。"
                "请换支持断点续传的直链(对象存储/CDN 通常支持)。"
            )
        elif r.status_code in (403, 401):
            raise RemoteImageError("直链鉴权失败: HTTP %s (签名可能已过期)" % r.status_code)
        elif r.status_code == 404:
            raise RemoteImageError("直链不存在: HTTP 404")
        else:
            raise RemoteImageError("直链探测失败: HTTP %s" % r.status_code)

    def read(self, offset, length):
        """读取指定字节区间, 返回 bytes。带断线重试与签名过期提示。"""
        if offset < 0 or length <= 0:
            return b""
        end = offset + length - 1
        if self.size is not None and end >= self.size:
            end = self.size - 1
        if end < offset:
            return b""
        headers = {"Range": "bytes=%d-%d" % (offset, end)}
        last_err = None
        for attempt in range(self.retries):
            try:
                r = self.session.get(self.url, headers=headers, timeout=self.timeout)
                if r.status_code in (403, 401):
                    raise RemoteImageError("直链鉴权失败: HTTP %s (签名可能已过期)" % r.status_code)
                if r.status_code == 404:
                    raise RemoteImageError("直链不存在: HTTP 404")
                if r.status_code >= 500:
                    last_err = "HTTP %s" % r.status_code
                    time.sleep(0.6 * (attempt + 1))
                    continue
                if r.status_code not in (206, 200):
                    raise RemoteImageError("Range 请求失败: HTTP %s @ offset=%d" % (r.status_code, offset))
                return r.content
            except requests.RequestException as e:
                last_err = str(e)
                time.sleep(0.6 * (attempt + 1))
        raise RemoteImageError("读取失败(已重试 %d 次): %s @ offset=%d" % (self.retries, last_err, offset))

    def read_sector(self, lba, count=1):
        return self.read(lba * SECTOR, count * SECTOR)


PART_TYPES = {
    0x01: "FAT12", 0x04: "FAT16<32M", 0x05: "Extended", 0x06: "FAT16",
    0x07: "NTFS/exFAT/HPFS", 0x0B: "FAT32", 0x0C: "FAT32-LBA", 0x0E: "FAT16-LBA",
    0x0F: "Extended-LBA", 0x11: "Hidden-FAT12", 0x12: "EISA/Recovery",
    0x1C: "Hidden-FAT32-LBA", 0x1E: "Hidden-FAT16-LBA", 0x27: "Windows-Recovery",
    0x3C: "PMagic", 0x42: "LDM/Dynamic", 0x82: "Linux-Swap",
    0x83: "Linux", 0x85: "Linux-Extended", 0x8E: "Linux-LVM",
    0xA6: "FreeBSD", 0xA8: "macOS", 0xAB: "macOS-Boot", 0xAF: "HFS/HFS+",
    0xEE: "GPT-Protective", 0xEF: "EFI-System", 0xFC: "VMware-Swap",
    0xFD: "Linux-Raid", 0xFE: "NTFS-Hidden", 0xDE: "Dell-Diag", 0xE8: "LUKS",
}


def probe_fs(data, base):
    """根据分区开头若干字节识别文件系统类型。data 为分区首 4KB。"""
    if len(data) < 0x800:
        return "unknown"
    # FAT/NTFS/exFAT 引导扇区: FAT12/16 的 fsType 在 0x36, FAT32 在 0x52
    bpb = data[0x36:0x40] if len(data) >= 0x40 else b""
    fs32 = data[0x52:0x5A] if len(data) >= 0x5A else b""
    if bpb.startswith(b"FAT12"):
        return "FAT12"
    if bpb.startswith(b"FAT16"):
        return "FAT16"
    if fs32 == b"FAT32   ":
        return "FAT32"
    sig = data[3:11]
    if sig.startswith(b"NTFS"):
        return "NTFS"
    if sig.startswith(b"EXFAT"):
        return "exFAT"
    # ext2/3/4 超级块在 1024 偏移, magic 0xEF53
    if len(data) >= 0x800 + 0x38:
        magic = struct.unpack("<H", data[0x400 + 0x38:0x400 + 0x3A])[0]
        if magic == 0xEF53:
            rev = struct.unpack("<I", data[0x400 + 0x48:0x400 + 0x4C])[0]
            feat = struct.unpack("<I", data[0x400 + 0x5C:0x400 + 0x60])[0]
            if feat & 0x40:
                return "ext4"
            if rev == 1:
                return "ext3"
            return "ext2"
    if data[0:4] == b"XFSB":
        return "XFS"
    if data[0:4] == b"LUKS":
        return "LUKS-encrypted"
    if data[0x20:0x24] == b"NXSB":
        return "APFS"
    if data[0x400:0x402] == b"H+" or data[0x400:0x402] == b"HX":
        return "HFS+"
    if data[0x400:0x402] == b"BD":
        return "HFS"
    # ISO9660: 0x8000 + 1 处 "CD001"
    if len(data) >= 0x8001:
        if data[0x8000:0x8006] == b"\x01CD001":
            return "ISO9660"
    return "unknown"


def parse_mbr_partition_table(img):
    """MBR 主表 + 递归解析扩展分区 EBR 链。返回分区列表 dict。"""
    mbr = img.read_sector(0)
    if len(mbr) < SECTOR or mbr[510:512] != b"\x55\xaa":
        return None
    parts = []
    for i in range(4):
        e = mbr[446 + i * 16: 462 + i * 16]
        ptype = e[4]
        if ptype == 0x00:
            continue
        start = struct.unpack("<I", e[8:12])[0]
        size = struct.unpack("<I", e[12:16])[0]
        parts.append({
            "idx": len(parts), "type": ptype, "type_name": PART_TYPES.get(ptype, "0x%02X" % ptype),
            "start_lba": start, "sectors": size, "size": size * SECTOR,
            "ext": False, "boot": e[0] == 0x80,
        })
    # 扩展分区链
    exts = [p for p in parts if p["type"] in (0x05, 0x0F, 0x85)]
    for ext in exts:
        base = ext["start_lba"]
        ebr_abs = base          # 第一个 EBR 的绝对 LBA
        logical_idx = len(parts)
        guard = 0
        while True:
            guard += 1
            if guard > 256:
                break
            ebr = img.read_sector(ebr_abs)
            if len(ebr) < SECTOR or ebr[510:512] != b"\x55\xaa":
                break
            e0 = ebr[446:462]
            ptype = e0[4]
            if ptype == 0x00:
                break
            # 逻辑分区绝对起始 = 当前 EBR 绝对位置 + 条目内相对偏移
            start = ebr_abs + struct.unpack("<I", e0[8:12])[0]
            size = struct.unpack("<I", e0[12:16])[0]
            parts.append({
                "idx": logical_idx, "type": ptype, "type_name": PART_TYPES.get(ptype, "0x%02X" % ptype),
                "start_lba": start, "sectors": size, "size": size * SECTOR,
                "ext": True, "boot": False,
            })
            logical_idx += 1
            # 下一个 EBR 指针(第二个条目, 相对扩展分区基址)
            e1 = ebr[462:478]
            nxt = struct.unpack("<I", e1[8:12])[0] if e1[4] != 0x00 else 0
            if nxt == 0:
                break
            ebr_abs = base + nxt
    return parts if parts else None


def parse_gpt_partition_table(img):
    """GPT 解析, 带 CRC32 校验(只警告, 不阻断)。"""
    hdr = img.read_sector(1)
    if len(hdr) < SECTOR or hdr[0:8] != b"EFI PART":
        return None
    entry_lba = struct.unpack("<Q", hdr[72:80])[0]
    num = struct.unpack("<I", hdr[80:84])[0]
    esz = struct.unpack("<I", hdr[84:88])[0]
    hdr_crc = struct.unpack("<I", hdr[16:20])[0]
    if esz < 128 or num > 4096:
        return None
    raw = img.read(entry_lba * SECTOR, num * esz)
    # CRC32 校验: 头(92字节, CRC 字段清零) 与 分区条目区
    import zlib
    hdr_zero = bytearray(hdr[:92])
    hdr_zero[16:20] = b"\x00\x00\x00\x00"
    if zlib.crc32(bytes(hdr_zero)) & 0xFFFFFFFF != hdr_crc:
        print("  警告: GPT 头 CRC32 不匹配(镜像可能被篡改或损坏)")
    else:
        print("  GPT 头 CRC32 校验通过")
    parts = []
    for i in range(min(num, 128)):
        e = raw[i * esz: (i + 1) * esz]
        if len(e) < 128:
            break
        tguid = e[0:16]
        if tguid == b"\x00" * 16:
            continue
        first = struct.unpack("<Q", e[32:40])[0]
        last = struct.unpack("<Q", e[40:48])[0]
        name = e[56:128].decode("utf-16-le", errors="replace").rstrip("\x00")
        parts.append({
            "idx": len(parts), "type_name": "GPT:%s" % (guid_str(tguid) or "?"),
            "guid": guid_str(tguid), "name": name,
            "start_lba": first, "sectors": (last - first + 1), "size": (last - first + 1) * SECTOR,
            "ext": False, "boot": False,
        })
    return parts if parts else None


def guid_str(b):
    if len(b) != 16:
        return ""
    return "-".join([
        b[0:4].hex().upper(), b[4:6].hex().upper(), b[6:8].hex().upper(),
        b[8:10].hex().upper(), b[10:16].hex().upper(),
    ])


def parse_iso(img):
    """ISO9660 主卷描述符。返回 dict 或 None。"""
    # ISO 逻辑块 2048 字节: 系统区 16 块, 主卷描述符在字节偏移 16*2048=32768
    pvd_off = 16 * 2048
    sec = img.read(pvd_off, 2048)
    if len(sec) >= 2048 and sec[0] == 1 and sec[1:6] == b"CD001":
        vol = sec[40:72].decode("latin-1", errors="replace").rstrip("\x00")
        size_be = struct.unpack(">I", sec[80:84])[0]
        size_le = struct.unpack("<I", sec[84:88])[0]
        blocks = size_be if size_be else size_le
        return {"lba": 16, "vol": vol, "blocks": blocks, "size": blocks * 2048}
    return None


def human_size(n):
    for unit in ("B", "KB", "MB", "GB", "TB"):
        if n < 1024:
            return "%.2f %s" % (n, unit)
        n /= 1024.0
    return "%.2f TB" % n


def fmt_part(p):
    end = p["start_lba"] + p["sectors"] - 1
    return ("[%2d] %-22s LBA %12d ~ %-12d (%12d 扇区 / %s)"
            % (p["idx"], p["type_name"], p["start_lba"], end, p["sectors"], human_size(p["size"])))


def cmd_list(img, quiet=False):
    """quiet=True 时不打印分区表, 只返回解析结果(供 extract/file 内部调用)。"""
    gpt = parse_gpt_partition_table(img)
    mbr = parse_mbr_partition_table(img)
    if gpt:
        if not quiet:
            print("=" * 100)
            print("直链: %s" % img.url)
            print("文件总大小: %s   Range支持: %s" % (human_size(img.size or 0), "是" if img.ranges else "否"))
            print("=" * 100)
            print("分区表: GPT")
            print("-" * 100)
            for p in gpt:
                print(fmt_part(p) + ("  卷标: %s" % p["name"] if p.get("name") else ""))
            for p in gpt:
                probe_part_fs(img, p)
        return gpt
    if mbr:
        if not quiet:
            print("=" * 100)
            print("直链: %s" % img.url)
            print("文件总大小: %s   Range支持: %s" % (human_size(img.size or 0), "是" if img.ranges else "否"))
            print("=" * 100)
            print("分区表: MBR (%d 个分区)" % len(mbr))
            print("-" * 100)
            for p in mbr:
                print(fmt_part(p) + ("  [活动]" if p["boot"] else "") + ("  [逻辑分区]" if p["ext"] else ""))
            for p in mbr:
                probe_part_fs(img, p)
        return mbr
    iso = parse_iso(img)
    if iso:
        if not quiet:
            print("=" * 100)
            print("直链: %s" % img.url)
            print("文件总大小: %s   Range支持: %s" % (human_size(img.size or 0), "是" if img.ranges else "否"))
            print("=" * 100)
            print("无分区表, 识别为 ISO9660 镜像")
            print("卷标: %s   逻辑块数: %d   ISO 大小: %s" % (iso["vol"], iso["blocks"], human_size(iso["size"])))
        return []
    if not quiet:
        print("警告: 未识别出 MBR/GPT/ISO。若为 RAW/VHD 请直接按 LBA 提取。")
    return []


def probe_part_fs(img, p):
    """读分区前 0x9000 字节做文件系统识别。"""
    data = img.read(p["start_lba"] * SECTOR, min(0x9000, p["size"]))
    fs = probe_fs(data, p["start_lba"])
    print("       ├─ 分区 %d 文件系统: %s" % (p["idx"], fs))


def cmd_extract(img, parts, idx, out_path, info_only=False):
    if idx < 0 or idx >= len(parts):
        raise RemoteImageError("分区号 %d 超出范围(0~%d)" % (idx, len(parts) - 1))
    p = parts[idx]
    print("提取分区 %d: %s" % (p["idx"], p["type_name"]))
    print("  LBA 范围: %d ~ %d" % (p["start_lba"], p["start_lba"] + p["sectors"] - 1))
    print("  大小: %s (%d 字节)" % (human_size(p["size"]), p["size"]))
    probe_part_fs(img, p)
    if info_only:
        print("  [info-only] 未执行数据提取。")
        return
    if out_path is None:
        raise RemoteImageError("需要 -o 指定输出文件")
    start_byte = p["start_lba"] * SECTOR
    total = p["size"]
    t0 = time.time()
    done = 0
    with open(out_path, "wb") as f:
        while done < total:
            n = min(CHUNK, total - done)
            data = img.read(start_byte + done, n)
            if not data:
                raise RemoteImageError("读取中断 @ %d (直链可能过期)" % done)
            # 分块写
            off = 0
            while off < len(data):
                f.write(data[off:off + BUF])
                off += BUF
            done += n
            pct = done * 100.0 / total
            el = time.time() - t0
            spd = done / el / (1024 * 1024) if el > 0 else 0
            sys.stdout.write("\r  进度: %6.2f%%  %s / %s  %5.1f MB/s" % (pct, human_size(done), human_size(total), spd))
            sys.stdout.flush()
    sys.stdout.write("\n")
    print("完成: %s  (%.1f 秒)" % (out_path, time.time() - t0))


def cmd_file(img, parts, idx, path, out_path=None, list_dir=False):
    """分区内按路径提取文件(支持 FAT32 / NTFS)。"""
    if idx < 0 or idx >= len(parts):
        raise RemoteImageError("分区号 %d 超出范围(0~%d)" % (idx, len(parts) - 1))
    p = parts[idx]
    # 探测分区文件系统类型
    data = img.read(p["start_lba"] * SECTOR, min(0x9000, p["size"]))
    fsname = probe_fs(data, p["start_lba"])

    if "FAT" in fsname or "fat" in fsname:
        from fat32 import Fat32, FatError
        fs = Fat32(img, p["start_lba"] * SECTOR, p["size"], p["idx"])
        if list_dir:
            entries = fs.list_root() if path in ("", "/") else fs.find(path)
            if entries is None:
                raise FatError("路径不存在: %s" % path)
            if isinstance(entries, dict) and not entries["is_dir"]:
                raise FatError("目标是文件, 不是目录")
            rows = entries if isinstance(entries, list) else fs.list_dir_at(entries["cluster"])
            print("目录 %s (%d 项):" % (path or "/", len(rows)))
            for e in sorted(rows, key=lambda x: (not x["is_dir"], x["name"])):
                tag = "[D]" if e["is_dir"] else "   "
                disp = fs.display_name(e)
                print("  %s %-30s %s" % (tag, disp, human_size(e["size"]) if not e["is_dir"] else ""))
            return
        ent = fs.find(path)
        if ent is None:
            raise FatError("文件不存在: %s" % path)
        if ent["is_dir"]:
            raise FatError("目标是目录: %s" % path)
        print("定位文件: %s  (分区 %d, %s)" % (path, p["idx"], human_size(ent["size"])))
        if out_path is None:
            raise RemoteImageError("需要 -o 指定输出文件路径")
        data = fs.read_file(ent)
        with open(out_path, "wb") as f:
            off = 0
            while off < len(data):
                f.write(data[off:off + BUF])
                off += BUF
        print("完成: %s  (%d 字节)" % (out_path, len(data)))
        return

    if fsname == "NTFS":
        from ntfs import Ntfs, NtfsError
        fs = Ntfs(img, p["start_lba"] * SECTOR, p["size"], p["idx"])
        if list_dir:
            rec = fs.find(path)
            if rec is None:
                raise NtfsError("路径不存在: %s" % path)
            rec_no, prec = rec
            name, is_dir = fs.display(prec)
            if not is_dir:
                raise NtfsError("目标是文件, 不是目录: %s" % path)
            rows = fs.list_dir(rec_no)
            print("目录 %s (%d 项):" % (path or "/", len(rows)))
            for e in sorted(rows, key=lambda x: x["name"]):
                # 目录项没有 is_dir 标记, 用记录解析判断
                is_dir = False
                sz = 0
                try:
                    _, ch = fs.parse_record(e["rec"])
                    _, is_dir = fs.display(ch)
                    if not is_dir:
                        dattr = fs.get_attr(ch, 0x80)
                        sz = dattr.get("data_size", dattr.get("initialized", 0)) if dattr else 0
                except Exception:
                    pass
                if sz == 0:
                    sz = e.get("size", 0)
                tag = "[D]" if is_dir else "   "
                print("  %s %-30s %s" % (tag, e["name"], human_size(sz) if not is_dir else ""))
            return
        found = fs.find(path)
        if found is None:
            raise NtfsError("文件不存在: %s" % path)
        rec_no, prec = found
        name, is_dir = fs.display(prec)
        if is_dir:
            raise NtfsError("目标是目录: %s" % path)
        print("定位文件: %s  (分区 %d, 记录 %d)" % (path, p["idx"], rec_no))
        if out_path is None:
            raise RemoteImageError("需要 -o 指定输出文件路径")
        data = fs.read_file(prec)
        with open(out_path, "wb") as f:
            off = 0
            while off < len(data):
                f.write(data[off:off + BUF])
                off += BUF
        print("完成: %s  (%d 字节)" % (out_path, len(data)))
        return

    if fsname in ("ext2", "ext3", "ext4"):
        from ext4 import Ext4, Ext4Error
        fs = Ext4(img, p["start_lba"] * SECTOR, p["size"], p["idx"])
        if list_dir:
            ent = fs.find(path)
            if ent is None:
                raise Ext4Error("路径不存在: %s" % path)
            if not ent["is_dir"]:
                raise Ext4Error("目标是文件, 不是目录: %s" % path)
            rows = fs.list_dir(ent["ino"])
            print("目录 %s (%d 项):" % (path or "/", len(rows)))
            for e in sorted(rows, key=lambda x: x["name"]):
                tag = "[D]" if e["type"] == 2 else "   "
                sz = human_size(e["size"]) if e["type"] == 1 else ""
                print("  %s %-30s %s" % (tag, e["name"], sz))
            return
        ent = fs.find(path)
        if ent is None:
            raise Ext4Error("文件不存在: %s" % path)
        if not ent["is_file"] and not ent["is_symlink"]:
            raise Ext4Error("目标是目录: %s" % path)
        print("定位文件: %s  (分区 %d, inode %d, %s)" % (path, p["idx"], ent["ino"], human_size(ent["size"])))
        if out_path is None:
            raise RemoteImageError("需要 -o 指定输出文件路径")
        data = fs.read_file(ent)
        with open(out_path, "wb") as f:
            off = 0
            while off < len(data):
                f.write(data[off:off + BUF])
                off += BUF
        print("完成: %s  (%d 字节)" % (out_path, len(data)))
        return

    raise RemoteImageError("分区 %d 文件系统(%s)暂不支持文件级提取(仅 FAT32/NTFS/ext4)" % (idx, fsname))


def main():
    ap = argparse.ArgumentParser(description="HTTP 直链镜像分区快速提取(无需下载整个文件)")
    ap.add_argument("url", help="直链 URL")
    sub = ap.add_subparsers(dest="cmd", required=True)
    sub.add_parser("list", help="列出所有分区")
    ex = sub.add_parser("extract", help="提取指定分区")
    ex.add_argument("index", type=int, help="分区号(从 0 开始)")
    ex.add_argument("-o", "--out", default=None, help="输出文件路径")
    ex.add_argument("--info-only", action="store_true", help="只显示分区信息不提取数据")
    fcmd = sub.add_parser("file", help="分区内按路径提取文件(FAT32/NTFS)")
    fcmd.add_argument("index", type=int, help="分区号(从 0 开始)")
    fcmd.add_argument("path", help="分区内路径, 如 /Windows/System32/x.dll")
    fcmd.add_argument("-o", "--out", default=None, help="输出文件路径")
    fcmd.add_argument("--ls", action="store_true", help="列出目录内容(不提取)")
    sub.add_parser("iso", help="仅解析 ISO 卷描述符")
    args = ap.parse_args()

    img = RemoteImage(args.url)
    # VHD / VHDX 容器检测: 包装容器视图, 使上层解析全部透明
    from vhd import detect_vhd, VhdError
    vhd = detect_vhd(img)
    if vhd is not None:
        print("检测到 VHD 容器: 类型=%s, 逻辑大小=%s" % (
            "Fixed" if vhd.type == 2 else "Dynamic", human_size(vhd.size)))
        img = vhd
    else:
        from vhdx import detect_vhdx, VhdxError
        vhdx = detect_vhdx(img)
        if vhdx is not None:
            print("检测到 VHDX 容器: 动态, 逻辑大小=%s" % human_size(vhdx.size))
            img = vhdx
    if args.cmd == "list":
        cmd_list(img)
    elif args.cmd == "extract":
        parts = cmd_list(img)
        if not parts:
            raise RemoteImageError("无分区表, 无法按分区号提取(可考虑 ISO/RAW 模式)")
        cmd_extract(img, parts, args.index, args.out, args.info_only)
    elif args.cmd == "file":
        parts = cmd_list(img)
        if not parts:
            raise RemoteImageError("无分区表")
        cmd_file(img, parts, args.index, args.path, args.out, args.ls)
    elif args.cmd == "iso":
        iso = parse_iso(img)
        if not iso:
            print("未识别到 ISO9660 卷描述符")
        else:
            print("ISO9660: 卷标=%r  大小=%s" % (iso["vol"], human_size(iso["size"])))


if __name__ == "__main__":
    try:
        main()
    except RemoteImageError as e:
        print("错误: %s" % e, file=sys.stderr)
        sys.exit(1)
    except KeyboardInterrupt:
        print("\n已取消", file=sys.stderr)
        sys.exit(130)
