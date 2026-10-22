#!/bin/bash
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
adb shell screencap -p /data/local/tmp/s_d.png
adb pull /data/local/tmp/s_d.png $REPO_ROOT/step_d.png >/dev/null 2>&1
echo "=== 前台 ==="
adb shell "dumpsys activity activities | grep -i mResumedActivity" | tr -d '\r' | head -1
echo "=== 全部文本 ==="
adb shell uiautomator dump /data/local/tmp/uiGG.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiGG.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]+"' | sed 's/text="//;s/"$//' | tail -12