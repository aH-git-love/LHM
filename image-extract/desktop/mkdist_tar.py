"""按 POSIX 权限打包 tar.gz: 启动器与 jre/bin/* 给 755, 其余 644, 目录 755。

Windows 上的 chmod 不会把可执行位写进 tar, 所以这里统一用 python 打。
"""
import os
import stat
import sys
import tarfile


def mode_for(rel, is_dir):
    if is_dir:
        return 0o755
    base = rel.replace('\\', '/')
    name = os.path.basename(base)
    parts = base.split('/')
    if base in ('ImgExtract', 'img-extract', 'run.sh'):
        return 0o755
    if 'bin' in parts and 'jre' in parts:
        return 0o755
    if name in ('java', 'jexec', 'keytool'):
        return 0o755
    if base.endswith('.dylib') or base.endswith('.so'):
        return 0o755
    if '/lib/' in base and 'jre' in parts and base.endswith(('.so', '.dylib')):
        return 0o755
    if name == 'jspawnhelper':
        return 0o755
    return 0o644


def pack(src, out):
    src = os.path.abspath(src)
    count = 0
    with tarfile.open(out, 'w:gz', format=tarfile.GNU_FORMAT) as tar:
        for root, dirs, files in os.walk(src):
            dirs.sort()
            files.sort()
            rel_root = os.path.relpath(root, src)
            if rel_root == '.':
                rel_root = ''
            for d in dirs:
                rel = os.path.join(rel_root, d) if rel_root else d
                full = os.path.join(root, d)
                if os.path.islink(full):
                    continue
                ti = tar.gettarinfo(full, arcname='./' + rel)
                ti.mode = 0o755
                ti.uid = ti.gid = 0
                ti.uname = ti.gname = 'root'
                tar.addfile(ti)
                count += 1
            for f in files:
                rel = os.path.join(rel_root, f) if rel_root else f
                full = os.path.join(root, f)
                arc = './' + rel
                if os.path.islink(full):
                    ti = tar.gettarinfo(full, arcname=arc)
                    ti.mode = 0o777
                    ti.uid = ti.gid = 0
                    tar.addfile(ti)
                    count += 1
                    continue
                ti = tar.gettarinfo(full, arcname=arc)
                ti.mode = mode_for(rel, False)
                ti.uid = ti.gid = 0
                ti.uname = ti.gname = 'root'
                with open(full, 'rb') as fh:
                    tar.addfile(ti, fh)
                count += 1
    return count


if __name__ == '__main__':
    n = pack(sys.argv[1], sys.argv[2])
    size = os.path.getsize(sys.argv[2])
    print('   packed %d entries -> %s (%.1f MB)' % (n, os.path.basename(sys.argv[2]), size / 1048576))
