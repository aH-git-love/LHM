# -*- coding: utf-8 -*-
"""生成 SelfTest 全套测试镜像 (7z/OTA/MBR/GPT/FAT32/NTFS/ext4)"""
import os, struct, zlib, lzma, hashlib, random, sys

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, 'fixtures')
os.makedirs(OUT, exist_ok=True)

random.seed(20261022)

def wfile(name, data):
    p = os.path.join(OUT, name)
    with open(p, 'wb') as f:
        f.write(data)
    print('  + %-20s %8d B' % (name, len(data)))

# ============ 1. 7z ============
print('== 7z ==')
import py7zr
src_dir = os.path.join(OUT, '_7zsrc')
os.makedirs(src_dir, exist_ok=True)
f1 = b'hello 7z world\n' * 100          # 重复文本
f2 = bytes(random.getrandbits(8) for _ in range(30000))  # 随机
f3 = '中文文件名测试内容'.encode('utf-8') * 50
with open(os.path.join(src_dir, 'a.txt'), 'wb') as f: f.write(f1)
with open(os.path.join(src_dir, 'b.bin'), 'wb') as f: f.write(f2)
with open(os.path.join(src_dir, 'c中文.txt'), 'wb') as f: f.write(f3)
sevenz_path = os.path.join(OUT, 'test.7z')
if os.path.exists(sevenz_path): os.remove(sevenz_path)
with py7zr.SevenZipFile(sevenz_path, 'w') as sz:
    sz.writeall(src_dir, arcname='')
print('  + test.7z', os.path.getsize(sevenz_path))
expect7z = {'a.txt': f1, 'b.bin': f2, 'c中文.txt': f3}
with open(os.path.join(OUT, '_7z_meta.txt'), 'wb') as f:
    for name, data in expect7z.items():
        f.write(name.encode('utf-8') + b'\n' + str(zlib.crc32(data)).encode() + b'\n' + str(len(data)).encode() + b'\n')

# ============ 2. OTA payload ============
print('== OTA ==')
def varint(v):
    out = b''
    while True:
        b = v & 0x7F
        v >>= 7
        if v:
            out += bytes([b | 0x80])
        else:
            out += bytes([b])
            return out

def proto_field(field, wire, payload):
    if wire == 0:
        return varint(field << 3 | wire) + varint(payload)
    else:
        return varint(field << 3 | wire) + varint(len(payload)) + payload

def extent(start, num):
    return proto_field(1, 0, start) + proto_field(2, 0, num)

block = 4096
p1 = (b'OTA REPLACE data line 0\n' + b'x' * 30) * 420
p1 = p1[:16*block].ljust(16*block, b'\x00')
p2_raw = (b'OTA XZ REPLACE payload block\n' * 8 + bytes(random.getrandbits(8) for _ in range(64))) * 220
p2_raw = p2_raw[:16*block].ljust(16*block, b'\x00')
p2 = lzma.compress(p2_raw, preset=9)
assert len(p2) < len(p2_raw)
blob1, blob2 = p1, p2

part_info = proto_field(1, 0, 64 * 1024 * 4) + proto_field(2, 2, hashlib.sha256(p1 + p2_raw).digest())
op1 = proto_field(1, 0, 0) + proto_field(2, 0, 0) + proto_field(3, 0, len(blob1)) + proto_field(6, 2, extent(0, 16))
op2 = proto_field(1, 0, 8) + proto_field(2, 0, len(blob1)) + proto_field(3, 0, len(blob2)) + proto_field(6, 2, extent(16, 16))
op3 = proto_field(1, 0, 6) + proto_field(6, 2, extent(32, 32))  # ZERO
part_update = proto_field(1, 2, b'system') + proto_field(7, 2, part_info) + proto_field(8, 2, op1) + proto_field(8, 2, op2) + proto_field(8, 2, op3)
manifest = proto_field(3, 0, block) + proto_field(5, 0, 12) + proto_field(13, 2, part_update)
# update_engine payload header uses network byte order, unlike protobuf varints.
payload = b'CrAU' + struct.pack('>QQI', 2, len(manifest), 0) + manifest
payload += blob1 + blob2
wfile('ota_payload.bin', payload)
wfile('ota_expect_system.bin', p1 + p2_raw + b'\x00' * (32*block))

