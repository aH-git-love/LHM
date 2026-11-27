# 版本说明（编号 v1.01 起，按时间倒序）

编号规则：**v1.01 是当前最新版本**，编号越大版本越早；每发一个新版本，整体重新编号，新版本固定占用 v1.01，旧的顺延为 v1.02、v1.03……GitHub Release 的标签与编号一致（`v1.01`、`v1.07`…），都指向各版本原发布提交。

目录里只放**仓库需要的说明文档**（使用说明、README、SHA256SUMS、界面截图）。
二进制安装包不进仓库，统一放在 GitHub Releases 里，说明文档与下方 Releases 条目一一对应。
测试日志、回归记录这类过程文件不放仓库。

| 编号 | 版本 | 日期 | 说明文档 | 安装包 |
|---|---|---|---|---|
| v1.01 | v1.15.1 | 2026-11-21 | [使用说明](v1.01/使用说明.txt) · [桌面版 README](v1.01/README-桌面版.md) · [SHA256SUMS](v1.01/SHA256SUMS.txt) | [Release v1.01](https://github.com/aH-git-love/LHM/releases/tag/v1.01) |
| v1.02 | v1.14 | 2026-11-21 | [使用说明](v1.02/使用说明.txt) · [SHA256SUMS](v1.02/SHA256SUMS.txt) | — |
| v1.03 | v1.13 | 2026-11-21 | [使用说明](v1.03/使用说明.txt) · [SHA256SUMS](v1.03/SHA256SUMS.txt) | — |
| v1.04 | v1.12 | 2026-11-20 | [使用说明](v1.04/使用说明.txt) · [SHA256SUMS](v1.04/SHA256SUMS.txt) | — |
| v1.05 | v1.11 | 2026-11-20 | [使用说明](v1.05/使用说明.txt) · [SHA256SUMS](v1.05/SHA256SUMS.txt) | — |
| v1.06 | v1.10 | 2026-11-20 | [使用说明](v1.06/使用说明.txt) | — |
| v1.07 | v1.9.2 | 2026-10-28 | [使用说明](v1.07/使用说明.txt) | [Release v1.07](https://github.com/aH-git-love/LHM/releases/tag/v1.07) |
| v1.08 | v1.8 | 2026-10-26 | [版本说明](v1.08/版本说明.md) | [Release v1.08](https://github.com/aH-git-love/LHM/releases/tag/v1.08) |
| v1.09 | v1.7 | 2026-10-23 | [版本说明](v1.09/版本说明.md) | [Release v1.09](https://github.com/aH-git-love/LHM/releases/tag/v1.09) |
| v1.10 | v1.6 | 2026-10-23 | [版本说明](v1.10/版本说明.md) | [Release v1.10](https://github.com/aH-git-love/LHM/releases/tag/v1.10) |

## 下载当前版本

macOS 包已不再提供；以下包自带 JRE 17，不用另外装 Java，下载后可用 [SHA256SUMS.txt](v1.01/SHA256SUMS.txt) 校验。

| 平台 | 文件 |
|---|---|
| Windows x64 | `ImgExtract-win64.exe`（双击即用） |
| Windows x64（便携 zip） | `ImgExtract-win64-portable.zip` |
| Linux x64 / aarch64 | `ImgExtract-linux-x64.run` / `ImgExtract-linux-aarch64.run` |
| 任意平台（需 Java 17） | `ImgExtract.jar` |
| Windows + Linux 合集 | `ImgExtract-v1.15-all-platforms.zip` |

## 从源码构建

```bash
cd image-extract/desktop
export JAVA_HOME=<JDK 17>
bash build.sh          # 出 dist/ImgExtract.jar
bash package_all.sh    # 出 Windows / Linux 免安装包到 dist/
```

桌面回归：

```bash
python image-extract/desktop/tools/run_regression.py --gui
SKIP_GEN=1 bash image-extract/android/tools/selftest/run_all.sh
```
