#!/bin/bash
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
adb install -r $REPO_ROOT/ImgExtract.apk 2>&1 | tail -1
echo "=== FAT32 /BIGFILE.BIN ==="
bash $REPO_ROOT/emu_app_test.sh 0 /BIGFILE.BIN 2>&1 | tail -8