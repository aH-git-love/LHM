#!/bin/bash
# 在 WSL 中构建 Android APK
set -e
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
export ANDROID_HOME=/opt/android-sdk
export ANDROID_SDK_ROOT=/opt/android-sdk
cd ./android

echo "=== 配置 local.properties ==="
cat > local.properties <<EOF
sdk.dir=$ANDROID_HOME
EOF

echo "=== Gradle 镜像(阿里云, 加速依赖下载) ==="
mkdir -p ~/.gradle
cat > ~/.gradle/init.gradle <<'EOF'
allprojects {
    repositories {
        maven { url 'https://maven.aliyun.com/repository/google' }
        maven { url 'https://maven.aliyun.com/repository/central' }
        maven { url 'https://maven.aliyun.com/repository/gradle-plugin' }
        mavenCentral()
    }
}
EOF
# 记得 google() 在前, 用 aliyun 的 google 镜像替代
sed -i 's#google()#maven { url "https://maven.aliyun.com/repository/google" }#' settings.gradle.kts build.gradle.kts app/build.gradle.kts || true
sed -i 's#gradlePluginPortal()#maven { url "https://maven.aliyun.com/repository/gradle-plugin" }#' settings.gradle.kts || true

echo "=== 开始构建(首次会下载 Gradle 插件与依赖) ==="
export GRADLE_USER_HOME=./android/.gradle_home
gradle --no-daemon :app:assembleDebug --stacktrace 2>&1 | tail -40

echo ""
echo "=== APK 产物 ==="
ls -la app/build/outputs/apk/debug/ 2>/dev/null || echo "构建失败"