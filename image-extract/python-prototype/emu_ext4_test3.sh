#!/bin/bash
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 关掉系统警告弹窗 ==="
adb shell uiautomator dump /data/local/tmp/uiV.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiV.xml 2>/dev/null | tr '>' '>\n' | grep -oE '<node[^>]*>' | grep -F 'text="OK"' | grep -oE 'bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' | head -1
adb shell input tap 253 356 2>/dev/null
sleep 2
echo "=== 前台 ==="
adb shell "dumpsys activity activities | grep -i mResumedActivity" | tr -d '\r' | head -1
echo "=== 重测 ext4 /HELLO.TXT ==="
bash $REPO_ROOT/emu_app_test2.sh 3 /HELLO.TXT 2>&1 | tail -16