#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 0. 回到 App 并清空日志 ==="
adb shell am start -n com.fj.imgextract/.MainActivity >/dev/null 2>&1; sleep 2
adb shell input keyevent KEYCODE_BACK; sleep 1

echo "=== 1. 填 URL ==="
adb shell input tap 160 105; sleep 1
adb shell input text "http://10.0.2.2:18081/mbr_test.img"; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1

echo "=== 2. 点解析 ==="
adb shell input tap 86 155; sleep 12

echo "=== 3. 点分区 1(NTFS) ==="
adb shell input tap 160 284; sleep 3

echo "=== 4. 点按路径提取 ==="
adb shell input tap 160 355; sleep 2

echo "=== 5. 输入 /BIG.BIN ==="
adb shell input tap 160 300; sleep 1
adb shell input text "/BIG.BIN"; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1

echo "=== 6. 点下载 ==="
adb shell input tap 253 356; sleep 10

echo "=== 7. 日志 ==="
adb shell uiautomator dump /data/local/tmp/uiH.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiH.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]*"' | sed 's/text="//;s/"$//' | grep -E '根目录|完成|错误|定位|BIG' | tail -8

echo "=== 8. 文件 ==="
adb shell "ls -la /data/data/com.fj.imgextract/files/extract/ 2>/dev/null" | tr -d '\r'