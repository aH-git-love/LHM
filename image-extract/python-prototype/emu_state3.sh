#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 返回主界面 ==="
adb shell input keyevent KEYCODE_BACK; sleep 2
adb shell input keyevent KEYCODE_BACK; sleep 1
echo "=== 全量文本 ==="
adb shell uiautomator dump /data/local/tmp/uiJ.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiJ.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]+"' | sed 's/text="//;s/"$//' | head -30
echo "=== extract 目录 ==="
adb shell "ls -la /data/data/com.fj.imgextract/files/extract/ 2>/dev/null" | tr -d '\r'
echo "=== 文件内容验证 ==="
adb shell "md5sum /data/data/com.fj.imgextract/files/extract/* 2>/dev/null" | tr -d '\r'