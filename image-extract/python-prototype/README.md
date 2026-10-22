# Python 原型 —— 直链镜像分区/文件提取

只靠 HTTP Range 请求直链镜像的「分区表」和「目标数据」，全程不下载整个镜像文件。

> **和 Java 版的关系**
> 这是最早的 PC 端实现，用来验证「Range 直链解析镜像」这条路走不走得通。
> 逻辑后来全部用 Java 重写，手机端（`../android`）和桌面端（`../desktop`）共用同一套内核。
> 这套 Python 保留下来干三件事：造测试镜像、交叉验证解析结果、起本地 Range 服务器自测。
>
> 只想要成品：手机端看 `../ImgExtract.apk`，电脑端看 `../desktop`。
>
> `.img` 测试镜像不入库（单个上百 MB），跑一次对应的 `make_*.py` 就有了。
> 脚本里的仓库根目录统一用 `$REPO_ROOT`（按脚本位置推算），换机器不用改路径。

## 文件清单

| 文件 | 用途 |
| --- | --- |
| `direct_img_extract.py` | 主工具：探测直链 → 解析 MBR/GPT/EBR/ISO → 列分区/提取分区/提取分区内文件 |
| `fat32.py` | FAT32 文件系统远程解析模块（BPB、目录树、LFN 长文件名、簇链、文件级提取） |
| `test_range_server.py` | 本地 Range 测试服务器（带流量统计、`--bind 0.0.0.0` 支持跨端访问） |
| `make_test_img.py` | 生成测试镜像 `mbr_test.img`（MBR+扩展分区）与 `gpt_test.img`（GPT，含真实 CRC32） |
| `make_fat32_test.py` | 在测试镜像分区 0 内构建真实 FAT32 文件系统（含子目录） |
| `make_iso_test.py` | 生成 ISO9660 测试镜像 `iso_test.img` |
| `make_vhd_test.py` | 生成固定/动态 VHD 测试镜像 `fixed_vhd_test.img` / `dynamic_vhd_test.img` |
| `make_ntfs_test.py` | 在 mbr_test.img 分区 1 构造最小 NTFS 卷（含非驻留大文件） |
| `make_ext4_test.py` | 在 mbr_test.img 分区 3 构造最小 ext4 卷（extent 树, 含多块大文件） |
| `make_vhdx_test.py` | 生成动态 VHDX 测试镜像 `dynamic_vhdx_test.img`（1MB 对齐 BAT） |
| `ntfs.py` | NTFS 卷远程解析模块（BPB、$MFT、文件记录、属性、data runs、目录索引） |
| `vhd.py` | VHD 容器随机访问层（固定/动态 BAT 块表映射） |
| `vhdx.py` | VHDX 容器随机访问层（region table→BAT 块表→metadata 逻辑大小） |
| `ext4.py` | ext2/3/4 卷远程解析模块（超块→块组描述符→inode→extent 树→文件/目录提取） |
| `verify_local.py` | 本地直读验证脚本（不经 HTTP，快速验证解析逻辑） |
| `verify_local2.py` | 本地直读验证：ext4 文件级提取 + VHDX 容器 + 容器内三文件系统 |
| `wsl_env_check.sh` | WSL 环境检查 |
| `wsl_pc_test.sh` | PC 端（WSL Ubuntu）全流程自动化测试（MBR/GPT/ISO/extract/file） |
| `wsl_pc_test2.sh` | PC 端复测：NTFS 文件级提取 + VHD 容器（固定/动态） |
| `wsl_final_test.sh` | PC 端最终回归：全格式冒烟（MBR/GPT/ISO/FAT32/NTFS/ext4/VHD/VHDX + 异常路径） |
| `emu_start_mobile.sh` | 安卓模拟器启动（KVM 无头，模拟手机端） |
| `emu_mobile_full.sh` | 手机端（Android 11）直链 Range 提取字节级验证 |
| `emu_mobile_vhd.sh` / `emu_mobile_vhd2.sh` | 手机端 VHD 容器场景验证（footer/header/映射链） |
| `emu_mobile_vhdx.sh` | 手机端 VHDX 场景验证（文件头/region table/BAT 映射/ext4 超块） |

