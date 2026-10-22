#!/bin/bash
set -e
echo "=== 给 android-34 写 source.properties(AGP 识别 platform 的标记文件) ==="
sudo tee /opt/android-sdk/platforms/android-34/source.properties > /dev/null <<'EOF'
Pkg.Revision=2
Pkg.Desc=Android SDK Platform 34
Pkg.UserDirs=1
AndroidVersion.ApiLevel=34
EOF

echo "=== 确认 build-tools 版本目录 ==="
ls /opt/android-sdk/build-tools/
echo "=== 确认 aapt2 ==="
ls /opt/android-sdk/build-tools/34.0.0/aapt2

echo "=== 重建 ==="
cd ./android
rm -rf app/build
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
export ANDROID_HOME=/opt/android-sdk
export ANDROID_SDK_ROOT=/opt/android-sdk
export GRADLE_USER_HOME=./android/.gradle_home
gradle --no-daemon :app:assembleDebug > /tmp/build4.log 2>&1
echo "GRADLE_EXIT=$?"
grep -nE 'What went wrong|error:|Could not|BUILD (SUCCESS|FAILED)|\.java:[0-9]|Unmarshal' /tmp/build4.log | head -30
echo "=== APK ==="
ls -la app/build/outputs/apk/debug/ 2>/dev/null || tail -20 /tmp/build4.log