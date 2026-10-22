#!/bin/bash
set -e
echo "=== 删掉手写 package.xml(AGP 按目录名识别 platform) ==="
sudo rm -f /opt/android-sdk/platforms/android-34/package.xml
echo "=== 清理 build 缓存并重建 ==="
cd ./android
rm -rf app/build .gradle_home/caches/modules-2 2>/dev/null || true
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
export ANDROID_HOME=/opt/android-sdk
export ANDROID_SDK_ROOT=/opt/android-sdk
export GRADLE_USER_HOME=./android/.gradle_home
gradle --no-daemon :app:assembleDebug > /tmp/build3.log 2>&1
echo "GRADLE_EXIT=$?"
grep -nE 'FAILURE|What went wrong|error:|Could not|BUILD (SUCCESS|FAILED)|\.java:' /tmp/build3.log | head -25
echo "=== APK ==="
ls -la app/build/outputs/apk/debug/ 2>/dev/null || tail -25 /tmp/build3.log