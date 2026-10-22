#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 完整日志(含容器检测) ==="
adb shell uiautomator dump /data/local/tmp/uiK5.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiK5.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]*"' | sed 's/text="//;s/"$//' | grep -E 'VHD|容器|大小|Range|分区表' | head -6

echo "=== 点分区 0 (160,236) ==="
adb shell input tap 160 236; sleep 3
adb shell uiautomator dump /data/local/tmp/uiK6.xml >/dev/null 2>&1
echo "--- 工具面板 ---"
adb shell cat /data/local/tmp/uiK6.xml 2>/dev/null | tr '>' '>\n' | grep -oE '<node[^>]*>' | grep -oE 'text="[^"]+"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' | head -4