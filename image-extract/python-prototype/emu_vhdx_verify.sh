#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== VHDX 内 FAT32 BIGFILE.BIN md5 ==="
adb shell "md5sum /data/data/com.fj.imgextract/files/extract/file0_BIGFILE.BIN" 2>&1 | tr -d '\r'
echo "期望: fc3aeea351cedc3c1c4646cfde94d24a"
echo ""
echo "=== 服务器已服务字节数 ==="
curl -s http://127.0.0.1:18081/stats 2>/dev/null || wsl -d Ubuntu-24.04 bash -c "curl -s http://127.0.0.1:18081/stats" 2>/dev/null