#!/bin/bash
# PC 端(WSL)复测: NTFS 文件级提取 + VHD 容器(固定/动态)
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
set -u
export PYTHONIOENCODING=utf-8
cd .

echo "===== [PC-WSL] 同步新模块 ====="
cp $REPO_ROOT/{direct_img_extract.py,fat32.py,ntfs.py,vhd.py,test_range_server.py} .
cp $REPO_ROOT/{fixed_vhd_test.img,dynamic_vhd_test.img,mbr_test.img} .
ls -la *.py *.img | head -20

echo ""
echo "===== [PC-WSL] 启动 Range 服务器(0.0.0.0:18081) ====="
pkill -f test_range_server.py 2>/dev/null; sleep 1
setsid nohup python3 test_range_server.py 18081 --bind 0.0.0.0 >server-pc.log 2>&1 &
sleep 2
curl -s -o /dev/null -w "server: %{http_code}\n" -H "Range: bytes=0-0" http://127.0.0.1:18081/mbr_test.img

echo ""
echo "===== [PC-WSL] NTFS 根目录 --ls ====="
python3 direct_img_extract.py http://127.0.0.1:18081/mbr_test.img file 1 / --ls | grep -E "目录|BIG|HELLO|SUB"

echo ""
echo "===== [PC-WSL] NTFS 文件提取 ====="
python3 direct_img_extract.py http://127.0.0.1:18081/mbr_test.img file 1 /HELLO.TXT -o hello.txt | grep -E "定位|完成"
python3 direct_img_extract.py http://127.0.0.1:18081/mbr_test.img file 1 /SUB/INNER.TXT -o inner.txt | grep -E "定位|完成"
python3 direct_img_extract.py http://127.0.0.1:18081/mbr_test.img file 1 /BIG.BIN -o big.bin | grep -E "定位|完成"
python3 - <<'PY'
print('HELLO:', open('hello.txt','rb').read() == b'hello from ntfs\n')
print('INNER:', open('inner.txt','rb').read() == b'inner file\n')
b = open('big.bin','rb').read(); e = bytes(((x*3+7)%251) for x in range(200*1024))
print('BIG.BIN:', len(b), b == e)
PY

echo ""
echo "===== [PC-WSL] 固定 VHD list + 内容 ====="
python3 direct_img_extract.py http://127.0.0.1:18081/fixed_vhd_test.img list | grep -E "VHD 容器|分区表|文件系统"
python3 direct_img_extract.py http://127.0.0.1:18081/fixed_vhd_test.img file 1 /HELLO.TXT -o f_hello.txt | grep -E "VHD|定位|完成"

echo ""
echo "===== [PC-WSL] 动态 VHD list + 内容 ====="
python3 direct_img_extract.py http://127.0.0.1:18081/dynamic_vhd_test.img list | grep -E "VHD 容器|分区表|文件系统"
python3 direct_img_extract.py http://127.0.0.1:18081/dynamic_vhd_test.img file 0 /BIGFILE.BIN -o d_bigfile.bin | grep -E "VHD|定位|完成"
python3 - <<'PY'
d = open('d_bigfile.bin','rb').read(); e = bytes(((i*7+13)%251) for i in range(300000))
print('动态VHD内 BIGFILE.BIN:', len(d), d == e)
PY

echo ""
echo "===== [PC-WSL] 流量统计 ====="
curl -s http://127.0.0.1:18081/stats
echo ""
echo "PC-WSL 复测完成"