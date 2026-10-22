#!/bin/bash
# 稳流: VHDX 完整流程
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
URL="http://10.0.2.2:18081/dynamic_vhdx_test.img"

echo "=== 1. 强制重启 ==="
adb shell am force-stop com.fj.imgextract; sleep 2
adb shell am start -n com.fj.imgextract/.MainActivity >/dev/null 2>&1; sleep 4
adb shell uiautomator dump /data/local/tmp/uiL1.xml >/dev/null 2>&1
HAS_OK=$(adb shell cat /data/local/tmp/uiL1.xml 2>/dev/null | tr '>' '>\n' | grep -cE 'text="OK"')
if [ "$HAS_OK" -gt 0 ]; then adb shell input tap 260 398; sleep 1; fi
adb shell input keyevent KEYCODE_BACK; sleep 1

echo "=== 2. 填 URL ==="
adb shell input tap 160 105; sleep 2
adb shell input text "$URL"; sleep 2
adb shell input keyevent KEYCODE_BACK; sleep 2

echo "=== 3. 解析 ==="
adb shell input tap 86 155; sleep 15

echo "=== 4. 点分区 0 ==="
# [0] FAT32-LBA 在 [16,212][304,260]
adb shell input tap 160 236; sleep 4

echo "=== 5. 点按路径提取 ==="
# [16,332][304,380]
adb shell input tap 160 356; sleep 4

echo "=== 6. 输入路径 ==="
adb shell input tap 160 303; sleep 1
adb shell input text "/BIGFILE.BIN"; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 2

echo "=== 7. 下载 ==="
adb shell input tap 253 356; sleep 15

echo "=== 8. 日志 ==="
adb shell uiautomator dump /data/local/tmp/uiL2.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiL2.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]*"' | sed 's/text="//;s/"$//' | grep -E '容器|定位|完成|错误|不存在' | tail -5

echo "=== 9. 新文件(时间戳) ==="
adb shell "ls -lat /data/data/com.fj.imgextract/files/extract/ | head -3" 2>&1 | tr -d '\r'