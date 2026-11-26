# 版本说明（按时间倒序编号）

编号规则：**01 为当前最新版本**，数字越大越早；每新增一个版本，重新编号并把新版本放到 01。

目录里只放**仓库需要的说明文档**（使用说明、README、SHA256SUMS、界面截图）。
二进制安装包不进仓库，统一放在 GitHub Releases 里，说明文档与下方 Releases 条目一一对应。
测试日志、回归记录这类过程文件不放仓库。

| 编号 | 版本 | 日期 | 说明文档 | 安装包 |
|---|---|---|---|---|
| 01 | v1.15.1 | 2026-11-21 | [使用说明](01-v1.15.1/使用说明.txt) · [桌面版 README](01-v1.15.1/README-桌面版.md) · [SHA256SUMS](01-v1.15.1/SHA256SUMS.txt) | [Release v1.15.1](https://github.com/aH-git-love/LHM/releases/tag/v1.15.1) |
| 02 | v1.14 | 2026-11-21 | [使用说明](02-v1.14/使用说明.txt) · [SHA256SUMS](02-v1.14/SHA256SUMS.txt) | — |
| 03 | v1.13 | 2026-11-21 | [使用说明](03-v1.13/使用说明.txt) · [SHA256SUMS](03-v1.13/SHA256SUMS.txt) | — |
| 04 | v1.12 | 2026-11-20 | [使用说明](04-v1.12/使用说明.txt) · [SHA256SUMS](04-v1.12/SHA256SUMS.txt) | — |
| 05 | v1.11 | 2026-11-20 | [使用说明](05-v1.11/使用说明.txt) · [SHA256SUMS](05-v1.11/SHA256SUMS.txt) | — |
| 06 | v1.10 | 2026-11-20 | [使用说明](06-v1.10/使用说明.txt) | — |
| 07 | v1.9.2 | 2026-10-28 | [使用说明](07-v1.9.2/使用说明.txt) | [Release v1.9](https://github.com/aH-git-love/LHM/releases/tag/v1.9) |

## 下载当前版本

| 平台 | 文件 |
|---|---|
| Windows x64 | `ImgExtract-win64.exe`（双击即用） |
| Windows x64（便携 zip） | `ImgExtract-win64-portable.zip` |
| Linux x64 / aarch64 | `ImgExtract-linux-x64.run` / `ImgExtract-linux-aarch64.run` |
| macOS Intel / Apple Silicon | `ImgExtract-macos-x64.zip` / `ImgExtract-macos-aarch64.zip` |
| 任意平台（需 Java 17） | `ImgExtract.jar` |
| 全平台合集 | `ImgExtract-v1.15-all-platforms.zip` |

全部自带 JRE 17，不用另外装 Java。下载后可用 [SHA256SUMS.txt](01-v1.15.1/SHA256SUMS.txt) 校验。

## 从源码构建

```bash
cd image-extract/desktop
export JAVA_HOME=<JDK 17>
bash build.sh          # 出 dist/ImgExtract.jar
bash package_all.sh    # 出各平台免安装包到 dist/
```

桌面回归：

```bash
python image-extract/desktop/tools/run_regression.py --gui
SKIP_GEN=1 bash image-extract/android/tools/selftest/run_all.sh
```
