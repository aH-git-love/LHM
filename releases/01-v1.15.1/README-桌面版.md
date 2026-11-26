# 直链提取 · 桌面版

和手机端**同一套解析内核**（`android/app/src/main/java/com/fj/imgextract` 那 20 个类直接复用）。
功能对齐手机端，并且多出：真正的搜索、多选批量、文件树浏览、命令行、VHD/VHDX。

> 桌面版独立实测过：erofs / ext4 / fat32 / ntfs 四种文件系统，GPT/MBR 分区表，
> VHD/VHDX，sparse，LP，payload，zip/tar/tgz/7z，嵌套容器。全部通过。

---

## 一、两种用法

### 1. 免安装绿色版（推荐，给不会配 Java 的人）

```
desktop/dist/ImgExtract/ImgExtract.exe
```

双击就是图形界面。自带 JRE，130MB，解压到哪都能跑，不用装环境。
要给别人就整个 `ImgExtract` 目录打个 zip。

### 2. jar 版（有 Java 17 环境）

```
java -jar desktop/dist/ImgExtract.jar              # 图形界面
```

---

## 二、图形界面

| 区域 | 说明 |
|---|---|
| 源 | 粘贴 `https://` 直链，或点「本地文件」选 `.img/.zip/.tgz/.tar/.bin` |
| 过滤 | 实时过滤。`boot` 只剩 boot 相关，`.img` 只剩镜像，`payload` 只剩 payload |
| 快捷按钮 | `.img` / `boot` / `payload` / `super` / `全部` |
| 表格 | 第一列勾选。点表头可排序 |
| 全选/清空/反选 | 批量操作 |
| 输出目录 | 默认 `./out`，可改 |
| 日志 | 每一步都记，含解析耗时和每个文件的耗时 |

提完自动打开输出目录。

### 第二个页签：文件浏览

| 控件 | 作用 |
|---|---|
| 单元/分区 下拉 | 磁盘分区(GPT/MBR)、LP 动态分区、VHD/VHDX 内容、整个镜像 |
| 打开 | 按探测到的文件系统挂载（erofs / ext4 / fat32 / ntfs） |
| 上级 | 返回上一层 |
| 双击目录 | 进入下一层 |
| 双击文件 | 直接导出 |
| 导出选中 | 表格 Ctrl/Shift 多选后批量导出 |
| 导出整个目录 | 当前目录全部文件一次落地 |
| 按路径导文件 | 直接输 `/system/build.prop` 取单个 |

软链接自动解析（Android 里 `/etc -> /system/etc` 很常见），最多展开 8 层防环。

---

## 三、命令行（脚本化）

```bash
# 只列清单
ImgExtract.exe https://example.com/rom.tgz

# 提取指定分区（名字支持子串，可多个）
ImgExtract.exe https://example.com/payload.bin --get boot --get init_boot --out D:\out

# 全提
ImgExtract.exe D:\super.img --all --out D:\out

# 正则匹配
ImgExtract.exe D:\rom.zip --regex 'vendor.*\.img' --out D:\out

# 列清单时只显示 boot 相关
ImgExtract.exe D:\super.img --filter boot
```

参数：

| 参数 | 作用 |
|---|---|
| `--get <名字>` / `-g` | 提取匹配项，可重复。子串匹配 |
| `--all` / `-a` | 提取全部条目 |
| `--regex` | 后面的 `--get` 按正则解释 |
| `--out <目录>` / `-o` | 输出目录，默认 `./out` |
| `--filter <关键字>` / `-f` | 只显示匹配的条目 |
| `--help` / `-h` | 帮助 |

退出码：0 全部成功，1 有失败或参数错。

---

## 四、支持的源

