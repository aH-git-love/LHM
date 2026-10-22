#!/bin/bash
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 最近 logcat(imgextract 相关) ==="
adb logcat -d 2>/dev/null | grep -iE "imgextract|AndroidRuntime|FATAL" | tail -20
echo ""
echo "=== 高分辨率截图 ==="
adb shell wm size 2>/dev/null | tr -d '\r'
adb shell screencap -p /data/local/tmp/hi.png
adb pull /data/local/tmp/hi.png $REPO_ROOT/app_hi.png >/dev/null 2>&1
ls -la $REPO_ROOT/app_hi.png