#!/bin/bash
set -u
cd .
python3 << 'EOF'
import sys
sys.path.insert(0, '.')
import ntfs, hashlib

class FileImg:
    def __init__(self, f): self.f = open(f, 'rb')
    def read(self, off, n):
        self.f.seek(off)
        d = self.f.read(n)
        if len(d) < n: raise IOError('short read %d' % len(d))
        return d

img = FileImg('./mbr_test.img')
fs = ntfs.Ntfs(img, 43008*512, 81920*512)
res = fs.find('/BIG.BIN')
print('find 返回类型:', type(res))
if res is None:
    print('未找到!')
else:
    rec_no, rec = res
    data = fs.read_file(rec)
    print('rec=%d 读取字节数: %d' % (rec_no, len(data)))
    open('./app_ref_big.bin', 'wb').write(data)
    print('md5:', hashlib.md5(data).hexdigest())
EOF
echo "--- 对照 ---"
md5sum ./app_ref_big.bin 2>/dev/null
echo "App 提取: 29c2d32ac03934973bc998940fe11baf (172032 B)"