| 源类型 | 识别方式 | 能提出什么 |
|---|---|---|
| OTA payload.bin | `CrAU` magic | 每个分区（`boot`/`init_boot`/`vendor_boot`/`system`…） |
| super.img（LP） | sparse 或 LP geometry magic | 18 个动态分区 |
| super.img（sparse） | `3A FF 26 ED` | 同上（自动解 sparse 逻辑视图） |
| ZIP | `PK\x03\x04` | 所有文件；里面的 payload.bin / super.img **自动展开** |
| TAR | ustar magic | 同上 |
| TGZ | gzip magic | 同上，但首次列清单要全量解压 |
| 7z | `37 7A BC AF 27 1C` | 所有文件 |
| 裸 erofs | 超块 +1024 | 无内嵌条目（去「文件浏览」页） |
| 裸 ext4 / fat32 / ntfs | 超块 + OEM | 直接当文件系统浏览 |
| 磁盘镜像（GPT/MBR） | 分区表 | 每分区可单独浏览/提取 |
| VHD / VHDX | footer / 头部 | 逻辑视图后按文件系统浏览 |

嵌套是自动的：`tgz → payload.bin → boot.img` 这种两层容器，列清单时就把
`payload.bin/boot.img` 直接铺开给你勾，不用先提取再重贴。

### 文件级命令行

```bash
# 列出可浏览单元（分区 / LP 分区 / VHD）
ImgExtract.exe D:\rom.img --units

# 列某分区根目录
ImgExtract.exe D:\rom.img --unit 3 --ls /

# 列子目录
ImgExtract.exe D:\rom.img --unit system_a --ls /system/etc

# 取单个文件
ImgExtract.exe D:\rom.img --unit system_a --cat /system/build.prop --out D:\out

# 从 /system 递归 2 层
ImgExtract.exe D:\rom.img --unit system_a --path /system --tree 2
```

> Git Bash / MSYS 下 `--ls /` 的 `/` 会被转成 Windows 路径，加 `MSYS_NO_PATHCONV=1`，
> 或者直接用 cmd / PowerShell。源码路径建议写 `D:\xxx` 形式。

---

## 五、实测速度（本机，M3 Air 同级的 Windows 测试机）

| 操作 | 结果 |
|---|---|
| 8.30 GB super.img 列 18 个分区 | **89 ms** |
| 提取 mi_ext_a (204 KB) | 7 ms |
| 提取 odm_dlkm_a (340 KB) | 4 ms |
| 提取 system_a (830 MB) | 11.6 s（≈75 MB/s） |
| 8.5 GB tgz 列 63 个条目 | 58 s（gzip 全量解压，物理限制） |
| ZIP 内 payload.bin（STORED） | **零落盘**，切片直读 |
| erofs 列根目录 (mi_ext_a) | 2 ms |
| erofs 提取 /system/build.prop (9.6 KB) | 4 ms |
| ext4 / fat32 / ntfs 列根目录 | 0-1 ms |
| ext4 提取 hello.txt | 1 ms |

gzip 的 tgz 首次列清单必须全量解压，这是格式本身的性质（流式无索引），
跟网速无关。zip 或直连 payload.bin 没这个问题。

---

## 六、重新打包

```bash
cd image-extract/desktop
bash build.sh        # 只出 jar
bash package.sh      # 全流程: jar -> app-image -> zip -> 冒烟
```

脚本自己定位 JDK（读 `JAVA_HOME`，没设就找 `/usr/lib/jvm`），不写死本机路径。

`build.sh` 会自动去 `../android/app/src/main/java/com/fj/imgextract` 拉核心源码，
所以手机端修了 bug 桌面端重新 build 一下就有了。

要出免安装 exe（需要 JDK 17，自带 jpackage）：

```bash
# 注意：输入目录必须只含 jar，否则 jpackage 会把整个目录嵌进去
mkdir -p build/pkg && cp dist/ImgExtract.jar build/pkg/
"$JAVA_HOME/bin/jpackage.exe" --type app-image --name ImgExtract \
    --input build/pkg --main-jar ImgExtract.jar \
    --main-class com.fj.imgextract.DesktopMain --app-version 1.0 \
    --dest dist --win-console --java-options -Dfile.encoding=UTF-8
```

