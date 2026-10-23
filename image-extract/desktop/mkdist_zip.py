"""打 zip（Windows 免安装包）。用 python 避免 7z 对 MSYS 路径的处理差异。"""
import os
import sys
import zipfile


def pack(src, out, compress=zipfile.ZIP_DEFLATED, level=6):
    src = os.path.abspath(src)
    n = 0
    with zipfile.ZipFile(out, 'w', compress, compresslevel=level) as z:
        for root, dirs, files in os.walk(src):
            dirs.sort()
            files.sort()
            rel_root = os.path.relpath(root, src)
            if rel_root == '.':
                rel_root = ''
            for f in files:
                full = os.path.join(root, f)
                rel = os.path.join(rel_root, f) if rel_root else f
                z.write(full, rel.replace(os.sep, '/'))
                n += 1
    return n


if __name__ == '__main__':
    n = pack(sys.argv[1], sys.argv[2])
    print('   packed %d files -> %s (%.1f MB)' % (
        n, os.path.basename(sys.argv[2]), os.path.getsize(sys.argv[2]) / 1048576))