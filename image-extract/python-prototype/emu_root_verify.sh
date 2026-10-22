#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== adb root ==="
adb root 2>&1 | tr -d '\r'
sleep 2
adb wait-for-device
echo "=== root 下查看提取文件 ==="
adb shell "ls -la /data/data/com.fj.imgextract/files/extract/" 2>&1 | tr -d '\r'
echo "=== md5 ==="
adb shell "md5sum /data/data/com.fj.imgextract/files/extract/file1_BIG.BIN" 2>&1 | tr -d '\r'
echo "=== 对照(服务器 ntf.bin) ==="
echo "5e3479d75da0945805c78ae91e13c694  ./ntf.bin"