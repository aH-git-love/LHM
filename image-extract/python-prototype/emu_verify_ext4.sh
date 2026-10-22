#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== App 提取的 HELLO.TXT 内容 ==="
adb shell "cat /data/data/com.fj.imgextract/files/extract/file3_HELLO.TXT" 2>&1 | tr -d '\r'
echo ""
echo "=== 服务器参考 (ext.bin) ==="
ls -la ./ext.bin 2>/dev/null
cat ./ext.bin 2>/dev/null
echo ""
echo "=== md5 对比 ==="
adb shell "md5sum /data/data/com.fj.imgextract/files/extract/file3_HELLO.TXT" 2>&1 | tr -d '\r'
md5sum ./ext.bin 2>/dev/null