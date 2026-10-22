#!/bin/bash
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 1. 关闭键盘 ==="
adb shell input keyevent KEYCODE_BACK
sleep 1

echo "=== 2. 看界面 ==="
adb shell screencap -p /data/local/tmp/n1.png
adb pull /data/local/tmp/n1.png $REPO_ROOT/app_nokey.png >/dev/null 2>&1

echo "=== 3. 用 App 自己的 UI 点 [解析直链](按钮 bounds [12,108][12,119] 中心约 x=66,y=114) ==="
adb shell input tap 66 114
sleep 10

echo "=== 4. 截图看日志 ==="
adb shell screencap -p /data/local/tmp/n2.png
adb pull /data/local/tmp/n2.png $REPO_ROOT/app_parsed.png >/dev/null 2>&1
ls -la $REPO_ROOT/app_parsed.png $REPO_ROOT/app_nokey.png