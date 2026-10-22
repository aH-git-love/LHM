#!/bin/bash
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 1. 点 [下载] 按钮 ==="
adb shell input tap 253 356
sleep 12
echo "=== 2. 截图看结果 ==="
adb shell screencap -p /data/local/tmp/r1.png
adb pull /data/local/tmp/r1.png $REPO_ROOT/app_file_result.png >/dev/null 2>&1
echo "=== 3. dump 日志文本 ==="
adb shell uiautomator dump /data/local/tmp/uiD.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiD.xml 2>/dev/null | tr '>' '>\n' | grep -oE '<node[^>]*>' | grep -oE 'text="[^"]*"' | sed 's/text="//;s/"$//' | grep -v '^$' | tail -10
echo "=== 4. 检查文件是否落地 ==="
adb shell "ls -la /data/user/0/com.fj.imgextract/files/extract/ 2>/dev/null || ls -la /data/data/com.fj.imgextract/files/extract/ 2>/dev/null" | tr -d '\r'
echo "=== 5. 检查分享面板(ACTION_SEND) ==="
adb shell "dumpsys activity activities | grep -i mResumedActivity" | tr -d '\r' | head -1