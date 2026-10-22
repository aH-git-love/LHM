#!/bin/bash
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 安装新版 ==="
adb install -r $REPO_ROOT/ImgExtract.apk 2>&1 | tail -1
echo "=== 重测 BIG.BIN ==="
bash $REPO_ROOT/emu_test_big_debug.sh 2>&1 | tail -8