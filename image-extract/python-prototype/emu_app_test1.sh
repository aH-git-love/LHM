#!/bin/bash
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
URL="http://10.0.2.2:18081/mbr_test.img"
echo "=== 1. 确认服务器可达 ==="
adb shell "printf 'GET /mbr_test.img HTTP/1.1\r\nHost: 10.0.2.2:18081\r\nRange: bytes=0-0\r\nConnection: close\r\n\r\n' | nc -w 10 10.0.2.2 18081" 2>&1 | head -1

echo "=== 2. 点击 URL 输入框(约 y=105) ==="
adb shell input tap 160 105
sleep 1

echo "=== 3. 输入 URL(空格用%s, 特殊字符转义) ==="
ENCODED="http:%s//10.0.2.2:18081/mbr_test.img"
adb shell input text "$ENCODED"
sleep 1

echo "=== 4. 点击 [解析直链] 按钮 ==="
adb shell uiautomator dump /data/local/tmp/ui3.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/ui3.xml 2>/dev/null | tr '>' '>\n' | grep -oE '<node[^>]*>' | grep 'text="解析直链"' | grep -oE 'bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"'
adb shell input tap 105 160
sleep 8

echo "=== 5. 截图(看日志输出) ==="
adb shell screencap -p /data/local/tmp/s6.png
adb pull /data/local/tmp/s6.png $REPO_ROOT/app_test1_list.png >/dev/null 2>&1
ls -la $REPO_ROOT/app_test1_list.png