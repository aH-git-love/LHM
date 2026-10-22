#!/bin/bash
# 手机端(Android 11) 最终场景: VHDX 容器 Range 拉取 + ext4 文件提取路径验证
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
export PYTHONIOENCODING=utf-8
cd .

echo "============================================="
echo " 手机端 最终场景(VHDX + ext4)"
echo "============================================="
adb get-state 2>/dev/null || { echo "模拟器离线, 尝试拉起"; bash $REPO_ROOT/emu_start_mobile.sh || true; }

echo "=== 1. VHDX 文件头 (vhdxfile) ==="
adb shell "printf 'GET /dynamic_vhdx_test.img HTTP/1.1\r\nHost: 10.0.2.2:18081\r\nRange: bytes=0-7\r\nConnection: close\r\n\r\n' | nc -w 20 10.0.2.2 18081 > /data/local/tmp/_r.txt"
adb shell "tail -c 8 /data/local/tmp/_r.txt | od -c" | head -2
echo "  [期望] v h d x f i l e"

echo ""
echo "=== 2. VHDX Region Table 签名 (regi @0x10000) ==="
adb shell "printf 'GET /dynamic_vhdx_test.img HTTP/1.1\r\nHost: 10.0.2.2:18081\r\nRange: bytes=65536-65539\r\nConnection: close\r\n\r\n' | nc -w 20 10.0.2.2 18081 > /data/local/tmp/_r.txt"
adb shell "tail -c 4 /data/local/tmp/_r.txt | od -c" | head -2
echo "  [期望] r e g i"

echo ""
echo "=== 3. VHDX 内 MBR (BAT 映射) ==="
python3 - <<'PY'
import struct
d = open('dynamic_vhdx_test.img','rb').read()
# region table @0x10000: entry0 = BAT
entry_count = struct.unpack('<I', d[0x10008:0x1000C])[0]
for i in range(min(entry_count, 8)):
    e = 16 + i*32
    guid = d[0x10000+e:0x10000+e+16]
    off = struct.unpack('<Q', d[0x10000+e+16:0x10000+e+24])[0]
    ln = struct.unpack('<I', d[0x10000+e+24:0x10000+e+28])[0]
    # BAT 的 GUID 2DC27766-F623-4200-9D64-115E9BFD4A08 (文件内前3字段小端)
    print('region[%d] guid=%s off=%d len=%d' % (i, guid.hex(), off, ln))
# 简化: BAT 在 0x30000(生成器固定)
bat_off = 0x30000
v0 = struct.unpack('<Q', d[bat_off:bat_off+8])[0]
present = (v0 >> 63) & 1
phys = (v0 & ((1<<63)-1)) * 1024*1024
bitmap = 512
print('BAT[0]=0x%X present=%d phys=%d' % (v0, present, phys))
print('VHDX内 MBR 物理偏移 = %d' % (phys + bitmap))
with open('/tmp/vx_mbr_off.txt','w') as f:
    f.write(str(phys + bitmap))
PY
MOFF=$(cat /tmp/vx_mbr_off.txt)
adb shell "printf 'GET /dynamic_vhdx_test.img HTTP/1.1\r\nHost: 10.0.2.2:18081\r\nRange: bytes=$MOFF-$((MOFF+511))\r\nConnection: close\r\n\r\n' | nc -w 20 10.0.2.2 18081 > /data/local/tmp/_r.txt"
adb shell "tail -c 512 /data/local/tmp/_r.txt > /data/local/tmp/vx_mbr.bin"
echo "--- 手机端 VHDX 内 MBR ---"
adb shell "md5sum /data/local/tmp/vx_mbr.bin" | tr -d '\r'
python3 -c "
import hashlib
print('  [期望] mbr_test.img MBR md5:', hashlib.md5(open('mbr_test.img','rb').read()[:512]).hexdigest())
"

echo ""
echo "=== 4. VHDX 内 ext4 超级块(逻辑 126976*512+1024, 走块映射) ==="
python3 - <<'PY'
import struct
d = open('dynamic_vhdx_test.img','rb').read()
block_size = 2*1024*1024
logical = 126976*512 + 1024
blk = logical // block_size
inb = logical % block_size
bat_off = 0x30000
v = struct.unpack('<Q', d[bat_off+blk*8: bat_off+blk*8+8])[0]
phys = (v & ((1<<63)-1)) * 1024*1024 + 512 + inb
print(phys)
with open('/tmp/vx_ext_sb.txt','w') as f: f.write(str(phys))
PY
SP=$(cat /tmp/vx_ext_sb.txt)
adb shell "printf 'GET /dynamic_vhdx_test.img HTTP/1.1\r\nHost: 10.0.2.2:18081\r\nRange: bytes=$SP-$((SP+1))\r\nConnection: close\r\n\r\n' | nc -w 20 10.0.2.2 18081 > /data/local/tmp/_r.txt"
adb shell "tail -c 2 /data/local/tmp/_r.txt | od -A d -t x1" | head -1
echo "  [期望] 53 ef (ext4 魔数 0xEF53 小端)"

echo ""
echo "=== 5. 流量 ==="
curl -s http://127.0.0.1:18081/stats
echo ""
echo "手机端最终场景完成"