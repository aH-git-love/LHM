"""把 Linux 单文件成品拼出来。

Linux  -> ImgExtract-linux-<arch>.run     单文件，双击/chmod +x 后跑

Linux .run 结构: [shell 启动器][tar.gz 载荷]

说明: 本仓库不再产出 macOS 包。
"""
import io
import os
from pathlib import Path
import sys
import tarfile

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


def main():
    os.makedirs(DIST, exist_ok=True)
    jobs = [
        ('linux', 'x64', os.path.join(WORK, 'linux-x64')),
        ('linux', 'aarch64', os.path.join(WORK, 'linux-aarch64')),
    ]
    for kind, arch, stage in jobs:
        if not os.path.isdir(stage):
            print('  跳过 %s-%s' % (kind, arch))
            continue
        build_linux_run(arch, stage)


if __name__ == '__main__':
    main()
