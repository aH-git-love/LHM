#!/bin/bash
# 简化稳流: 每步确认后再点
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
URL="http://10.0.2.2:18081/dynamic_vhdx_test.img"
PART=0
FILEPATH="/HELLO.TXT"

echo "=== 启动 App ==="
adb shell am force-stop com.fj.imgextract; sleep 2
adb shell am start -n com.fj.imgextract/.MainActivity >/dev/null 2>&1; sleep 4

echo "=== 处理可能的弹窗 ==="
for i in 1 2 3; do
  adb shell uiautomator dump /data/local/tmp/uiK$i.xml >/dev/null 2>&1
  HAS_OK=$(adb shell cat /data/local/tmp/uiK$i.xml 2>/dev/null | tr '>' '>\n' | grep -cE 'text="OK"')
  if [ "$HAS_OK" -gt 0 ]; then
    adb shell input tap 260 398; sleep 1
  fi
done
adb shell input keyevent KEYCODE_BACK; sleep 1

echo "=== 填 URL ==="
adb shell input tap 160 105; sleep 2
adb shell input text "$URL"; sleep 2
adb shell input keyevent KEYCODE_BACK; sleep 2

echo "=== 解析 ==="
adb shell input tap 86 155
echo "等待解析(15s)..."
sleep 15

echo "=== 当前界面 ==="
adb shell uiautomator dump /data/local/tmp/uiK4.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiK4.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]+"' | sed 's/text="//;s/"$//' | head -12