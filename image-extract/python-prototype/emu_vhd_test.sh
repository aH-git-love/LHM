#!/bin/bash
# 测动态 VHD 容器: dynamic_vhd_test.img (13MB物理 / 100MB逻辑, FAT32+NTFS)
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
URL="http://10.0.2.2:18081/dynamic_vhd_test.img"

echo "=== 1. 强制重启 ==="
adb shell am force-stop com.fj.imgextract; sleep 2
adb shell am start -n com.fj.imgextract/.MainActivity >/dev/null 2>&1; sleep 4
adb shell uiautomator dump /data/local/tmp/uiN1.xml >/dev/null 2>&1
HAS_OK=$(adb shell cat /data/local/tmp/uiN1.xml 2>/dev/null | tr '>' '>\n' | grep -cE 'text="OK"')
if [ "$HAS_OK" -gt 0 ]; then adb shell input tap 260 398; sleep 1; fi
adb shell input keyevent KEYCODE_BACK; sleep 1

echo "=== 2. 清空旧 URL+填新 URL ==="
adb shell input tap 160 105; sleep 1
for i in 1 2 3 4; do adb shell input keyevent 67; sleep 0.2; done
adb shell input text "$URL"; sleep 2
adb shell input keyevent KEYCODE_BACK; sleep 2

echo "=== 3. 解析 ==="
adb shell input tap 86 155; sleep 15

echo "=== 4. 点分区 1(NTFS) ==="
# [1] NTFS 在 [16,260][304,308]
adb shell input tap 160 284; sleep 4

echo "=== 5. 点按路径提取 ==="
adb shell input tap 160 356; sleep 4

echo "=== 6. 输入 /HELLO.TXT ==="
adb shell input tap 160 303; sleep 1
adb shell input text "/HELLO.TXT"; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 2

echo "=== 7. 下载 ==="
adb shell input tap 253 356; sleep 15

echo "=== 8. 日志 ==="
adb shell uiautomator dump /data/local/tmp/uiN2.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiN2.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]*"' | sed 's/text="//;s/"$//' | grep -E 'VHD|定位|完成|错误|不存在|大小' | tail -6
echo "=== 9. 文件 ==="
adb shell "ls -lat /data/data/com.fj.imgextract/files/extract/ | head -3" 2>&1 | tr -d '\r'
adb shell "cat /data/data/com.fj.imgextract/files/extract/file1_HELLO.TXT 2>/dev/null" 2>&1 | tr -d '\r'