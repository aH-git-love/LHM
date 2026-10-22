#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 点 [按路径提取文件(ext4)] (160,356) ==="
adb shell input tap 160 356; sleep 3
adb shell uiautomator dump /data/local/tmp/uiBB.xml >/dev/null 2>&1
echo "--- 当前面板(找 EditText 和按钮) ---"
adb shell cat /data/local/tmp/uiBB.xml 2>/dev/null | tr '>' '>\n' | grep -oE '<node[^>]*>' | grep -oE '(text="[^"]*"|class="android.widget.[A-Za-z]+"|bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]")' | paste - - - | grep -E 'EditText|Button' | head -5