#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
adb shell am start -n com.fj.imgextract/.MainActivity >/dev/null 2>&1; sleep 3
echo "=== 日志 ==="
adb shell uiautomator dump /data/local/tmp/uiN.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiN.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]*"' | sed 's/text="//;s/"$//' | grep -E '定位|完成|错误|HELLO' | tail -4
echo "=== extract 目录 ==="
adb shell "ls -la /data/data/com.fj.imgextract/files/extract/" 2>&1 | tr -d '\r'