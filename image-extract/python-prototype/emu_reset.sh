#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 当前前台 ==="
adb shell "dumpsys activity activities | grep -i mResumedActivity" | tr -d '\r' | head -1
echo "=== 回退到 App 主界面(可能多个分享面板) ==="
adb shell input keyevent KEYCODE_BACK; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1
adb shell am start -n com.fj.imgextract/.MainActivity >/dev/null 2>&1; sleep 3
echo "=== 前台 ==="
adb shell "dumpsys activity activities | grep -i mResumedActivity" | tr -d '\r' | head -1
echo "=== 日志 ==="
adb shell uiautomator dump /data/local/tmp/uiU.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiU.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]+"' | sed 's/text="//;s/"$//' | tail -8