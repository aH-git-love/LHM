#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 点分区 3 [3] Linux (160,380) ==="
adb shell input tap 160 380; sleep 3
adb shell uiautomator dump /data/local/tmp/uiZ.xml >/dev/null 2>&1
echo "--- 当前面板 ---"
adb shell cat /data/local/tmp/uiZ.xml 2>/dev/null | tr '>' '>\n' | grep -oE '<node[^>]*>' | grep -oE 'text="[^"]+"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' | head -6

echo "=== 点 [按路径提取文件(ext4)] (160,404) ==="
adb shell input tap 160 404; sleep 3
adb shell uiautomator dump /data/local/tmp/uiAA.xml >/dev/null 2>&1
echo "--- 当前面板 ---"
adb shell cat /data/local/tmp/uiAA.xml 2>/dev/null | tr '>' '>\n' | grep -oE '<node[^>]*>' | grep -oE 'text="[^"]+"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' | head -8