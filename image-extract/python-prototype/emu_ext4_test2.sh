#!/bin/bash
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
echo "=== ext4 /HELLO.TXT (坐标驱动) ==="
bash $REPO_ROOT/emu_app_test2.sh 3 /HELLO.TXT 2>&1 | tail -14