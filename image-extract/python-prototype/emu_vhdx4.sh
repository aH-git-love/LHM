#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 点按路径提取 (160,356) ==="
adb shell input tap 160 356; sleep 3
echo "=== 输入 /HELLO.TXT ==="
adb shell input tap 160 303; sleep 1
adb shell input text "/HELLO.TXT"; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1
echo "=== 下载 (253,356) ==="
adb shell input tap 253 356; sleep 12
echo "=== 日志 ==="
adb shell uiautomator dump /data/local/tmp/uiK7.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiK7.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]*"' | sed 's/text="//;s/"$//' | grep -E '定位|完成|错误|不存在' | tail -3
echo "=== 文件 ==="
adb shell "ls -lat /data/data/com.fj.imgextract/files/extract/ | head -3" 2>&1 | tr -d '\r'
adb shell "cat /data/data/com.fj.imgextract/files/extract/file0_HELLO.TXT" 2>&1 | tr -d '\r'