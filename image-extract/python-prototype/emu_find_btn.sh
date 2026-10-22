#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
adb shell uiautomator dump /data/local/tmp/ui.xml >/dev/null 2>&1
echo "=== UI 层级中的可点击节点 ==="
adb shell cat /data/local/tmp/ui.xml 2>/dev/null | tr '>' '>\n' | grep -oE '<node[^>]*>' | grep -E 'clickable="true"' | grep -oE '(text="[^"]*"|resource-id="[^"]*"|bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]")' | paste - - - | head -10