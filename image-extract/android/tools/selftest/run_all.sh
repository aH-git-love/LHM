# -*- mode: sh -*-
#
# 一键回归: 生成夹具 -> 编译核心类与测试 -> 跑 SelfTest + CoreTest
#
# 用法 (在 android/ 或仓库根执行):
#   bash tools/selftest/run_all.sh             # 全流程
#   SKIP_GEN=1 bash tools/selftest/run_all.sh  # 复用已有夹具
#
set -euo pipefail

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
ROOT=$(cd "$HERE/../.." && pwd)          # android/
REPO=$(cd "$ROOT/.." && pwd)             # 仓库根 (SelfTest 的默认夹具相对路径基于此)

# ---- JDK ----
if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/javac" ]; then
    JAVA_BIN="$JAVA_HOME/bin"
elif [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/javac.exe" ]; then
    JAVA_BIN="$JAVA_HOME/bin"
elif [ -x /usr/lib/jvm/*/bin/javac ]; then
    JAVA_BIN="$(dirname "$(ls /usr/lib/jvm/*/bin/javac | head -1)")"
elif command -v javac >/dev/null 2>&1; then
    JAVA_BIN="$(dirname "$(command -v javac)")"
else
    echo "找不到 JDK, 请设置 JAVA_HOME" >&2
    exit 2
fi

# ---- Python (生成 7z 夹具需要 py7zr) ----
py() {
    if command -v python >/dev/null 2>&1 && python -c "import py7zr" >/dev/null 2>&1; then
        python "$@"
    elif command -v python3 >/dev/null 2>&1; then
        python3 "$@"
    else
        python3 "$@"
    fi
}

if [ "${SKIP_GEN:-0}" != "1" ]; then
    echo "== 生成夹具 =="
    py "$ROOT/tools/selftest/gen_data.py"
    py "$ROOT/tools/selftest/gen_extra.py"
fi

echo "== 编译 =="
CLASSES="$ROOT/build/test/classes"
rm -rf "$CLASSES"
mkdir -p "$CLASSES"
mapfile -t SRC < <(cd "$ROOT" && find app/src/main/java/com/fj/imgextract -name '*.java' \
        ! -name 'MainActivity.java' ! -name 'SimpleFileProvider.java' \
        ! -name 'ItemPicker.java' -printf '%p\n')
"$JAVA_BIN/javac" -encoding UTF-8 -nowarn -d "$CLASSES" \
    "${SRC[@]/#/$ROOT/}" \
    "$ROOT/tools/selftest/SelfTest.java" "$ROOT/tools/selftest/CoreTest.java" \
    "$ROOT/tools/selftest/OtaHeaderTest.java" \
    "$ROOT/tools/selftest/RemoteReadTest.java" \
    "$ROOT/tools/selftest/OtaSpeedTest.java" \
    "$ROOT/tools/selftest/OtaParallelTest.java"

cd "$REPO"
echo
echo "==================== SelfTest (7z/OTA/分区表/文件系统) ===================="
"$JAVA_BIN/java" -Dfile.encoding=UTF-8 -cp "$CLASSES" com.fj.imgextract.SelfTest

echo
echo "==================== CoreTest (LP/TAR/Sparse/ZIP/压缩/Range) ===================="
"$JAVA_BIN/java" -Dfile.encoding=UTF-8 -cp "$CLASSES" com.fj.imgextract.CoreTest

echo
echo "==================== OTA header bounds ===================="
"$JAVA_BIN/java" -Dfile.encoding=UTF-8 -cp "$CLASSES" com.fj.imgextract.OtaHeaderTest

echo "==================== Remote read progress/cancellation ===================="
"$JAVA_BIN/java" -Dfile.encoding=UTF-8 -cp "$CLASSES" com.fj.imgextract.RemoteReadTest

echo "==================== OTA extraction speed/correctness ===================="
"$JAVA_BIN/java" -Dfile.encoding=UTF-8 -cp "$CLASSES" com.fj.imgextract.OtaSpeedTest

echo "==================== OTA parallel partition isolation ===================="
"$JAVA_BIN/java" -Dfile.encoding=UTF-8 -cp "$CLASSES" com.fj.imgextract.OtaParallelTest

echo "全部回归通过"
