#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 回 App 看日志 ==="
adb shell input keyevent KEYCODE_BACK; sleep 1
adb shell am start -n com.fj.imgextract/.MainActivity >/dev/null 2>&1; sleep 3
adb shell uiautomator dump /data/local/tmp/uiEE.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiEE.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]*"' | sed 's/text="//;s/"$//' | tail -8