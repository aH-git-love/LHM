"""把 Linux/macOS 的单文件成品拼出来。

Linux  -> ImgExtract-linux-<arch>.run     单文件，双击/chmod +x 后跑
macOS  -> ImgExtract-macos-<arch>.dmg     不行（没 mac 工具），
         改出 ImgExtract-macos-<arch>.zip 内含 .app，拖进应用程序即可

Linux .run 结构: [shell 启动器][tar.gz 载荷]
macOS .zip 结构: ImgExtract.app/Contents/{Info.plist, MacOS/ImgExtract, Resources/{lib,jre}}
"""
import io
import os
from pathlib import Path
import sys
import tarfile
import zipfile

sys.stdout.reconfigure(encoding='utf-8', errors='replace')

ROOT = os.path.dirname(os.path.abspath(__file__))
VERSION = (Path(ROOT) / 'VERSION').read_text(encoding='utf-8').strip()
DIST = os.path.join(ROOT, 'dist')
WORK = os.path.join(ROOT, 'build', 'pkg_all')

BS = chr(92)
NL = chr(10)

RUN_HEADER = '''#!/bin/sh
# ImgExtract 直链镜像提取工具 —— 单文件版
#
# 用法:
#   chmod +x %(name)s && ./%(name)s             图形界面
#   ./%(name)s <镜像> --units                    命令行
#
# 首次运行会解压到 ~/.local/share/ImgExtract/<hash>，之后直接复用。
# 删掉那个目录就回到首次运行状态。

HERE="$(cd "$(dirname "$0")" && pwd)"
FILE="$0"

# ---- 定位载荷起点 ----
SKIP=$(awk '/^__PAYLOAD_BELOW__$/ { print NR + 1; exit 0 }' "$FILE" 2>/dev/null)
if [ -z "$SKIP" ]; then
    echo "[-] 找不到载荷标记" >&2
    exit 1
fi

# ---- hash 用文件大小+名字，稳定即可 ----
HASH=$( (echo "$(basename "$FILE")"; wc -c < "$FILE" | tr -d ' ') | md5sum | cut -c1-10 )
BASE="${XDG_DATA_HOME:-$HOME/.local/share}/ImgExtract/$HASH"

if [ ! -f "$BASE/.ok" ]; then
    echo "[.] 首次运行，解压到 $BASE" >&2
    mkdir -p "$BASE" || exit 1
    if ! tail -n +"$SKIP" "$FILE" | tar -xzf - -C "$BASE" 2>/dev/null; then
        echo "[-] 解压失败" >&2
        rm -rf "$BASE"
        exit 1
    fi
    : > "$BASE/.ok"
fi

if [ ! -x "$BASE/ImgExtract" ]; then
    echo "[-] 解压不完整" >&2
    exit 1
fi

exec "$BASE/ImgExtract" "$@"
exit 1
__PAYLOAD_BELOW__
'''

MAC_LAUNCHER = '''#!/bin/sh
# ImgExtract.app 启动器
HERE="$(cd "$(dirname "$0")/.." && pwd)"
RES="$HERE/Resources"
if [ -x "$RES/jre/Contents/Home/bin/java" ]; then
    JAVA="$RES/jre/Contents/Home/bin/java"
elif [ -x "$RES/jre/bin/java" ]; then
    JAVA="$RES/jre/bin/java"
elif [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
    JAVA="$JAVA_HOME/bin/java"
else
    JAVA=java
fi
exec "$JAVA" -Dfile.encoding=UTF-8 -jar "$RES/lib/ImgExtract.jar" "$@"
'''

INFO_PLIST = '''<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>CFBundleName</key><string>ImgExtract</string>
    <key>CFBundleDisplayName</key><string>ImgExtract</string>
    <key>CFBundleIdentifier</key><string>com.fj.imgextract</string>
    <key>CFBundleVersion</key><string>{version}</string>
    <key>CFBundleShortVersionString</key><string>{version}</string>
    <key>CFBundlePackageType</key><string>APPL</string>
    <key>CFBundleExecutable</key><string>ImgExtract</string>
    <key>CFBundleInfoDictionaryVersion</key><string>6.0</string>
    <key>LSMinimumSystemVersion</key><string>11.0</string>
    <key>NSHighResolutionCapable</key><true/>
    <key>LSApplicationCategoryType</key><string>public.app-category.utilities</string>
    <key>NSHumanReadableCopyright</key><string>fj</string>
</dict>
</plist>
'''


