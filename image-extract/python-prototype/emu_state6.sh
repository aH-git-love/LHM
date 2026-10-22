#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 前台 ==="
adb shell "dumpsys activity activities | grep -i mResumedActivity" | tr -d '\r' | head -1
echo "=== 文本 ==="
adb shell uiautomator dump /data/local/tmp/uiJ5.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiJ5.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]+"' | sed 's/text="//;s/"$//' | tail -14