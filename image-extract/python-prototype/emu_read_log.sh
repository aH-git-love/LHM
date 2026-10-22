#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== UI 全部文本 ==="
adb shell uiautomator dump /data/local/tmp/ui4.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/ui4.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]+"' | sed 's/text="//;s/"$//' | head -30