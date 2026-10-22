#!/bin/bash
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 1. 点 URL 输入框 ==="
adb shell input tap 160 105
sleep 1
echo "=== 2. 清空并输入 URL(逐字符, 避免 input text 特殊字符问题) ==="
adb shell input keyevent --longpress KEYCODE_DEL 2>/dev/null
adb shell input keyevent KEYCODE_MOVE_END 2>/dev/null
# 先全选删除
adb shell input keyevent --longpress 67 2>/dev/null
sleep 1
adb shell input text "http://10.0.2.2:18081/mbr_test.img"
sleep 1
echo "=== 3. 隐藏键盘 ==="
adb shell input keyevent KEYCODE_BACK
sleep 1
echo "=== 4. dump 确认输入 ==="
adb shell uiautomator dump /data/local/tmp/ui6.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/ui6.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'class="android.widget.EditText"[^>]*text="[^"]*"' | head -1

echo "=== 5. 点 [解析直链] 按钮(左半区中心 ~(86,155)) ==="
adb shell input tap 86 155
sleep 12

echo "=== 6. 截图看日志 ==="
adb shell screencap -p /data/local/tmp/p1.png
adb pull /data/local/tmp/p1.png $REPO_ROOT/app_result1.png >/dev/null 2>&1
ls -la $REPO_ROOT/app_result1.png