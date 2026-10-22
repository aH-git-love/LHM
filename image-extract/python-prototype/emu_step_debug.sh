#!/bin/bash
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 强制重启 App ==="
adb shell am force-stop com.fj.imgextract; sleep 1
adb shell am start -n com.fj.imgextract/.MainActivity >/dev/null 2>&1; sleep 3
adb shell input keyevent KEYCODE_BACK; sleep 1
adb shell screencap -p /data/local/tmp/s_a.png
adb pull /data/local/tmp/s_a.png $REPO_ROOT/step_a.png >/dev/null 2>&1
echo "a: 初始界面截图"

echo "=== 填 URL ==="
adb shell input tap 160 105; sleep 1
adb shell input text "http://10.0.2.2:18081/mbr_test.img"; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1
adb shell screencap -p /data/local/tmp/s_b.png
adb pull /data/local/tmp/s_b.png $REPO_ROOT/step_b.png >/dev/null 2>&1
echo "b: 填完 URL 截图"

echo "=== 点解析 ==="
adb shell input tap 86 155; sleep 12
adb shell screencap -p /data/local/tmp/s_c.png
adb pull /data/local/tmp/s_c.png $REPO_ROOT/step_c.png >/dev/null 2>&1
echo "c: 解析后截图"