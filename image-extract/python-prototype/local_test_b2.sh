#!/bin/bash
set -u
cd .
URL="http://127.0.0.1:18081"
echo "========== 批2: 分区提取回归 =========="
echo "--- extract mbr_test.img 分区3 (ext4 逻辑分区) ---"
python3 direct_img_extract.py "$URL/mbr_test.img" extract 3 -o /tmp/loc_p3.img 2>&1 | tail -3
echo ""
echo "--- extract gpt_test.img 分区1 (NTFS 40MB) ---"
python3 direct_img_extract.py "$URL/gpt_test.img" extract 1 -o /tmp/loc_g1.img 2>&1 | tail -3
echo ""
echo "--- md5 对照 ---"
echo "参考 mbr 分区3(源文件对应区段):"
dd if=mbr_test.img of=/tmp/ref_p3.img bs=512 skip=126976 count=38912 2>/dev/null
md5sum /tmp/ref_p3.img /tmp/loc_p3.img
echo ""
echo "参考 gpt 分区1(源文件对应区段):"
dd if=gpt_test.img of=/tmp/ref_g1.img bs=512 skip=43008 count=81920 2>/dev/null
md5sum /tmp/ref_g1.img /tmp/loc_g1.img