---

## 七、和手机端的功能对照

| 能力 | 手机端 | 桌面端 |
|---|---|---|
| 直链 Range 按需读取 | 有 | 有 |
| sparse / LP super 分区 | 有 | 有 |
| OTA payload 分区 | 有 | 有 |
| zip / tar / tgz / 7z | 有 | 有 |
| 嵌套容器（包里的 payload/super） | 有 | 有（STORED 零落盘） |
| erofs 文件浏览 | 只看根目录 + 输路径 | **完整目录树 + 双击进出 + 批量导出** |
| ext4 / fat32 / ntfs 浏览 | 只能输路径 | **完整目录树** |
| 磁盘分区表 GPT/MBR | 有 | 有 |
| VHD / VHDX | 有 | 有 |
| 多选批量提取 | 有 | 有 |
| 搜索过滤 | 有 | 有（表格实时过滤 + 排序） |
| 命令行 / 脚本化 | 无 | **有** |
| 分享到其他 App | 有 | 直接打开输出目录 |

一句话：**功能只多不少**。唯一少的是「分享到微信」这种手机系统能力。

---

## 下载（一个平台一个文件）

| 平台 | 文件 | 用法 |
|---|---|---|
| Windows x64 | `ImgExtract-win64.exe` | **双击**，首次解压到 exe 同目录的 `.ImgExtract_app_<hash>`，之后秒开 |
| Windows x64 | `ImgExtract-win64-setup.exe` | 想进开始菜单就双击这个；`/quiet` 静默装 |
| Linux x64 | `ImgExtract-linux-x64.run` | `chmod +x` 后双击或 `./ImgExtract-linux-x64.run` |
| Linux aarch64 | `ImgExtract-linux-aarch64.run` | 同上，ARM 服务器 / 树莓派 |
| macOS Intel | `ImgExtract-macos-x64.zip` | 里面是 `ImgExtract.app`，拖进应用程序，双击 |
| macOS Apple Silicon | `ImgExtract-macos-aarch64.zip` | 同上 |
| 任意平台 | `ImgExtract.jar` | 已经装了 Java 17+ 的人直接 `java -jar` |

全部自带 JRE 17，不用装 Java。

### Windows

双击 `ImgExtract-win64.exe`，第一次会解压（约 108 个文件）到
`<exe-dir>\.ImgExtract_app_<hash>`，之后每次双击直接起 GUI。
不装、不要管理员、不写注册表。

命令行也走这个 exe：

```
ImgExtract-win64.exe super.img --units
ImgExtract-win64.exe super.img --unit system_a --ls /
ImgExtract-win64.exe super.img --unit system_a --cat /system/build.prop
```

### Linux

```bash
chmod +x ImgExtract-linux-x64.run
./ImgExtract-linux-x64.run                 # 图形界面
./ImgExtract-linux-x64.run super.img --units
```

首次运行解压到 `~/.local/share/ImgExtract/<hash>`，之后复用。
删掉那个目录就回到首次运行状态。

### macOS

解压 zip 得到 `ImgExtract.app`，拖进「应用程序」，双击。

第一次打开如果提示「无法验证开发者」：

```bash
xattr -dr com.apple.quarantine /Applications/ImgExtract.app
```

或者 系统设置 → 隐私与安全性 → 仍要打开。

## 自己打包五个平台

```bash
cd image-extract/desktop
export JAVA_HOME=<JDK 17>
bash build.sh          # 出 dist/ImgExtract.jar
bash package_all.sh    # 出五个平台的免安装包到 dist/
```

`package_all.sh` 的策略：

- 本机架构复用本地 JDK；Windows 用 `jlink` 精简出 45 MB 运行时，
  只带 `java.base / java.desktop / java.net.http` 等必需模块
