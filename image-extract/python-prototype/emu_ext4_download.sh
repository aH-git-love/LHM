#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 输入 /HELLO.TXT ==="
adb shell input tap 160 303; sleep 1
adb shell input text "/HELLO.TXT"; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1
echo "=== 点下载 (253,356) ==="
adb shell input tap 253 356; sleep 12
echo "=== 日志 ==="
adb shell uiautomator dump /data/local/tmp/uiCC.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiCC.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]*"' | sed 's/text="//;s/"$//' | grep -E '定位|完成|错误|不存在' | tail -4
echo "=== extract 目录 ==="
adb shell "ls -la /data/data/com.fj.imgextract/files/extract/" 2>&1 | tr -d '\r'