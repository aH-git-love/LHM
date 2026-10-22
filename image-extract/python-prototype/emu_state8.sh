#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 界面文本 ==="
adb shell uiautomator dump /data/local/tmp/uiP1.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiP1.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]+"' | sed 's/text="//;s/"$//' | tail -16