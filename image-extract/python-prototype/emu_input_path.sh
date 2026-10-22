#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 1. 点 [按路径提取文件(NTFS)] ==="
adb shell input tap 160 355
sleep 2
echo "=== 2. dump 路径输入框 ==="
adb shell uiautomator dump /data/local/tmp/uiB.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiB.xml 2>/dev/null | tr '>' '>\n' | grep -oE '<node[^>]*>' | grep -E 'EditText' | grep -oE 'bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' | head -2
echo "=== 3. 输入 /BIG.BIN ==="
adb shell input tap 160 330
sleep 1
adb shell input text "/BIG.BIN"
sleep 1
echo "=== 4. dump 确认 + 找下载按钮 ==="
adb shell uiautomator dump /data/local/tmp/uiC.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiC.xml 2>/dev/null | tr '>' '>\n' | grep -oE '<node[^>]*>' | grep -E 'button|BUTTON' | grep -oE '(text="[^"]*"|bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]")' | paste - - | head -6