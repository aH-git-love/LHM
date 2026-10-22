#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
URL="http://10.0.2.2:18081/dynamic_vhd_test.img"
echo "=== 1. 强制重启 ==="
adb shell am force-stop com.fj.imgextract; sleep 2
adb shell am start -n com.fj.imgextract/.MainActivity >/dev/null 2>&1; sleep 4
for i in 1 2 3; do
  adb shell uiautomator dump /data/local/tmp/uiQ$i.xml >/dev/null 2>&1
  HAS_OK=$(adb shell cat /data/local/tmp/uiQ$i.xml 2>/dev/null | tr '>' '>\n' | grep -cE 'text="OK"')
  if [ "$HAS_OK" -gt 0 ]; then adb shell input tap 260 398; sleep 1; fi
done
adb shell input keyevent KEYCODE_BACK; sleep 1

echo "=== 2. 填 URL ==="
adb shell input tap 160 105; sleep 2
adb shell input text "$URL"; sleep 2
adb shell input keyevent KEYCODE_BACK; sleep 2

echo "=== 3. 解析 ==="
adb shell input tap 86 155; sleep 20
echo "=== 4. 结果文本 ==="
adb shell uiautomator dump /data/local/tmp/uiQ9.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiQ9.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]+"' | sed 's/text="//;s/"$//' | grep -E 'VHD|大小|分区表|未识别|\[0\]' | head -8