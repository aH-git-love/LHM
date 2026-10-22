#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 前台 ==="
adb shell "dumpsys activity activities | grep -i mResumedActivity" | tr -d '\r' | head -1
echo "=== 全量文本 ==="
adb shell uiautomator dump /data/local/tmp/uiI.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiI.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]+"' | sed 's/text="//;s/"$//' | head -25
echo "=== extract 目录 ==="
adb shell "ls -la /data/data/com.fj.imgextract/files/extract/ 2>/dev/null" | tr -d '\r'