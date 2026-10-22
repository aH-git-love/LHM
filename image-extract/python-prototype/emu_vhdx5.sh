#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== VHDX 内 FAT32: /BIGFILE.BIN (300000B) ==="
# 当前在分享面板, 返回
adb shell input keyevent KEYCODE_BACK; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1
# 回到 App, 重新解析(URL 还在)
adb shell am start -n com.fj.imgextract/.MainActivity >/dev/null 2>&1; sleep 2
adb shell input keyevent KEYCODE_BACK; sleep 1
adb shell input tap 86 155; sleep 12

echo "=== 点分区 0 (160,236) ==="
adb shell input tap 160 236; sleep 3
echo "=== 点按路径提取 (160,356) ==="
adb shell input tap 160 356; sleep 3
echo "=== 输入 /BIGFILE.BIN ==="
adb shell input tap 160 303; sleep 1
adb shell input text "/BIGFILE.BIN"; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1
echo "=== 下载 (253,356) ==="
adb shell input tap 253 356; sleep 12
echo "=== 日志 ==="
adb shell uiautomator dump /data/local/tmp/uiK8.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiK8.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]*"' | sed 's/text="//;s/"$//' | grep -E '定位|完成|错误|不存在' | tail -3
echo "=== 文件+md5 ==="
adb shell "ls -la /data/data/com.fj.imgextract/files/extract/ | grep file0" 2>&1 | tr -d '\r'
adb shell "md5sum /data/data/com.fj.imgextract/files/extract/file0_BIGFILE.BIN" 2>&1 | tr -d '\r'
echo "期望: fc3aeea351cedc3c1c4646cfde94d24a"