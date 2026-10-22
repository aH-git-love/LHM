#!/bin/bash
# 通用容器测试: URL + 分区号 + 文件路径
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
URL="${1:-http://10.0.2.2:18081/dynamic_vhdx_test.img}"
PART="${2:-0}"
FILEPATH="${3:-/HELLO.TXT}"
echo "=== 容器测试: $URL 分区$PART $FILEPATH ==="
adb shell am force-stop com.fj.imgextract; sleep 1
adb shell am start -n com.fj.imgextract/.MainActivity >/dev/null 2>&1; sleep 3

# 关弹窗
adb shell uiautomator dump /data/local/tmp/uiJ1.xml >/dev/null 2>&1
OKB=$(adb shell cat /data/local/tmp/uiJ1.xml 2>/dev/null | tr '>' '>\n' | grep -oE '<node[^>]*>' | grep -F 'text="OK"' | grep -oE 'bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' | head -1)
if [ -n "$OKB" ]; then
  X1=$(echo "$OKB" | sed -E 's/\[([0-9]+),([0-9]+)\].*/\1/'); Y1=$(echo "$OKB" | sed -E 's/\[([0-9]+),([0-9]+)\].*/\2/')
  X2=$(echo "$OKB" | sed -E 's/.*\]\[([0-9]+),([0-9]+)\].*/\1/'); Y2=$(echo "$OKB" | sed -E 's/.*\]\[([0-9]+),([0-9]+)\].*/\2/')
  adb shell input tap $(( (X1+X2)/2 )) $(( (Y1+Y2)/2 )); sleep 1
fi
adb shell input keyevent KEYCODE_BACK; sleep 1

# 清空旧 URL: 全选删除
adb shell input tap 160 105; sleep 1
adb shell input keyevent 123; sleep 0.3; adb shell input keyevent 123; sleep 0.3  # END
adb shell input keyevent --longpress 67 2>/dev/null; sleep 0.5
adb shell input keyevent 67; sleep 0.3; adb shell input keyevent 67; sleep 0.3
adb shell input text "$URL"; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1

# 解析
adb shell input tap 86 155; sleep 12

# 分区: 动态定位
adb shell uiautomator dump /data/local/tmp/uiJ2.xml >/dev/null 2>&1
PENTRY=$(adb shell cat /data/local/tmp/uiJ2.xml 2>/dev/null | tr '>' '>\n' | grep -oE '<node[^>]*>' | grep -F "text=\"[$PART]" | grep -oE 'bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' | head -1)
PY1=$(echo "$PENTRY" | sed -E 's/\[([0-9]+),([0-9]+)\].*/\2/')
PY2=$(echo "$PENTRY" | sed -E 's/.*\]\[([0-9]+),([0-9]+)\].*/\2/')
if [ -n "$PY1" ]; then adb shell input tap 160 $(( (PY1+PY2)/2 )); else adb shell input tap 160 236; fi
sleep 3

# 工具面板
adb shell uiautomator dump /data/local/tmp/uiJ3.xml >/dev/null 2>&1
TOOL=$(adb shell cat /data/local/tmp/uiJ3.xml 2>/dev/null | tr '>' '>\n' | grep -oE '<node[^>]*>' | grep -F 'text="按路径提取' | grep -oE 'bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' | head -1)
TY1=$(echo "$TOOL" | sed -E 's/\[([0-9]+),([0-9]+)\].*/\2/')
TY2=$(echo "$TOOL" | sed -E 's/.*\]\[([0-9]+),([0-9]+)\].*/\2/')
if [ -n "$TY1" ]; then adb shell input tap 160 $(( (TY1+TY2)/2 )); else adb shell input tap 160 356; fi
sleep 3

# 输入路径
adb shell input tap 160 303; sleep 1
adb shell input text "$FILEPATH"; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1

# 下载
adb shell input tap 253 356; sleep 12

echo "=== 日志 ==="
adb shell uiautomator dump /data/local/tmp/uiJ4.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiJ4.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]*"' | sed 's/text="//;s/"$//' | grep -E '容器|定位|完成|错误|不存在|分区表' | tail -6
echo "=== extract 目录最新 ==="
adb shell "ls -lat /data/data/com.fj.imgextract/files/extract/ | head -3" 2>&1 | tr -d '\r'