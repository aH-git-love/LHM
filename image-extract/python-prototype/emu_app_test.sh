#!/bin/bash
# 通用 App 测试: 分区号 + 文件路径 参数化
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
PART="${1:-0}"
FILEPATH="${2:-/BIGFILE.BIN}"
echo "=== 测试: 分区 $PART 文件 $FILEPATH ==="
adb shell am start -n com.fj.imgextract/.MainActivity >/dev/null 2>&1; sleep 2
adb shell input keyevent KEYCODE_BACK; sleep 1

# 填 URL
adb shell input tap 160 105; sleep 1
adb shell input text "http://10.0.2.2:18081/mbr_test.img"; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1

# 解析
adb shell input tap 86 155; sleep 12

# 分区行 y = 212 + PART*48 (对话框条目)
Y=$((212 + PART * 48))
adb shell input tap 160 $Y; sleep 3

# 工具面板: 提取分区 / 按路径提取文件
adb shell input tap 160 355; sleep 2

# 输入路径
adb shell input tap 160 300; sleep 1
adb shell input text "$FILEPATH"; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1

# 下载
adb shell input tap 253 356; sleep 12

echo "=== 日志 ==="
adb shell uiautomator dump /data/local/tmp/uiK.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiK.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]*"' | sed 's/text="//;s/"$//' | grep -E '定位|完成|错误' | tail -4
echo "=== 提取文件 ==="
adb shell "ls -la /data/data/com.fj.imgextract/files/extract/" 2>&1 | tr -d '\r'