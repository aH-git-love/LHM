#!/bin/bash
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== adb 检查 ==="
which adb || echo "no adb in PATH"
ls /opt/android-sdk/platform-tools/adb 2>/dev/null
echo "=== 设备 ==="
adb devices | head -3
echo "=== 进程 ==="
adb shell "ps -A 2>/dev/null | grep imgextract" | tr -d '\r' | head -2
echo "=== 截图 ==="
adb shell screencap -p /data/local/tmp/now2.png
adb pull /data/local/tmp/now2.png $REPO_ROOT/app_now2.png 2>&1 | tail -1
ls -la $REPO_ROOT/app_now2.png