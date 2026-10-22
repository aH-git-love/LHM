#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
URL="http://10.0.2.2:18081/dynamic_vhd_test.img"

echo "=== 启动(不 force-stop, 直接 am start 复用进程) ==="
adb shell am start -n com.fj.imgextract/.MainActivity >/dev/null 2>&1; sleep 3
# 处理弹窗(x2)
for i in 1 2 3; do
  adb shell uiautomator dump /data/local/tmp/uiO$i.xml >/dev/null 2>&1
  HAS_OK=$(adb shell cat /data/local/tmp/uiO$i.xml 2>/dev/null | tr '>' '>\n' | grep -cE 'text="OK"')
  if [ "$HAS_OK" -gt 0 ]; then adb shell input tap 260 398; sleep 1; fi
done
adb shell input keyevent KEYCODE_BACK; sleep 1

echo "=== 点 URL 框并替换 ==="
adb shell input tap 160 105; sleep 1
# 全选(Ctrl+A 对应 KEYCODE 29 组合不可靠, 用长按删除 10 次)
for i in $(seq 1 30); do adb shell input keyevent 67; sleep 0.1; done
adb shell input text "$URL"; sleep 2
adb shell input keyevent KEYCODE_BACK; sleep 2

echo "=== 解析(20s 等待) ==="
adb shell input tap 86 155; sleep 20

echo "=== 界面文本 ==="
adb shell uiautomator dump /data/local/tmp/uiO9.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiO9.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]+"' | sed 's/text="//;s/"$//' | head -10