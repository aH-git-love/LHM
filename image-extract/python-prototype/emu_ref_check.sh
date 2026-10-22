#!/bin/bash
set -u
cd .
echo "=== 服务器侧已有测试产物 ==="
ls -la *.bin *.txt 2>/dev/null | grep -E "ntf|big|d_big|hello" 
echo ""
echo "=== 用 Python 工具直接提取 NTFS /BIG.BIN ==="
python3 -c "
import ntfs, rangesrv
" 2>/dev/null || true
python3 << 'EOF'
import sys, io
sys.path.insert(0, '.')
import ntfs

class FileImg:
    def __init__(self, f): self.f = open(f, 'rb')
    def read(self, off, n):
        self.f.seek(off)
        d = self.f.read(n)
        if len(d) < n: raise IOError('short read %d' % len(d))
        return d

img = FileImg('./mbr_test.img')
# NTFS 分区: LBA 43008, size 81920 扇区
fs = ntfs.Ntfs(img, 43008*512)
e = fs.find('/BIG.BIN')
print('找到:', e['rec'], e['name'], 'size=', e['size'])
data = fs.read_file(e)
print('读取字节数:', len(data))
open('./app_ref_big.bin', 'wb').write(data)
import hashlib
print('md5:', hashlib.md5(data).hexdigest())
EOF
echo ""
echo "=== 对照 ==="
md5sum ./app_ref_big.bin
echo "App 提取值: 29c2d32ac03934973bc998940fe11baf"