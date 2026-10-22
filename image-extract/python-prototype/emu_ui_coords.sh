#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== UI 控件坐标 ==="
adb shell uiautomator dump /data/local/tmp/ui5.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/ui5.xml 2>/dev/null | tr '>' '>\n' | grep -oE '<node[^>]*>' | grep -oE '(text="[^"]*"|class="android.widget.[A-Za-z]+"|bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]")' | paste - - - | grep -E 'EditText|Button|ScrollView|TextView' | head -12