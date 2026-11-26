#!/usr/bin/env bash
# 桌面端跨平台构建: 一套 jar, 四个平台的免安装包
#
# 产物 (image-extract/desktop/dist/):
#   ImgExtract.jar                              通用, 有 JRE 17+ 就能跑
#   ImgExtract-linux-x64.tar.gz                 Linux 免安装
#   ImgExtract-linux-aarch64.tar.gz             ARM64 Linux
#   ImgExtract-macos-x64.tar.gz                 macOS Intel
#   ImgExtract-macos-aarch64.tar.gz             macOS Apple Silicon
#   ImgExtract-windows-x64.zip                  Windows 免安装
#
# 用法: bash package_all.sh
#
# JRE 策略: 优先复用本地 JDK 自带 runtime (Windows/Linux 当前架构),
#          其它架构从 Adoptium 拉官方 JRE 17, 失败则该平台只出 tar 内嵌 jar,
#          并生成 run.sh / run.cmd 由用户自带 java 跑。

set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
cd "$ROOT"

APP="ImgExtract"
VER="$(tr -d '\r\n' < "$ROOT/VERSION")"
DIST="$ROOT/dist"
WORK="$ROOT/build/pkg_all"
PROXY="${https_proxy:-}"

if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/javac" ]; then
    JAVA_BIN="$JAVA_HOME/bin"
elif [ -x /usr/lib/jvm/*/bin/javac ]; then
    JAVA_BIN="$(dirname "$(ls /usr/lib/jvm/*/bin/javac | head -1)")"
elif command -v javac >/dev/null 2>&1; then
    JAVA_BIN="$(dirname "$(command -v javac)")"
else
    echo "错误: 找不到 JDK" >&2; exit 2
fi

echo "== JDK: $JAVA_BIN =="

echo "== 1. 编译 jar =="
bash build.sh | tail -4
[ -f "$DIST/$APP.jar" ] || { echo "jar 没出来"; exit 1; }

rm -rf "$WORK"; mkdir -p "$WORK"
cd "$WORK"

