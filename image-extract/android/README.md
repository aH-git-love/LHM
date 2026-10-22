# 直链提取 (ImgExtract)

Android 端**按需 (Range-based) 直链提取工具** —— 纯 Java、零第三方依赖。

输入一个支持 HTTP Range 的直链（分区镜像 / 固件包 / 刷机包 / 压缩包），
**不下载整个文件**，按需拉取字节流，在手机本地解析容器结构并提取指定内容。

## 功能特性

| 容器格式 | 检测方式 | 支持操作 |
|---|---|---|
| 7z / 7-Zip | 签名 `37 7A BC AF 27 1C` | 列出文件清单、按需提取单个文件（含 CRC32 校验） |
| OTA payload (CrAU) | 签名 `CrAU` | 列出分区、按需提取分区镜像（REPLACE / REPLACE_XZ / REPLACE_BZ / ZERO） |
| ZIP / ZIP64 | 签名 `PK` | 列出文件、按需提取单个文件（stored / deflate，CRC32 校验） |
| 分区表 (MBR / GPT) | 结构探测 | 列出分区、提取分区镜像 |
| FAT32 / NTFS / ext4 | 结构探测 | 提取分区内指定路径的文件 |

所有解析器均为**纯 Java 手写实现**，无 GPL 传染、无原生库、无第三方依赖：

- `RangeClient` —— HTTP Range 请求客户端（重试、超时、块缓存），磁盘抽象 `Disk`
- `SevenZ` / `LzmaDecoder` / `Lzma2Decoder` —— 7z 结构与 LZMA/LZMA2 解码
- `Bzip2Decoder` —— BZip2 流式解码（OTA REPLACE_BZ 用）
- `XzDecoder` —— XZ 容器解析（含 x86 BCJ filter 链）
- `OtaPayload` / `ProtoReader` —— CrAU manifest protobuf 解析与分区提取
- `ZipArchive` —— ZIP / ZIP64 中心目录解析与按需解压
- `PartitionTable` / `Fat32` / `Ntfs` / `Ext4` / `Container` —— 分区表与文件系统读取

## 为什么"按需"很重要

以 Lenovo Y700 9008 刷机包为例：整个包约 7.45 GB，其中单个文件夹解压后达
13.9 GB / 22.6 GB。全量下载 + 全量解压在手机上必然 OOM。

本项目采用 **RangeInputStream 块缓存 + maxOut 限流解码 + SliceOutputStream 切片输出**：
- 提取 `abl.img`（1 MB）只需拉取包内约 60 MB 的 LZMA2 数据流并**流式解码到目标偏移**
- 验证结果与官方 CRC32 完全一致（`abl.img` = `1498f90c`，`boot.img` = `fd127fa3`）

## 构建

需要：JDK 17+、Android SDK (compileSdk 34)、Gradle 8.2+。

```bash
# local.properties 中配置 sdk.dir 后执行:
gradle assembleDebug
# 产物:
# app/build/outputs/apk/debug/app-debug.apk
```

仓库默认使用阿里云镜像仓库（国内网络友好），并保留官方仓库兜底。

## 使用

1. 安装 APK，输入直链 URL（需支持 HTTP Range）
2. 点「解析直链」—— 自动探测容器类型并列出内容
3. 选择要提取的文件 / 分区 —— 按需拉取并解码
4. 提取完成自动弹出分享菜单，可保存 / 转发

## 技术要点

- **7z 头部结构**：UINT64 变长编码、`0x17` EncodedHeader、substreams 尺寸表解析
- **LZMA2 chunk**：`0x00` 结束 / `0x01` 无压缩 / `0x80+` LZMA（reset 分级 `0x80/0xA0/0xC0/0xE0`）
- **OTA manifest**：`update_metadata.proto` 手写解析（varint / fixed32 / fixed64 / len-delimited）
- **BZip2**：整文件连续位流、块 magic 非字节对齐、MTF 逆变换、RUNA/RUNB 游程解码
- **XZ**：Stream Header 校验、多 Block、LZMA2 filter props（1 字节字典编码）、x86 BCJ
- **ZIP64**：EOCD → ZIP64 EOCD Locator → ZIP64 EOCD，64 位尺寸字段

## License

[MIT](LICENSE)
