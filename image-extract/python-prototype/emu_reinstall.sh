#!/bin/bash
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 1. 重装 APK ==="
adb install -r $REPO_ROOT/ImgExtract.apk 2>&1 | tail -1
echo "=== 2. 启动 App ==="
adb shell am start -n com.fj.imgextract/.MainActivity 2>&1 | tail -1
sleep 4
echo "=== 3. 关闭可能键盘/弹窗 ==="
adb shell input keyevent KEYCODE_BACK
sleep 1
echo "=== 4. 截图看布局 ==="
adb shell screencap -p /data/local/tmp/l1.png
adb pull /data/local/tmp/l1.png $REPO_ROOT/app_layout.png >/dev/null 2>&1
ls -la $REPO_ROOT/app_layout.png