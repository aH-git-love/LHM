#!/bin/bash
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 1. 点击权限弹窗按钮(找坐标) ==="
# ReviewPermissionsActivity 的按钮: 用 uiautomator dump 定位
adb shell uiautomator dump /data/local/tmp/ui.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/ui.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]*"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' | grep -iE '允许|allow|while|仅' | head -5

echo "=== 2. 直接点屏幕右侧按钮(允许) ==="
# 320x640 屏幕, "仅在使用该应用时允许" 一般在中间偏下
adb shell input tap 250 380
sleep 2

echo "=== 3. 直接 am start 启动 MainActivity(绕过 monkey) ==="
adb shell am start -n com.fj.imgextract/.MainActivity 2>&1 | tail -2
sleep 5

echo "=== 4. 当前前台 Activity ==="
adb shell "dumpsys activity activities | grep -i mResumedActivity" | tr -d '\r' | head -2

echo "=== 5. 进程存活? ==="
adb shell "ps -A | grep fj.imgextract" | tr -d '\r'

echo "=== 6. 截图 ==="
adb shell screencap -p /data/local/tmp/s3.png
adb pull /data/local/tmp/s3.png $REPO_ROOT/app_screen3.png >/dev/null 2>&1
ls -la $REPO_ROOT/app_screen3.png