## 用法

```bash
# 1) 列出直链镜像的所有分区（MBR/GPT/扩展分区逻辑盘都解析）
python direct_img_extract.py <直链URL> list

# 2) 快速提取指定分区（只下载分区那一段, 不等整个镜像）
python direct_img_extract.py <直链URL> extract <分区号> -o 分区.img

# 3) 分区内按路径直接提取单个文件（FAT32, 连分区都不下载全）
python direct_img_extract.py <直链URL> file <分区号> /PATH/TO/FILE -o 文件

# 4) 远程列出分区内目录
python direct_img_extract.py <直链URL> file <分区号> / --ls

# 5) 只解析 ISO 卷描述符
python direct_img_extract.py <直链URL> iso

# 6) 容器直链(自动检测 VHD/VHDX), 其余命令不变
python direct_img_extract.py <VHD或VHDX直链> list
python direct_img_extract.py <VHD或VHDX直链> file 0 /SOME/FILE -o 文件
```

## 原理

1. **探测**：`HEAD` + `Range: bytes=0-0` 确认直链支持断点续传（返回 `206`），拿文件总大小。不支持 Range 的服务器直接报错，避免误下全文件。
2. **解析分区表**：只拉前几 KB——
   - GPT：LBA1 头 `EFI PART` + 分区条目数组（约 17KB）
   - MBR：LBA0 的 512 字节 + 扩展分区 EBR 链（逐条 `Range` 拉 512B）
   - ISO9660：LBA16/17 的主卷描述符（2048B）
   - 数据区起点按 `保留扇区 + FAT数×FAT大小 + (簇号-2)×簇大小` 计算。
3. **提取分区**：按分区 `start_lba×512` 起、按 8MB 分块 `Range` 流式落盘，带进度与速度。
4. **提取分区内文件（FAT32）**：从分区头读 BPB → 根目录簇 → 32 字节目录项（8.3 短名）→ 定位目标文件起始簇 → 沿 FAT 表跟随簇链 → 按需拉取文件长度的数据。子目录递归解析。

## 实测结果（本地 Range 服务器）

| 用例 | 结果 |
| --- | --- |
| MBR + 扩展分区（2 主 + 2 逻辑） | 5 个分区全部正确解析，LBA/大小/fstype 全对 |
| GPT 2 分区 | 正确解析，GUID 与卷标正确 |
| 提取 20MB FAT32 分区 | 与源文件对应区域 MD5 一致 |
| 提取 40MB GPT 分区 | 服务器只吐 42MB（40MB 分区 + 表头探测），64MB 镜像未被全量下载 |
| FAT32 分区内 300KB 文件（跨 586 簇链） | 字节级一致 |
| FAT32 子目录内 4KB 文件 | 字节级一致 |

## 已知限制

- 分区内文件级提取支持 **FAT32（含 LFN 长文件名）/ NTFS / ext2-3-4**（ext4 含 extent 树多级映射、快速符号链接）；不支持压缩/稀疏/加密文件的按需解压。
- 直链必须支持 `Range`（对象存储/CDN 一般支持）；不支持时工具直接报错退出，不会傻下全文件。
- GPT 分区表带 CRC32 校验（头 + 条目区），不匹配会警告但仍继续解析。
- 支持 **MBR（含扩展分区 EBR 链）/ GPT / ISO9660 / VHD（固定 + 动态 BAT）/ VHDX（动态 BAT，1MB 单位）容器**；VHDX 日志重定向（日志重放）未实现，非活动日志的动态盘可直接读。
- 断线自动重试（默认 3 次）；鉴权过期（403/401）与 404 有明确提示。

