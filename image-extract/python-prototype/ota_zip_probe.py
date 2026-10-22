#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""远程探测 ZIP 尾部中央目录(EOCD + Central Directory), 列出包内文件。"""
import struct, sys, io, urllib.request, zlib

URL = ('https://ota.example.com/<redacted>'
       'g-10eab6008d5642cf42abd2aa41f847cb/component-ota/26/03/16/'
       '8e482a1490eb49418910f169676eb256.zip'
       '?sign=07fae47160899fa4f96a0af1723d12ea&t=6ad8c913'
       '&AWSAccessKeyId=<redacted>'
       '&Expires=1792593947&Signature=<redacted>')

TOTAL = 7916679764  # Content-Length

def get_range(start, length, retries=3):
    for i in range(retries):
        try:
            req = urllib.request.Request(URL)
            req.add_header('Range', 'bytes=%d-%d' % (start, start + length - 1))
            req.add_header('User-Agent', 'Mozilla/5.0')
            with urllib.request.urlopen(req, timeout=30) as r:
                if r.status != 206:
                    raise IOError('非206: %d' % r.status)
                return r.read()
        except Exception as e:
            if i == retries - 1:
                raise
    return b''

print('=== 1. 拉文件尾部 64KB 找 EOCD ===')
tail = get_range(TOTAL - 65536, 65536)
print('实收 %d 字节' % len(tail))
eocd = -1
for off in range(len(tail) - 22, -1, -1):
    if tail[off:off+4] == b'PK\x05\x06':
        eocd = off
        break
print('EOCD 签名 @ tail+%d' % eocd)
if eocd < 0:
    print('未找到 EOCD!'); sys.exit(1)

n_entries = struct.unpack('<H', tail[eocd+10:eocd+12])[0]
cd_size = struct.unpack('<I', tail[eocd+12:eocd+16])[0]
cd_off = struct.unpack('<I', tail[eocd+16:eocd+20])[0]
print('条目数=%d 中央目录大小=%d 中央目录偏移=%d' % (n_entries, cd_size, cd_off))

print('')
print('=== 2. 拉中央目录 ===')
cd = get_range(cd_off, cd_size)
print('实收 %d 字节' % len(cd))
print('')
print('%-8s %-14s %-50s %s' % ('方法', '大小', '文件名', '本地头偏移'))
p = 0
entries = []
while p + 46 <= len(cd):
    if cd[p:p+4] != b'PK\x01\x02':
        break
    method = struct.unpack('<H', cd[p+10:p+12])[0]
    csize = struct.unpack('<I', cd[p+20:p+24])[0]
    usize = struct.unpack('<I', cd[p+24:p+28])[0]
    nl = struct.unpack('<H', cd[p+28:p+30])[0]
    el = struct.unpack('<H', cd[p+30:p+32])[0]
    cl = struct.unpack('<H', cd[p+32:p+34])[0]
    lho = struct.unpack('<I', cd[p+42:p+46])[0]
    name = cd[p+46:p+46+nl]
    try:
        name = name.decode('utf-8', 'replace')
    except Exception:
        name = repr(name)
    entries.append((method, usize, name, lho))
    print('%-8s %-14s %-50s %s' % (method, usize, name[:50], lho))
    p += 46 + nl + el + cl
print('')
print('共 %d 个条目' % len(entries))