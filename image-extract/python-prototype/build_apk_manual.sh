#!/bin/bash
# 手工打包 APK: aapt2 compile/link -> javac -> d8 -> 合并 -> zipalign -> apksigner
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
set -e
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
SDK=/opt/android-sdk
BT=$SDK/build-tools/34.0.0
PLAT=$SDK/platforms/android-34
APP=./android/app
SRC=$APP/src/main
OUT=./apkout
rm -rf $OUT
mkdir -p $OUT/gen $OUT/classes $OUT/dex $OUT/res $OUT/out

echo "=== 1. aapt2 compile 资源(--dir 一次编译整个 res) ==="
$BT/aapt2 compile --dir $SRC/res -o $OUT/res.zip 2>&1 | tail -3
unzip -q -o $OUT/res.zip -d $OUT/res_flat
echo "compiled: $(ls $OUT/res_flat | wc -l) flat 文件"

echo "=== 2. aapt2 link(生成 base APK + R.java) ==="
$BT/aapt2 link \
  -o $OUT/base.apk \
  -I $PLAT/android.jar \
  --manifest $SRC/AndroidManifest.xml \
  --java $OUT/gen \
  $(find $OUT/res_flat -name '*.flat' | tr '\n' ' ') \
  --auto-add-overlay 2>&1 | tail -5
echo "linked: $(ls -la $OUT/base.apk 2>/dev/null | awk '{print $5}') bytes"

echo "=== 3. javac 编译 Java 源码 ==="
find $SRC/java -name '*.java' > $OUT/sources.txt
javac -source 17 -target 17 \
  -classpath $PLAT/android.jar:$OUT/gen \
  -d $OUT/classes @$OUT/sources.txt 2>&1 | head -20
echo "classes: $(find $OUT/classes -name '*.class' | wc -l) files"

echo "=== 4. d8 生成 dex ==="
$BT/d8 --release --lib $PLAT/android.jar --output $OUT/dex \
  $(find $OUT/classes -name '*.class') 2>&1 | tail -3
ls -la $OUT/dex/ | head -3

echo "=== 5. 合并 dex 进 APK ==="
cp $OUT/base.apk $OUT/unsigned.apk
cd $OUT
zip -q -j unsigned.apk dex/classes.dex
echo "merged"

echo "=== 6. zipalign ==="
$BT/zipalign -f 4 unsigned.apk aligned.apk
echo "aligned"

echo "=== 7. apksigner 签名(debug key) ==="
# 生成/复用 debug keystore
KS=$HOME/android-debug.keystore
if [ ! -f "$KS" ]; then
  keytool -genkeypair -v -keystore "$KS" -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" 2>&1 | tail -2
fi
$BT/apksigner sign --ks "$KS" --ks-pass pass:${KS_PASS:-android} --key-pass pass:${KS_PASS:-android} \
  --out final.apk aligned.apk 2>&1 | tail -3
$BT/apksigner verify final.apk
echo ""
echo "=== 8. 结果 ==="
ls -la $OUT/final.apk
cp $OUT/final.apk ./ImgExtract.apk
cp $OUT/final.apk $REPO_ROOT/ImgExtract.apk
echo "APK 已输出: $REPO_ROOT/ImgExtract.apk"