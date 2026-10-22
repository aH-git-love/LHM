#!/bin/bash
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 1. 授予权限 ==="
adb shell pm grant com.fj.imgextract android.permission.READ_EXTERNAL_STORAGE 2>&1 | head -1
adb shell pm grant com.fj.imgextract android.permission.WRITE_EXTERNAL_STORAGE 2>&1 | head -1
adb shell pm grant com.fj.imgextract android.permission.ACCESS_NETWORK_STATE 2>&1 | head -1

echo "=== 2. 关闭权限确认页(按返回) ==="
adb shell input keyevent KEYCODE_BACK
sleep 2

echo "=== 3. 启动 MainActivity ==="
adb shell am start -n com.fj.imgextract/.MainActivity 2>&1 | tail -1
sleep 4

echo "=== 4. 前台 Activity ==="
adb shell "dumpsys activity activities | grep -i mResumedActivity" | tr -d '\r' | head -1

echo "=== 5. 截图 ==="
adb shell screencap -p /data/local/tmp/s4.png
adb pull /data/local/tmp/s4.png $REPO_ROOT/app_screen4.png >/dev/null 2>&1
ls -la $REPO_ROOT/app_screen4.png