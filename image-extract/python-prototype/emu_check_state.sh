#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 前台 ==="
adb shell "dumpsys activity activities | grep -i mResumedActivity" | tr -d '\r' | head -1
echo "=== 日志文本(直接 dump) ==="
adb shell uiautomator dump /data/local/tmp/uiG.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiG.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]+"' | sed 's/text="//;s/"$//' | grep -vE '^直链提取$|^http|^解析直链$|^清空日志$' | head -10
echo "=== 文件 ==="
adb shell "ls -la /data/data/com.fj.imgextract/files/extract/ 2>/dev/null" | tr -d '\r'