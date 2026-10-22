#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 提取文件 md5 ==="
adb shell "md5sum /data/data/com.fj.imgextract/files/extract/file1_BIG.BIN" 2>&1 | tr -d '\r'
echo "=== 期望值 ==="
echo "5e3479d75da0945805c78ae91e13c694"