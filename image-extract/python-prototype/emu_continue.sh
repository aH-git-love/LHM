#!/bin/bash
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 点 CONTINUE (273,616) ==="
adb shell input tap 273 616
sleep 3

echo "=== 若还有弹窗(允许访问照片/媒体), 再点允许 ==="
adb shell uiautomator dump /data/local/tmp/ui2.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/ui2.xml 2>/dev/null | tr '>' '>\n' | grep -oE '<node[^>]*>' | grep -E 'clickable="true"' | grep -oE '(text="[^"]*"|bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]")' | paste - - | head -8

echo "=== 启动 MainActivity ==="
adb shell am start -n com.fj.imgextract/.MainActivity 2>&1 | tail -1
sleep 5

echo "=== 前台 Activity ==="
adb shell "dumpsys activity activities | grep -i mResumedActivity" | tr -d '\r' | head -1

echo "=== 截图 ==="
adb shell screencap -p /data/local/tmp/s5.png
adb pull /data/local/tmp/s5.png $REPO_ROOT/app_screen5.png >/dev/null 2>&1
ls -la $REPO_ROOT/app_screen5.png