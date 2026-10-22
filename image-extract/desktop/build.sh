#!/usr/bin/env bash
# 桌面版构建: 解析内核 + 桌面 UI -> 可执行 fat jar
#
# 用法:
#   bash build.sh
#
# 依赖: JDK 17, 用 JAVA_HOME 指定; 未指定时按常见安装位置自动探测
#
# 产物: desktop/dist/ImgExtract.jar
#
# 说明: 20 个解析内核类直接取 ../android/app/src/main/java/com/fj/imgextract,
#       排除 3 个 Android 专用类 (MainActivity / ItemPicker / SimpleFileProvider)。
#       手机端和桌面端因此跑同一套内核。

set -e

ROOT="$(cd "$(dirname "$0")" && pwd)"
CORE="$ROOT/../android/app/src/main/java/com/fj/imgextract"
SRC="$ROOT/src/main/java/com/fj/imgextract"
BUILD="$ROOT/build"
CLASSES="$BUILD/classes"
JAR="$ROOT/dist/ImgExtract.jar"

# ---- 定位 JDK ----
if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/javac" ]; then
    JAVA_BIN="$JAVA_HOME/bin"
elif [ -x /usr/lib/jvm/*/bin/javac ]; then
    JAVA_BIN="$(dirname "$(ls /usr/lib/jvm/*/bin/javac | head -1)")"
elif command -v javac >/dev/null 2>&1; then
    JAVA_BIN="$(dirname "$(command -v javac)")"
else
    echo "错误: 找不到 JDK, 请设置 JAVA_HOME" >&2
    exit 2
fi
echo "== 使用 JDK: $JAVA_BIN =="

rm -rf "$CLASSES"
mkdir -p "$CLASSES" "$ROOT/dist"

echo "== 编译 =="
find "$CORE" -name '*.java' \
    ! -name 'MainActivity.java' \
    ! -name 'ItemPicker.java' \
    ! -name 'SimpleFileProvider.java' > "$BUILD/core.list"
find "$SRC" -name '*.java' > "$BUILD/desktop.list"

cat "$BUILD/core.list" "$BUILD/desktop.list" | tr '\n' ' ' > "$BUILD/all.list"
# shellcheck disable=SC2046
"$JAVA_BIN/javac" -encoding UTF-8 -nowarn -d "$CLASSES" \
    -source 17 -target 17 $(cat "$BUILD/all.list")

echo "== 打包 fat jar =="
"$JAVA_BIN/jar" --create --file "$JAR" --main-class com.fj.imgextract.DesktopMain \
    -C "$CLASSES" .

SIZE=$(du -h "$JAR" | cut -f1)
echo ""
echo "== 完成: $JAR ($SIZE) =="
echo ""
echo "运行:"
echo "  图形界面   java -jar \"$JAR\""
echo "  命令行     java -jar \"$JAR\" <源文件> --all --out <目录>"
