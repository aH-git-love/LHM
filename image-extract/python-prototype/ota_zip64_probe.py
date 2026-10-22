#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""ZIP64 版远程探测: 尾部找 ZIP64 EOCD locator -> ZIP64 EOCD -> 中央目录。"""
import struct, sys, urllib.request

URL = ('https://ota.example.com/<redacted>'
       'g-10eab6008d5642cf42abd2aa41f847cb/component-ota/26/03/16/'
       '8e482a1490eb49418910f169676eb256.zip'
       '?sign=07fae47160899fa4f96a0af1723d12ea&t=6ad8c913'
       '&AWSAccessKeyId=<redacted>'
       '&Expires=1792593947&Signature=<redacted>')

TOTAL = 7916679764

def get_range(start, length, retries=4):
    last = None
    for i in range(retries):
        try:
            req = urllib.request.Request(URL)
            req.add_header('Range', 'bytes=%d-%d' % (start, start + length - 1))
            req.add_header('User-Agent', 'Mozilla/5.0')
            with urllib.request.urlopen(req, timeout=40) as r:
                if r.status != 206:
                    raise IOError('非206: %d' % r.status)
                return r.read()
        except Exception as e:
            last = e
    raise last

print('=== 1. 拉尾部 128KB 找 ZIP64 EOCD locator (PK\\x06\\x07) ===')
tail = get_range(TOTAL - 131072, 131072)
loc = -1
for off in range(len(tail) - 20, -1, -1):
    if tail[off:off+4] == b'PK\x06\x07':   # ZIP64 EOCD locator
        loc = off
        break
print('locator @ tail+%d' % loc)
if loc < 0:
    # 或许没有 ZIP64 locator, 退回普通 EOCD
    eocd = -1
    for off in range(len(tail)-22, -1, -1):
        if tail[off:off+4] == b'PK\x05\x06':
            eocd = off; break
    if eocd >= 0:
        n = struct.unpack('<H', tail[eocd+10:eocd+12])[0]
        cd_off = struct.unpack('<I', tail[eocd+16:eocd+20])[0]
        cd_size = struct.unpack('<I', tail[eocd+12:eocd+16])[0]
        print('普通 EOCD: n=%d cd_off=%d cd_size=%d' % (n, cd_off, cd_size))
        loc = eocd
        Z64_OFF = None
    else:
        print('都没找到!'); sys.exit(1)
else:
    # locator: +4 4B 磁盘号, +8 8B ZIP64 EOCD 偏移
    z64_off = struct.unpack('<Q', tail[loc+8:loc+16])[0]
    print('ZIP64 EOCD 偏移 = %d' % z64_off)
    print('=== 2. 拉 ZIP64 EOCD (56+ 字节) ===')
    z64 = get_range(z64_off, 56)
    print('签名: %r' % z64[0:4])
    n_entries = struct.unpack('<Q', z64[32:40])[0]
    cd_size = struct.unpack('<Q', z64[40:48])[0]
    cd_off = struct.unpack('<Q', z64[48:56])[0]
    print('条目数=%d 中央目录大小=%d 中央目录偏移=%d' % (n_entries, cd_size, cd_off))

print('')
print('=== 3. 拉中央目录 ===')
cd = get_range(cd_off, cd_size)
print('实收 %d 字节' % len(cd))
print('')
print('%-6s %-16s %-70s %s' % ('方法', '解压后大小', '文件名', '本地头偏移'))
p = 0
entries = []
while p + 46 <= len(cd):
    if cd[p:p+4] != b'PK\x01\x02':
        print('中央目录条目结束 @ %d' % p); break
    method = struct.unpack('<H', cd[p+10:p+12])[0]
    csize = struct.unpack('<I', cd[p+20:p+24])[0]
    usize = struct.unpack('<I', cd[p+24:p+28])[0]
    nl = struct.unpack('<H', cd[p+28:p+30])[0]
    el = struct.unpack('<H', cd[p+30:p+32])[0]
    cl = struct.unpack('<H', cd[p+32:p+34])[0]
    lho = struct.unpack('<I', cd[p+42:p+46])[0]
    name = cd[p+46:p+46+nl].decode('utf-8', 'replace')
    # ZIP64 扩展: 若 usize/csize/lho 为 0xFFFFFFFF, 读 extra 里的 8 字节值
    extra = cd[p+46+nl:p+46+nl+el]
    if usize == 0xFFFFFFFF or lho == 0xFFFFFFFF:
        ep = 0
        while ep + 4 <= len(extra):
            eid = struct.unpack('<H', extra[ep:ep+2])[0]
            esz = struct.unpack('<H', extra[ep+2:ep+4])[0]
            if eid == 0x0001:  # ZIP64 extended info
                qp = ep+4
                if usize == 0xFFFFFFFF:
                    usize = struct.unpack('<Q', extra[qp:qp+8])[0]; qp += 8
                if csize == 0xFFFFFFFF:
                    csize = struct.unpack('<Q', extra[qp:qp+8])[0]; qp += 8
                if lho == 0xFFFFFFFF:
                    lho = struct.unpack('<Q', extra[qp:qp+8])[0]; qp += 8
            ep += 4 + esz
    entries.append((method, usize, name, lho, csize))
    print('%-6s %-16s %-70s %s' % (method, usize, name[:70], lho))
    p += 46 + nl + el + cl
print('')
print('共 %d 个条目' % len(entries))

import json
with open('ota_manifest.json', 'w') as f:
    json.dump([{'method': m, 'usize': u, 'name': n, 'lho': l, 'csize': c} for m, u, n, l, c in entries], f, indent=1)
print('清单已存 ota_manifest.json')