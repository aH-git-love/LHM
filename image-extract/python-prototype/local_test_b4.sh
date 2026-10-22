#!/bin/bash
set -u
cd .
URL="http://127.0.0.1:18081"
echo "========== 批4: 异常路径 + 容器内文件 =========="
echo "--- 1. 不支持 Range(返回 200) 应拒绝 ---"
python3 direct_img_extract.py "http://127.0.0.1:18082/no_range_test.img" list 2>&1 | tail -2 || true
echo ""
echo "--- 2. 404 直链应报错 ---"
python3 direct_img_extract.py "$URL/not_exist.img" list 2>&1 | tail -2 || true
echo ""
echo "--- 3. 不存在文件应报错 ---"
python3 direct_img_extract.py "$URL/mbr_test.img" file 1 /NO_SUCH.txt -o /tmp/x 2>&1 | tail -2 || true
echo ""
echo "--- 4. 动态 VHD 容器内 NTFS /BIG.BIN ---"
python3 direct_img_extract.py "$URL/dynamic_vhd_test.img" file 1 /BIG.BIN -o /tmp/vhd_ntfs.bin 2>&1 | tail -2
md5sum /tmp/vhd_ntfs.bin
echo "  期望: 5e3479d75da0945805c78ae91e13c694"
echo ""
echo "--- 5. 动态 VHDX 容器内 ext4 /BIG.BIN ---"
python3 direct_img_extract.py "$URL/dynamic_vhdx_test.img" file 3 /BIG.BIN -o /tmp/vhdx_ext.bin 2>&1 | tail -2
md5sum /tmp/vhdx_ext.bin
echo "  期望: 5c03d8f2d10aec83a71cdbc2c5cff973"
echo ""
echo "--- 6. 服务器流量统计 ---"
curl -s -m 5 "$URL/stats"