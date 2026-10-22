#!/bin/bash
# 稳流版: 每步 dump 找坐标再点
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
FILEPATH="${2:-/HELLO.TXT}"
echo "=== 测试分区 $1 文件 $FILEPATH ==="
adb shell am start -n com.fj.imgextract/.MainActivity >/dev/null 2>&1; sleep 2
adb shell input keyevent KEYCODE_BACK; sleep 1

# 填 URL
adb shell input tap 160 105; sleep 1
adb shell input text "http://10.0.2.2:18081/mbr_test.img"; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1

# 解析
adb shell input tap 86 155; sleep 12

# 找目标分区条目坐标
adb shell uiautomator dump /data/local/tmp/uiP.xml >/dev/null 2>&1
LINE=$(adb shell cat /data/local/tmp/uiP.xml 2>/dev/null | tr '>' '>\n' | grep -oE '<node[^>]*>' | grep -F "text=\"[$1]" | grep -oE 'bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' | head -1)
echo "分区条目: $LINE"
X=$(echo "$LINE" | grep -oE '\[[0-9]+,' | head -1 | tr -d '[,' )
Y=$(echo "$LINE" | grep -oE ',[0-9]+\]' | head -1 | tr -d ',]')
CX=$(( (X + 160) / 2 ))  # 简化取中点
echo "点 ($X,$Y)"
adb shell input tap $((X + 80)) $((Y + 24)); sleep 3

# 工具面板: 找 按路径提取文件 的精确坐标
adb shell uiautomator dump /data/local/tmp/uiQ.xml >/dev/null 2>&1
T2=$(adb shell cat /data/local/tmp/uiQ.xml 2>/dev/null | tr '>' '>\n' | grep -oE '<node[^>]*>' | grep -F 'text="按路径提取' | grep -oE 'bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' | head -1)
echo "工具面板: $T2"
# bounds="[x1,y1][x2,y2]" -> 中心
TX1=$(echo "$T2" | sed -E 's/.*\[([0-9]+),([0-9]+)\].*/\1/')
TY1=$(echo "$T2" | sed -E 's/.*\[([0-9]+),([0-9]+)\]/\2/')
TX2=$(echo "$T2" | sed -E 's/.*\[[0-9]+,[0-9]+\]\[([0-9]+),([0-9]+)\].*/\1/')
TY2=$(echo "$T2" | sed -E 's/.*\[[0-9]+,[0-9]+\]\[([0-9]+),([0-9]+)\].*/\2/')
echo "中心: $(( (TX1+TX2)/2 )),$(( (TY1+TY2)/2 ))"
adb shell input tap $(( (TX1+TX2)/2 )) $(( (TY1+TY2)/2 )); sleep 2

# 输入路径
adb shell uiautomator dump /data/local/tmp/uiR.xml >/dev/null 2>&1
ET=$(adb shell cat /data/local/tmp/uiR.xml 2>/dev/null | tr '>' '>\n' | grep -oE '<node[^>]*>' | grep -F 'EditText' | grep -oE 'bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' | head -1)
EY=$(echo "$ET" | grep -oE ',[0-9]+\]' | head -1 | tr -d ',]')
adb shell input tap 160 $((EY - 10)); sleep 1
adb shell input text "$FILEPATH"; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1

# 下载按钮
adb shell uiautomator dump /data/local/tmp/uiS.xml >/dev/null 2>&1
BTN=$(adb shell cat /data/local/tmp/uiS.xml 2>/dev/null | tr '>' '>\n' | grep -oE '<node[^>]*>' | grep -F 'text="下载"' | grep -oE 'bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' | head -1)
echo "下载按钮: $BTN"
BX1=$(echo "$BTN" | sed -E 's/.*\[([0-9]+),([0-9]+)\].*/\1/')
BY1=$(echo "$BTN" | sed -E 's/.*\[([0-9]+),([0-9]+)\]/\2/')
BX2=$(echo "$BTN" | sed -E 's/.*\[[0-9]+,[0-9]+\]\[([0-9]+),([0-9]+)\].*/\1/')
BY2=$(echo "$BTN" | sed -E 's/.*\[[0-9]+,[0-9]+\]\[([0-9]+),([0-9]+)\].*/\2/')
echo "中心: $(( (BX1+BX2)/2 )),$(( (BY1+BY2)/2 ))"
adb shell input tap $(( (BX1+BX2)/2 )) $(( (BY1+BY2)/2 )); sleep 12

echo "=== 日志 ==="
adb shell uiautomator dump /data/local/tmp/uiT.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiT.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]*"' | sed 's/text="//;s/"$//' | grep -E '定位|完成|错误|文件不存在' | tail -4
echo "=== 文件 ==="
adb shell "ls -la /data/data/com.fj.imgextract/files/extract/" 2>&1 | tr -d '\r'