# ============ 3. MBR 磁盘 ============
print('== MBR ==')
mbr = bytearray(512 * 2)
mbr[0x1BE + 4] = 0x0C
struct.pack_into('<I', mbr, 0x1BE + 8, 2048)
struct.pack_into('<I', mbr, 0x1BE + 12, 1000)
mbr[0x1CE + 4] = 0x07
struct.pack_into('<I', mbr, 0x1CE + 8, 4096)
struct.pack_into('<I', mbr, 0x1CE + 12, 2000)
mbr[0x1DE + 4] = 0x83
struct.pack_into('<I', mbr, 0x1DE + 8, 8192)
struct.pack_into('<I', mbr, 0x1DE + 12, 3000)
mbr[0x1FE] = 0x55; mbr[0x1FF] = 0xAA
wfile('disk_mbr.img', bytes(mbr))

# ============ 4. GPT 磁盘 ============
print('== GPT ==')
import uuid
gpt = bytearray(512 * 40)
gpt[0x1FE] = 0x55; gpt[0x1FF] = 0xAA
gpt[0x1BE + 4] = 0xEE
struct.pack_into('<I', gpt, 0x1BE + 8, 1)
struct.pack_into('<I', gpt, 0x1BE + 12, 39)
# GPT 头 @LBA1 (512)
struct.pack_into('<8s', gpt, 512, b'EFI PART')
struct.pack_into('<I', gpt, 512 + 8, 0x00010000)   # revision
struct.pack_into('<I', gpt, 512 + 12, 92)          # header size
struct.pack_into('<I', gpt, 512 + 16, 0)           # crc (后算)
struct.pack_into('<I', gpt, 512 + 20, 0)           # reserved
struct.pack_into('<Q', gpt, 512 + 24, 1)           # current LBA
struct.pack_into('<Q', gpt, 512 + 32, 39)          # backup LBA
struct.pack_into('<Q', gpt, 512 + 40, 34)          # first usable
struct.pack_into('<Q', gpt, 512 + 48, 39)          # last usable
dg = uuid.uuid4().bytes_le
gpt[512+56:512+72] = dg
struct.pack_into('<Q', gpt, 512 + 72, 2)           # partition entries LBA = 2 (1024)
struct.pack_into('<I', gpt, 512 + 80, 4)           # 分区项数
struct.pack_into('<I', gpt, 512 + 84, 128)         # 每项大小
struct.pack_into('<I', gpt, 512 + 88, 0)           # array crc (后算)

def gpt_entry(name, type_uuid, start, end):
    e = bytearray(128)
    e[0:16] = type_uuid.bytes_le
    e[16:32] = uuid.uuid4().bytes_le
    struct.pack_into('<Q', e, 32, start)
    struct.pack_into('<Q', e, 40, end)
    nm = name.encode('utf-16-le')[:72]
    e[56:56+len(nm)] = nm
    return bytes(e)
e1 = gpt_entry('Boot', uuid.UUID('c12a7328-f81f-11d2-ba4b-00a0c93ec93b'), 2048, 4095)
e2 = gpt_entry('System', uuid.UUID('ebd0a0a2-b9e5-4433-87c0-68b6b72699c7'), 4096, 8191)
gpt[1024:1024+128] = e1
gpt[1024+128:1024+256] = e2
part_crc = zlib.crc32(bytes(gpt[1024:1024+256])) & 0xFFFFFFFF
struct.pack_into('<I', gpt, 512 + 88, part_crc)
hdr = bytearray(gpt[512:512+92])
hdr[16:20] = b'\x00\x00\x00\x00'
struct.pack_into('<I', hdr, 16, zlib.crc32(bytes(hdr)) & 0xFFFFFFFF)
gpt[512:512+92] = hdr
wfile('disk_gpt.img', bytes(gpt))

# ============ 5. FAT32 ============
print('== FAT32 ==')
bps = 512; spc = 1; reserved = 32; fatcnt = 2; fatsecs = 4
data_lba = reserved + fatcnt * fatsecs   # 40
fat32 = bytearray(512 * (data_lba + 8))
struct.pack_into('<H', fat32, 11, bps)
fat32[13] = spc
struct.pack_into('<H', fat32, 14, reserved)
fat32[16] = fatcnt
struct.pack_into('<I', fat32, 36, fatsecs)
struct.pack_into('<I', fat32, 44, 2)  # 根簇
fat32[0x52:0x52+8] = b'FAT32   '
fat32[0x1FE] = 0x55; fat32[0x1FF] = 0xAA
for i, v in [(0, 0x0FFFFFF8), (1, 0x0FFFFFFF), (2, 0x0FFFFFFF), (3, 0x0FFFFFFF)]:
    struct.pack_into('<I', fat32, reserved*bps + i*4, v)
