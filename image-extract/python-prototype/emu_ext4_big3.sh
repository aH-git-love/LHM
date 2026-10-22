#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 0. 强制重启 App ==="
adb shell am force-stop com.fj.imgextract; sleep 1
adb shell am start -n com.fj.imgextract/.MainActivity >/dev/null 2>&1; sleep 3
echo "=== 1. 关系统警告弹窗(若有) ==="
adb shell uiautomator dump /data/local/tmp/uiH1.xml >/dev/null 2>&1
OKB=$(adb shell cat /data/local/tmp/uiH1.xml 2>/dev/null | tr '>' '>\n' | grep -oE '<node[^>]*>' | grep -F 'text="OK"' | grep -oE 'bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' | head -1)
if [ -n "$OKB" ]; then
  X1=$(echo "$OKB" | sed -E 's/\[([0-9]+),([0-9]+)\].*/\1/'); Y1=$(echo "$OKB" | sed -E 's/\[([0-9]+),([0-9]+)\].*/\2/')
  X2=$(echo "$OKB" | sed -E 's/.*\]\[([0-9]+),([0-9]+)\].*/\1/'); Y2=$(echo "$OKB" | sed -E 's/.*\]\[([0-9]+),([0-9]+)\].*/\2/')
  echo "弹窗 OK ($(( (X1+X2)/2 )),$(( (Y1+Y2)/2 )))"
  adb shell input tap $(( (X1+X2)/2 )) $(( (Y1+Y2)/2 )); sleep 1
fi
adb shell input keyevent KEYCODE_BACK; sleep 1

echo "=== 2. 填 URL ==="
adb shell input tap 160 105; sleep 1
adb shell input text "http://10.0.2.2:18081/mbr_test.img"; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1

echo "=== 3. 解析 ==="
adb shell input tap 86 155; sleep 12

echo "=== 4. 点分区 3 (160,380) ==="
adb shell input tap 160 380; sleep 3

echo "=== 5. 点按路径提取 (160,356) ==="
adb shell input tap 160 356; sleep 3

echo "=== 6. 确认路径对话框 + 输入 /BIG.BIN ==="
adb shell uiautomator dump /data/local/tmp/uiH2.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiH2.xml 2>/dev/null | tr '>' '>\n' | grep -oE '<node[^>]*>' | grep -E 'EditText' | grep -oE 'bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' | head -1
adb shell input tap 160 303; sleep 1
adb shell input text "/BIG.BIN"; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1

echo "=== 7. 下载 ==="
adb shell input tap 253 356; sleep 12

echo "=== 8. 日志 ==="
adb shell uiautomator dump /data/local/tmp/uiH3.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiH3.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]*"' | sed 's/text="//;s/"$//' | grep -E '定位|完成|错误|不存在' | tail -3
echo "=== 9. 文件 ==="
adb shell "ls -la /data/data/com.fj.imgextract/files/extract/ | grep file3" 2>&1 | tr -d '\r'