#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 试提取 /HELLO.TXT (根目录已知文件) ==="
adb shell am start -n com.fj.imgextract/.MainActivity >/dev/null 2>&1; sleep 2
adb shell input keyevent KEYCODE_BACK; sleep 1
adb shell input tap 160 105; sleep 1
adb shell input text "http://10.0.2.2:18081/mbr_test.img"; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1
adb shell input tap 86 155; sleep 12
adb shell input tap 160 284; sleep 3
adb shell input tap 160 355; sleep 2
adb shell input tap 160 300; sleep 1
adb shell input text "/HELLO.TXT"; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1
adb shell input tap 253 356; sleep 10
echo "=== 日志 ==="
adb shell uiautomator dump /data/local/tmp/uiF.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiF.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]*"' | sed 's/text="//;s/"$//' | grep -E 'HELLO|完成|错误|定位' | tail -5
echo "=== 文件 ==="
adb shell "ls -la /data/data/com.fj.imgextract/files/extract/ 2>/dev/null" | tr -d '\r'