#!/bin/bash
set -u
cd .
URL="http://127.0.0.1:18081"
echo "========== 批3: 文件级提取回归 =========="
echo ""
echo "--- FAT32 分区0 /BIGFILE.BIN (300KB 跨簇链) ---"
python3 direct_img_extract.py "$URL/mbr_test.img" file 0 /BIGFILE.BIN -o /tmp/lf_fat.bin 2>&1 | tail -2
md5sum /tmp/lf_fat.bin
echo "  期望: fc3aeea351cedc3c1c4646cfde94d24a"
echo ""
echo "--- NTFS 分区1 /BIG.BIN (200KB 非驻留多段) ---"
python3 direct_img_extract.py "$URL/mbr_test.img" file 1 /BIG.BIN -o /tmp/lf_ntfs.bin 2>&1 | tail -2
md5sum /tmp/lf_ntfs.bin
echo "  期望: 5e3479d75da0945805c78ae91e13c694"
echo ""
echo "--- NTFS 分区1 /SUB/INNER.TXT (子目录) ---"
python3 direct_img_extract.py "$URL/mbr_test.img" file 1 /SUB/INNER.TXT -o /tmp/lf_inner.txt 2>&1 | tail -2
cat /tmp/lf_inner.txt
echo ""
echo "--- ext4 分区3 /HELLO.TXT ---"
python3 direct_img_extract.py "$URL/mbr_test.img" file 3 /HELLO.TXT -o /tmp/lf_ext_h.txt 2>&1 | tail -2
cat /tmp/lf_ext_h.txt
echo ""
echo "--- ext4 分区3 /BIG.BIN (5000B 跨块 extent) ---"
python3 direct_img_extract.py "$URL/mbr_test.img" file 3 /BIG.BIN -o /tmp/lf_ext_big.bin 2>&1 | tail -2
md5sum /tmp/lf_ext_big.bin
echo "  期望: 5c03d8f2d10aec83a71cdbc2c5cff973"
echo ""
echo "--- 目录列表 --ls (NTFS 根) ---"
python3 direct_img_extract.py "$URL/mbr_test.img" file 1 / --ls 2>&1 | tail -8