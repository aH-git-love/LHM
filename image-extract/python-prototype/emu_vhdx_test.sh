#!/bin/bash
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 服务端确认 VHDX 文件就位 ==="
ls -la ./dynamic_vhdx_test.img ./fixed_vhd_test.img ./dynamic_vhd_test.img 2>/dev/null
echo ""
echo "=== 测试1: VHDX 容器 (FAT32 分区 /HELLO.TXT) ==="
bash $REPO_ROOT/emu_container_test.sh "http://10.0.2.2:18081/dynamic_vhdx_test.img" 0 /HELLO.TXT 2>&1 | tail -10