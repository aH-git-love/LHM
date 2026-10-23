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

## 下载（全平台免安装）

| 平台 | 文件 | 大小 | 需要装 Java |
|---|---|---|---|
| Windows x64 | `ImgExtract-windows-x64.zip` | 30.2 MB | 不用 |
| Linux x64 | `ImgExtract-linux-x64.tar.gz` | 44.7 MB | 不用 |
| Linux aarch64 | `ImgExtract-linux-aarch64.tar.gz` | 43.9 MB | 不用 |
| macOS Intel | `ImgExtract-macos-x64.tar.gz` | 36.0 MB | 不用 |
| macOS Apple Silicon | `ImgExtract-macos-aarch64.tar.gz` | 40.9 MB | 不用 |
| 任意平台 | `ImgExtract.jar` | 159 KB | 需要 Java 17+ |

Linux / macOS：

```bash
tar -xzf ImgExtract-linux-x64.tar.gz
cd ImgExtract-linux-x64
./ImgExtract super.img --units
./ImgExtract super.img --unit system_a --ls /
./ImgExtract super.img --unit system_a --cat /system/build.prop
./ImgExtract gui          # 图形界面
```

`ImgExtract` 和 `jre/bin/java` 在 tar 里已经是 755，解压直接能跑，不用 `chmod`。

Windows：解压 zip，跑 `ImgExtract.cmd`，或把 `ImgExtract.cmd` 所在目录加进 PATH。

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
- tar 用 `mkdist_tar.py` 打：Windows 的 `chmod` 写不进 tar，可执行位会全丢，
  所以按 POSIX 权限统一写（启动器和 `jre/bin/*` 给 755，其余 644，目录 755）
- zip 用 `mkdist_zip.py` 打：避开 7z 在 MSYS 下的路径差异

## 实测

Ubuntu 24.04（WSL）跑 `ImgExtract-linux-x64.tar.gz`：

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

## 版本对照

| 版本 | 新增 |
|---|---|
| v1.4 | 全平台桌面版（Windows/Linux/macOS 五平台包） |
| v1.3 | 整目录递归导出 + 解析/提取可取消 |
| v1.2 | 手机端文件浏览 + 5 个安全修复 |
| v1.1 | 条目提取 + 双端同源 |