## 实测记录（WSL2 + 手机端双端）

### PC 端（WSL Ubuntu-24.04, Python 3.12, Linux 6.18）

| 用例 | 结果 |
| --- | --- |
| list MBR（5 分区含 2 逻辑分区） | 全解析正确 |
| list GPT + CRC32 校验 | 校验通过 |
| ISO9660 卷描述符 | 卷标/大小正确 |
| extract 分区3（19MB 逻辑分区） | md5 与源一致, 67MB/s |
| file 提取 FAT32 内 300KB 文件 | md5 一致 |
| file 提取子目录 SETUP.INI + --ls | 正确 |
| 不支持 Range（返回 200 全量） | 正确拒绝并提示 |
| 404 直链 | 正确报错 |

### 手机端（Android 11 模拟器, Linux 5.4.86, 原生 toybox/nc）

无 curl/wget，用 Android 原生 `nc` 手写 HTTP Range 请求验证：

| 用例 | 结果 |
| --- | --- |
| MBR 512B（Range 0-511） | 206, md5 一致 |
| FAT32 BPB 512B | 206, md5 一致 |
| 19MB 分区 | 206, md5 一致, 服务器只吐 39.8MB（100MB 镜像从未全量下载） |
| 动态 VHD footer 512B（文件尾） | 206, md5 一致 (conectix, type=3) |
| 动态 VHD sparse header 1024B | 206, md5 一致 (cxsparse, BAT@1536) |
| 动态 VHD 内 MBR（按 BAT 映射取物理偏移） | 206, md5 与参考 MBR 一致 |
| 动态 VHD 内 NTFS 分区头 | 206, 拿到 `EB 52 90 NTFS` 引导签名 |

> 手机端实测证明：**只要直链支持 Range，任何端（甚至没有下载工具的裸 Android）都能按需提取分区/文件**，VHD 容器同样适用（BAT 块表映射在手机端手工复算验证通过）。

## VHD / NTFS 支持（本轮新增）

| 模块 | 功能 |
| --- | --- |
| `vhd.py` | VHD 容器随机访问层：固定 VHD 直读；动态 VHD 解析 sparse header + BAT 块表（未分配块返回全零），透明供上层 MBR/GPT/文件系统复用 |
| `ntfs.py` | NTFS 卷远程解析：BPB→$MFT→文件记录(FILE+USA修复)→属性($FILE_NAME/$DATA/$INDEX_ROOT/$INDEX_ALLOCATION)→data runs 字节级映射→目录/文件按路径提取 |
| `make_vhd_test.py` | 生成 `fixed_vhd_test.img`（104.9MB）与 `dynamic_vhd_test.img`（12.6MB 但逻辑 100MB，只落盘非零块） |
| `make_ntfs_test.py` | 在测试镜像分区 1 手工构建最小 NTFS 卷：$MFT(10 记录)、$Root 目录、HELLO.TXT、SUB/INNER.TXT、BIG.BIN(200KB 非驻留 data runs) |

> VHD 场景实测：动态 VHD 内 FAT32 300KB 文件 / NTFS 200KB 文件字节一致，服务器累计只吐 2.2MB（逻辑 100MB 镜像全程未全量下载）。

## ext4 / VHDX 支持（最终版新增）

| 模块 | 功能 |
| --- | --- |
| `ext4.py` | ext2/3/4 卷远程解析：超块(magic 0xEF53)→块组描述符→inode 表→inode(mode/size/EXTENTS_FL)→extent 树(叶子+内部节点)→目录条目(rec_len 链)与文件按路径提取；支持多级 extent、快速符号链接 |
| `vhdx.py` | VHDX 容器随机访问层：`vhdxfile` 文件头→Region Table0(`regi`@64KB)→BAT(8 字节/块, 高比特=存在, 低63位=物理偏移/1MB)→Metadata(FileParameters 块大小 + VirtualDiskSize 逻辑大小)→逻辑偏移映射 |
| `make_ext4_test.py` | 分区 3 手工构建最小 ext4 卷：1 块组、inode2 根目录、HELLO.TXT、SUB/INNER.TXT、BIG.BIN(5000B 跨 5 块单 extent) |
| `make_vhdx_test.py` | 生成 `dynamic_vhdx_test.img`（18MB 但逻辑 100MB）：块 2MB、扇区位图 512B、物理块 1MB 对齐 |

