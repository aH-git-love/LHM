#!/bin/bash
# 手机端 VHD 映射验证 v2: 按 BAT 计算物理偏移后再取, 验证映射链
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
export PYTHONIOENCODING=utf-8
cd .

echo "=== 计算 VHD 内 MBR 的物理偏移 ==="
python3 - <<'PY'
import struct
d = open('dynamic_vhd_test.img','rb').read()
hdr = d[512:1536]
bat_off = struct.unpack('>Q', hdr[16:24])[0]
max_ent = struct.unpack('>I', hdr[28:32])[0]
block_size = struct.unpack('>I', hdr[32:36])[0]
sectors_per_block = block_size // 512
bitmap_bytes = ((sectors_per_block // 8) + 511) // 512 * 512
bat0 = struct.unpack('>I', d[bat_off:bat_off+4])[0]
phys = bat0 * 512 + bitmap_bytes          # 块0物理起点 + bitmap
print("bat_offset=%d max_entries=%d block=%d spc=%d bitmap=%d" % (bat_off, max_ent, block_size, sectors_per_block, bitmap_bytes))
print("BAT[0]=%d -> block0 phys=%d, 数据区=%d" % (bat0, bat0*512, phys))
print("PHYS=%d" % phys)
with open('/tmp/vhd_phys.txt','w') as f:
    f.write(str(phys))
PY
PHYS=$(cat /tmp/vhd_phys.txt)
echo "物理偏移 = $PHYS"

adb shell "printf 'GET /dynamic_vhd_test.img HTTP/1.1\r\nHost: 10.0.2.2:18081\r\nRange: bytes=$PHYS-$((PHYS+511))\r\nConnection: close\r\n\r\n' | nc -w 20 10.0.2.2 18081 > /data/local/tmp/_r.txt"
adb shell "tail -c 512 /data/local/tmp/_r.txt > /data/local/tmp/vhd_mbr2.bin"
echo "--- 手机端取到的 VHD 内 MBR(按BAT映射) ---"
adb shell "md5sum /data/local/tmp/vhd_mbr2.bin" | tr -d '\r'
python3 -c "
import hashlib
print('  [期望] mbr_test.img 的 MBR md5:', hashlib.md5(open('mbr_test.img','rb').read()[:512]).hexdigest())
print('  [说明] 相等即证明: 手机端用 BAT 映射拿到了 VHD 逻辑盘的 MBR')
"

echo ""
echo "--- 手机端取 VHD 内 NTFS 分区头(逻辑 43008*512, 走块映射) ---"
python3 - <<'PY'
import struct
d = open('dynamic_vhd_test.img','rb').read()
hdr = d[512:1536]
bat_off = struct.unpack('>Q', hdr[16:24])[0]
block_size = struct.unpack('>I', hdr[32:36])[0]
spb = block_size // 512
bitmap = ((spb // 8) + 511) // 512 * 512
logical = 43008 * 512
blk = logical // block_size
in_blk = logical % block_size
bat = struct.unpack('>I', d[bat_off + blk*4: bat_off + blk*4 + 4])[0]
phys = bat * 512 + bitmap + in_blk
print(phys)
with open('/tmp/ntfs_phys.txt','w') as f: f.write(str(phys))
PY
NP=$(cat /tmp/ntfs_phys.txt)
adb shell "printf 'GET /dynamic_vhd_test.img HTTP/1.1\r\nHost: 10.0.2.2:18081\r\nRange: bytes=$NP-$((NP+8))\r\nConnection: close\r\n\r\n' | nc -w 20 10.0.2.2 18081 > /data/local/tmp/_r2.txt"
adb shell "tail -c 9 /data/local/tmp/_r2.txt | od -c | head -2"
echo "  [期望] N T F S 空格空格空格空格 (逻辑43008扇区处的 NTFS OEM)"

echo ""
echo "--- 最终流量 ---"
curl -s http://127.0.0.1:18081/stats
echo ""
echo "手机端 VHD 映射验证完成"