# -*- coding: utf-8 -*-
"""生成 CoreTest 扩展夹具: LP metadata / TAR 各变体 / Sparse / ZIP / 压缩流。

约定:
  - 所有 tar 生成都用真实 tar 语义, 不用手搓 bytearray 切片 (旧 gen_tar.py 的坑)。
  - 期望输出统一写 expect_<name>.bin, 由 Java 侧比对。
"""
import bz2
import gzip
import hashlib
import io
import lzma
import os
import random
import struct
import sys
import tarfile
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, 'fixtures')
os.makedirs(OUT, exist_ok=True)
random.seed(20261022)

def wfile(name, data):
    p = os.path.join(OUT, name)
    with open(p, 'wb') as f:
        f.write(data)
    print('  + %-22s %9d B' % (name, len(data)))
    return p

# ============================================================
# 1. LP metadata (AOSP liblp 真实布局)
# ============================================================
GEO_MAGIC = 0x616c4467
HDR_MAGIC = 0x414c5030
BLK = 4096
META_MAX = 65536
GEO_OFF = 4096
SLOTS_OFF = GEO_OFF + 2 * 4096
SYS_IMG = bytes([0xE2, 0xE1, 0xF5, 0xE0]) + bytes((i * 7 + 3) & 0xFF for i in range(2000)) + b'SYSTEM-TAIL'

PART_E = 52
EXT_E = 24
GRP_E = 48
BD_E = 64


def lp_geom(meta_max=META_MAX, slots=2, blk=BLK):
    b = io.BytesIO()
    b.write(struct.pack('<II', GEO_MAGIC, 52))
    b.write(b'\x00' * 32)
    b.write(struct.pack('<III', meta_max, slots, blk))
    return b.getvalue()


