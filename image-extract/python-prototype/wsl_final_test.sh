#!/bin/bash
# PC 端(WSL) 最终回归: ext4 文件提取 + VHDX 容器 + 全格式冒烟
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
set -u
export PYTHONIOENCODING=utf-8
cd .

echo "===== [PC-WSL] 同步最终版 ====="
cp $REPO_ROOT/{direct_img_extract.py,fat32.py,ntfs.py,ext4.py,vhd.py,vhdx.py,test_range_server.py} .
cp $REPO_ROOT/{dynamic_vhdx_test.img,dynamic_vhd_test.img,fixed_vhd_test.img,mbr_test.img,gpt_test.img,iso_test.img} .
ls *.py | tr '\n' ' '; echo ""

echo ""
echo "===== [PC-WSL] 启动 Range 服务器 ====="
pkill -f test_range_server.py 2>/dev/null; sleep 1
setsid nohup python3 test_range_server.py 18081 --bind 0.0.0.0 >server-final.log 2>&1 &
sleep 2
curl -s -o /dev/null -w "server: %{http_code}\n" -H "Range: bytes=0-0" http://127.0.0.1:18081/mbr_test.img

echo ""
echo "===== [PC-WSL] 1. MBR 列表(5分区) ====="
python3 direct_img_extract.py http://127.0.0.1:18081/mbr_test.img list | grep -E "分区表|\[ 0\]|\[ 4\]|文件系统"

echo ""
echo "===== [PC-WSL] 2. GPT + CRC ====="
python3 direct_img_extract.py http://127.0.0.1:18081/gpt_test.img list | grep -E "GPT 头|EFI|LINUX"

echo ""
echo "===== [PC-WSL] 3. ISO ====="
python3 direct_img_extract.py http://127.0.0.1:18081/iso_test.img iso

echo ""
echo "===== [PC-WSL] 4. FAT32 文件 ====="
python3 direct_img_extract.py http://127.0.0.1:18081/mbr_test.img file 0 /BIGFILE.BIN -o fat.bin | grep -E "定位|完成"
python3 - <<'PY'
d = open('fat.bin','rb').read(); e = bytes(((i*7+13)%251) for i in range(300000))
print('FAT32 BIGFILE:', len(d), d == e)
PY

echo ""
echo "===== [PC-WSL] 5. NTFS 文件 ====="
python3 direct_img_extract.py http://127.0.0.1:18081/mbr_test.img file 1 /BIG.BIN -o ntf.bin | grep -E "定位|完成"
python3 - <<'PY'
b = open('ntf.bin','rb').read(); e = bytes(((x*3+7)%251) for x in range(200*1024))
print('NTFS BIG.BIN:', len(b), b == e)
PY

echo ""
echo "===== [PC-WSL] 6. ext4 文件 ====="
python3 direct_img_extract.py http://127.0.0.1:18081/mbr_test.img file 3 /BIG.BIN -o ext.bin | grep -E "定位|完成"
python3 direct_img_extract.py http://127.0.0.1:18081/mbr_test.img file 3 /SUB/INNER.TXT -o exti.txt | grep -E "定位|完成"
python3 - <<'PY'
b = open('ext.bin','rb').read(); e = bytes(((i*5+11)%251) for i in range(5000))
print('ext4 BIG.BIN:', len(b), b == e)
print('ext4 INNER:', open('exti.txt','rb').read() == b'inner ext\n')
PY

echo ""
echo "===== [PC-WSL] 7. VHD(固定+动态) ====="
python3 direct_img_extract.py http://127.0.0.1:18081/fixed_vhd_test.img file 1 /HELLO.TXT -o vf.txt | grep -E "VHD|定位|完成"
python3 direct_img_extract.py http://127.0.0.1:18081/dynamic_vhd_test.img file 0 /BIGFILE.BIN -o vd.bin | grep -E "VHD|定位|完成"
python3 - <<'PY'
print('VHD-FIX NTFS:', open('vf.txt','rb').read() == b'hello from ntfs\n')
d = open('vd.bin','rb').read(); e = bytes(((i*7+13)%251) for i in range(300000))
print('VHD-DYN FAT32:', len(d), d == e)
PY

echo ""
echo "===== [PC-WSL] 8. VHDX(动态) ====="
python3 direct_img_extract.py http://127.0.0.1:18081/dynamic_vhdx_test.img list | grep -E "VHDX|分区表"
python3 direct_img_extract.py http://127.0.0.1:18081/dynamic_vhdx_test.img file 1 /BIG.BIN -o vx.bin | grep -E "VHDX|定位|完成"
python3 direct_img_extract.py http://127.0.0.1:18081/dynamic_vhdx_test.img file 3 /BIG.BIN -o vxe.bin | grep -E "VHDX|定位|完成"
python3 - <<'PY'
b = open('vx.bin','rb').read(); e = bytes(((x*3+7)%251) for x in range(200*1024))
print('VHDX内 NTFS:', len(b), b == e)
b = open('vxe.bin','rb').read(); e = bytes(((i*5+11)%251) for i in range(5000))
print('VHDX内 ext4:', len(b), b == e)
PY

echo ""
echo "===== [PC-WSL] 9. 异常路径 ====="
python3 - <<'PY' 2>&1 | grep -E "正确"
import sys
sys.path.insert(0, '.')
from direct_img_extract import RemoteImage, RemoteImageError
for url, tag in [('http://127.0.0.1:18081/nope.img', '404'),
                 ('http://127.0.0.1:9999/x.img', '连接失败')]:
    try:
        RemoteImage(url)
        print('BUG: %s 未报错' % tag)
    except RemoteImageError as e:
        print('[正确] %s -> %s' % (tag, str(e)[:36]))
PY

echo ""
echo "===== [PC-WSL] 10. 流量 ====="
curl -s http://127.0.0.1:18081/stats
echo ""
echo "PC-WSL 最终回归完成"