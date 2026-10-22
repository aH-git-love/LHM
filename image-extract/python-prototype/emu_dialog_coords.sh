#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 对话框条目坐标 ==="
adb shell uiautomator dump /data/local/tmp/ui9.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/ui9.xml 2>/dev/null | tr '>' '>\n' | grep -oE '<node[^>]*>' | grep -E 'text="\[[0-9]\]' | grep -oE '(text="[^"]*"|bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]")' | paste - - | head -6