entry = bytearray(32)
entry[0:8] = b'HELLO   '
entry[8:11] = b'TXT'
entry[11] = 0x20
struct.pack_into('<H', entry, 20, 0)   # 高簇
struct.pack_into('<H', entry, 26, 3)   # 低簇 = 簇 3
struct.pack_into('<I', entry, 28, 6)   # size
fat32[data_lba*bps : data_lba*bps+32] = entry
# 簇 3 -> LBA data_lba + (3-2)*spc = 41
fat32[(data_lba+1)*bps : (data_lba+1)*bps+6] = b'HELLO!'
wfile('fat32.img', bytes(fat32))
wfile('fat32_expect.bin', b'HELLO!')

# ============ 6. NTFS ============
print('== NTFS ==')
clus = 512
fr = 1024   # 文件记录大小 (cpr=2)
vol = bytearray(clus * 64)
struct.pack_into('<H', vol, 11, 512)
vol[13] = 1
vol[3:11] = b'NTFS    '
struct.pack_into('<Q', vol, 0x30, 4)      # MFT 起始 LCN = 4
vol[0x40] = 2                              # 每记录簇数 = 2 -> 记录 1024B

def file_record(attrs):
    r = bytearray(fr)
    r[0:4] = b'FILE'
    struct.pack_into('<H', r, 4, 0x30)   # USA offset
    struct.pack_into('<H', r, 6, 3)      # USA count = 3 (USN + 2 扇区)
    r[0x30:0x32] = struct.pack('<H', 0xFFFF)  # USN
    # 扇区末尾存原值? 标准: 扇区末尾存 USN, USA 数组存原值
    # 这里直接: USA 数组 = [FFFF, 0A, 0B], 扇区末尾已写原值, 修复后不变
    r[0x32:0x34] = struct.pack('<H', 0x000A)
    r[0x34:0x36] = struct.pack('<H', 0x000B)
    struct.pack_into('<H', r, 0x14, 0x38)  # attrs offset
    struct.pack_into('<I', r, 0x18, 0x08)  # flags: in-use
    off = 0x38
    for a in attrs:
        r[off:off+len(a)] = a
        off += len(a)
    struct.pack_into('<I', r, off, 0xFFFFFFFF)
    return bytes(r)

def make_attr(type_, nonres, content, name=b'', alloc=0, dsize=0):
    if nonres:
        total = 24 + len(name) + 16
        h = bytearray(24)
        struct.pack_into('<I', h, 0, type_)
        struct.pack_into('<H', h, 4, total + 8 + 16)
        h[8] = 0x01
        struct.pack_into('<H', h, 0x20, 16 + len(name))
        struct.pack_into('<Q', h, 0x28, alloc)
        struct.pack_into('<Q', h, 0x30, dsize)
        return bytes(h) + name + content
    else:
        total = 24 + len(name) + len(content)
        h = bytearray(24)
        struct.pack_into('<I', h, 0, type_)
        struct.pack_into('<H', h, 4, total)
        h[8] = 0x00
        struct.pack_into('<H', h, 0x10, 24 + len(name))
        struct.pack_into('<I', h, 0x14, len(content))
        return bytes(h) + name + content

# $Root (rec 5) 的 INDEX_ROOT 内容:
# node header(0x10) + index header(0x10, entries_offset=0x20) + entry
name = 'hello.txt'
fname_le = name.encode('utf-16-le')
# $FILE_NAME 属性值: parent(8)+4x时间(32)+alloc(8)+size(8)+flags(4)+reparse(4)
# + name_len(1)@0x40 + namespace(1)@0x41 + name@0x42
entry_key = bytearray(0x42 + len(fname_le))
struct.pack_into('<Q', entry_key, 0x00, 5)      # parent ref
struct.pack_into('<Q', entry_key, 0x28, 18)     # allocated size
struct.pack_into('<Q', entry_key, 0x30, 18)     # real size
struct.pack_into('<I', entry_key, 0x38, 0x1000) # flags
entry_key[0x40] = len(fname_le) // 2            # name len (UTF-16 字符数)
entry_key[0x41] = 0                             # namespace
entry_key[0x42:0x42+len(fname_le)] = fname_le
key_len = len(entry_key)                        # 0x54
e_len = 0x10 + key_len                          # 对齐 8
idx_entry = bytearray(e_len)
struct.pack_into('<Q', idx_entry, 0, 6)      # file ref -> rec 6
struct.pack_into('<H', idx_entry, 8, e_len)  # entry length
struct.pack_into('<H', idx_entry, 10, key_len)
struct.pack_into('<H', idx_entry, 12, 0x01)  # flags: has index entry
idx_entry[0x10:0x10+key_len] = entry_key
idxroot_content = bytearray(0x10)   # node header (全 0)
idxroot_content += struct.pack('<I', 0x20)   # index header entries_offset (相对 buf 起点)
idxroot_content += b'\x00' * (0x10 - 4)
idxroot_content += bytes(idx_entry)
ir = make_attr(0x90, False, bytes(idxroot_content))  # INDEX_ROOT

