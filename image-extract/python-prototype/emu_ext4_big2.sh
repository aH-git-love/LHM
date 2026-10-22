#!/bin/bash
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 关警告弹窗(OK @ (260,398)) ==="
adb shell input tap 260 398; sleep 2

echo "=== 重新解析 ==="
adb shell input tap 86 155; sleep 12
echo "=== 点分区 3 (160,380) ==="
adb shell input tap 160 380; sleep 3
echo "=== 点按路径提取 (160,356) ==="
adb shell input tap 160 356; sleep 3
echo "=== 输入 /BIG.BIN ==="
adb shell input tap 160 303; sleep 1
adb shell input text "/BIG.BIN"; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1
echo "=== 下载 (253,356) ==="
adb shell input tap 253 356; sleep 12
echo "=== 日志 ==="
adb shell uiautomator dump /data/local/tmp/uiFF.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiFF.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]*"' | sed 's/text="//;s/"$//' | grep -E '定位|完成|错误|不存在' | tail -3
echo "=== 文件+md5 ==="
adb shell "ls -la /data/data/com.fj.imgextract/files/extract/ | grep file3" 2>&1 | tr -d '\r'
adb shell "md5sum /data/data/com.fj.imgextract/files/extract/file3_BIG.BIN" 2>&1 | tr -d '\r'