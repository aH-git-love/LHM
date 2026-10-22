#!/bin/bash
# 稳流版2: 用 python 解析 bounds(比 shell sed 稳)
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
PARTIDX="${1:-3}"
FILEPATH="${2:-/HELLO.TXT}"
echo "=== 测试分区 $PARTIDX 文件 $FILEPATH ==="
adb shell am start -n com.fj.imgextract/.MainActivity >/dev/null 2>&1; sleep 2
adb shell input keyevent KEYCODE_BACK; sleep 1

adb shell input tap 160 105; sleep 1
adb shell input text "http://10.0.2.2:18081/mbr_test.img"; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1
adb shell input tap 86 155; sleep 12

tap_by_text() {
  local pattern="$1"; local extra="${2:-}"
  adb shell uiautomator dump /data/local/tmp/uiX.xml >/dev/null 2>&1
  adb shell cat /data/local/tmp/uiX.xml 2>/dev/null > /tmp/uix.xml
  CENTER=$(python3 -c "
import re,sys
xml=open('/tmp/uix.xml',encoding='utf-8',errors='replace').read()
for m in re.finditer(r'<node[^>]*>', xml):
    t=m.group(0)
    if '''$pattern''' in t:
        b=re.search(r'bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"', t)
        if b:
            x1,y1,x2,y2=map(int,b.groups())
            print((x1+x2)//2,(y1+y2)//2); break
")
  echo "  [$pattern] -> $CENTER"
  if [ -n "$CENTER" ]; then
    adb shell input tap $CENTER; sleep 2; return 0
  fi
  return 1
}

tap_by_text "text=\"[$PARTIDX]" || echo "未找到分区条目"
tap_by_text "text=\"按路径提取" || echo "未找到工具面板"
tap_by_text 'class="android.widget.EditText"' || true
adb shell input tap 160 300; sleep 1
adb shell input text "$FILEPATH"; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1
tap_by_text 'text="下载"' || true

echo "=== 日志 ==="
adb shell uiautomator dump /data/local/tmp/uiY.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiY.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]*"' | sed 's/text="//;s/"$//' | grep -E '定位|完成|错误|不存在' | tail -4
echo "=== 文件 ==="
adb shell "ls -la /data/data/com.fj.imgextract/files/extract/" 2>&1 | tr -d '\r'