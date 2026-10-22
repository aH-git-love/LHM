#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== run-as 查看提取文件 ==="
adb shell "run-as com.fj.imgextract ls -la files/extract/" 2>&1 | tr -d '\r'
echo "=== md5 对比 (BIG.BIN 预期 = NTFS 分区 200KB 数据) ==="
adb shell "run-as com.fj.imgextract md5sum files/extract/file1_BIG.BIN" 2>&1 | tr -d '\r'
echo "=== 服务器侧验证(已保存的 ntf.bin) ==="
ls -la ./ntf.bin 2>/dev/null
md5sum ./ntf.bin 2>/dev/null