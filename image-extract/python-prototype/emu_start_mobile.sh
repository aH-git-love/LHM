#!/bin/bash
# 重启安卓模拟器(KVM 无头), AVD 路径双保险: 环境变量 + 链接到默认搜索路径
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
set -u
export PATH=$PATH:/opt/android-sdk/platform-tools
export ANDROID_SDK_ROOT=/opt/android-sdk
export ANDROID_HOME=/opt/android-sdk
export ANDROID_AVD_HOME=/opt/android-avd

echo "[准备] 杀掉残留…"
pkill -9 -f qemu-system 2>/dev/null; pkill -9 -f "emulator -avd" 2>/dev/null
adb kill-server 2>/dev/null; sleep 2

echo "[准备] 清理快照锁…"
find /opt/android-avd -name "*.lock" -delete 2>/dev/null
echo "  lock 已清理"

echo "[准备] AVD 链接到默认搜索路径…"
mkdir -p "$HOME/.android/avd"
ln -sf /opt/android-avd/memoir.avd "$HOME/.android/avd/memoir.avd"
cp -n /opt/android-avd/memoir.ini "$HOME/.android/avd/memoir.ini" 2>/dev/null || true
echo "  AVD: $(ls -d $HOME/.android/avd/memoir.avd 2>&1)"

echo "[准备] kvm 权限…"
sudo usermod -aG kvm dev 2>/dev/null && echo "  dev -> kvm 组"
ls -la /dev/kvm

echo "[1/4] 启动模拟器(sudo -E 保留环境变量, 无快照, 无头)…"
setsid nohup sudo -E /opt/android-sdk/emulator/emulator -avd memoir \
  -no-window -no-audio -no-boot-anim -no-snapshot \
  -gpu swiftshader_indirect -memory 2048 -cores 4 \
  -no-metrics -accel auto \
  >$REPO_ROOT/emu-mobile.log 2>&1 &
sleep 30

echo "[2/4] 等待 adb…"
adb start-server >/dev/null 2>&1
for i in $(seq 1 40); do
  if adb get-state 2>/dev/null | grep -q device; then echo "  adb 在线"; break; fi
  sleep 4
done
echo "[3/4] 等待开机完成…"
for i in $(seq 1 50); do
  B=$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')
  if [ "$B" = "1" ]; then echo "  开机完成"; break; fi
  sleep 4
done
echo "[4/4] 系统信息:"
adb shell getprop ro.build.version.release | tr -d '\r'
adb shell uname -a
adb shell "ls /system/bin/curl 2>/dev/null; which curl toybox 2>/dev/null; toybox --list 2>/dev/null | grep -E 'wget|dd|md5sum' | head -5"
echo "模拟器启动完成"