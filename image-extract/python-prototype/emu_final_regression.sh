#!/bin/bash
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== 最终 APK 回归: NTFS /BIG.BIN ==="
adb install -r $REPO_ROOT/ImgExtract.apk 2>&1 | tail -1
adb shell am force-stop com.fj.imgextract; sleep 1
adb shell am start -n com.fj.imgextract/.MainActivity >/dev/null 2>&1; sleep 4
for i in 1 2; do
  adb shell uiautomator dump /data/local/tmp/uiZ$i.xml >/dev/null 2>&1
  HAS_OK=$(adb shell cat /data/local/tmp/uiZ$i.xml 2>/dev/null | tr '>' '>\n' | grep -cE 'text="OK"')
  if [ "$HAS_OK" -gt 0 ]; then adb shell input tap 260 398; sleep 1; fi
done
adb shell input keyevent KEYCODE_BACK; sleep 1
adb shell input tap 160 105; sleep 2
adb shell input text "http://10.0.2.2:18081/mbr_test.img"; sleep 2
adb shell input keyevent KEYCODE_BACK; sleep 2
adb shell input tap 86 155; sleep 15
echo "=== 分区1(NTFS) y=260-308 -> (160,284) ==="
adb shell input tap 160 284; sleep 3
adb shell input tap 160 356; sleep 3
adb shell input tap 160 303; sleep 1
adb shell input text "/BIG.BIN"; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 2
adb shell input tap 253 356; sleep 12
echo "=== 回退查日志 ==="
adb shell input keyevent KEYCODE_BACK; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1
adb shell uiautomator dump /data/local/tmp/uiZ9.xml >/dev/null 2>&1
adb shell cat /data/local/tmp/uiZ9.xml 2>/dev/null | tr '>' '>\n' | grep -oE 'text="[^"]*"' | sed 's/text="//;s/"$//' | grep -E '定位|完成|错误' | tail -3
echo "=== md5 ==="
adb shell "md5sum /data/data/com.fj.imgextract/files/extract/file1_BIG.BIN" 2>&1 | tr -d '\r'
echo "期望: 5e3479d75da0945805c78ae91e13c694"