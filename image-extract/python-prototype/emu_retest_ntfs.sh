#!/bin/bash
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 1. 重装 ==="
adb install -r $REPO_ROOT/ImgExtract.apk 2>&1 | tail -1
adb shell am start -n com.fj.imgextract/.MainActivity 2>&1 | tail -1
sleep 3
adb shell input keyevent KEYCODE_BACK; sleep 1

echo "=== 2. 填 URL ==="
adb shell input tap 160 105; sleep 1
adb shell input text "http://10.0.2.2:18081/mbr_test.img"; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1

echo "=== 3. 点解析 ==="
adb shell input tap 86 155; sleep 12

echo "=== 4. 点分区 1(NTFS) ==="
adb shell input tap 160 284; sleep 3

echo "=== 5. 点按路径提取 ==="
adb shell input tap 160 355; sleep 2

echo "=== 6. 输入 /BIG.BIN ==="
adb shell input tap 160 300; sleep 1
adb shell input text "/BIG.BIN"; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1

echo "=== 7. 点下载 ==="
adb shell input tap 253 356; sleep 15

echo "=== 8. 读日志 ==="
adb shell uiautomator dump /data/local/tmp/uiE.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiE.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]*"' | sed 's/text="//;s/"$//' | grep -E 'BIG|完成|错误|定位|Share' | tail -6

echo "=== 9. 文件落地检查 ==="
adb shell "ls -la /data/data/com.fj.imgextract/files/extract/ 2>/dev/null" | tr -d '\r'