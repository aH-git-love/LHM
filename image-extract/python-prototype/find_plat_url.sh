#!/bin/bash
# 查 android-34 platform 的正确下载 URL
curl -s --max-time 30 'https://dl.google.com/android/repository/repository2-3.xml' > /tmp/repo.xml
grep -oE 'platform-34[^<"]*\.zip' /tmp/repo.xml | sort -u | head -8
echo '--- 完整 archive 列表 ---'
grep -oE 'android-34[^<"]*\.zip' /tmp/repo.xml | sort -u | head -10