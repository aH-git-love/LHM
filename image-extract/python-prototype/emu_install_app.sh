#!/bin/bash
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
export PYTHONIOENCODING=utf-8
APK=$REPO_ROOT/ImgExtract.apk
echo "=== APK 信息 ==="
ls -la $APK
echo ""
echo "=== 确保模拟器运行 ==="
adb get-state 2>/dev/null || { echo "模拟器离线, 拉起..."; bash $REPO_ROOT/emu_start_mobile.sh || true; sleep 25; }
echo ""
echo "=== 启动 WSL Range 服务器(供模拟器访问) ==="
cd .
pkill -f test_range_server.py 2>/dev/null; sleep 1
cp $REPO_ROOT/test_range_server.py .
setsid nohup python3 test_range_server.py 18081 --bind 0.0.0.0 >server-app.log 2>&1 &
sleep 2
curl -s -o /dev/null -w "server: %{http_code}\n" -H "Range: bytes=0-0" http://127.0.0.1:18081/mbr_test.img

echo ""
echo "=== 安装 APK ==="
adb install -r $APK 2>&1 | tail -3

echo ""
echo "=== 启动 App(monkey 拉起, 无需 UI 交互) ==="
adb shell monkey -p com.fj.imgextract -c android.intent.category.LAUNCHER 1 2>&1 | tail -2
sleep 4

echo ""
echo "=== 检查 App 是否存活 ==="
adb shell "ps -A | grep fj.imgextract" | tr -d '\r'
echo ""
echo "=== 抓 App 日志(验证无崩溃) ==="
adb logcat -d -t 300 2>/dev/null | grep -iE "imgextract|FATAL|AndroidRuntime" | tail -12
echo ""
echo "=== 当前 Activity ==="
adb shell "dumpsys activity activities | grep -i mResumedActivity" 2>/dev/null | tr -d '\r' | head -2