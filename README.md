# LHM

仓库里有两套独立的东西，互不依赖：

| 目录 | 是什么 | 构建 |
|---|---|---|
| `app/` | Jetpack Compose 界面（`com.lhm.app`，UI 移植自 [MuLing-Tool](https://github.com/muling0721/MuLing-Tool)），**已经接入镜像提取** | `gradle assembleDebug` |
| `image-extract/` | 直链镜像提取工具（Java，`com.fj.imgextract`） | 见 [image-extract/README.md](image-extract/README.md) |

---

## app —— 界面 + 已接入的提取功能

底部是悬浮胶囊导航，5 个页签，页面可左右滑动切换：

| 页签 | 状态 |
|---|---|
| 音频处理 | 纯界面骨架（NCM 解密 / 格式转换 / 网易云搜索的界面） |
| 视频处理 | 已接入 `BiliParser`：解析 B 站视频、看分 P、复制视频流地址 |
| 短视频 | 已接入 `ShortVideoApi`：解析抖音 / 快手分享链接，复制无水印直链 |
| **镜像提取** | **已接入 `com.fj.imgextract` 的 22 个内核类**（完整功能） |
| 设置 | 主题与外观、输出目录、GitHub、关于 |

### 界面（移植自 MuLing-Tool）

`app/src/main/java/com/lhm/app/ui/` 是这次从 MuLing-Tool 搬过来的整套视觉与交互：

- **主题**：Material 3 + 5 组预设种子色（湖蓝 / 暮紫 / 森绿 / 樱粉 / 暖橙）、
  深浅色 / 跟随系统 / Android 12+ 动态取色，`ui/theme/Theme.kt`
- **背景**：竖向渐变 + 顶部主色光晕，可选自定义背景图（可调模糊强度）
- **底栏**：悬浮胶囊，`ui/component/FloatingBottomBar.kt`，可点、可左右拖动，
  指示块弹簧动画跟随；「半透明玻璃 / 纯色」两套样式在主题页里切
- **通用组件**：`MuLingCard` / `GroupCard` / `SectionHeader` / `IconTile` /
  `SettingRow` / `SwitchRow` / `ChoiceChips` / `LabeledSlider` / `PrimaryButton`……
  在 `ui/component/`，卡片不透明度可调（30% ~ 100%）
- **页面**：`ui/screen/`，镜像提取与文件系统浏览是功能页，其余页签同名对应原来的 XML 界面

与上游的差异：没有引入 `miuix-blur` / Coil，玻璃底栏用「半透明 + 高光描边」实现，
图片加载用 `contentResolver` / `HttpURLConnection` 手写（`ui/component/Images.kt`），
依赖只有 Compose BOM + activity-compose + lifecycle-runtime-compose。

安全和加固记录见 [SECURITY.md](SECURITY.md)。

镜像提取页能干什么：

- 输入直链 URL，或点「本地文件」用系统文件选择器挑镜像
- 解析后按行列出条目（名称 / 分组 / 大小），复选框多选
- 快捷过滤：`boot`、`.img`、`payload`、`super`、全部
- 全选 / 清空 / 反选 / 提取选中，带进度条
- **可浏览的文件系统**：点单元进分区看目录树，单个文件直接取出来；
  右上角「导出」可整目录递归导出（Compose 子页面，原 `FsActivity`）
- 支持 `content://`（系统文件选择器选的文件不用先复制，fd 随机读）
- 提完自动弹分享，可以直接发出去

内核和桌面版**完全同源**（同一个 `DesktopCore.java`），解析结果一致。

构建（注意仓库路径含中文时需要 `android.overridePathCheck=true`，已在 `gradle.properties` 里）：

```bash
echo "sdk.dir=<你的 Android SDK 路径>" > local.properties
gradle assembleDebug
# 产物: app/build/outputs/apk/debug/LHM-v1.0.0.apk
```

---

## image-extract —— 直链镜像分区 / 文件提取

只靠 HTTP Range 请求直链镜像的「分区表」和「目标数据」，**全程不下载整个镜像文件**。
手机端和电脑端共用同一套 20 个解析内核类，纯 Java 手写，零第三方依赖。

```
image-extract/
├── android/           Android 应用（APK）
├── desktop/           桌面版（Swing GUI + 命令行，跨平台打包）
├── python-prototype/  最初原型（Python），造测试数据 + 交叉验证
└── ImgExtract.apk     编译好的手机端安装包
```

### 支持范围

- **打包格式**：zip / zip64、tar、tar.gz、7z
- **固件容器**：OTA payload.bin (CrAU)、Android sparse、LP 动态分区 (super.img)
- **磁盘容器**：VHD（固定 / 动态）、VHDX（动态）
- **分区表**：GPT、MBR、EBR 扩展分区
- **文件系统**：erofs、ext4、fat32、ntfs（f2fs 仅探测）
- **压缩流**：Bzip2、LZMA、LZMA2、XZ（含 x86 BCJ filter）
- **嵌套**：包里的 payload.bin / super.img 直接读，STORED 条目零落盘

实测：8.30 GB 的 super.img，列 18 个分区 89 ms；提取 830 MB 的 system_a 用 11.6 秒。

### 手机端

```bash
cd image-extract/android
export JAVA_HOME=<JDK 17>
gradle assembleDebug --offline
# 产物: app/build/outputs/apk/debug/app-debug.apk
```

也可以直接装 `image-extract/ImgExtract.apk`。

### 桌面端

Windows / Linux 免安装包，自带运行时，不用装 Java：

每个平台**一个文件**，下载即用：

| 平台 | 文件 | 用法 |
|---|---|---|
| Windows x64 | `ImgExtract-win64.exe` | **双击**。首次解压到 `%LOCALAPPDATA%\ImgExtract`，之后再双击秒开 |
| Linux x64 | `ImgExtract-linux-x64.run` | `chmod +x` 后双击，或 `./ImgExtract-linux-x64.run` |
| Linux aarch64 | `ImgExtract-linux-aarch64.run` | 同上，ARM 服务器 / 树莓派 |

全部自带 JRE 17，**不用装 Java**。

```bash
# Linux
chmod +x ImgExtract-linux-x64.run
./ImgExtract-linux-x64.run super.img --units
./ImgExtract-linux-x64.run              # 不带参数 = 图形界面
```

macOS 包已不再提供。

想装进开始菜单的人用 `ImgExtract-win64-setup.exe`（双击走向导，或
`ImgExtract-win64-setup.exe /quiet` 静默装）。

自己打包 Windows / Linux 两平台：

```bash
cd image-extract/desktop
export JAVA_HOME=<JDK 17>
bash build.sh          # 出 dist/ImgExtract.jar
bash package_all.sh    # 出免安装包
```

Windows 那两个单文件产物单独两步（顺序不能换）：

```bash
bash package.sh                              # jpackage app-image + portable.zip
python mkstage_win.py                        # jlink 精简 stage -> exe 用的 zip
python mkdist_exe_cs.py                      # 拼出 ImgExtract-win64.exe
```

打包脚本说明：本机架构复用本地 JDK（Windows 用 `jlink` 精简），其它架构从 Adoptium
拉官方 Temurin JRE 17。tar 用 `mkdist_tar.py` 打，POSIX 权限位才会正确——
Windows 的 `chmod` 写不进 tar，这是踩过的坑。

`mkstage_win.py` 单独存在的原因：单文件 exe 的载荷必须是 jlink 精简运行时
（45 MB → 压完 29.9 MB），直接拿 jpackage 的 app-image（130 MB → 压完 45 MB）
打出来的包会大一倍，因为 app-image 的 runtime 没 `--strip-debug --compress=2`。
这个坑踩过一次：打出来的 v1.7 exe 里装的还是上一版 jar，因为 `mkdist_exe_cs.py`
读到了 dist 里残留的旧 zip。现在 `mkdist_exe_cs.py` 在缺 zip 时会从
`dist/ImgExtract/` 现压一份，并且 `mkstage_win.py` 会重建 stage，不会再用到残留。

图形界面四个页签：**镜像解析**（自动识别源类型、分区表、文件系统，一屏看全）、
**条目提取**（搜索 / 排序 / 多选批量）、**文件浏览**（进分区看目录树，双击进出、双击导出）、
**音视频分离**（粘贴链接抽 mp3 / 保留 mp4）。

外观在顶部「外观」按钮里：背景图上传（自带磨砂模糊）、面板不透明度、字体和字号，
都存在 `~/.imgextract/ui.properties`，重启后保留。

命令行：

```bash
ImgExtract.exe <源> --all --out dir            # 提取全部条目
ImgExtract.exe <源> --get <名字或正则>         # 提取匹配条目
ImgExtract.exe <源> --units                    # 列可浏览单元（分区 / LP / VHD）
ImgExtract.exe <源> --unit system_a --ls /     # 列分区内目录
ImgExtract.exe <源> --unit system_a --cat /system/build.prop
ImgExtract.exe <源> --unit system_a --path /system --tree 2

# 镜像内递归搜索（命中进表, 可再导出）
ImgExtract.exe <源> --search boot
ImgExtract.exe <源> --unit system_a --search .prop

# 本地目录提取：不走镜像, 直接把文件夹按关键字筛出来
ImgExtract.exe --lsdir D:\dump --filter '*.txt'
ImgExtract.exe --copydir D:\dump --out out          # 按相对路径拷出来

# 图形界面直接打开某个目录 / 打开就搜
ImgExtract.exe --dir D:\dump
ImgExtract.exe gui super.img --search boot
```

**本地目录提取**和**搜索镜像**是两个独立能力：

- **本地目录提取**：源可以是个普通文件夹，按关键字或 `*.后缀` 递归筛，
  提取时保留子目录层级，落盘前会清掉 `..`、绝对路径、Windows 保留名，
  不会跑出输出目录。
- **搜索镜像**：在镜像的文件系统里递归搜路径关键字（最多 5000 条 / 12 层），
  结果直接进「文件浏览」表，能选中导出。zip / tar / 7z 这类没有文件系统的源
  自动退回按条目名搜。

图形界面里对应三个入口：顶部「本地目录」、文件浏览条上的搜索框 + 「搜索」。

**音视频分离**走 yt-dlp + ffmpeg：粘贴链接后音频统一转 mp3（VIP 只锁在线播放鉴权，
拿到流就是文件，转码不受限），视频模式保留 mp4。两个组件首次用时点「外观 → 下载音视频组件」，
自动落到 `~/.imgextract/tools/`；也可以手动把 `yt-dlp.exe`、`ffmpeg.exe` 放进去。

### 界面

两端共用一套 Material 3 视觉，token 定义在 `app/src/main/res/values/colors.xml`，
桌面端在 `M3` 类里逐一对应：

| token | 值 | 用在哪 |
|---|---|---|
| `primary` | `#3563E9` | 主按钮（解析 / 提取选中 / 全都提取 / 打开） |
| `primaryContainer` | `#DCE3FF` | 表格选中行 |
| `surface` | `#FBF8FD` | 窗口底色 |
| `surfaceContainer` | `#EFEDF4` | 卡片、导航栏 |
| `surfaceContainerHigh` | `#E9E7EF` | 表头、芯片 |
| `onSurface` | `#1A1B21` | 主文字 |
| `onSurfaceVariant` | `#44474F` | 次要文字 |
| `outline` / `outlineVariant` | `#74777F` / `#C4C6D0` | 描边 |
| `error` | `#BA1A1A` | 取消 / 失败 |

按钮分三级：filled、outlined、text。表格斑马纹用 `surfaceContainerLow`。
中文字体按 微软雅黑 → 苹方 → Noto Sans CJK → 思源黑体 → 文泉驿 顺序探测。

### 中断

解析、提取、目录导出都能中途取消，两端同一套语义：

- 手机端 `ExtractState.cancel()`：`job.cancel()` + 代数标记（旧协程的回调直接丢弃）
- 桌面端 `DesktopGui.cancelWork()`：`cancelled` 标记 + `SwingWorker.cancel()`
- 逐项检查标记，日志区分「完成」和「已取消」

### 测试

```bash
cd image-extract/android
bash tools/selftest/run_all.sh
# SELFTEST: 8/8 通过
# CORETEST: 47/47 通过
```

### 文档

- [image-extract/README.md](image-extract/README.md) —— 总览
- [image-extract/android/README.md](image-extract/android/README.md) —— 手机端、支持的容器格式、技术要点
- [image-extract/desktop/README.md](image-extract/desktop/README.md) —— 桌面端完整参数表、实测速度、功能对照
- [image-extract/python-prototype/README.md](image-extract/python-prototype/README.md) —— 原型脚本说明

### 版本与发布

发布编号从 **v1.01** 起、按时间倒序：`v1.01` 永远是当前版本，编号越大版本越早。
每个编号在仓库 `releases/` 里有一份说明文档目录，安装包放在同名 GitHub Release 里。

| 编号 | v1.01 | v1.02 | v1.03 | v1.04 | v1.05 | v1.06 | v1.07 | v1.08 | v1.09 | v1.10 |
|---|---|---|---|---|---|---|---|---|---|---|
| 版本 | v1.15.1 | v1.14 | v1.13 | v1.12 | v1.11 | v1.10 | v1.9.2 | v1.8 | v1.7 | v1.6 |
| 说明 | [目录](releases/v1.01) | [目录](releases/v1.02) | [目录](releases/v1.03) | [目录](releases/v1.04) | [目录](releases/v1.05) | [目录](releases/v1.06) | [目录](releases/v1.07) | [目录](releases/v1.08) | [目录](releases/v1.09) | [目录](releases/v1.10) |
| 安装包 | [Release](https://github.com/aH-git-love/LHM/releases/tag/v1.01) | [Release](https://github.com/aH-git-love/LHM/releases/tag/v1.02) | [Release](https://github.com/aH-git-love/LHM/releases/tag/v1.03) | [Release](https://github.com/aH-git-love/LHM/releases/tag/v1.04) | [Release](https://github.com/aH-git-love/LHM/releases/tag/v1.05) | [Release](https://github.com/aH-git-love/LHM/releases/tag/v1.06) | [Release](https://github.com/aH-git-love/LHM/releases/tag/v1.07) | [Release](https://github.com/aH-git-love/LHM/releases/tag/v1.08) | [Release](https://github.com/aH-git-love/LHM/releases/tag/v1.09) | [Release](https://github.com/aH-git-love/LHM/releases/tag/v1.10) |

完整索引见 [releases/README.md](releases/README.md)。macOS 包已不再提供。

License: MIT，见 [image-extract/android/LICENSE](image-extract/android/LICENSE)。

---

## 隐私

这个仓库里**没有任何个人身份信息**：

- 提交者统一为 `fj-image-extract <fj-image-extract@users.noreply.github.com>`，
  没有真实邮箱
- 全部源码不含本机绝对路径、用户名、家目录
- 历史提交经过重写，OTA 测试用的临时签名 URL 已清除，改由
  `IMGEXTRACT_OTA_URL` 环境变量提供
- APK 签名用调试密钥，口令走 `KS_PASS` 环境变量

自查命令：

```bash
git log --all -p | grep -nE 'gh[pousr]_[A-Za-z0-9]{16,}|AKIA[0-9A-Z]{16}|AWSAccessKeyId=[A-Za-z0-9]'
```