- 其它架构从 Adoptium 拉官方 Temurin JRE 17（Linux/macOS 各两个架构）
- JRE 里删掉 `jmods / legal / man / README / NOTICE`，Windows 包从 113 MB 降到 30 MB
- Linux 的 `.run` 用 `mkdist_single2.py` 打：shell 头 + tar.gz，tar 的诗句位
  由 python 显式写（Windows 的 `chmod` 写不进 tar）
- macOS 的 `.zip` 里直接铺标准 `.app`（`Contents/{Info.plist,MacOS/ImgExtract,Resources}`），
  可执行位靠 `ZipInfo.external_attr` 写，不依赖宿主机权限
- Windows 单文件 exe 用 `mkdist_exe_cs.py`：系统自带 .NET 4 的 `csc` 编一个小启动器，
  尾部拼 zip 载荷 + 8 字节长度 + `IMGEXT01` 魔数；启动器按长度切载荷，
  不靠扫 zip 头（扫头会踩到 EOCD 偏移错）
- `mkdist_iexpress.py` / `mkdist_portable.py` / `mkdist_ps.py` 是走过的弯路，留着不删：
  IExpress 在非 ASCII 路径和 108 文件规模下会静默失败，PowerShell 单文件则在
  `param()` 之后无法容忍二进制载荷

## 实测

Ubuntu 24.04（WSL）跑 `ImgExtract-linux-x64.run`：

```
./jre/bin/java -version          -> Temurin 17.0.21
ls -l ImgExtract                 -> -rwxr-xr-x
8.3 GB super.img --units         -> 9 个分区，erofs 全识别
--ls /                           -> app/bin/etc/lib/lib32/lib64，共 6 项
--get super/system_a --out .     -> 830.53 MB，11822 ms
--unit system_a --cat /etc/public.libraries.txt
                                 -> 549 B，md5 e86fdfd26fe1e22d93ee4e9753d7a785
```

同一文件在 Linux 侧复算 md5 一致。Windows 侧用 `ImgExtract.cmd` 跑同一镜像结果相同。

---

## 内置下载与线刷包诊断（v1.14）

顶部“下载”提供 HTTP(S) 多连接下载，默认 4 连接、最多 8 连接；支持 4 MiB 分块检查点、暂停/续传、限速、可选 SHA-256 以及完成后解析。它是本项目的内置引擎，未打包 NDM 本体。原来的远程按需提取仍可直接使用。

```bash
java -jar ImgExtract.jar --download "https://example.test/firmware.zip" --out "E:/Downloads/firmware.zip" --connections 4
java -jar ImgExtract.jar "E:/Downloads/firmware.zip" --package-info
java -jar ImgExtract.jar --lsdir "E:/Firmware/unpacked" --package-info
```

下载模式 `--out` 为文件；提取模式仍为目录。下载参数还有 `--limit-kib`（0 表示不限）、`--sha256`、`--cookie`、`--referer`。正式目标需使用新文件名；续传使用同名 `.part` 与 `.part.meta`。仅完成的 4 MiB 分块可复用；无来源校验信息且未给出 SHA 时重新读取。服务器不支持 Range 则单流下载，分段中异常返回 200 或错误范围则停止。

顶部“包诊断”按完整条目清单识别线刷包特征。已有 `.img` 可直接提取，单个 `super.img` 可导出后再打开拆逻辑分区；此过程不要求售后包。分卷 `super.img_sparsechunk.N` 本版仅诊断，未自动重组；OFP/OPS/PAC/OZIP 等专有包需先经对应格式工具解包。诊断不会生成缺失分区、签名或售后授权，也不执行包中脚本或操作设备。

## CPU 多核与批量解包（v1.15）