def lp_header(tables):
    """tables: [(entries_bytes, entry_size)] * 4, 顺序 partitions/extents/groups/block_devices."""
    body = b''
    desc = b''
    for data, esz in tables:
        desc += struct.pack('<III', len(body), len(data) // esz, esz)
        body += data
    hdr = io.BytesIO()
    hdr.write(struct.pack('<IHHI', HDR_MAGIC, 10, 2, 256))   # magic, major, minor, header_size
    hdr.write(b'\x00' * 32)                                  # header_checksum
    hdr.write(struct.pack('<I', 256 + len(body)))            # tables_size
    hdr.write(b'\x00' * 32)                                  # tables_checksum
    hdr.write(desc)                                          # 4 * 12 @80
    blob = hdr.getvalue()
    return blob + b'\x00' * (256 - len(blob)) + body


def lp_part(name, first_ext, num_ext, attr=1, group=0):
    return (name.ljust(36, b'\x00')[:36]
            + struct.pack('<IIII', attr, first_ext, num_ext, group))


def lp_ext(sectors, target, src=0, typ=0):
    return struct.pack('<QIQI', sectors, typ, target, src)


def lp_grp(name, maximum=0, flags=0):
    return name.ljust(36, b'\x00')[:36] + struct.pack('<IQ', flags, maximum)


def lp_bd(first_sector, size_sectors, name):
    return struct.pack('<QIIQ', first_sector, 0, 0, size_sectors) + name.ljust(36, b'\x00')[:36] + struct.pack('<I', 0)


def write_lp(path, parts, exts, bds, slot=0, meta_max=META_MAX, slots=2, blk=BLK, size=None):
    """parts: [(name, first_ext, num_ext)], exts: [(sectors, target, src, typ)], bds: [(first_sec, size, name)]."""
    tables = [
        (b''.join(lp_part(*p) for p in parts), PART_E),
        (b''.join(lp_ext(*e) for e in exts), EXT_E),
        (lp_grp(b'default'), GRP_E),
        (b''.join(lp_bd(*b) for b in bds), BD_E),
    ]
    hdr = lp_header(tables)
    if size is None:
        size = 4 * 1024 * 1024
    img = bytearray(size)
    img[GEO_OFF:GEO_OFF + 52] = lp_geom(meta_max, slots, blk)
    img[GEO_OFF + 4096:GEO_OFF + 4096 + 52] = lp_geom(meta_max, slots, blk)   # 备份副本
    slot_off = SLOTS_OFF + slot * meta_max
    img[slot_off:slot_off + len(hdr)] = hdr
    with open(path, 'wb') as f:
        f.write(img)
    return img


def put_at(img, target, data):
    """按 extent.target_data*512 写入 (first_logical_sector 不叠加, 与真机 super 分区镜像一致)。"""
    off = target * 512
    img[off:off + len(data)] = data
    return img


def open_fixture(name):
    return open(os.path.join(OUT, name), 'wb')

# ============================================================
# 2. TAR 变体
# ============================================================
print('== LP ==')

EROFS = bytes([0xE2, 0xE1, 0xF5, 0xE0])
EXT4 = bytes([0x53, 0xEF])
F2FS = bytes([0x10, 0x20, 0xF5, 0xF2])


def magic_at(img, target, magic, delta=1024):
    off = target * 512 + delta
    img[off:off + len(magic)] = magic


# ---- lp_multi: 5 分区 (单段/多段/线性+ZERO/全ZERO/空) ----
parts = [
    (b'system', 0, 1),
    (b'vendor', 1, 2),
    (b'product', 3, 2),
    (b'odm', 5, 1),
    (b'erofs_p', 6, 1),
    (b'empty', 0, 0),
]
exts = [
    (256, 0x200, 0, 0),                                  # system  128KB
    (256, 0x400, 0, 0), (256, 0x800, 0, 0),              # vendor  2 段, 物理不连续
    (128, 0x600, 0, 0), (64, 0, 0, 1),                   # product 线性 + ZERO
    (32, 0, 0, 1),                                       # odm     全 ZERO
    (32, 0xA00, 0, 0),                                   # erofs_p
]
bds = [(2048, 1048576, b'super')]                        # 真机风格: first_logical_sector=2048
img = write_lp(os.path.join(OUT, 'lp_multi.bin'), parts, exts, bds, size=4 * 1024 * 1024)
put_at(img, 0x200, SYS_IMG)
put_at(img, 0x400, b'VENDOR-EXT0' * 4)
put_at(img, 0x800, b'VENDOR-EXT1' * 4)
put_at(img, 0x600, b'PRODUCT-RAW' * 4)
magic_at(img, 0x400, EXT4, 1024 + 0x38)   # ext4 s_magic @超块+0x38
magic_at(img, 0x600, F2FS)
magic_at(img, 0xA00, EROFS)
io.open(os.path.join(OUT, 'lp_multi.bin'), 'wb').write(img)
print('  + %-22s %9d B' % ('lp_multi.bin', len(img)))
wfile('expect_super.bin', SYS_IMG)

# ---- lp_slot1: header 只写在 slot 1 ----
img = write_lp(os.path.join(OUT, 'lp_slot1.bin'), parts, exts, bds, slot=1, size=4 * 1024 * 1024)
put_at(img, 0x200, SYS_IMG)
io.open(os.path.join(OUT, 'lp_slot1.bin'), 'wb').write(img)
print('  + %-22s %9d B (slot=1)' % ('lp_slot1.bin', len(img)))

# ---- lp_f2fs ----
parts2 = [(b'system', 0, 1), (b'vendor', 1, 1)]
exts2 = [(256, 0x200, 0, 0), (256, 0x400, 0, 0)]
img = write_lp(os.path.join(OUT, 'lp_f2fs.bin'), parts2, exts2, bds, size=4 * 1024 * 1024)
put_at(img, 0x200, EROFS + b'EROFS-PART')
magic_at(img, 0x200, EROFS)
put_at(img, 0x400, F2FS + b'F2FS-PART')
magic_at(img, 0x400, F2FS)
io.open(os.path.join(OUT, 'lp_f2fs.bin'), 'wb').write(img)
print('  + %-22s %9d B' % ('lp_f2fs.bin', len(img)))

# ---- lp_dev2: vendor 落在 block_device 1 ----
parts3 = [(b'system', 0, 1), (b'vendor', 1, 1)]
exts3 = [(256, 0x200, 0, 0), (256, 0x100, 1, 0)]
bds3 = [(2048, 1048576, b'super'), (1024, 1048576, b'super2')]
img = write_lp(os.path.join(OUT, 'lp_dev2.bin'), parts3, exts3, bds3, size=4 * 1024 * 1024)
put_at(img, 0x200, bytes([0xE2, 0xE1, 0xF5, 0xE0]) + b'DEV0-SYS')
put_at(img, 0x100, b'DEV1-VNDR-' + b'\x00' * 4)
magic_at(img, 0x100, EXT4, 1024 + 0x38)
io.open(os.path.join(OUT, 'lp_dev2.bin'), 'wb').write(img)
print('  + %-22s %9d B' % ('lp_dev2.bin', len(img)))


# ============================================================
# 2. TAR
# ============================================================
print('== TAR ==')
sys_data = SYS_IMG
boot_data = b'\x00' * 1024 + b'ANDROID!'
meta_data = b'ota-type=BR\npost-build=test\n'
payload = b'CrAU' + os.urandom(1500)
long_name = 'images/firmware/update/very_long_file_name_' + 'x' * 150 + '.img'
long_data = b'LONGFILE-DATA-' * 100

def add_bytes(tf, name, data, mode=0o644):
    ti = tarfile.TarInfo(name)
    ti.size = len(data)
    ti.mode = mode
    ti.mtime = 0
    tf.addfile(ti, io.BytesIO(data))

with tarfile.open(os.path.join(OUT, 't_ustar.tar'), 'w', format=tarfile.USTAR_FORMAT) as tf:
    for d in ('images', 'META-INF', 'META-INF/com/android'):
        ti = tarfile.TarInfo(d + '/')
        ti.type = tarfile.DIRTYPE
        ti.mode = 0o755
        tf.addfile(ti)
    add_bytes(tf, 'images/super.img', sys_data)
    add_bytes(tf, 'images/boot.img', boot_data)
    add_bytes(tf, 'META-INF/com/android/metadata', meta_data)
    add_bytes(tf, 'payload.bin', payload, 0o755)
    add_bytes(tf, 'images/empty.bin', b'')
wfile('t_ustar.tar', open(os.path.join(OUT, 't_ustar.tar'), 'rb').read())

with tarfile.open(os.path.join(OUT, 't_gnu.tar'), 'w', format=tarfile.GNU_FORMAT) as tf:
    add_bytes(tf, long_name, long_data)
    add_bytes(tf, 'images/super.img', sys_data)
wfile('t_gnu.tar', open(os.path.join(OUT, 't_gnu.tar'), 'rb').read())

with tarfile.open(os.path.join(OUT, 't_pax.tar'), 'w', format=tarfile.PAX_FORMAT) as tf:
    add_bytes(tf, long_name, long_data)
    add_bytes(tf, 'images/super.img', sys_data)
wfile('t_pax.tar', open(os.path.join(OUT, 't_pax.tar'), 'rb').read())

# ---- base-256 大小字段: 手工写一个合法 ustar 头, size 用 0x80 前缀表示 ----
def tar_hdr(name, size_field, typeflag=b'0', mode=0o644):
    h = bytearray(512)
    nb = name.encode()
    h[0:len(nb)] = nb
    h[100:108] = b'%07o\x00' % mode
    h[108:116] = b'0000000\x00'
    h[116:124] = b'0000000\x00'
    h[124:136] = size_field
    h[136:148] = b'%011o\x00' % 0
    h[148:156] = b' ' * 8
    h[156:157] = typeflag
    h[257:263] = b'ustar\x00'
    h[263:265] = b'00'
    cs = sum(h) & 0xFFFFFFFF
    h[148:156] = b'%06o\x00 ' % cs
    return bytes(h)

base256_data = b'BASE256-PAYLOAD-' * 260          # 4160 B
n = len(base256_data)
size_field = b'\x80' + b'\x00' * 10 + bytes([n & 0xFF]) if n < 256 else None
sf = bytearray(12)
v = n
for i in range(11, -1, -1):
    sf[i] = v & 0xFF
    v >>= 8
sf[0] |= 0x80
t_base = bytearray()
t_base += tar_hdr('big_size.bin', bytes(sf))
t_base += base256_data
pad = (512 - len(base256_data) % 512) % 512
t_base += b'\x00' * pad
t_base += b'\x00' * 1024
wfile('t_base256.tar', bytes(t_base))

# 截断: 头部完整但数据体缺
trunc = bytearray()
trunc += tar_hdr('half.bin', b'%011o\x00' % 5000)
trunc += b'X' * 300
wfile('t_trunc.tar', bytes(trunc))
wfile('t_notar.bin', os.urandom(2048))

# tgz 单段 + 多段
tar_bytes = open(os.path.join(OUT, 't_ustar.tar'), 'rb').read()
wfile('t_single.tgz', gzip.compress(tar_bytes, 9))
wfile('t_multi.tgz', gzip.compress(tar_bytes, 9) + gzip.compress(tar_bytes, 9))

# 期望内容
wfile('expect_super.bin', sys_data)
wfile('expect_boot.bin', boot_data)
wfile('expect_metadata.bin', meta_data)
wfile('expect_payload.bin', payload)
wfile('expect_long.bin', long_data)
wfile('expect_base256.bin', base256_data)

# ============================================================
# 3. Android Sparse
# ============================================================
print('== Sparse ==')
BLKSZ = 4096
raw_a = bytes([0x11]) * BLKSZ + bytes([0x22]) * BLKSZ          # 2 块 RAW
fill = 0xAB
dont = 2 * BLKSZ                                              # 2 块 DONT_CARE
raw_b = bytes([0x33]) * BLKSZ                                 # 1 块 RAW
fill2 = 0x12345678
fill2_blks = 3
raw_c = bytes([0x44]) * BLKSZ
total_blocks = 2 + 1 + 2 + 1 + fill2_blks + 1

body = bytearray()
body += struct.pack('<HHII', 0xCAC1, 0, 2, 12 + len(raw_a)) + raw_a
body += struct.pack('<HHII', 0xCAC3, 0, 1, 16) + struct.pack('<I', fill)
body += struct.pack('<HHII', 0xCAC2, 0, 2, 12)
body += struct.pack('<HHII', 0xCAC1, 0, 1, 12 + len(raw_b)) + raw_b
body += struct.pack('<HHII', 0xCAC4, 0, 0, 16) + b'\x00\x00\x00\x00'
body += struct.pack('<HHII', 0xCAC3, 0, fill2_blks, 16) + struct.pack('<I', fill2)
body += struct.pack('<HHII', 0xCAC1, 0, 1, 12 + len(raw_c)) + raw_c
hdr = struct.pack('<IHHHHIIII', 0xED26FF3A, 1, 0, 28, 12, BLKSZ, total_blocks,
                  7, 0)
wfile('sparse.img', hdr + bytes(body))

exp = bytearray()
exp += raw_a
exp += struct.pack('<I', fill) * (BLKSZ // 4)
exp += b'\x00' * dont
exp += raw_b
exp += b''.join(struct.pack('<I', fill2) for _ in range(fill2_blks * BLKSZ // 4))
exp += raw_c
wfile('expect_sparse.bin', bytes(exp))

# ============================================================
# 4. ZIP
# ============================================================
print('== ZIP ==')
z1 = b'zip stored content\n' * 20
z2 = b'zip deflate content ' * 200
z3 = b''
zip_path = os.path.join(OUT, 't.zip')
with zipfile.ZipFile(zip_path, 'w') as zf:
    zf.writestr(zipfile.ZipInfo('stored.txt'), z1, compress_type=zipfile.ZIP_STORED)
    zf.writestr(zipfile.ZipInfo('deflate.bin'), z2, compress_type=zipfile.ZIP_DEFLATED)
    zf.writestr(zipfile.ZipInfo('empty.txt'), z3, compress_type=zipfile.ZIP_STORED)
    with zf.open(zipfile.ZipInfo('z64.bin'), 'w', force_zip64=True) as f:
        f.write(z2)
with zipfile.ZipFile(os.path.join(OUT, 't_empty.zip'), 'w') as zf:
    pass
wfile('t.zip', open(zip_path, 'rb').read())
wfile('expect_z1.bin', z1)
wfile('expect_z2.bin', z2)

# ============================================================
# 5. 压缩流 (xz / lzma alone / bz2)
# ============================================================
print('== CODEC ==')
codec_src = (b'DLMSTREAM\x00\x00\x01' + bytes(random.getrandbits(8) for _ in range(20000))) * 2
wfile('codec_src.bin', codec_src)
wfile('codec.xz', lzma.compress(codec_src, format=lzma.FORMAT_XZ, preset=6))
wfile('codec.lzma', lzma.compress(codec_src, format=lzma.FORMAT_ALONE, preset=6))
wfile('codec.bz2', bz2.compress(codec_src, 9))


# ============================================================
# 6. 链路集成: 把 super(LP) 塞进 tar / tgz
# ============================================================
print('== NESTED ==')
lp_bytes = open(os.path.join(OUT, 'lp_multi.bin'), 'rb').read()
with tarfile.open(os.path.join(OUT, 't_nested.tar'), 'w', format=tarfile.GNU_FORMAT) as tf:
    add_bytes(tf, 'images/super.img', lp_bytes)
    add_bytes(tf, 'README.txt', b'nested super.img for lp chain test\n')
wfile('t_nested.tar', open(os.path.join(OUT, 't_nested.tar'), 'rb').read())
with open(os.path.join(OUT, 't_nested.tgz'), 'wb') as f:
    f.write(gzip.compress(open(os.path.join(OUT, 't_nested.tar'), 'rb').read(), 6))
print('  + %-22s %9d B' % ('t_nested.tgz', os.path.getsize(os.path.join(OUT, 't_nested.tgz'))))


# ============================================================
# 8. Sparse 损坏样本
# ============================================================
print('== SPARSE BAD ==')
hdr_ok = struct.pack('<IHHHHIIII', 0xED26FF3A, 1, 0, 28, 12, BLKSZ, 4, 1, 0)
wfile('sparse_badsz.img', hdr_ok + struct.pack('<HHII', 0xCAC1, 0, 1, 8))
wfile('sparse_badtype.img', hdr_ok + struct.pack('<HHII', 0xCAC9, 0, 1, 4108) + b'\x00' * BLKSZ)

# ============================================================
# 9. ZIP 巨量条目 (走 ZIP64 EOCD 路径)
# ============================================================
print('== ZIP MANY ==')
many = os.path.join(OUT, 't_many.zip')
with zipfile.ZipFile(many, 'w', zipfile.ZIP_STORED) as zf:
    for i in range(70000):
        zf.writestr('d%02d/e%05d.txt' % (i % 50, i), b'')
print('  + %-22s %9d B' % ('t_many.zip', os.path.getsize(many)))

# ============================================================
# 10. 嵌套容器: zip/tar 里的 payload.bin (验证切片直读)
# ============================================================
print('== NESTED PAYLOAD ==')
_ota = open(os.path.join(OUT, 'ota_payload.bin'), 'rb').read()
with zipfile.ZipFile(os.path.join(OUT, 'ota_stored.zip'), 'w', zipfile.ZIP_STORED) as zf:
    zf.writestr('META-INF/com/android/metadata', b'post-build=nested-test\n')
    zf.writestr('payload.bin', _ota)
print('  + %-22s %9d B (payload STORED)' % ('ota_stored.zip', os.path.getsize(os.path.join(OUT, 'ota_stored.zip'))))
with zipfile.ZipFile(os.path.join(OUT, 'ota_deflate.zip'), 'w', zipfile.ZIP_DEFLATED) as zf:
    zf.writestr('payload.bin', _ota)
print('  + %-22s %9d B (payload DEFLATE)' % ('ota_deflate.zip', os.path.getsize(os.path.join(OUT, 'ota_deflate.zip'))))
with tarfile.open(os.path.join(OUT, 'ota_payload.tar'), 'w', format=tarfile.GNU_FORMAT) as tf:
    add_bytes(tf, 'payload.bin', _ota)
print('  + %-22s %9d B (tar 内 payload)' % ('ota_payload.tar', os.path.getsize(os.path.join(OUT, 'ota_payload.tar'))))

# ============================================================
# 11. 批量提取用的多成员 tar/tgz
# ============================================================
print('== MANY FILES ==')
MANY_N = 300
with tarfile.open(os.path.join(OUT, 't_many.tar'), 'w', format=tarfile.GNU_FORMAT) as tf:
    for i in range(MANY_N):
        add_bytes(tf, 'd%02d/f%04d.bin' % (i % 10, i), bytes(((i * 13 + j) & 0xFF) for j in range(4096 + i)))
many_gz = gzip.compress(open(os.path.join(OUT, 't_many.tar'), 'rb').read(), 6)
with open(os.path.join(OUT, 't_many.tgz'), 'wb') as f:
    f.write(many_gz)
print('  + %-22s %9d B (%d 个文件)' % ('t_many.tgz', len(many_gz), MANY_N))
# 期望内容: 第 0/1/150/299 号文件
for i in (0, 1, 150, 299):
    wfile('many_%d.bin' % i, bytes(((i * 13 + j) & 0xFF) for j in range(4096 + i)))

# Raw chunks followed by a state/properties reset must preserve literal history.
# This reproduces the layout observed in a real LineageOS boot payload operation.
_rng = random.Random(15112026)
_mixed = bytes(_rng.getrandbits(8) for _ in range(970000))
_mixed += (b'\xf7\x67\xee\x05literal-context-regression\n' * 40000)
wfile('codec_mixed_src.bin', _mixed)
wfile('codec_mixed.xz', lzma.compress(_mixed, preset=6))

print('== 完成: %s ==' % OUT)
