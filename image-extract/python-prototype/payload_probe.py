#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""解析 OTA payload.bin 头部 + protobuf manifest, 列出全部分区与数据区布局。"""
import struct, sys, urllib.request, json

URL = ('https://ota.example.com/<redacted>'
       'g-10eab6008d5642cf42abd2aa41f847cb/component-ota/26/03/16/'
       '8e482a1490eb49418910f169676eb256.zip'
       '?sign=07fae47160899fa4f96a0af1723d12ea&t=6ad8c913'
       '&AWSAccessKeyId=<redacted>'
       '&Expires=1792593947&Signature=<redacted>')

PAYLOAD_OFF = 2934  # payload.bin 在 zip 内偏移 (本地头偏移, 存储=不压缩)

def get_range(start, length, retries=4):
    last = None
    for i in range(retries):
        try:
            req = urllib.request.Request(URL)
            req.add_header('Range', 'bytes=%d-%d' % (start, start + length - 1))
            req.add_header('User-Agent', 'Mozilla/5.0')
            with urllib.request.urlopen(req, timeout=60) as r:
                if r.status != 206:
                    raise IOError('非206: %d' % r.status)
                return r.read()
        except Exception as e:
            last = e
    raise last

print('=== 1. payload.bin 头 (24B) ===')
hdr = get_range(PAYLOAD_OFF, 24)
magic = hdr[0:4]
ver = struct.unpack('>Q', hdr[4:12])[0]
man_size = struct.unpack('>Q', hdr[12:20])[0]
sig_size = struct.unpack('>I', hdr[20:24])[0]
print('magic=%r version=%d manifest_size=%d metadata_signature_size=%d' % (magic, ver, man_size, sig_size))
assert magic == b'CrAU', '不是 payload!'

print('')
print('=== 2. 拉 metadata signature + manifest ===')
sig = get_range(PAYLOAD_OFF + 24, sig_size)
man = get_range(PAYLOAD_OFF + 24 + sig_size, man_size)
print('signature %dB, manifest %dB 实收' % (len(sig), len(man)))
DATA_START = PAYLOAD_OFF + 24 + sig_size + man_size   # 数据区起始(整个 zip 文件内偏移)
print('数据区起始偏移(zip内) = %d' % DATA_START)

# ---------- 极简 protobuf wire 解析 ----------
def read_varint(b, p):
    r = 0; shift = 0
    while True:
        x = b[p]; p += 1
        r |= (x & 0x7F) << shift
        if not (x & 0x80): break
        shift += 7
    return r, p

def parse_msg(b, p, end):
    fields = {}
    while p < end:
        key, p = read_varint(b, p)
        fn = key >> 3; wt = key & 7
        if wt == 0:
            v, p = read_varint(b, p)
        elif wt == 2:
            ln, p = read_varint(b, p)
            v = b[p:p+ln]; p += ln
        elif wt == 1:
            v = b[p:p+8]; p += 8
        elif wt == 5:
            v = b[p:p+4]; p += 4
        else:
            break
        fields.setdefault(fn, []).append((wt, v))
    return fields

def first_varint(fields, fn):
    if fn not in fields: return None
    for wt, v in fields[fn]:
        if wt == 0: return v
    return None

def first_bytes(fields, fn):
    if fn not in fields: return None
    for wt, v in fields[fn]:
        if wt == 2: return v
    return None

# manifest 顶层
m = parse_msg(man, 0, len(man))
block_size = first_varint(m, 3) or 4096
max_op = first_varint(m, 5) or 0
minor_ver = first_varint(m, 4) or 0
print('manifest: block_size=%d minor_version=%d max_timestamp=%d' % (block_size, minor_ver, max_op))

partitions = []
for wt, pb in m.get(1, []):   # field 1: repeated PartitionUpdate
    pu = parse_msg(pb, 0, len(pb))
    name = first_bytes(pu, 1)
    if name:
        try: name = name.decode('utf-8', 'replace')
        except Exception: name = repr(name)
    new_info = None
    info_pb = first_bytes(pu, 13)   # new_partition_info
    if info_pb:
        info = parse_msg(info_pb, 0, len(info_pb))
        new_info = first_varint(info, 1) or 0   # size
    ops = []
    for owt, opb in pu.get(6, []):   # operations
        op = parse_msg(opb, 0, len(opb))
        dtype = first_varint(op, 1) or 0
        d_off = first_varint(op, 5)
        d_len = first_varint(op, 6)
        src_len = first_varint(op, 3)
        ops.append((dtype, d_off, d_len, src_len))
    partitions.append({'name': name, 'ops': ops})
    total_ops = len(ops)
    print('分区 %-24s 新大小=%-13d 操作数=%d' % (name, new_info or 0, total_ops))

print('')
print('=== 3. 推算各分区数据区字节范围 ===')
# 每分区 operations 按 data_offset 排序, 该分区数据 = [min_off, max_end)
# data_offset 相对数据区起始(manifest 之后)
for p in partitions:
    offs = [o for o in p['ops'] if o[1] is not None]
    if not offs:
        print('%-24s (无数据操作)' % p['name']); continue
    lo = min(o[1] for o in offs)
    hi = max(o[1] + (o[2] or 0) for o in offs)
    abs_lo = DATA_START + lo
    abs_hi = DATA_START + hi
    p['abs_lo'] = abs_lo; p['abs_hi'] = abs_hi
    print('%-24s 数据区 [%12d ~ %12d]  大小 %10.2f MB' % (p['name'], abs_lo, abs_hi, (hi-lo)/1048576))

with open('payload_manifest.json', 'w') as f:
    json.dump({'block_size': block_size, 'partitions': [
        {'name': p['name'], 'abs_lo': p.get('abs_lo'), 'abs_hi': p.get('abs_hi'),
         'nops': len(p['ops'])} for p in partitions]}, f, indent=1)
print('已存 payload_manifest.json')