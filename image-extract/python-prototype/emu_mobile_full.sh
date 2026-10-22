#!/bin/bash
# 手机端完整验证 v2: 用 tail -c 按 Content-Length 截 body, 字节级 md5 对比
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
export PYTHONIOENCODING=utf-8
cd .

echo "============================================="
echo " 手机端(Android 11 模拟器) 直链 Range 提取验证 v2"
echo "============================================="

fetch_body() {
  # $1=range, $2=期望body字节数, $3=输出文件
  local range="$1" expect="$2" out="$3"
  adb shell "printf 'GET /mbr_test.img HTTP/1.1\r\nHost: 10.0.2.2:18081\r\nRange: $range\r\nConnection: close\r\n\r\n' | nc -w 20 10.0.2.2 18081 > /data/local/tmp/_resp.txt"
  adb shell "tail -c $expect /data/local/tmp/_resp.txt > $out"
  local sz
  sz=$(adb shell "wc -c < $out" | tr -d '\r')
  echo "  [手机端] 收到 body: $sz 字节 (期望 $expect)"
  adb shell "md5sum $out" | tr -d '\r'
}

echo ""
echo "----- [手机端] MBR 分区表 (Range bytes=0-511) -----"
fetch_body "bytes=0-511" 512 "/data/local/tmp/mbr.bin"
echo "  [期望]"
python3 -c "
import hashlib
d = open('mbr_test.img','rb').read()[:512]
print('  md5:', hashlib.md5(d).hexdigest(), ' 55AA:', d[510:512].hex())
"

echo ""
echo "----- [手机端] FAT32 分区头 (Range bytes=1048576-1049087) -----"
fetch_body "bytes=1048576-1049087" 512 "/data/local/tmp/fat32hdr.bin"
echo "  [期望]"
python3 -c "
import hashlib
d = open('mbr_test.img','rb').read()[1048576:1049088]
print('  md5:', hashlib.md5(d).hexdigest(), ' fsType:', d[0x52:0x5A])
"

echo ""
echo "----- [手机端] 19MB 分区提取 (Range bytes=65011712-84930559, 分区3) -----"
fetch_body "bytes=65011712-84930559" 19918848 "/data/local/tmp/part3.bin"
echo "  [期望]"
python3 -c "
import hashlib
d = open('mbr_test.img','rb').read()[65011712:84930560]
print('  md5:', hashlib.md5(d).hexdigest(), ' size:', len(d))
"

echo ""
echo "----- [手机端] 服务器累计流量 -----"
curl -s http://127.0.0.1:18081/stats
echo ""
echo "============================================="
echo " 手机端验证完成"
echo "============================================="