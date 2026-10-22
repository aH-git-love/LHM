# 本地回归测试 (tools/selftest)

两套纯桌面测试, 不依赖 Android 运行时:

| 套件 | 覆盖 | 用例数 |
|---|---|---|
| `SelfTest` | 7z / OTA / MBR / GPT / FAT32 / NTFS / ext4 | 8 |
| `CoreTest` | LP 动态分区 / TAR·TGZ / Sparse / ZIP / xz·bz2·lzma / Range 读取 | 40 |
| `RealE2E` | 真机刷机包冒烟 (sparse super.img / tgz -> LP -> 分区 -> erofs) | 13 |

`RealE2E` 需要本机有真实刷机包, 不进一键回归:

```bash
java -cp build/test/classes com.fj.imgextract.RealE2E <tgz|tar|super.img> [分区名,...]
```

## 一键跑

```bash
bash tools/selftest/run_all.sh             # 生成夹具 + 编译 + 跑全套
SKIP_GEN=1 bash tools/selftest/run_all.sh  # 复用已有夹具
```

期望输出: `SELFTEST: 8/8 通过` + `CORETEST: 47/47 通过`

依赖: JDK 17（读 `JAVA_HOME`，没设就自动找 `/usr/lib/jvm` 或 PATH 里的 javac）、
Python 3 + `py7zr`（仅生成 7z 夹具时需要）。

## 夹具

`gen_data.py` → 7z/OTA/分区表/文件系统镜像
`gen_extra.py` → LP 镜像、TAR 各种变体、Sparse、ZIP、压缩流

产物统一落在 `fixtures/`, 期望内容为 `expect_*.bin`, 由 Java 侧逐字节比对。夹具已 gitignore, 需现场生成。

## CoreTest 用例清单

**LP 动态分区** (lp_multi.bin / lp_slot1.bin / lp_f2fs.bin)

- 5 分区 size 汇总 (单 extent / 双 extent / 含 ZERO / 全 ZERO / 空分区)
- 物理偏移 = `(block_device.first_logical_sector + extent.target_data) * 512`
- 多 extent 结构: `extentStart/extentSize/contiguous`
- fs 探测: erofs / ext4 / f2fs
- metadata header 落在 slot 1 时的回退
- 非 super 输入抛 `IOException`
- 按 extent 提取, ZERO 段补零

**TAR / TGZ**

- ustar: 目录项、大文件、小文件、0 字节文件
- GNU LongLink (`L`) 长文件名
- PAX 扩展头 (`x`): `path=`/`size=` 生效, PAX 元条目不出现在列表
- base-256 尺寸字段 (GNU tar >8GB 时使用)
- 截断文件 / 非 tar 输入: 不抛异常, 不收残缺条目
- gzip 单 member 与多 member
- `find()` 的 `./` 前缀与后缀容错

**Sparse** (`sparse.img`)

- RAW / FILL / DONT_CARE / CRC32 混合, FILL 按 4 字节小端循环填充
- 跨 chunk 边界读取、尾部截断、越界、零长度
- 坏 magic 抛 `IOException`

**ZIP** (`t.zip`)

- 中央目录、stored/deflate、空文件、ZIP64 局部头
- 提取内容逐字节比对, 空归档

**压缩流**

- xz / lzma alone / bzip2 解压后与源逐字节一致

**RangeClient**

- FileDisk 边界 (截断/越界/零长/重复读一致)
- RangeInputStream 顺序读 + EOF
- RemoteDisk 对本地 HTTP 服务 (206 Range) 的 size/rangeOk/内容

## LP 布局 (按真机 super.img 校准)

```
[0, 4096)        保留
[4096, 8192)     LpMetadataGeometry 主副本 (magic 0x616c4467)
[8192, 12288)    geometry 备份副本
[12288, ...)     metadata slot[0..slot_count), 每个占 metadata_max_size 字节
```

slot 内 header (magic `0x414c5030`, header_size 通常 256):

| 偏移 | 字段 |
|---|---|
| 0 | magic |
| 4 / 6 | major / minor (u16) |
| 8 | header_size |
| 12 | header_checksum[32] |
| 44 | tables_size |
| 48 | tables_checksum[32] |
| 80 | 4 × 表描述符 (offset / num_entries / entry_size, 各 u32) |

表数据基址 = `slot + header_size + descriptor.offset` (另有实现用 `slot + offset`, 解析器按分区名合法性自动判别)。

分区物理字节偏移 = `extent.target_data * 512`, **不叠加** `block_device.first_logical_sector`
(该字段只在读整盘而非分区镜像时有意义; 真机 `super.img` 里它是 2048, 叠加就会整体错位)。

## 历史修复 (由测试暴露)

- `Ext4`: `totalBlocks` 原读 `s_blocks_per_group` 偏移 (0x20), 改为 `s_blocks_count_lo(0x04)+hi(0x150)`
- `Ext4`: `readInode` 的 `i_size_high` 原读 0x60 (i_block 尾部), 改为 0x6C
- `LpMetadata`: 多 extent 分区的 `physOffset` 被后续 ZERO extent 覆盖成 -1, 且偏移 0 被误判为未知；
  改为按 extent 表保存 `extentStart/extentSize/contiguous`, `physOffset` 取首个线性段, 新增 `extract()` 支持 ZERO 补零
- `LpMetadata`: f2fs magic 常量写错 (`0xA8F4C152` → 规范值 `0xF2F52010`)
- `SparseImage`: FILL chunk 原先一律填 0, 改为按 4 字节小端填充值循环
- `TarGz`: 尺寸字段只支持八进制, GNU base-256 大文件 (如 >8GB super.img) 会算成 0 —— 已支持
- `TarGz`: 补 PAX 扩展头 (`x`/`X`/`g`) 解析, 元条目不再混入文件列表
- `TarGz`: 数据体被截断时抛 `skip 失败`, 改为不收录该条并正常结束

## 真机包验证发现的问题 (8.4G super.img / 8.5G tgz)

- `LpMetadata`: geometry/slot 定位错 —— 原实现把 slot 当成 `geometry + 4096`, 真机是
  `geometry + 2*4096`, 且 slot 间隔 = `metadata_max_size` (65536) 而非 4096; 导致 slot0 读到
  geometry 备份副本, 表描述符解析出随机数, 直接 `ArrayIndexOutOfBoundsException`
- `LpMetadata`: header 里 4 张表的描述符原读偏移 24, 真机在 **80** (24 是校验和区域)
- `LpMetadata`: 表基址漏了 `+ header_size`, 分区名会读到 header 字节
- `LpMetadata`: 物理偏移误加 `first_logical_sector`, 真机 super.img 里该值 = 2048,
  导致所有分区整体偏移 +1MB, 读到的是别的分区数据
- `LpMetadata`: fs 探测读分区 +0, 真机 erofs/ext4/f2fs 超块都在 **+1024**
- `MainActivity`: LP 检测只认偏移 0, 真机 geometry 在 4096 -> 真机 super.img 会漏判; 改为 1MB 内按 4096 步进扫描
- `SparseImage`: 真机 sparse 的 DONT_CARE chunk `total_sz` = 16 (含 4B 填充), 原实现的进度推进
  依赖 `total_sz` 而非 `chunk_sz*blk`, 已按 `total_sz` 推进并保持兼容
