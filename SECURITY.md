# 安全审计与加固记录

审计对象：本仓库全部代码 + 两个发布产物（APK / Windows 免安装包）。
审计口径：这个工具处理的是**外部来的镜像文件**——固件、OTA 包、第三方 zip/7z。
镜像里的条目名、长度字段、压缩流全是不可信输入，本文件按"不可信输入"逐个过。

---

## 一、已修：4 个真问题

### 1. Android 明文 HTTP 被系统拦死（功能级）

**现象**：把 `http://192.168.x.x:8080/super.img` 填进去，直接失败。

**原因**：`app` 模块的 `AndroidManifest.xml` 没有 `usesCleartextTraffic`，
targetSdk 34 下系统默认禁止明文 HTTP。局域网文件服务器基本都是 http，等于废了一半用法。

**修复**：`app/src/main/AndroidManifest.xml` 加 `android:usesCleartextTraffic="true"`。

**注意**：这个开关是**必要**的，因为工具本身就是拿来连局域网 / 自建 HTTP Range 服务的。
想更严可以换成 `networkSecurityConfig` 白名单，但用户填的 IP 是任意的，白名单反而没法用。

---

### 2. 文件选择器选的文件根本打不开（功能级）

**现象**：点「本地文件」→ 系统选择器选一个镜像 → 提示"文件不存在"。

**原因**：`DesktopCore.open()` 只认两种输入：`http(s)://` 和真实文件路径。
系统的 `ACTION_OPEN_DOCUMENT` 返回的是 `content://com.android.externalstorage.documents/...`，
`new File("content://...").isFile()` 恒为 false。

**修复**：新增 `app/src/main/java/com/lhm/app/AndroidDisk.kt`

- `content://` 走 `ContentResolver.openFileDescriptor`
- 拿到的 fd 若是普通文件，用 `FileChannel.read(buf, position)` 做**随机读**，
  不落盘、不占内存，8 GB 镜像照样按需读几 KB
- 只有 fd 不可 seek（管道之类）才退化成复制到 cache，正常文件管理器不会走这条

同时 `takePersistableUriPermission` 拿持久授权，进程重启后还能读。

**验证**：真机（Android 11 模拟器）上
`content://com.lhm.app.fileprovider/internal/evil3.zip` → `kind=zip entries=5`，
走的就是 fd 通道，没有复制。

---

### 3. Zip Slip —— 条目名能写到目标目录外面（安全级，高危）

**现象**：恶意 zip / 7z 里把条目名写成 `../../evil.txt` 或 `..\..\evil.txt`，
解压时能写到输出目录外面。Windows 上反斜杠同样被当路径分隔符，双份风险。

**原因**：`DesktopCore.Entry.baseName()` 只按 `/` 切最后一段：

```java
int i = name.lastIndexOf('/');
return i < 0 ? name : name.substring(i + 1);
```

`a\b\c.txt` 在 Windows 上原样传进 `new File(dir, name)` 就是子目录，
`..` 直接指向父目录。

**修复**：`baseName()` 收口成"落盘安全文件名"，Android / 桌面 / CLI 三端共用这一处：

| 输入条目名 | 修复前的落盘名 | 修复后 |
|---|---|---|
| `../../evil.txt` | `evil.txt`（侥幸安全） | `evil.txt` |
| `..\..\evil.txt` | `..\..\evil.txt` → **逃出目录** | `evil.txt` |
| `..` | `..` → **指向父目录** | `file` |
| `CON` / `NUL` / `COM1` | `CON` → Windows 设备名，行为未定义 | `_CON` |
| 带 `:` `*` `?` `"` `<` `>` `\|` 或控制字符 | 原样（Windows 建不出来） | 剔除 |
| 超过 120 字符 | 原样（多数 FS 报错） | 截断保留扩展名 |

**验证**：造一个含 `../../evil_updir.txt`、`..\..\evil_win.txt`、`..`、`CON`、`ok.txt`
的恶意 zip，桌面版和手机版各跑一遍：

```
桌面: evil_updir.txt / evil_win.txt / file / _CON / ok.txt   全部落在输出目录内
手机: evil_updir.txt / evil_win.txt / file / _CON / ok.txt   同上
逃逸检查: /sdcard 根、/sdcard/Android/data 根  均无 evil_*
```

---

### 4. 畸形 7z 头能让应用 OOM 崩溃（安全级，中危）

