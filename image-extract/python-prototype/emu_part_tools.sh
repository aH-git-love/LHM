#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 1. 点分区 1(NTFS) ==="
adb shell input tap 160 284
sleep 3
echo "=== 2. dump 操作面板 ==="
adb shell uiautomator dump /data/local/tmp/uiA.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiA.xml 2>/dev/null | tr '>' '>\n' | grep -oE '<node[^>]*>' | grep -oE 'text="[^"]*"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' | sed 's/text=//;s/ bounds=/ /;s/"//g' | grep -E 'BA|分区|提取|路径|取消' | head -8