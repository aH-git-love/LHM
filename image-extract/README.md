# image-extract —— 直链镜像分区 / 文件提取

只靠 HTTP Range 请求直链镜像的「分区表」和「目标数据」，**全程不下载整个镜像文件**。
手机端和电脑端共用同一套 20 个解析内核类，纯 Java 手写，零第三方依赖。

```
image-extract/
├── android/           Android 应用（APK）
├── desktop/           Windows 桌面版（Swing GUI + 命令行）
├── python-prototype/  最初的原型（Python），保留做交叉验证
└── ImgExtract.apk     编译好的手机端安装包
```

---

## 一、它能干什么

给一个支持 HTTP Range 的直链（分区镜像 / 固件包 / 刷机包 / 压缩包），不下载完整文件，
直接列出里面有什么，然后只拉你要的那一块。

| 层级 | 支持 |
|---|---|
| 打包格式 | zip / zip64、tar、tar.gz、7z |
| 固件容器 | OTA payload.bin (CrAU)、Android sparse、LP 动态分区 (super.img) |
| 磁盘容器 | VHD（固定/动态）、VHDX（动态） |
| 分区表 | GPT、MBR、EBR 扩展分区 |
| 文件系统 | erofs、ext4、fat32、ntfs（f2fs 仅探测） |
| 压缩流 | Bzip2、LZMA、LZMA2、XZ（含 x86 BCJ filter） |
| 嵌套 | 包里的 payload.bin / super.img 可以直接读，STORED 条目零落盘 |

实测：8.30 GB 的 super.img，列 18 个分区 89 ms；提取 830 MB 的 system_a 用 11.6 秒。

---

## 二、手机端

```bash
cd image-extract/android
gradle assembleDebug --offline
# 产物: app/build/outputs/apk/debug/app-debug.apk
```

直接装的话用 `image-extract/ImgExtract.apk`。

用法：输入直链 → 解析 → 勾选条目 → 提取。支持搜索过滤、多选批量、嵌套容器跳转。

细节见 [android/README.md](android/README.md)。

---

## 三、桌面版

```bash
cd image-extract/desktop
export JAVA_HOME=<JDK 17>
bash build.sh        # 出 dist/ImgExtract.jar
bash package.sh      # 出免安装 exe + 分发包
```

两个页签：

- **条目提取**：列出所有条目，可搜索、可排序、可多选批量导出
- **文件浏览**：选分区 → 挂载文件系统 → 目录树里双击进出、双击导出、整目录导出

命令行也能用：

```bash
java -jar ImgExtract.jar <源> --all --out dir            # 全提
java -jar ImgExtract.jar <源> --get boot                 # 按名字/正则提
java -jar ImgExtract.jar <源> --units                    # 列可浏览单元
java -jar ImgExtract.jar <源> --unit system_a --ls /     # 列目录
java -jar ImgExtract.jar <源> --unit system_a --cat /system/build.prop
java -jar ImgExtract.jar <源> --unit system_a --path /system --tree 2
```

完整参数表、实测速度、与手机端的功能对照见 [desktop/README.md](desktop/README.md)。

---

## 四、Python 原型

`python-prototype/` 是最早的实现，用来交叉验证 Java 版的解析结果。
里面还有造测试镜像（MBR/GPT/FAT32/NTFS/ext4/VHD/VHDX/ISO）的脚本，
以及一套本地 Range 服务器，方便没有公网直链时自测。

```bash
cd image-extract/python-prototype
python make_test_img.py          # 造 MBR + GPT 测试镜像
python test_range_server.py      # 起本地 Range 服务
python direct_img_extract.py --help
```

脚本里的仓库路径统一走 `$REPO_ROOT`，不写死任何机器的绝对路径。

---

## 五、测试

Java 侧有两套纯桌面测试，不依赖 Android 运行时：

```bash
cd image-extract/android
bash tools/selftest/run_all.sh
# SELFTEST: 8/8 通过
# CORETEST: 47/47 通过
```

另有 `tools/erofs-realtest/`，用真机 super.img 跑端到端链路验证。

---

## 六、License

MIT，见 [android/LICENSE](android/LICENSE)。
