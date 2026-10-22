#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 完整日志 ==="
adb shell uiautomator dump /data/local/tmp/uiS1.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiS1.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]*"' | sed 's/text="//;s/"$//' | grep -E 'VHD|大小|分区表' | head -5

echo "=== 点分区 0 (160,236) ==="
adb shell input tap 160 236; sleep 3
echo "=== 点按路径提取 (160,356) ==="
adb shell input tap 160 356; sleep 3
echo "=== 输入 /BIGFILE.BIN ==="
adb shell input tap 160 303; sleep 1
adb shell input text "/BIGFILE.BIN"; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 2
echo "=== 下载 (253,356) ==="
adb shell input tap 253 356; sleep 15
echo "=== 文件 ==="
adb shell "ls -lat /data/data/com.fj.imgextract/files/extract/ | head -3" 2>&1 | tr -d '\r'
adb shell "md5sum /data/data/com.fj.imgextract/files/extract/file0_BIGFILE.BIN" 2>&1 | tr -d '\r'
echo "期望: fc3aeea351cedc3c1c4646cfde94d24a"