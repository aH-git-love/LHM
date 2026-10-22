#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 返回主界面 ==="
adb shell input keyevent KEYCODE_BACK; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1
echo "=== 确认日志 ==="
adb shell uiautomator dump /data/local/tmp/uiT2.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiT2.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]*"' | sed 's/text="//;s/"$//' | grep -E 'VHD|定位|完成|错误' | tail -6
echo "=== 文件+md5 ==="
adb shell "ls -lat /data/data/com.fj.imgextract/files/extract/ | head -3" 2>&1 | tr -d '\r'
adb shell "md5sum /data/data/com.fj.imgextract/files/extract/file0_BIGFILE.BIN" 2>&1 | tr -d '\r'
echo "期望: fc3aeea351cedc3c1c4646cfde94d24a"