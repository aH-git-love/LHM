#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""读 payload.bin 的 local file header, 精确定位数据起点。"""
import struct, sys, urllib.request

URL = ('https://ota.example.com/<redacted>'
       'g-10eab6008d5642cf42abd2aa41f847cb/component-ota/26/03/16/'
       '8e482a1490eb49418910f169676eb256.zip'
       '?sign=07fae47160899fa4f96a0af1723d12ea&t=6ad8c913'
       '&AWSAccessKeyId=<redacted>'
       '&Expires=1792593947&Signature=<redacted>')

LHO = 2934  # payload.bin local header offset

def get_range(start, length):
    req = urllib.request.Request(URL)
    req.add_header('Range', 'bytes=%d-%d' % (start, start + length - 1))
    req.add_header('User-Agent', 'Mozilla/5.0')
    with urllib.request.urlopen(req, timeout=40) as r:
        return r.read()

print('=== payload.bin local file header @ %d ===' % LHO)
h = get_range(LHO, 64)
print('签名: %r' % h[0:4])
method = struct.unpack('<H', h[8:10])[0]
flags = struct.unpack('<H', h[6:8])[0]
csize = struct.unpack('<I', h[18:22])[0]
usize = struct.unpack('<I', h[22:26])[0]
nlen = struct.unpack('<H', h[26:28])[0]
elen = struct.unpack('<H', h[28:30])[0]
print('flags=0x%04x method=%d csize=%d usize=%d name_len=%d extra_len=%d' % (flags, method, csize, usize, nlen, elen))
name = h[30:30+nlen]
print('文件名: %r' % name)
extra = h[30+nlen:30+nlen+elen]
print('extra(%dB): %s' % (elen, extra.hex()))

# ZIP64 extra 在 local header: 若 csize/usize 为 0xFFFFFFFF, 数据大小在 extra 0x0001 里
p = 0
real_size = None
while p + 4 <= len(extra):
    eid = struct.unpack('<H', extra[p:p+2])[0]
    esz = struct.unpack('<H', extra[p+2:p+4])[0]
    if eid == 0x0001:
        q = p + 4
        if usize == 0xFFFFFFFF:
            real_usize = struct.unpack('<Q', extra[q:q+8])[0]; q += 8
        if csize == 0xFFFFFFFF:
            real_csize = struct.unpack('<Q', extra[q:q+8])[0]; q += 8
        print('ZIP64: real usize=%d csize=%d' % (real_usize, real_csize))
        real_size = real_csize
    p += 4 + esz

data_start = LHO + 30 + nlen + elen
print('')
print('>>> payload.bin 数据起点 = %d' % data_start)
if real_size:
    print('>>> payload.bin 数据大小 = %d' % real_size)

print('')
print('=== 读 payload 头 (数据起点起 24B) ===')
hdr = get_range(data_start, 24)
print('magic=%r' % hdr[0:4])
if hdr[0:4] == b'CrAU':
    ver = struct.unpack('>Q', hdr[4:12])[0]
    man_size = struct.unpack('>Q', hdr[12:20])[0]
    sig_size = struct.unpack('>I', hdr[20:24])[0]
    print('✓ 确认 payload: version=%d manifest_size=%d metadata_signature_size=%d' % (ver, man_size, sig_size))
    print('   manifest 起始 = %d' % (data_start + 24 + sig_size))
else:
    print('仍不是 CrAU, 头: %s' % hdr[:16].hex())