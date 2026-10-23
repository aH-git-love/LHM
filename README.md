# LHM

仓库里有两套独立的东西，互不依赖：

| 目录 | 是什么 | 构建 |
|---|---|---|
| `app/` | Material 3 界面（Kotlin，`com.lhm.app`），**已经接入镜像提取** | `gradle assembleDebug` |
| `image-extract/` | 直链镜像提取工具（Java，`com.fj.imgextract`） | 见 [image-extract/README.md](image-extract/README.md) |

---

## app —— 界面 + 已接入的提取功能

底部导航 5 个页签，第 4 个「镜像提取」是真的能用的页面：

| 页签 | 状态 |
|---|---|
| 音频处理 / 视频处理 / 短视频 / 设置 | 纯界面骨架（原有） |
| **镜像提取** | **已接入 `com.fj.imgextract` 的 22 个内核类** |

安全和加固记录见 [SECURITY.md](SECURITY.md)。

镜像提取页能干什么：

- 输入直链 URL，或点「本地文件」用系统文件选择器挑镜像
- 解析后按行列出条目（名称 / 分组 / 大小），复选框多选
- 快捷过滤：`boot`、`.img`、`payload`、`super`、全部
- 全选 / 清空 / 反选 / 提取选中，带进度条
- **可浏览的文件系统**：点单元进分区看目录树，单个文件直接取出来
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

全平台免安装包，自带运行时，不用装 Java：

| 平台 | 文件 | 大小 |
|---|---|---|
| Windows x64 | `ImgExtract-windows-x64.zip` | 30.2 MB |
| Linux x64 | `ImgExtract-linux-x64.tar.gz` | 44.7 MB |
| Linux aarch64 | `ImgExtract-linux-aarch64.tar.gz` | 43.9 MB |
| macOS Intel | `ImgExtract-macos-x64.tar.gz` | 36.0 MB |
| macOS Apple Silicon | `ImgExtract-macos-aarch64.tar.gz` | 40.9 MB |
| 任意平台 | `ImgExtract.jar` | 159 KB（需 Java 17+） |

Linux / macOS：

```bash
tar -xzf ImgExtract-linux-x64.tar.gz
cd ImgExtract-linux-x64          # 解压出来的目录
./ImgExtract super.img --units   # 启动器和 jre/bin/java 已是 755，不用 chmod
```

Windows：解压 zip，跑 `ImgExtract.cmd`。

自己打包五个平台：

```bash
cd image-extract/desktop
export JAVA_HOME=<JDK 17>
bash build.sh          # 出 dist/ImgExtract.jar
bash package_all.sh    # 出五个平台的免安装包
```

打包脚本说明：本机架构复用本地 JDK（Windows 用 `jlink` 精简），其它架构从 Adoptium
拉官方 Temurin JRE 17。tar 用 `mkdist_tar.py` 打，POSIX 权限位才会正确——
Windows 的 `chmod` 写不进 tar，这是踩过的坑。

图形界面两个页签：**条目提取**（搜索 / 排序 / 多选批量）和 **文件浏览**（进分区看目录树，
双击进出、双击导出）。命令行：

```bash
ImgExtract.exe <源> --all --out dir            # 提取全部条目
ImgExtract.exe <源> --get <名字或正则>         # 提取匹配条目
ImgExtract.exe <源> --units                    # 列可浏览单元（分区 / LP / VHD）
ImgExtract.exe <源> --unit system_a --ls /     # 列分区内目录
ImgExtract.exe <源> --unit system_a --cat /system/build.prop
ImgExtract.exe <源> --unit system_a --path /system --tree 2
```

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

License: MIT，见 [image-extract/android/LICENSE](image-extract/android/LICENSE)。
