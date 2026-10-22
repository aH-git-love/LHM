#!/bin/bash
# WSL 环境检查脚本
set -e
echo "=== python ==="
python3 --version
python3 -c "import requests; print('requests', requests.__version__)" 2>&1 || echo "NO_REQUESTS"
echo "=== tools ==="
for t in curl wget adb emulator qemu-img; do
  if command -v "$t" >/dev/null 2>&1; then echo "$t: $(command -v $t)"; else echo "$t: MISSING"; fi
done
echo "=== dirs ==="
mkdir -p ~/imgx
echo "imgx ok: $HOME/imgx"
ls /opt/android-sdk/emulator/emulator 2>/dev/null || echo "no emulator binary"
ls /opt/android-avd 2>/dev/null || echo "no avd dir"
