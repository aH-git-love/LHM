#!/bin/bash
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
set -e
cd ./android
# 同步最新 settings
cp $REPO_ROOT/android/settings.gradle.kts settings.gradle.kts
cp $REPO_ROOT/android/build.gradle.kts build.gradle.kts
cp $REPO_ROOT/android/app/build.gradle.kts app/build.gradle.kts
cp -r $REPO_ROOT/android/app/src app/src
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
export ANDROID_HOME=/opt/android-sdk
export ANDROID_SDK_ROOT=/opt/android-sdk
export GRADLE_USER_HOME=./android/.gradle_home
echo "=== 构建 ==="
gradle --no-daemon :app:assembleDebug > /tmp/build.log 2>&1
echo "EXIT=$?"
grep -nE 'FAILURE|What went wrong|error:|Could not|BUILD|warning:' /tmp/build.log | head -25
echo "=== APK ==="
ls -la app/build/outputs/apk/debug/ 2>/dev/null || tail -30 /tmp/build.log