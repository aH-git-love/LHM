#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 返回主界面 ==="
adb shell input keyevent KEYCODE_BACK; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1
echo "=== 日志确认 ==="
adb shell uiautomator dump /data/local/tmp/uiM.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiM.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]*"' | sed 's/text="//;s/"$//' | grep -E '定位|完成|错误' | tail -3
echo "=== extract 目录(root 权限) ==="
adb shell "ls -la /data/data/com.fj.imgextract/files/extract/" 2>&1 | tr -d '\r'
echo "=== 所有文件 md5 ==="
adb shell "for f in /data/data/com.fj.imgextract/files/extract/*; do md5sum \$f; done" 2>&1 | tr -d '\r'