解包原本就由 CPU 执行。v1.15 为独立 ZIP 条目、OTA 分区及 super/LP 逻辑分区增加有界并行调度。界面筛选栏的“CPU 并发”支持自动、1、2、4、8；自动按逻辑核数和最大堆内存预算限幅、预留一个逻辑核，默认最多4个任务。命令行 `--threads 0` 为自动，`--threads 1..16` 为用户上限；按当前运行内存预算继续限幅。远程 Range 并发最多4；本地目录与固实7z保持顺序提取。小文件/IO瓶颈或单线程压缩流不保证增加线程就更快。

同一 TGZ 选多个文件时复用一条 gzip 顺序流单遍分流，即使 `--threads 1` 也生效；未选的大前缀仍需解码，新增10ms取消心跳。取消会等待真实worker退出、清理未完成暂存，保留已提交结果。

```bash
java -jar ImgExtract.jar firmware.zip --all --threads 4 --out extracted
java -jar ImgExtract.jar firmware.tgz --get boot --get vbmeta --threads 0 --out extracted
```

同样 ZIP/TGZ 夹具交替次序三轮，中位提取墙钟时间：ZIP 342→242 ms，TGZ 395→310 ms；全部输出 SHA-256 匹配。TGZ 三个后段目标的 gzip 重放 3→1 次，压缩输入读取 24,984,957→8,328,319 字节。该数据是本机夹具测量，不代表所有包和硬件的固定倍率。

## 版本对照

| 版本 | 新增 |
|---|---|
| v1.15 | CPU/内存限幅的条目并行提取（ZIP/OTA/LP/super/普通TAR）、TGZ多选单遍解压、取消与worker退出回归、CLI --threads |
| v1.14 | 内置 HTTP(S) 多连接下载/分块续传、限速、SHA-256、来源身份与同目标锁；下载后解析；新增线刷包离线诊断和 CLI；本地源在结束或切换时释放文件句柄 |
| v1.13 | OTA/payload 连续操作按需合并至最多 4 MiB；XZ/BZ 流式输出与提取进度/取消；严格 extent 和长度检查；桌面校验 payload 分区 SHA-256，镜像写入临时文件并通过检查后提交 |
| v1.12 | 普通 TAR 提取按 4 MiB Range 读取，降低网络往返；远程 gzip 扫描得到的压缩块可在会话内复用，减少重复提取的下载量；缓存有容量限制并在任务切换或退出时清理 |
| v1.11 | 远程读取分块上报进度；取消传递至网络请求并等待工作线程真实退出；保留 Cookie/Referer；严格校验 Content-Range；扫描完成后再提取，防止未完成条目与扫描线程竞争 |
| v1.10 | 修正 OTA CrAU 头大端解析与边界检查；修复 XZ/LZMA2 原始块切换后上下文丢失，已用官方 OTA 提取 boot.img 并校验官方 SHA-256；新增 OTA 头 22 项及混合块回归测试 |
| v1.9 | 大 tgz 直链能提取（修 64KB 碎请求）、进度条实时显示（已下载/总量百分比）、条目边扫边出、解析/提取取消真正生效、输出目录默认落到 exe 同目录（不写 C 盘）、403 等错误改为人话（签名过期/被截断/防盗链） |
| v1.8 | 独立「镜像解析」自动识别页、音视频分离（yt-dlp + ffmpeg 转 mp3）、毛玻璃 UI、背景图上传、字体自选 |
| v1.7 | 本地目录提取、镜像内搜索、debug 日志开关、`--dir` / `--search` 启动参数 |
| v1.6 | 桌面端合并 Material 3 视觉 + 补齐取消 + 历史敏感数据清除 |
| v1.5 | 单文件即用：Windows 双击 / Linux `.run` / macOS `.app` |
| v1.4 | 全平台桌面版（Windows/Linux/macOS 五平台包） |
| v1.3 | 整目录递归导出 + 解析/提取可取消 |
| v1.2 | 手机端文件浏览 + 5 个安全修复 |
| v1.1 | 条目提取 + 双端同源 |
