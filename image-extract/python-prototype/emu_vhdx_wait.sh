#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 等待完成(再等 20s) ==="
sleep 20
adb shell uiautomator dump /data/local/tmp/uiM2.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiM2.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]*"' | sed 's/text="//;s/"$//' | grep -E '定位|完成|错误|不存在|进行' | tail -5
echo "=== 文件 ==="
adb shell "ls -lat /data/data/com.fj.imgextract/files/extract/ | head -3" 2>&1 | tr -d '\r'