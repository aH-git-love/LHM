#!/bin/bash
# 手机端(Android 11) VHD 场景验证: Range 拉 VHD footer / BAT / 分区数据, 字节级 md5 对比
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
export PYTHONIOENCODING=utf-8
cd .

echo "============================================="
echo " 手机端 VHD 场景验证"
echo "============================================="

echo "=== 模拟器状态 ==="
adb get-state 2>/dev/null || { echo "模拟器离线, 尝试拉起"; bash $REPO_ROOT/emu_start_mobile.sh || true; }

fetch_body() {
  # $1=url路径, $2=range, $3=期望字节数, $4=本地保存名
  local path="$1" range="$2" expect="$3" save="$4"
  adb shell "printf 'GET $path HTTP/1.1\r\nHost: 10.0.2.2:18081\r\nRange: $range\r\nConnection: close\r\n\r\n' | nc -w 20 10.0.2.2 18081 > /data/local/tmp/_resp.txt"
  adb shell "tail -c $expect /data/local/tmp/_resp.txt > /data/local/tmp/$save"
  local sz
  sz=$(adb shell "wc -c < /data/local/tmp/$save" | tr -d '\r')
  echo "  [手机端] $save: $sz 字节 (期望 $expect)"
  adb shell "md5sum /data/local/tmp/$save" | tr -d '\r'
}

echo ""
echo "----- [手机端] 动态 VHD footer 512B (文件尾) -----"
DYNSIZE=$(stat -c%s dynamic_vhd_test.img)
FB=$((DYNSIZE - 512))
echo "  动态VHD 文件大小: $DYNSIZE, footer@ $FB"
fetch_body "/dynamic_vhd_test.img" "bytes=$FB-$((DYNSIZE-1))" 512 "vhd_footer.bin"
python3 -c "
import hashlib, struct
f = open('dynamic_vhd_test.img','rb')
f.seek($FB)
d = f.read(512)
print('  [期望] md5:', hashlib.md5(d).hexdigest(), ' cookie:', d[0:8], ' type:', struct.unpack('>I', d[60:64])[0])
"

echo ""
echo "----- [手机端] 动态 VHD sparse header 1024B @512 -----"
fetch_body "/dynamic_vhd_test.img" "bytes=512-1535" 1024 "vhd_hdr.bin"
python3 -c "
import hashlib, struct
d = open('dynamic_vhd_test.img','rb').read()[512:1536]
print('  [期望] md5:', hashlib.md5(d).hexdigest(), ' cookie:', d[0:8], ' bat_offset:', struct.unpack('>Q', d[16:24])[0], ' max_entries:', struct.unpack('>I', d[28:32])[0], ' block:', struct.unpack('>I', d[32:36])[0])
"

echo ""
echo "----- [手机端] 动态 VHD 内 MBR 512B (逻辑 0) -----"
fetch_body "/dynamic_vhd_test.img" "bytes=0-511" 512 "vhd_mbr.bin"
python3 -c "
import hashlib
d = open('dynamic_vhd_test.img','rb')
# 逻辑偏移0 -> BAT[0]=4*512=2048, +bitmap 512 -> 数据从 2560 起
d.seek(2560)
m = d.read(512)
print('  [期望 MBR@2560] md5:', hashlib.md5(m).hexdigest(), ' 55AA:', m[510:512].hex())
print('  [期望 mbr_test 同] md5:', hashlib.md5(open('mbr_test.img','rb').read()[:512]).hexdigest())
"

echo ""
echo "----- [手机端] 流量统计 -----"
curl -s http://127.0.0.1:18081/stats
echo ""
echo "手机端 VHD 验证完成"