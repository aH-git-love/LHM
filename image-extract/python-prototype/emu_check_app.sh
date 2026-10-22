#!/bin/bash
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
export PYTHONIOENCODING=utf-8
echo "=== 1. 模拟器截图(看 App 界面) ==="
adb shell screencap -p /data/local/tmp/s1.png
adb pull /data/local/tmp/s1.png $REPO_ROOT/app_screen.png >/dev/null 2>&1
ls -la $REPO_ROOT/app_screen.png

echo ""
echo "=== 2. 检查进程(首次权限弹窗可能覆盖) ==="
adb shell "ps -A | grep fj.imgextract" | tr -d '\r'

echo ""
echo "=== 3. 检查是否崩溃(FATAL) ==="
adb logcat -d 2>/dev/null | grep -E "FATAL EXCEPTION|Process: com.fj.imgextract" | tail -6

echo ""
echo "=== 4. 若有权限弹窗, 自动点允许 ==="
adb shell "dumpsys window windows 2>/dev/null | grep -E 'mCurrentFocus|mFocusedApp'" | head -2
# 点击"允许"(模拟器弹窗按钮一般在右侧)
adb shell input keyevent KEYCODE_TAB 2>/dev/null
adb shell input keyevent KEYCODE_ENTER 2>/dev/null
sleep 2
adb shell "dumpsys activity activities | grep -i mResumedActivity" | tr -d '\r' | head -2

echo ""
echo "=== 5. 再次截图确认 ==="
adb shell screencap -p /data/local/tmp/s2.png
adb pull /data/local/tmp/s2.png $REPO_ROOT/app_screen2.png >/dev/null 2>&1
ls -la $REPO_ROOT/app_screen2.png