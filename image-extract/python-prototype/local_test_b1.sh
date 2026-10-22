#!/bin/bash
set -u
cd .
URL="http://127.0.0.1:18081"
echo "========== 批1: 直链列表回归 =========="
for img in mbr_test.img gpt_test.img iso_test.img fixed_vhd_test.img dynamic_vhd_test.img dynamic_vhdx_test.img; do
  echo ""
  echo "--- list $img ---"
  python3 direct_img_extract.py "$URL/$img" list 2>&1 | head -12
done