RUN_LINUX='#!/usr/bin/env bash
HERE="$(cd "$(dirname "$0")" && pwd)"
if [ -x "$HERE/jre/bin/java" ]; then JAVA="$HERE/jre/bin/java"
elif [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then JAVA="$JAVA_HOME/bin/java"
elif command -v java >/dev/null 2>&1; then JAVA=java
else echo "需要 Java 17+: https://adoptium.net" >&2; exit 1; fi
exec "$JAVA" -Dfile.encoding=UTF-8 -jar "$HERE/lib/ImgExtract.jar" "$@"'

RUN_WIN='@echo off
setlocal
set HERE=%~dp0
if exist "%HERE%jre\bin\java.exe" set JAVA=%HERE%jre\bin\java.exe
if defined JAVA_HOME if not defined JAVA set JAVA=%JAVA_HOME%\bin\java.exe
if not defined JAVA (
  where java >nul 2>nul && set JAVA=java
)
if not defined JAVA (
  echo 需要 Java 17+: https://adoptium.net
  exit /b 1
)
"%JAVA%" -Dfile.encoding=UTF-8 -jar "%HERE%lib\ImgExtract.jar" %*'

RUN_MAC='#!/usr/bin/env bash
HERE="$(cd "$(dirname "$0")" && pwd)"
if [ -x "$HERE/jre/Contents/Home/bin/java" ]; then JAVA="$HERE/jre/Contents/Home/bin/java"
elif [ -x "$HERE/jre/bin/java" ]; then JAVA="$HERE/jre/bin/java"
elif [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then JAVA="$JAVA_HOME/bin/java"
elif command -v java >/dev/null 2>&1; then JAVA=java
else echo "需要 Java 17+: https://adoptium.net" >&2; exit 1; fi
exec "$JAVA" -Dfile.encoding=UTF-8 -jar "$HERE/lib/ImgExtract.jar" "$@"'

cat > README.txt <<'EOF'
ImgExtract 直链镜像分区/文件提取工具
=====================================

用法:
  命令行   ./ImgExtract <镜像文件或URL> [选项]
  图形界面 ./ImgExtract gui          (或无参数)

常用:
  ImgExtract super.img --units                看分区列表
  ImgExtract super.img --ls /                  看某个分区根目录
  ImgExtract super.img --get "system/build.prop" --out ./out
  ImgExtract payload.bin --payload             展开 OTA payload
  ImgExtract super.img --all --out ./out       全量提取

系统要求:
  自带 jre 的包双击/执行即可, 不需要装 Java。
  只有 jar 的版本需要 Java 17 或更高: https://adoptium.net

支持:
  http/https 直链(需 Range), 本地文件, erofs/ext4/fat32/ntfs,
  GPT/MBR/EBR, Android sparse, VHD/VHDX, LP super.img,
  OTA payload.bin, zip/zip64, tar/tar.gz, 7z,
  bzip2/lzma/lzma2/xz(含 x86 BCJ)
EOF

mkdir -p lib
cp "$DIST/$APP.jar" "lib/$APP.jar"

# ---------- JRE 拉取 ----------
fetch_jre() {  # $1=os $2=arch $3=staging目录 $4=内部java相对路径
    local os="$1" arch="$2" stage="$3" inner="$4"
    local json="$WORK/api_${os}_${arch}.json"
    curl -sS ${PROXY:+--proxy "$PROXY"} --max-time 60 -o "$json"         "https://api.adoptium.net/v3/assets/latest/17/hotspot?architecture=${arch}&image_type=jre&os=${os}&vendor=eclipse" || return 1
    local url
    url="$(python3 -c "
import json,sys
d=json.load(open(sys.argv[1],encoding='utf-8'))
print(d[0]['binary']['package']['link'] if d else '')
" "$json")"
    [ -n "$url" ] || { echo "    没拿到 $os-$arch 下载地址"; return 1; }
    local tgz="$WORK/$(basename "$url" | sed 's/%2B/+/g')"
    echo "    下载 $(basename "$tgz")"
    curl -sSL ${PROXY:+--proxy "$PROXY"} --max-time 600 -o "$tgz" "$url" || return 1
    local tmp="$WORK/_x_${os}_${arch}"
    rm -rf "$tmp"; mkdir -p "$tmp"
    tar -xzf "$tgz" -C "$tmp" || return 1
    local root
    root="$(ls -d "$tmp"/*/ 2>/dev/null | head -1)"
    [ -n "$root" ] || { echo "    解压结构异常"; return 1; }
    rm -rf "$stage"; mkdir -p "$stage"
    cp -r "$root". "$stage"/
    rm -rf "$tmp" "$tgz"
    rm -rf "$stage/jmods" "$stage/legal" "$stage/man" "$stage/README" "$stage/NOTICE"
    if [ -f "$stage/$inner" ]; then
        echo "    JRE OK"
        return 0
    fi
    echo "    JRE 结构异常 (缺 $inner)"; rm -rf "$stage"; return 1
}

# ============ Windows x64 ============
echo "== 2. Windows x64 =="
W="$WORK/win-x64"; rm -rf "$W"; mkdir -p "$W"
cp -r lib "$W/lib"
printf '%s' "$RUN_WIN" > "$W/ImgExtract.cmd"
unix2dos "$W/ImgExtract.cmd" 2>/dev/null || sed -i 's/$/\r/' "$W/ImgExtract.cmd"
cp README.txt "$W/"
if [ -f "${JAVA_HOME:-}/lib/jrt-fs.jar" ] && [ -f "${JAVA_HOME:-}/bin/java.exe" ]; then
    # 本机就是 Windows: 用 jlink 精简出运行时, 别把整个 JDK 塞进去
    rm -rf "$W/jre"
    "$JAVA_BIN/jlink" --add-modules java.base,java.desktop,java.logging,java.naming,java.net.http,java.management,java.xml,java.security.jgss,jdk.crypto.ec,jdk.unsupported \
        --strip-debug --no-man-pages --no-header-files --compress=2 \
        --output "$W/jre" 2>&1 | tail -2
    rm -rf "$W/jre/jmods" "$W/jre/legal" "$W/jre/man"
    echo "    jlink runtime: $(du -sh "$W/jre" | cut -f1)"
else
    fetch_jre windows x64 "$W/jre" "bin/java.exe" \
        || echo "    Windows JRE 拉取失败, 只发 jar"
fi
python3 "$ROOT/mkdist_zip.py" "$W" "$DIST/$APP-windows-x64.zip" \
    && echo "    -> $DIST/$APP-windows-x64.zip"

# ============ Linux x64 ============
echo "== 3. Linux x64 =="
L="$WORK/linux-x64"; rm -rf "$L"; mkdir -p "$L"
cp -r lib "$L/lib"; printf '%s' "$RUN_LINUX" > "$L/ImgExtract"; chmod +x "$L/ImgExtract"
cp README.txt "$L/"
fetch_jre linux x64 "$L/jre" "bin/java" \
    || echo "    Linux JRE 拉取失败, 只发 jar + 启动脚本"
python3 "$ROOT/mkdist_tar.py" "$L" "$DIST/$APP-linux-x64.tar.gz" \
    && echo "    -> $DIST/$APP-linux-x64.tar.gz ($(du -h "$DIST/$APP-linux-x64.tar.gz" | cut -f1))"

# ============ Linux aarch64 ============
echo "== 4. Linux aarch64 =="
LA="$WORK/linux-aarch64"; rm -rf "$LA"; mkdir -p "$LA"
cp -r lib "$LA/lib"; printf '%s' "$RUN_LINUX" > "$LA/ImgExtract"; chmod +x "$LA/ImgExtract"
cp README.txt "$LA/"
fetch_jre linux aarch64 "$LA/jre" "bin/java" \
    || echo "    aarch64 JRE 拉取失败, 只发 jar + 启动脚本"
python3 "$ROOT/mkdist_tar.py" "$LA" "$DIST/$APP-linux-aarch64.tar.gz" \
    && echo "    -> $DIST/$APP-linux-aarch64.tar.gz ($(du -h "$DIST/$APP-linux-aarch64.tar.gz" | cut -f1))"

# ============ macOS x64 ============
echo "== 5. macOS x64 =="
MX="$WORK/macos-x64"; rm -rf "$MX"; mkdir -p "$MX"
cp -r lib "$MX/lib"; printf '%s' "$RUN_MAC" > "$MX/ImgExtract"; chmod +x "$MX/ImgExtract"
cp README.txt "$MX/"
fetch_jre mac x64 "$MX/jre" "Contents/Home/bin/java" \
    || echo "    macOS Intel JRE 拉取失败, 只发 jar + 启动脚本"
python3 "$ROOT/mkdist_tar.py" "$MX" "$DIST/$APP-macos-x64.tar.gz" \
    && echo "    -> $DIST/$APP-macos-x64.tar.gz ($(du -h "$DIST/$APP-macos-x64.tar.gz" | cut -f1))"

# ============ macOS aarch64 ============
echo "== 6. macOS aarch64 =="
MA="$WORK/macos-aarch64"; rm -rf "$MA"; mkdir -p "$MA"
cp -r lib "$MA/lib"; printf '%s' "$RUN_MAC" > "$MA/ImgExtract"; chmod +x "$MA/ImgExtract"
cp README.txt "$MA/"
fetch_jre mac aarch64 "$MA/jre" "Contents/Home/bin/java" \
    || echo "    macOS Apple JRE 拉取失败, 只发 jar + 启动脚本"
python3 "$ROOT/mkdist_tar.py" "$MA" "$DIST/$APP-macos-aarch64.tar.gz" \
    && echo "    -> $DIST/$APP-macos-aarch64.tar.gz ($(du -h "$DIST/$APP-macos-aarch64.tar.gz" | cut -f1))"

echo ""
echo "== 全部产物 =="
ls -lh "$DIST" | awk 'NR>1 {printf "  %-38s %s\n", $NF, $5}'
