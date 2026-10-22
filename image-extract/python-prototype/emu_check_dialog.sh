#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 1. 当前前台窗口 ==="
adb shell "dumpsys window windows 2>/dev/null | grep -E 'mCurrentFocus|mFocusedApp'" | head -3
echo "=== 2. 是否有对话框窗口 ==="
adb shell "dumpsys window windows 2>/dev/null | grep -iE 'dialog|AlertDialog'" | head -3
echo "=== 3. dump UI(对话框可见节点) ==="
adb shell uiautomator dump /data/local/tmp/ui8.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/ui8.xml 2>/dev/null | tr '>' '>\n' | grep -oE '<node[^>]*>' | grep -oE 'text="[^"]*"' | sed 's/text="//;s/"$//' | grep -v '^$' | head -20