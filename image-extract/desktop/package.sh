#!/usr/bin/env bash
# 桌面端打包: jar -> 免安装 app-image (Windows) -> zip -> 冒烟
#
# 用法:
#   bash package.sh
#
# 依赖: JDK 17 (需含 jpackage), Windows 下可用; 非 Windows 只做到 jar 那步
#
# 产物:
#   desktop/dist/ImgExtract.jar
#   desktop/dist/ImgExtract/            (免安装目录, 含运行时)
#   desktop/dist/ImgExtract-win64-portable.zip   (分发用, mkdist_exe_cs.py 的输入)
#
# 注意: jpackage 的 --input 目录必须只放 jar。如果把 dist 整个丢进去,
#       输出目录会被递归包含, 生成超长嵌套路径, Windows 自己都删不掉。

set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
cd "$ROOT"

APP_NAME="ImgExtract"
APP_VERSION="$(tr -d '\r\n' < "$ROOT/VERSION")"
DIST="$ROOT/dist"

# ---- 定位 JDK ----
if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/jar" ]; then
    JAVA_BIN="$JAVA_HOME/bin"
elif [ -x /usr/lib/jvm/*/bin/jar ]; then
    JAVA_BIN="$(dirname "$(ls /usr/lib/jvm/*/bin/jar | head -1)")"
else
    echo "错误: 找不到 JDK, 请设置 JAVA_HOME" >&2
    exit 2
fi

echo "== 1. 编译 jar =="
bash build.sh | tail -3

# ---- 非 Windows: jpackage 不可用, 到 jar 为止 ----
JPACKAGE=""
for c in "$JAVA_BIN/jpackage" "$JAVA_BIN/jpackage.exe"; do
    [ -x "$c" ] && JPACKAGE="$c" && break
done
if [ -z "$JPACKAGE" ]; then
    echo ""
    echo "== jpackage 不可用 (仅 macOS/Linux/Windows 且需 JDK 17), 打包到 jar 为止 =="
    echo "   jar: $ROOT/dist/ImgExtract.jar"
    exit 0
fi

echo "== 2. 打 app-image =="
rm -rf "dist/$APP_NAME" build/pkg
mkdir -p build/pkg
cp dist/ImgExtract.jar "build/pkg/"
"$JPACKAGE" --type app-image --name "$APP_NAME" \
    --input build/pkg --main-jar ImgExtract.jar \
    --main-class com.fj.imgextract.DesktopMain --app-version "$APP_VERSION" \
    --dest dist --win-console --java-options -Dfile.encoding=UTF-8 2>&1 | tail -3

echo "== 3. 打 zip =="
# zip 内顶层必须是 ImgExtract/, 所以在 dist 里打, 名字定死给 mkdist_exe_cs.py 用
ZIPNAME="ImgExtract-win64-portable.zip"
ZIP="$DIST/$ZIPNAME"
rm -f "$ZIP"
if command -v 7z >/dev/null 2>&1; then
    ( cd "$DIST" && 7z a -tzip -mx=9 "$ZIPNAME" "$APP_NAME" >/dev/null )
elif command -v 7za >/dev/null 2>&1; then
    ( cd "$DIST" && 7za a -tzip -mx=9 "$ZIPNAME" "$APP_NAME" >/dev/null )
elif [ -x "/c/Program Files/7-Zip/7z.exe" ]; then
    ( cd "$DIST" && "/c/Program Files/7-Zip/7z.exe" a -tzip -mx=9 "$ZIPNAME" "$APP_NAME" >/dev/null )
elif command -v zip >/dev/null 2>&1; then
    ( cd "$DIST" && zip -r -9 -q "$ZIPNAME" "$APP_NAME" )
else
    echo "   警告: 找不到压缩工具, 跳过 zip"
    ZIP=""
fi
[ -n "$ZIP" ] && ls -lh "$ZIP"

echo "== 4. 冒烟 =="
EXE="dist/$APP_NAME/$APP_NAME.exe"
if [ -x "$EXE" ]; then
    "$EXE" --help 2>&1 | sed -n '1,3p'
elif [ -x "dist/$APP_NAME/bin/$APP_NAME" ]; then
    "dist/$APP_NAME/bin/$APP_NAME" --help 2>&1 | sed -n '1,3p'
fi

echo ""
echo "== 完成 =="
echo "   jar:    $ROOT/dist/ImgExtract.jar"
echo "   免安装: $ROOT/dist/$APP_NAME/"
[ -n "$ZIP" ] && echo "   分发:   $ZIP"
