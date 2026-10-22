#!/bin/bash
set -e
echo "=== 1. SDK 目录改为可写 ==="
sudo chown -R dev:dev /opt/android-sdk
sudo rm -f /opt/android-sdk/build-tools/34.0.0/package.xml
sudo rm -f /opt/android-sdk/platforms/android-34/package.xml

echo "=== 2. 规范化 platform 目录(package id 与路径一致) ==="
# AGP 按目录名 android-<api> 识别, 保留 android-34 即可; 补一个 package.xml 说明
cat > /opt/android-sdk/platforms/android-34/package.xml <<'EOF'
<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<ns3:repository xmlns:ns3="http://schemas.android.com/repository/android/common/01">
  <localPackage path="platforms;android-34" obsolete="false">
    <type-details xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xsi:type="ns3:genericDetailsType"/>
    <revision><major>2</major><minor>0</minor><micro>0</micro></revision>
    <display-name>Android SDK Platform 34</display-name>
    <uses-license ref="android-sdk-license"/>
  </localPackage>
</ns3:repository>
EOF

echo "=== 3. gradle.properties 禁止 SDK 自动下载 ==="
cd ./android
cat > gradle.properties <<'EOF'
org.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8
android.useAndroidX=false
android.nonTransitiveRClass=true
org.gradle.parallel=true
org.gradle.caching=true
android.builder.sdkDownload=false
EOF

echo "=== 4. 重新构建 ==="
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
export ANDROID_HOME=/opt/android-sdk
export ANDROID_SDK_ROOT=/opt/android-sdk
export GRADLE_USER_HOME=./android/.gradle_home
gradle --no-daemon :app:assembleDebug > /tmp/build2.log 2>&1
echo "GRADLE_EXIT=$?"
grep -nE 'FAILURE|What went wrong|error:|Could not|BUILD (SUCCESS|FAILED)|\.java:' /tmp/build2.log | head -25
echo "=== APK ==="
ls -la app/build/outputs/apk/debug/ 2>/dev/null || tail -25 /tmp/build2.log