def tar_bytes(stage):
    buf = io.BytesIO()
    with tarfile.open(fileobj=buf, mode='w:gz', format=tarfile.GNU_FORMAT) as tar:
        for root, dirs, files in os.walk(stage):
            dirs.sort()
            rel_root = os.path.relpath(root, stage)
            if rel_root == '.':
                rel_root = ''
            for d in dirs:
                rel = os.path.join(rel_root, d) if rel_root else d
                ti = tar.gettarinfo(os.path.join(root, d), arcname='./' + rel)
                ti.mode = 0o755
                ti.uid = ti.gid = 0
                ti.uname = ti.gname = 'root'
                tar.addfile(ti)
            for f in sorted(files):
                rel = os.path.join(rel_root, f) if rel_root else f
                full = os.path.join(root, f)
                ti = tar.gettarinfo(full, arcname='./' + rel)
                if os.path.islink(full):
                    ti.mode = 0o777
                elif f in ('ImgExtract', 'java', 'jexec', 'keytool') or '.so' in f or '.dylib' in f:
                    ti.mode = 0o755
                else:
                    ti.mode = 0o644
                ti.uid = ti.gid = 0
                ti.uname = ti.gname = 'root'
                with open(full, 'rb') as fh:
                    tar.addfile(ti, fh)
    return buf.getvalue()


def build_linux_run(arch, stage):
    name = 'ImgExtract-linux-%s.run' % arch
    out = os.path.join(DIST, name)
    payload = tar_bytes(stage)
    head = (RUN_HEADER % {'name': name}).encode('utf-8')
    with open(out, 'wb') as f:
        f.write(head)
        f.write(payload)
    os.chmod(out, 0o755)
    print('  %-34s %6.1f MB  (头 %d B + 载荷 %d B)'
          % (name, os.path.getsize(out) / 1048576, len(head), len(payload)))


def build_mac_app(arch, stage):
    name = 'ImgExtract-macos-%s.zip' % arch
    out = os.path.join(DIST, name)
    app = 'ImgExtract.app'
    res = app + '/Contents/Resources'
    seen = set()
    entries = []

    def add(arc, data, mode, isdir=False):
        if arc in seen:
            return
        seen.add(arc)
        entries.append((arc, data, mode, isdir))

    add(app + '/Contents', None, 0o755, True)
    add(app + '/Contents/MacOS', None, 0o755, True)
    add(res, None, 0o755, True)
    add(res + '/lib', None, 0o755, True)
    add(res + '/jre', None, 0o755, True)
    add(app + '/Contents/Info.plist', INFO_PLIST.format(version=VERSION).encode('utf-8'), 0o644)
    add(app + '/Contents/MacOS/ImgExtract', MAC_LAUNCHER.encode('utf-8'), 0o755)

    for root, dirs, files in os.walk(stage):
        dirs.sort()
        rel_root = os.path.relpath(root, stage)
        for d in dirs:
            rel = d if rel_root == '.' else os.path.join(rel_root, d)
            add(res + '/' + rel.replace(os.sep, '/'), None, 0o755, True)
        for f in sorted(files):
            rel = f if rel_root == '.' else os.path.join(rel_root, f)
            full = os.path.join(root, f)
            with open(full, 'rb') as fh:
                data = fh.read()
            mode = 0o755 if (f in ('java', 'jexec', 'keytool') or '.so' in f
                             or '.dylib' in f or rel.endswith('.so')) else 0o644
            add(res + '/' + rel.replace(os.sep, '/'), data, mode)

    with zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED, compresslevel=6) as z:
        for arc, data, mode, isdir in entries:
            if isdir:
                zi = zipfile.ZipInfo(arc + '/')
                zi.external_attr = ((mode | 0o40000) << 16) | 0x10
                z.writestr(zi, b'')
            else:
                zi = zipfile.ZipInfo(arc)
                zi.external_attr = (mode | 0o100000) << 16
                zi.compress_type = zipfile.ZIP_DEFLATED
                z.writestr(zi, data)
    print('  %-34s %6.1f MB  (%d 项)'
          % (name, os.path.getsize(out) / 1048576, len(entries)))


def main():
    os.makedirs(DIST, exist_ok=True)
    jobs = [
        ('linux', 'x64', os.path.join(WORK, 'linux-x64')),
        ('linux', 'aarch64', os.path.join(WORK, 'linux-aarch64')),
        ('macos', 'x64', os.path.join(WORK, 'macos-x64')),
        ('macos', 'aarch64', os.path.join(WORK, 'macos-aarch64')),
    ]
    for kind, arch, stage in jobs:
        if not os.path.isdir(stage):
            print('  跳过 %s-%s' % (kind, arch))
            continue
        if kind == 'linux':
            build_linux_run(arch, stage)
        else:
            build_mac_app(arch, stage)


if __name__ == '__main__':
    main()
