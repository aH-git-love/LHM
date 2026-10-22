#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 完整 dump(可能 selectable text 需加参数) ==="
adb shell uiautomator dump --compressed /data/local/tmp/full.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/full.xml 2>/dev/null | tr '>' '>\n' | grep -oE '<node[^>]*>' | sed 's/<node //;s/\/>$//' | grep -E 'class=' | head -20
echo "=== 全部带文本节点 ==="
adb shell cat /data/local/tmp/full.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]*"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' | head -15