**现象**：构造一个头里 `Size` 字段写成 `0xFFFFFFFFFFFFFFFF` 的 7z，
解析时 `new byte[(int) size]` 会拿到负数 → `NegativeArraySizeException`；
写成 `0x7FFFFFFF` → 直接申请 2 GB → 手机必 OOM。

**原因**：`SevenZ.java` 读流信息时直接用头部长度分配，没有任何上限检查。

**修复**：

```java
long size = readUInt64F(buf);
if (size < 0 || size > (16L << 20))
    throw new IOException("7z 头字段长度异常: " + size);
```

7z 的 header 属性字段正常不会超过几百 KB，16 MB 上限足够宽松，
超了就是畸形包，明确报错而不是崩。

---

## 二、已修：1 个潜在越界

### 5. ProtoReader 长度校验存在 int 溢出窗口

**原因**：

```java
if (len < 0 || len > Integer.MAX_VALUE || pos + len > end)
```

`pos + len` 是 int 加法，`len` 接近 `Integer.MAX_VALUE` 时会溢出成负数，
比较结果失真，后面的 `System.arraycopy` 可能越界。

**修复**：

```java
long remain = (long) end - pos;
if (len < 0 || len > remain || len > Integer.MAX_VALUE)
    throw new IOException(...);
```

改成先算宽类型剩余长度再比，不再依赖 `pos + len` 不溢出。

---

## 三、查过、判定可控的项

| 检查项 | 结论 |
|---|---|
| zip / tar / gzip 条目长度 | 分配前都有 `Math.min(..., 1<<16 / 1<<20)` 或流式写出，不会整包进内存 |
| LZMA2 块长度 | 协议本身 16 位，最大 64 KB，结构上不可能爆 |
| `RangeClient.read` 单次长度 | 超过 `Integer.MAX_VALUE` 直接抛异常 |
| 远程无 Range 支持的服务器 | `RemoteDisk` 有重试与降级，不会死循环 |
| HTTP 重定向 / 404 / 403 / 416 | 分别有明确异常文案，不会静默读错数据 |
| 提取落盘 | 走 `FileOutputStream`，文件与目标目录可预测，无临时文件竞态 |
| FileProvider | `exported="false"` + `grantUriPermissions="true"`，只对被分享的文件发一次性读权限 |
| Activity 导出 | 只有 `MainActivity` 导出（launcher 必需），`FsActivity` / `ThemeActivity` 均 `exported="false"` |
| 网络权限 | 只有 `INTERNET`；无存储权限申请（走 SAF + app 私有目录，不需要） |
| 崩溃可恢复性 | 解析/提取都在单线程 Executor，异常统一 catch 后回到 UI，不崩进程 |

---

## 四、剩余风险（有意保留 / 未处理）

1. **无证书钉扎**：用户填任意 HTTPS 直链，钉扎会直接让工具不可用。风险由用户自担。
2. **`usesCleartextTraffic=true` 全局放行明文**：见第 1 条，是这个工具的必要能力。
3. **恶意镜像可造成长时间占用**：超大 sparse / 深目录树会让解析变慢，没有超时中断。
   目前用单线程 + 可随时退出 Activity 兜着，属于体验问题不是安全问题。
4. **`isSymlink` 循环**：erofs 被做过符号链接自指，遍历时已加深度与访问集合保护（见 `FsBrowser`），
   但极端构造的镜像仍可能让单层 `list` 变慢。
5. **手机端暂不支持"整个目录批量导出"**：只能逐文件取，桌面端可以整目录。
   这是功能缺口，不是安全问题。

---

## 五、回归基线

加固后重跑：

```
SELFTEST 8/8 通过
CORETEST 47/47 通过
```

含：ZIP64 七万条目、payload 多 partition、LP super 多 block device、
sparse 坏 chunk 报错、xz/bzip2/lzma 解码、TAR→super→LP 三级嵌套、
RemoteDisk 真实 HTTP Range。

真机（Android 11 模拟器）复核：

```
/data/local/tmp/imgs/ext4.img            -> kind=ext4 entries=0 units=1
/data/local/tmp/imgs/ota_stored.zip      -> kind=zip entries=3，全选提取 3/3，md5 与 Python zipfile 一致
/data/local/tmp/imgs/evil.zip            -> 5 条目全提取，路径穿越全部失效
content://com.lhm.app.fileprovider/...   -> kind=zip entries=5（fd 随机读通道生效）
FsActivity 进 ext4 根目录                -> hello.txt 19 B，提取内容与桌面 --cat 一致
```
