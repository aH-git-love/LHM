#!/bin/bash
set -u
cd .
python3 << 'EOF'
import struct

f = open('./mbr_test.img', 'rb')

# FAT32 分区: LBA 2048
base = 2048 * 512
f.seek(base)
b = f.read(512)
bps = struct.unpack('<H', b[11:13])[0]
spc = b[13]
rsvd = struct.unpack('<H', b[14:16])[0]
fatc = b[16]
fatsz = struct.unpack('<I', b[36:40])[0]
root = struct.unpack('<I', b[44:48])[0]
print('bps=%d spc=%d rsvd=%d fatc=%d fatsz=%d root_cluster=%d' % (bps, spc, rsvd, fatc, fatsz, root))
print('FAT label/type @52: %r' % b[52:56])

data_start = rsvd + fatc * fatsz
print('data_start(sec)=%d, cluster2 lba=%d' % (data_start, data_start + (2-2)*spc))

def fat_read(cluster):
    off = base + rsvd * 512 + cluster * 4
    f.seek(off)
    return struct.unpack('<I', f.read(4))[0] & 0x0FFFFFFF

c = root
for i in range(5):
    print('cluster %d -> FAT = 0x%X' % (c, fat_read(c)))
    n = fat_read(c)
    if n < 2 or n == c: break
    c = n
EOF