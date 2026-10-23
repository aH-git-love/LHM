"""Linux/macOS 单文件自解压包。

Linux -> ImgExtract-linux-<arch>.run
   chmod +x ImgExtract-linux-x64.run ; ./ImgExtract-linux-x64.run
   首次运行解压到 ~/.local/share/ImgExtract，之后直接复用。

macOS -> ImgExtract-macos-<arch>.zip
   内含 ImgExtract.app，解压后拖进「应用程序」，双击即开。
"""
import io
import os
import stat
import sys
import tarfile
import zipfile

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding='utf-8', errors='replace')

ROOT = os.path.dirname(os.path.abspath(__file__))
DIST = os.path.join(ROOT, 'dist')

RUN_HEADER = '''#!/bin/sh
# ImgExtract 单文件启动器
# 用法: chmod +x %(name)s && ./%(name)s [参数]
#       不带参数 = 图形界面
set -e
SKIP=$(awk '/^__PAYLOAD_BELOW__$/ { print NR + 1; exit 0 }' "$0")
BASE="${XDG_DATA_HOME:-$HOME/.local/share}/ImgExtract"
if [ ! -x "$BASE/ImgExtract" ]; then
    mkdir -p "$BASE"
    printf '首次运行，解压到 %%s …\\n' "$BASE" >&2
    tail -n +"$SKIP" "$0" | tar -xzf - -C "$BASE"
fi
exec "$BASE/ImgExtract" "$@"
exit 1
__PAYLOAD_BELOW__
'''


def pack_tar_bytes(src):
    """把目录打成 tar.gz 到内存。"""
    buf = io.BytesIO()
    with tarfile.open(fileobj=buf, mode='w:gz', format=tarfile.GNU_FORMAT) as tar:
        for root, dirs, files in os.walk(src):
            dirs.sort()
            files.sort()
            rel_root = os.path.relpath(root, src)
            if rel_root == '.':
                rel_root = ''
            for d in dirs:
                rel = os.path.join(rel_root, d) if rel_root else d
                ti = tar.gettarinfo(os.path.join(root, d), arcname='./' + rel)
                ti.mode = 0o755
                ti.uid = ti.gid = 0
                ti.uname = ti.gname = 'root'
                tar.addfile(ti)
            for f in files:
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


def build_linux_run(arch, stage_dir):
    name = 'ImgExtract-linux-%s.run' % arch
    out = os.path.join(DIST, name)
    payload = pack_tar_bytes(stage_dir)
    header = (RUN_HEADER % {'name': name}).encode('utf-8')
    with open(out, 'wb') as f:
        f.write(header)
        f.write(payload)
    print('  %-32s %.1f MB  (header %d B + payload %d B)'
          % (name, os.path.getsize(out) / 1048576, len(header), len(payload)))


INFO_PLIST = '''<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>CFBundleName</key><string>ImgExtract</string>
    <key>CFBundleDisplayName</key><string>ImgExtract</string>
    <key>CFBundleIdentifier</key><string>com.fj.imgextract</string>
    <key>CFBundleVersion</key><string>1.4</string>
    <key>CFBundleShortVersionString</key><string>1.4</string>
    <key>CFBundlePackageType</key><string>APPL</string>
    <key>CFBundleExecutable</key><string>ImgExtract</string>
    <key>CFBundleInfoDictionaryVersion</key><string>6.0</string>
    <key>LSMinimumSystemVersion</key><string>11.0</string>
    <key>NSHighResolutionCapable</key><true/>
    <key>LSApplicationCategoryType</key><string>public.app-category.utilities</string>
</dict>
</plist>
'''

APP_LAUNCHER = '''#!/bin/sh
HERE="$(cd "$(dirname "$0")/.." && pwd)"
JAVA="$HERE/Resources/jre/Contents/Home/bin/java"
[ -x "$JAVA" ] || JAVA="$HERE/Resources/jre/bin/java"
if [ ! -x "$JAVA" ]; then
    if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then JAVA="$JAVA_HOME/bin/java"; else JAVA=java; fi
fi
exec "$JAVA" -Dfile.encoding=UTF-8 -jar "$HERE/Resources/lib/ImgExtract.jar" "$@"
'''


def build_macos_zip(arch, stage_dir):
    """stage_dir 里是 lib/ + jre/；组装成 ImgExtract.app 再打 zip。"""
    name = 'ImgExtract-macos-%s.zip' % arch
    out = os.path.join(DIST, name)
    app = 'ImgExtract.app'
    entries = []  # (arcname, bytes 或 None, mode, 是否目录)

    entries.append(('%s/Contents' % app, None, 0o755, True))
    entries.append(('%s/Contents/MacOS' % app, None, 0o755, True))
    entries.append(('%s/Contents/Resources' % app, None, 0o755, True))
    entries.append(('%s/Contents/Resources/lib' % app, None, 0o755, True))
    entries.append(('%s/Contents/Info.plist' % app, INFO_PLIST.encode('utf-8'), 0o644, False))
    entries.append(('%s/Contents/MacOS/ImgExtract' % app, APP_LAUNCHER.encode('utf-8'), 0o755, False))

    seen = set()

    for root, dirs, files in os.walk(stage_dir):
        dirs.sort()
        files.sort()
        rel_root = os.path.relpath(root, stage_dir)
        for d in dirs:
            rel = d if rel_root == '.' else os.path.join(rel_root, d)
            arc = '%s/Contents/Resources/%s' % (app, rel.replace(os.sep, '/'))
            if arc in seen:
                continue
            seen.add(arc)
            entries.append((arc, None, 0o755, True))
        for f in files:
            rel = f if rel_root == '.' else os.path.join(rel_root, f)
            full = os.path.join(root, f)
            arc = '%s/Contents/Resources/%s' % (app, rel.replace(os.sep, '/'))
            if arc in seen:
                continue
            seen.add(arc)
            with open(full, 'rb') as fh:
                data = fh.read()
            mode = 0o755 if (f in ('java', 'jexec') or '.dylib' in f or rel.endswith('.so')) else 0o644
            entries.append((arc, data, mode, False))

    with zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED, compresslevel=6) as z:
        for arc, data, mode, is_dir in entries:
            if is_dir:
                zi = zipfile.ZipInfo(arc + '/')
                zi.external_attr = ((mode | 0o40000) << 16) | 0x10
                z.writestr(zi, b'')
            else:
                zi = zipfile.ZipInfo(arc)
                zi.external_attr = (mode | 0o100000) << 16
                zi.compress_type = zipfile.ZIP_DEFLATED
                z.writestr(zi, data)
    print('  %-32s %.1f MB  (%d 项)' % (name, os.path.getsize(out) / 1048576, len(entries)))


def main():
    work = os.path.join(ROOT, 'build', 'pkg_all')
    jobs = [
        ('linux', 'x64', os.path.join(work, 'linux-x64')),
        ('linux', 'aarch64', os.path.join(work, 'linux-aarch64')),
        ('macos', 'x64', os.path.join(work, 'macos-x64')),
        ('macos', 'aarch64', os.path.join(work, 'macos-aarch64')),
    ]
    for kind, arch, stage in jobs:
        if not os.path.isdir(stage):
            print('  跳过 %s-%s（没有 %s）' % (kind, arch, stage))
            continue
        if kind == 'linux':
            build_linux_run(arch, stage)
        else:
            build_macos_zip(arch, stage)


if __name__ == '__main__':
    main()
