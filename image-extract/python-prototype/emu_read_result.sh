#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 日志区文本 ==="
adb shell uiautomator dump /data/local/tmp/ui7.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/ui7.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'class="android.widget.TextView"[^>]*' | grep -oE 'text="[^"]*"' | sed 's/text="//;s/"$//' | grep -v '^$' | head -20