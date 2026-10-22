#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== App BIG.BIN md5 ==="
adb shell "md5sum /data/data/com.fj.imgextract/files/extract/file3_BIG.BIN" 2>&1 | tr -d '\r'
echo "=== 服务器参考 ext.bin md5 ==="
md5sum ./ext.bin
echo "=== 参考来源 ==="
python3 -c "
import hashlib
d = bytes(((i*5+11)%251) for i in range(5000))
print('生成公式 md5:', hashlib.md5(d).hexdigest())
open('/tmp/ref5000.bin','wb').write(d)
"