# $Root 的 $FILE_NAME (名字 ".")
fn_root = make_attr(0x30, False, b'\x00\x2e', dsize=0x44)

r0 = file_record([])
r5 = file_record([fn_root, ir])
data = 'hello ntfs 内容!'.encode('utf-8')
r6 = file_record([make_attr(0x80, False, data)])  # DATA 驻留
vol[4*clus : 4*clus+fr] = r0
vol[14*clus : 14*clus+fr] = r5   # rec5: 4*512 + 5*1024 = 7168 = 14*512
vol[16*clus : 16*clus+fr] = r6   # rec6: 4*512 + 6*1024 = 8192 = 16*512
wfile('ntfs.img', bytes(vol))
wfile('ntfs_expect.bin', data)

# ============ 7. ext4 ============
print('== ext4 ==')
bs = 1024
ig = 8
bpg = 8
nblocks = 32
ext = bytearray(bs * 32)
sb = bytearray(1024)
struct.pack_into('<I', sb, 0x00, ig)            # s_inodes_count
struct.pack_into('<I', sb, 0x04, nblocks)       # s_blocks_count_lo
struct.pack_into('<I', sb, 0x18, 0)             # s_log_block_size = 0 (1024)
struct.pack_into('<I', sb, 0x20, bpg)           # s_blocks_per_group
struct.pack_into('<I', sb, 0x28, ig)            # s_inodes_per_group
struct.pack_into('<I', sb, 0x2C, 0x00)          # feature compat
struct.pack_into('<H', sb, 0x38, 0xEF53)        # s_magic
struct.pack_into('<I', sb, 0x58, 128)           # s_inode_size
ext[1024:1024+1024] = sb
gdt = bytearray(64)
struct.pack_into('<I', gdt, 8, 3)   # bg_inode_table_lo = 3
ext[2*bs:2*bs+64] = gdt
itab_off = 3*bs
def inode(ino, mode, size, iblock):
    off = itab_off + (ino-1)*128
    raw = bytearray(128)
    struct.pack_into('<H', raw, 0, mode)
    struct.pack_into('<I', raw, 4, size & 0xFFFFFFFF)
    raw[0x28:0x28+len(iblock)] = iblock
    ext[off:off+128] = raw
ehdr = bytearray(12)
struct.pack_into('<H', ehdr, 0, 0xF30A)
struct.pack_into('<H', ehdr, 2, 1)     # entries=1
struct.pack_into('<H', ehdr, 6, 0)     # depth=0
leaf = bytearray(12)
struct.pack_into('<I', leaf, 0, 0)     # ee_block=0
struct.pack_into('<H', leaf, 4, 1)     # ee_len=1
struct.pack_into('<H', leaf, 6, 0)     # start_hi=0
struct.pack_into('<I', leaf, 8, 10)    # start_lo=10
inode(2, 0x41ED, 44, bytes(ehdr) + bytes(leaf))
leaf2 = bytearray(12)
struct.pack_into('<I', leaf2, 0, 0)
struct.pack_into('<H', leaf2, 4, 1)
struct.pack_into('<H', leaf2, 6, 0)
struct.pack_into('<I', leaf2, 8, 11)
edata = 'hello ext4 数据!\n'.encode('utf-8')
inode(3, 0x81A4, len(edata), bytes(ehdr) + bytes(leaf2))
dirdata = bytearray(44)
# "." 条目
struct.pack_into('<I', dirdata, 0, 2)
struct.pack_into('<H', dirdata, 4, 12)
dirdata[6] = 1; dirdata[7] = 2
dirdata[8] = ord('.')
# ".." 条目
struct.pack_into('<I', dirdata, 12, 2)
struct.pack_into('<H', dirdata, 16, 12)
dirdata[18] = 2; dirdata[19] = 2
dirdata[20] = ord('.'); dirdata[21] = ord('.')
# hello.txt 条目
name = b'hello.txt'
rec_len = (8 + len(name) + 3) & ~3   # 4 对齐
struct.pack_into('<I', dirdata, 24, 3)
struct.pack_into('<H', dirdata, 28, rec_len)
dirdata[30] = len(name); dirdata[31] = 1
dirdata[32:32+len(name)] = name
ext[10*bs:10*bs+len(dirdata)] = dirdata
ext[11*bs:11*bs+len(edata)] = edata
wfile('ext4.img', bytes(ext))
wfile('ext4_expect.bin', edata)

print('== 完成 ==')