> ext4 实测：根目录/子目录/多块 extent 大文件字节一致（inode 11/13/14）。
> VHDX 实测：容器内 FAT32 300KB / NTFS 200KB / ext4 5000B 三种文件系统全部字节一致，服务器只吐 2.4MB。
> 双端（PC-WSL + 手机端 Android）：VHDX 文件头 `vhdxfile`、region table `regi`、BAT 映射后的 MBR md5、ext4 超块字段全部经 Range 远程验证一致。

## 安卓 App（`ImgExtract.apk`，本轮交付）

把整套直链提取逻辑移植成**纯 Java 安卓应用**：零第三方依赖（无 Volley/OkHttp/协程），全部自写。

| 文件 | 用途 |
| --- | --- |
| `android/` | Android 工程源码（`app/src/main/java/com/fj/imgextract/`） |
| `build_apk_manual.sh` | 手工 APK 构建管线：aapt2 compile/link → javac → d8 → zip → zipalign → apksigner（不依赖 Gradle/AGP 联网下载） |
| `ImgExtract.apk` | 最终可安装 APK（约 36.7KB，含全部解析逻辑） |

### App 功能（与 Python 版一一对应）

- **解析直链**：Range 探测（HEAD/206 校验，403/401/404/416 明确报错）→ MBR（含 EBR 扩展链）/ GPT（含 CRC32 校验）/ VHD / VHDX 容器自动检测 → 分区列表弹窗（LBA/大小/文件系统类型）
- **提取分区**：按需 Range 流式落盘到应用私有目录
- **按路径提取文件**：FAT32（BPB/簇链/LFN）/ NTFS（$MFT/文件记录/USA 修复/属性/data runs/INDX 索引）/ ext2-3-4（超块/GDT/inode/extent 树）
- **分享**：提取完成后经 `FileProvider` 调起系统分享面板，可直接发送/保存

### App 实测记录（Android 11 模拟器 → WSL Range 服务器 10.0.2.2）

| 场景 | 结果 |
| --- | --- |
| MBR 5 分区列表（含扩展逻辑分区） | 全部正确 |
| NTFS `/BIG.BIN`（200KB 非驻留, 多段 data runs） | md5 `5e3479d7...` 与 Python 参考一致 |
| FAT32 `/BIGFILE.BIN`（300KB, 跨 586 簇链） | md5 `fc3aeea3...` 一致 |
| ext4 `/HELLO.TXT`（16B） + `/BIG.BIN`（5000B 跨块 extent） | 内容 `hello from ext4` / md5 `5c03d8f2...` 三重一致 |
| 提取分区 3（19MB） | 完整落盘 19922944B |
| 动态 VHDX 容器（18MB 物理 / 100MB 逻辑）内 FAT32 文件 | md5 一致，服务器只吐 21MB |
| 动态 VHD 容器（12.6MB 物理 / 100MB 逻辑）内 FAT32 文件（修复 VHD 大端字节序 bug） | md5 一致 |

> 期间修复的移植 bug：NTFS USA 修复扇区索引（应 `(i-1)*512`）、INDEX_ROOT/INDX 头部偏移区分、UTF-16LE 文件名长度（`nLen*2` 字节）、非驻留多段 data runs 逻辑偏移累加（错用 `lcn*clusterSize`）、FAT32 EOF 标记判断（≥`0x0FFFFFF8`）、VHD footer/BAT 大端字节序。