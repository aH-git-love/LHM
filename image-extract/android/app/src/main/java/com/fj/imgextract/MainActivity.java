package com.fj.imgextract;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.List;

/**
 * 主界面: 输入直链 -> 后台线程解析分区 -> 选分区提取 / 选文件路径提取。
 * 纯 Java, 零第三方依赖。
 */
public class MainActivity extends Activity {

    private EditText urlInput;
    private TextView logView;
    private Button listBtn, clearBtn;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private RangeClient.Disk disk;      // 检测容器后包装的结果
    private List<PartitionTable.Part> parts;
    private String containerNote = "";
    private SevenZ sevenZ;              // 7z 直链解析结果
    private final List<SevenZ.FEntry> szFiles = new java.util.ArrayList<>();
    private OtaPayload ota;             // OTA payload 解析结果
    private final List<OtaPayload.Partition> otaParts = new java.util.ArrayList<>();
    private ZipArchive zip;             // ZIP 归档解析结果
    private final List<ZipArchive.ZEntry> zipFiles = new java.util.ArrayList<>();
    private TarGz tar;                  // TAR / TGZ 容器
    private final List<TarGz.Entry> tarFiles = new java.util.ArrayList<>();
    private LpMetadata lp;              // super 动态分区表
    private final List<LpMetadata.DynamicPartition> lpParts = new java.util.ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(12);
        root.setPadding(pad, pad, pad, pad);

        urlInput = new EditText(this);
        urlInput.setSingleLine(true);
        urlInput.setHint("https://example.com/disk.img    直链(需支持 Range)");
        urlInput.setTextSize(14);
        root.addView(urlInput, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        listBtn = new Button(this);
        listBtn.setText("解析直链");
        clearBtn = new Button(this);
        clearBtn.setText("清空日志");
        btns.addView(listBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        btns.addView(clearBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(btns, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        logView = new TextView(this);
        logView.setTextSize(13);
        logView.setTypeface(android.graphics.Typeface.MONOSPACE);
        logView.setTextIsSelectable(true);
        ScrollView sv = new ScrollView(this);
        sv.addView(logView);
        root.addView(sv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT, 1f));

        setContentView(root);

        listBtn.setOnClickListener(v -> run("解析", () -> doList()));
        clearBtn.setOnClickListener(v -> logView.setText(""));
    }

    private int dp(int v) { return (int) (getResources().getDisplayMetrics().density * v); }

    private void log(final String s) {
        ui.post(() -> {
            String cur = logView.getText().toString();
            logView.setText(cur.isEmpty() ? s : cur + "\n" + s);
        });
    }

    /** 可抛异常的 Runnable。 */
    private interface ThrowingRunnable { void run() throws Exception; }

    private void run(final String tag, final ThrowingRunnable task) {
        listBtn.setEnabled(false);
        log("===== " + tag + " =====");
        new Thread(() -> {
            try {
                task.run();
            } catch (Exception e) {
                java.io.StringWriter sw = new java.io.StringWriter();
                e.printStackTrace(new java.io.PrintWriter(sw));
                log("错误: " + e.getMessage());
                log(sw.toString());
            } finally {
                ui.post(() -> listBtn.setEnabled(true));
            }
        }).start();
    }

    /** LP geometry magic 在 4096 (真机) 或 0 (部分打包工具); 1MB 内按 4096 步进扫一遍。 */
    private boolean isLpImage(RangeClient.Disk d) throws Exception {
        for (long off = 0; off < (1L << 20); off += 4096) {
            if (off > d.size() - 4) break;
            byte[] b = d.read(off, 4);
            if (b.length < 4) break;
            if (le32(b, 0) == 0x616C4467L) return true;
        }
        return false;
    }

    /** erofs 超块 magic 在 +1024 偏移。 */
    private boolean isErofsImage(RangeClient.Disk d) throws Exception {
        if (d.size() < 1028) return false;
        byte[] b = d.read(1024, 4);
        return b.length == 4 && le32(b, 0) == 0xE0F5E1E2L;
    }

    /** 解析直链: 探测 Range -> 容器检测 -> 分区表 -> 文件系统。 */
    private void doList() throws Exception {
        final String url = urlInput.getText().toString().trim();
        if (TextUtils.isEmpty(url)) { log("先填直链 URL"); return; }
        RangeClient.RemoteDisk rd = new RangeClient.RemoteDisk(url);
        log("文件大小: " + RangeClient.humanSize(rd.size()));
        log("Range 支持: " + (rd.rangeOk() ? "是" : "否(拒绝全量下载)"));
        disk = rd;
        containerNote = "";
        // 7z 签名检测 (37 7A BC AF 27 1C)
        try {
            byte[] magic = rd.read(0, 6);
            if (magic.length == 6 && magic[0] == 0x37 && magic[1] == 0x7a
                    && magic[2] == (byte) 0xbc && magic[3] == (byte) 0xaf
                    && magic[4] == 0x27 && magic[5] == 0x1c) {
                log("检测到 7z 归档, 解析清单...");
                sevenZ = new SevenZ(rd);
                szFiles.clear();
                szFiles.addAll(sevenZ.getFiles());
                int nonEmpty = 0;
                for (SevenZ.FEntry fe : szFiles) if (!fe.emptystream) nonEmpty++;
                log("7z 文件数: " + szFiles.size() + " (非空 " + nonEmpty + ")");
                for (int i = 0; i < szFiles.size(); i++) {
                    SevenZ.FEntry fe = szFiles.get(i);
                    if (fe.emptystream) {
                        log("  [" + i + "] " + fe.name + "  [目录]");
                    } else {
                        String crc = fe.crcDefined ? String.format("%08x", fe.crc) : "?";
                        log("  [" + i + "] " + fe.name + "  " + RangeClient.humanSize(fe.size) + "  crc=" + crc);
                    }
                }
                showSevenZFiles();
                return;
            }
            // OTA payload 签名 (CrAU)
            if (magic.length == 6 && magic[0] == 'C' && magic[1] == 'r' && magic[2] == 'A' && magic[3] == 'U') {
                log("检测到 OTA payload (CrAU), 解析 manifest...");
                ota = new OtaPayload(rd);
                otaParts.clear();
                otaParts.addAll(ota.partitions);
                log("block_size=" + ota.blockSize + " blobs=" + RangeClient.humanSize(rd.size() - ota.blobsStart)
                        + " 分区数: " + otaParts.size());
                for (int i = 0; i < otaParts.size(); i++) {
                    OtaPayload.Partition pt = otaParts.get(i);
                    log("  [" + i + "] " + pt.name + "  " + RangeClient.humanSize(pt.size)
                            + "  操作 " + pt.ops.size() + " 个");
                }
                showOtaParts();
                return;
            }
            // ZIP 签名 (PK\x03\x04 / PK\x05\x06)
            if (magic.length == 6 && magic[0] == 'P' && magic[1] == 'K'
                    && (magic[2] == 0x03 || magic[2] == 0x05 || magic[2] == 0x07)) {
                log("检测到 ZIP 归档, 解析清单...");
                zip = new ZipArchive(rd);
                zipFiles.clear();
                zipFiles.addAll(zip.getEntries());
                log("ZIP 文件数: " + zipFiles.size());
                long total = 0;
                int shown = 0;
                for (ZipArchive.ZEntry ze : zipFiles) {
                    String crc = String.format("%08x", ze.crc);
                    log("  [" + shown + "] " + ze.name + "  " + RangeClient.humanSize(ze.size) + "  crc=" + crc);
                    total += ze.size;
                    shown++;
                    if (shown >= 400) { log("  ... 其余 " + (zipFiles.size() - shown) + " 项省略"); break; }
                }
                log("ZIP 总内容: " + RangeClient.humanSize(total));
                showZipFiles();
                return;
            }
        } catch (Exception e) {
            log("归档检测失败: " + e.getMessage());
            return;
        }
        // ---- TAR / TGZ 容器 ----
        try {
            byte[] m2 = rd.read(0, 6);
            boolean isGzip = m2.length >= 2 && (m2[0] & 0xFF) == 0x1F && (m2[1] & 0xFF) == 0x8B;
            boolean isTar = false;
            if (!isGzip) {
                byte[] t = rd.read(257, 8);   // ustar magic @ 257
                isTar = t.length >= 5 && new String(t, 0, 5).equals("ustar");
                if (!isTar) {
                    byte[] t2 = rd.read(0, 4);
                    isTar = t2.length >= 4 && new String(t2).equals("././");
                }
            }
            if (isGzip || isTar) {
                log("检测到 " + (isGzip ? "gzip(TAR.GZ/TGZ)" : "TAR") + " 容器, 扫描条目...");
                tar = new TarGz(rd, isGzip);
                tarFiles.clear();
                tarFiles.addAll(tar.entries());
                log("TAR 条目数: " + tarFiles.size());
                for (int i = 0; i < tarFiles.size(); i++) {
                    TarGz.Entry te = tarFiles.get(i);
                    log("  [" + i + "] " + te.name + (te.dir ? "  [目录]"
                            : "  " + RangeClient.humanSize(te.size)));
                }
                showTarFiles();
                return;
            }
        } catch (Exception e) {
            log("TAR 检测失败: " + e.getMessage());
        }
        // ---- Android Sparse 镜像 / LP 动态分区 / 裸 erofs ----
        try {
            byte[] m3 = rd.read(0, 8);
            if (m3.length >= 4 && le32(m3, 0) == 0xED26FF3AL) {
                log("检测到 Android Sparse 镜像, 解包为逻辑视图...");
                SparseImage sp = new SparseImage(rd);
                log("逻辑大小: " + RangeClient.humanSize(sp.size()));
                disk = sp;
                // 真机 LP geometry 在逻辑偏移 4096 (0..4096 为保留区), 兼容 0 偏移
                if (isLpImage(sp)) {
                    log("Sparse 内为 LP 动态分区表 (super 分区)...");
                    lp = new LpMetadata(sp, 0);
                    lpParts.clear();
                    lpParts.addAll(lp.partitions);
                    log("动态分区数: " + lpParts.size());
                    for (int i = 0; i < lpParts.size(); i++) {
                        LpMetadata.DynamicPartition dp = lpParts.get(i);
                        log("  [" + i + "] " + dp.name + "  " + RangeClient.humanSize(dp.size)
                                + "  " + dp.fsType + extentNote(dp));
                    }
                    showLpParts();
                    return;
                }
                byte[] m4 = sp.read(1024, 4);
                if (m4.length >= 4 && le32(m4, 0) == 0xE0F5E1E2L) {
                    log("Sparse 内为裸 EROFS 镜像, 直接浏览...");
                    browseErofs(sp, 0, "sparse-erofs");
                    return;
                }
                log("Sparse 已解包, 继续分区表/文件系统探测...");
            } else if (isLpImage(rd)) {
                log("检测到 LP 动态分区表 (super 分区)...");
                lp = new LpMetadata(rd, 0);
                lpParts.clear();
                lpParts.addAll(lp.partitions);
                log("动态分区数: " + lpParts.size());
                for (int i = 0; i < lpParts.size(); i++) {
                    LpMetadata.DynamicPartition dp = lpParts.get(i);
                    log("  [" + i + "] " + dp.name + "  " + RangeClient.humanSize(dp.size)
                            + "  " + dp.fsType + extentNote(dp));
                }
                showLpParts();
                return;
            } else if (isErofsImage(rd)) {
                log("检测到裸 EROFS 镜像, 直接浏览...");
                browseErofs(rd, 0, "erofs");
                return;
            }
        } catch (Exception e) {
            log("Sparse/LP 检测失败: " + e.getMessage());
        }
        // 容器检测
        try {
            Container.VhdView vhd = Container.VhdView.detect(rd);
            if (vhd != null) {
                containerNote = "VHD 容器: " + (vhd.type() == 2 ? "Fixed" : "Dynamic")
                        + ", 逻辑大小 " + RangeClient.humanSize(vhd.size());
                log("检测到 " + containerNote);
                disk = vhd;
            }
        } catch (Exception ignored) {}
        if (containerNote.isEmpty()) {
            try {
                Container.VhdxView vhdx = Container.VhdxView.detect(rd);
                if (vhdx != null) {
                    containerNote = "VHDX 容器: 动态, 逻辑大小 " + RangeClient.humanSize(vhdx.size());
                    log("检测到 " + containerNote);
                    disk = vhdx;
                }
            } catch (Exception ignored) {}
        }
        // 分区表
        PartitionTable.Result res = PartitionTable.parse(disk);
        if (res == null) { log("未识别分区表(MBR/GPT)"); return; }
        parts = res.parts;
        log("分区表: " + res.kind + " (" + parts.size() + " 个分区)");
        if (!res.gptCrcNote.isEmpty()) log(res.gptCrcNote);
        for (int i = 0; i < parts.size(); i++) {
            PartitionTable.Part p = parts.get(i);
            String nm = p.gptName.isEmpty() ? p.typeName() : p.gptName;
            log(String.format("[%d] %-12s LBA %d  %s  [%s]",
                    i, nm, p.startLba, p.sizeHuman(), p.fsType));
        }
        showPartitionActions();
    }

    /** 7z 文件选择面板: 点选目标文件按需提取。 */
    private void showSevenZFiles() {
        if (szFiles == null || szFiles.isEmpty()) return;
        ItemPicker p = new ItemPicker(this, "7z 内文件 (可多选批量提取)");
        for (int i = 0; i < szFiles.size(); i++) {
            SevenZ.FEntry fe = szFiles.get(i);
            if (fe.emptystream) continue;
            p.add(new ItemPicker.Item(i, "[" + i + "] " + fe.name, "7z", fe.size, false));
        }
        ui.post(() -> p.show(list -> {
            if (list.isEmpty()) { toast("没有选中任何文件"); return; }
            run("提取 7z (" + list.size() + " 项)", () -> extractSevenZBatch(list));
        }));
    }

    /** 批量提取 7z 文件。 */
    private void extractSevenZBatch(List<Integer> idxs) throws Exception {
        File dir = new File(getFilesDir(), "extract/7z_" + System.currentTimeMillis());
        dir.mkdirs();
        log("批量输出目录: " + dir.getAbsolutePath());
        int ok = 0, bad = 0;
        for (int idx : idxs) {
            if (idx < 0 || idx >= szFiles.size()) continue;
            SevenZ.FEntry fe = szFiles.get(idx);
            File out = new File(dir, safeName(fe.name, "7zfile" + idx));
            try (FileOutputStream fos = new FileOutputStream(out)) {
                sevenZ.extractFile(idx, fos);
            }
            log("  ✓ " + out.getName() + "  " + RangeClient.humanSize(out.length()));
            ok++;
        }
        log("批量完成: " + ok + " 成功, " + bad + " 失败");
        shareFile(dir);
    }

    // ================= 嵌套容器: ZIP/TAR 内直接解析 payload / super =================

    private String baseName(String path) {
        int i = path.lastIndexOf('/');
        return i < 0 ? path : path.substring(i + 1);
    }

    private String safeName(String path, String fallback) {
        String base = baseName(path);
        base = base.replaceAll("[^A-Za-z0-9._-]", "_");
        return base.isEmpty() ? fallback : base;
    }

    /** ZIP 条目当独立镜像: STORED 直接切片 (零落盘), DEFLATE 才解压到缓存。 */
    private RangeClient.Disk entryDiskFromZip(int idx) throws Exception {
        ZipArchive.ZEntry ze = zipFiles.get(idx);
        long dataOff = zip.dataOffset(idx);
        if (zip.isStored(idx)) {
            log("  条目为 STORED, 直接切片读取 (不落盘)");
            return new SliceDisk(disk, dataOff, ze.size);
        }
        log("  条目为 DEFLATE, 解压到缓存 (" + RangeClient.humanSize(ze.size) + ") ...");
        File cache = new File(getCacheDir(), "nested_" + baseName(ze.name));
        try (FileOutputStream fos = new FileOutputStream(cache)) {
            zip.extract(idx, fos);
        }
        log("  缓存: " + cache.getAbsolutePath());
        return new RangeClient.FileDisk(cache.getPath());
    }

    /** TAR 条目当独立镜像: 非 gzip 切片, gzip 解压落盘。 */
    private RangeClient.Disk entryDiskFromTar(int idx) throws Exception {
        TarGz.Entry te = tarFiles.get(idx);
        if (!tar.isGzip()) {
            log("  tar 未压缩, 直接切片读取 (不落盘)");
            return new SliceDisk(disk, te.dataOff, te.size);
        }
        log("  gzip 无法随机 seek, 解压条目到缓存 (" + RangeClient.humanSize(te.size) + ") ...");
        File cache = new File(getCacheDir(), "nested_" + baseName(te.name));
        tar.extractToFile(te, cache);
        log("  缓存: " + cache.getAbsolutePath() + "  " + RangeClient.humanSize(cache.length()));
        return new RangeClient.FileDisk(cache.getPath());
    }

    /** 直接解析 payload 内分区 (boot / init_boot / vendor_boot ...)。 */
    private void openPayload(final RangeClient.Disk d, final String label) throws Exception {
        log("解析 " + label + " 内 OTA 分区 ...");
        final OtaPayload p = new OtaPayload(d);
        ota = p;
        otaParts.clear();
        otaParts.addAll(p.partitions);
        log("block_size=" + p.blockSize + " 分区数: " + otaParts.size());
        for (int i = 0; i < otaParts.size(); i++) {
            OtaPayload.Partition pt = otaParts.get(i);
            log("  [" + i + "] " + pt.name + "  " + RangeClient.humanSize(pt.size)
                    + "  " + pt.ops.size() + " ops");
        }
        ui.post(this::showOtaParts);
    }

    /** super 镜像 (可能 sparse 包裹) -> LP 分区列表 / 裸 erofs 浏览。 */
    private void openSuper(final RangeClient.Disk d, final String label) throws Exception {
        RangeClient.Disk view = d;
        byte[] h = d.read(0, 4);
        if (h.length == 4 && le32(h, 0) == 0xED26FF3AL) {
            log(label + " 是 sparse 镜像, 解包逻辑视图 ...");
            SparseImage sp = new SparseImage(d);
            view = sp;
            log("  逻辑大小 " + RangeClient.humanSize(sp.size()));
        }
        if (isLpImage(view)) {
            lp = new LpMetadata(view, 0);
            lpParts.clear();
            lpParts.addAll(lp.partitions);
            log("动态分区数: " + lpParts.size());
            for (int i = 0; i < lpParts.size(); i++) {
                LpMetadata.DynamicPartition dp = lpParts.get(i);
                log("  [" + i + "] " + dp.name + "  " + RangeClient.humanSize(dp.size)
                        + "  " + dp.fsType + extentNote(dp));
            }
            disk = view;
            ui.post(this::showLpParts);
            return;
        }
        if (isErofsImage(view)) {
            browseErofs(view, 0, label);
            return;
        }
        throw new Exception(label + " 既不是 LP super 也不是 erofs");
    }

    /** 提取完成后自动接续: 容器套容器也能一路点下去。 */
    private void autoContinue(File f) throws Exception {
        if (f == null || !f.isFile() || f.length() < 1024) return;
        RangeClient.FileDisk fd = new RangeClient.FileDisk(f.getPath());
        byte[] m = fd.read(0, 6);
        if (m.length >= 4 && m[0] == 'C' && m[1] == 'r' && m[2] == 'A' && m[3] == 'U') {
            log("接续: " + f.getName() + " 是 OTA payload, 继续列分区");
            openPayload(fd, f.getName());
            return;
        }
        if (m.length >= 4 && le32(m, 0) == 0xED26FF3AL) {
            log("接续: " + f.getName() + " 是 sparse 镜像, 继续解析");
            openSuper(fd, f.getName());
            return;
        }
        if (isLpImage(fd)) {
            log("接续: " + f.getName() + " 含 LP 分区表, 继续解析");
            openSuper(fd, f.getName());
            return;
        }
        if (isErofsImage(fd)) {
            log("接续: " + f.getName() + " 是 erofs, 直接浏览");
            browseErofs(fd, 0, f.getName());
            return;
        }
        if (m.length >= 4 && m[0] == 'P' && m[1] == 'K' && m[2] == 0x03) {
            log("接续: " + f.getName() + " 是 ZIP, 继续列清单");
            disk = fd;
            zip = new ZipArchive(fd);
            zipFiles.clear();
            zipFiles.addAll(zip.getEntries());
            log("ZIP 文件数: " + zipFiles.size());
            ui.post(this::showZipFiles);
            return;
        }
        if (m.length >= 2 && (m[0] & 0xFF) == 0x1F && (m[1] & 0xFF) == 0x8B) {
            log("接续: " + f.getName() + " 是 gzip, 继续列 tar 清单");
            disk = fd;
            tar = new TarGz(fd, true);
            tarFiles.clear();
            tarFiles.addAll(tar.entries());
            log("TAR 条目数: " + tarFiles.size());
            ui.post(this::showTarFiles);
        }
    }

    /** 分区 extent 摘要。 */
    private String extentNote(LpMetadata.DynamicPartition dp) {
        if (dp.extentStart.length == 0) return "  [空]";
        if (dp.isLinear()) return "";
        int zero = 0;
        for (long st : dp.extentStart) if (st < 0) zero++;
        return "  [" + dp.extentStart.length + " extent" + (zero > 0 ? ", " + zero + " ZERO" : "") + "]";
    }

    private int findZipEntry(String suffix) {
        for (int i = 0; i < zipFiles.size(); i++)
            if (zipFiles.get(i).name.endsWith(suffix)) return i;
        return -1;
    }

    private int findTarEntry(String suffix) {
        for (int i = 0; i < tarFiles.size(); i++) {
            TarGz.Entry e = tarFiles.get(i);
            if (!e.dir && e.name.endsWith(suffix)) return i;
        }
        return -1;
    }

    private void showOtaParts() {
        if (otaParts == null || otaParts.isEmpty()) return;
        ItemPicker p = new ItemPicker(this, "OTA 分区 (可多选批量提取)");
        for (int i = 0; i < otaParts.size(); i++) {
            OtaPayload.Partition pt = otaParts.get(i);
            p.add(new ItemPicker.Item(i, "[" + i + "] " + pt.name, "ota", pt.size, false));
        }
        ui.post(() -> p.show(list -> {
            if (list.isEmpty()) { toast("没有选中任何分区"); return; }
            run("提取 OTA (" + list.size() + " 项)", () -> extractOtaBatch(list));
        }));
    }

    /** 批量提取 OTA 分区。 */
    private void extractOtaBatch(List<Integer> idxs) throws Exception {
        File dir = new File(getFilesDir(), "extract/ota_" + System.currentTimeMillis());
        dir.mkdirs();
        log("批量输出目录: " + dir.getAbsolutePath());
        int ok = 0, bad = 0;
        for (int idx : idxs) {
            OtaPayload.Partition pt = otaParts.get(idx);
            File out = new File(dir, safeName(pt.name, "part" + idx) + ".img");
            log("提取 " + pt.name + "  " + RangeClient.humanSize(pt.size) + " ...");
            try (FileOutputStream fos = new FileOutputStream(out)) {
                ota.extractPartition(pt.name, fos);
            }
            boolean lenOk = out.length() == pt.size;
            log((lenOk ? "  ✓ " : "  ✗ 长度 " + out.length() + "/" + pt.size + " ") + out.getName());
            if (lenOk) ok++; else bad++;
        }
        log("批量完成: " + ok + " 成功, " + bad + " 失败");
        shareFile(dir);
    }

    private void extractOtaPart(final int idx) throws Exception {
        OtaPayload.Partition pt = otaParts.get(idx);
        String base = pt.name.replaceAll("[^A-Za-z0-9._-]", "_");
        if (base.isEmpty()) base = "ota_part" + idx + ".img";
        log("开始提取 OTA 分区 " + pt.name + "  (" + RangeClient.humanSize(pt.size) + ") ...");
        File out = new File(getFilesDir(), "extract/" + base);
        out.getParentFile().mkdirs();
        try (FileOutputStream fos = new FileOutputStream(out)) {
            ota.extractPartition(pt.name, fos);
        }
        log("完成: " + out.getAbsolutePath() + "  (" + RangeClient.humanSize(out.length()) + ")");
        shareFile(out);
    }

    /** ZIP 文件选择面板: 点选文件按需提取。 */
    private void showZipFiles() {
        if (zipFiles == null || zipFiles.isEmpty()) return;
        final int payloadIdx = findZipEntry("payload.bin");
        final int superIdx = findZipEntry("super.img");
        ItemPicker p = new ItemPicker(this, "ZIP 内文件 (可多选批量提取)");
        if (payloadIdx >= 0) p.add(new ItemPicker.Item(-1,
                "★ payload.bin 内分区 (" + RangeClient.humanSize(zipFiles.get(payloadIdx).size) + ")", "payload", 0, false));
        if (superIdx >= 0) p.add(new ItemPicker.Item(-2,
                "★ super.img 内动态分区 (" + RangeClient.humanSize(zipFiles.get(superIdx).size) + ")", "super", 0, false));
        for (int i = 0; i < zipFiles.size(); i++) {
            ZipArchive.ZEntry ze = zipFiles.get(i);
            p.add(new ItemPicker.Item(i, "[" + i + "] " + ze.name, "zip", ze.size, ze.name.endsWith("/")));
        }
        ui.post(() -> p.show(list -> {
            if (list.isEmpty()) { toast("没有选中任何条目"); return; }
            run("提取 ZIP (" + list.size() + " 项)", () -> {
                if (list.size() == 1 && list.get(0) >= 0) { extractZipFile(list.get(0)); return; }
                extractZipBatch(list);
            });
        }));
    }

    /** 批量提取 ZIP 内条目 -> extract/batch_<ts>/ , 逐条 CRC 校验。 */
    private void extractZipBatch(List<Integer> idxs) throws Exception {
        File dir = new File(getFilesDir(), "extract/batch_" + System.currentTimeMillis());
        dir.mkdirs();
        log("批量输出目录: " + dir.getAbsolutePath());
        int ok = 0, bad = 0;
        for (int idx : idxs) {
            ZipArchive.ZEntry ze = zipFiles.get(idx);
            String name = safeName(ze.name, "zipfile" + idx);
            File out = new File(dir, name);
            try {
                try (FileOutputStream fos = new FileOutputStream(out)) {
                    zip.extract(idx, fos);
                }
                boolean crcOk = crcMatches(out, ze.crc);
                log((crcOk ? "  ✓ " : "  ✗ CRC 不符 ") + name + "  " + RangeClient.humanSize(out.length()));
                if (crcOk) ok++; else bad++;
            } catch (Exception e) {
                bad++;
                log("  ✗ " + name + ": " + e.getMessage());
            }
        }
        log("批量完成: " + ok + " 成功, " + bad + " 失败");
        shareFile(dir);
    }

    private boolean crcMatches(File f, long expect) throws Exception {
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = fis.read(buf)) > 0) crc.update(buf, 0, n);
        }
        return String.format("%08x", crc.getValue()).equals(String.format("%08x", expect));
    }

    private void extractZipFile(final int idx) throws Exception {
        ZipArchive.ZEntry ze = zipFiles.get(idx);
        String base = ze.name.substring(ze.name.lastIndexOf('/') + 1);
        base = base.replaceAll("[^A-Za-z0-9._-]", "_");
        if (base.isEmpty()) base = "zipfile" + idx + ".bin";
        log("开始提取 [" + idx + "] " + ze.name + "  (" + RangeClient.humanSize(ze.size) + ") ...");
        File out = new File(getFilesDir(), "extract/" + base);
        out.getParentFile().mkdirs();
        try (FileOutputStream fos = new FileOutputStream(out)) {
            zip.extract(idx, fos);
        }
        log("完成: " + out.getAbsolutePath());
        autoContinue(out);
        // CRC 校验
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        try (FileInputStream fis = new FileInputStream(out)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = fis.read(buf)) > 0) crc.update(buf, 0, n);
        }
        String hex = String.format("%08x", crc.getValue());
        log("CRC: " + hex + (hex.equals(String.format("%08x", ze.crc)) ? "  ✓ 匹配" : "  ✗ 不匹配(期望 "
                + String.format("%08x", ze.crc) + ")"));
        shareFile(out);
    }

    /** 弹出分区操作面板: 提取分区 / 提取分区内文件。 */
    private void showPartitionActions() {
        if (parts == null || parts.isEmpty()) return;
        String[] labels = new String[parts.size()];
        for (int i = 0; i < parts.size(); i++) {
            PartitionTable.Part p = parts.get(i);
            labels[i] = String.format("[%d] %s  %s  %s", i, p.typeName(), p.sizeHuman(), p.fsType);
        }
        ui.post(() -> new AlertDialog.Builder(this)
                .setTitle("选择分区")
                .setItems(labels, (d, which) -> showPartTools(which))
                .show());
    }

    private void showPartTools(final int idx) {
        final PartitionTable.Part p = parts.get(idx);
        final String[] tools;
        if ("FAT32".equals(p.fsType)) tools = new String[]{"提取分区", "按路径提取文件(FAT32)"};
        else if ("NTFS".equals(p.fsType)) tools = new String[]{"提取分区", "按路径提取文件(NTFS)"};
        else if (p.fsType.startsWith("ext")) tools = new String[]{"提取分区", "按路径提取文件(ext4)"};
        else if ("erofs".equals(p.fsType) || "EROFS".equalsIgnoreCase(p.fsType)) tools = new String[]{"提取分区", "按路径提取文件(erofs)"};
        else tools = new String[]{"提取分区"};
        ui.post(() -> new AlertDialog.Builder(this)
                .setTitle("分区 " + idx + " (" + p.typeName() + ")")
                .setItems(tools, (d, which) -> {
                    if (which == 0) {
                        String name = "part" + idx + "_" + p.typeName().replace('/', '-') + ".img";
                        run("提取分区", () -> extractPartition(p, name));
                    } else {
                        promptFilePath(idx, p);
                    }
                })
                .show());
    }

    private void promptFilePath(final int idx, final PartitionTable.Part p) {
        final EditText et = new EditText(this);
        et.setHint("/etc/passwd   (/开头, 分区内路径)");
        et.setSingleLine(true);
        ui.post(() -> new AlertDialog.Builder(this)
                .setTitle("输入分区内文件路径")
                .setView(et)
                .setPositiveButton("下载", (d, w) -> {
                    String path = et.getText().toString().trim();
                    if (path.isEmpty()) { toast("路径不能为空"); return; }
                    String name = "file" + idx + "_" + basename(path);
                    run("提取文件", () -> extractFile(idx, p, path, name));
                })
                .setNegativeButton("取消", null)
                .show());
    }

    private void extractPartition(PartitionTable.Part p, String name) throws Exception {
        log("开始提取分区 " + p.idx + " (" + p.sizeHuman() + ") ...");
        long total = p.size();
        File out = new File(getFilesDir(), "extract/" + name);
        out.getParentFile().mkdirs();
        long done = 0;
        int buf = 8 * 1024 * 1024;
        try (FileOutputStream fos = new FileOutputStream(out)) {
            while (done < total) {
                int n = (int) Math.min(buf, total - done);
                byte[] chunk = disk.read(p.startByte() + done, n);
                if (chunk.length == 0) throw new Exception("读取提前结束 @ " + done);
                fos.write(chunk);
                done += chunk.length;
                if (done % (buf * 4) == 0) {
                    final long d2 = done;
                    log("  " + RangeClient.humanSize(d2) + " / " + RangeClient.humanSize(total));
                }
            }
        }
        log("完成: " + out.getAbsolutePath());
        shareFile(out);
    }

    // ================= TAR 容器 =================

    private void showTarFiles() {
        if (tarFiles.isEmpty()) return;
        final int payloadIdx = findTarEntry("payload.bin");
        final int superIdx = findTarEntry("super.img");
        ItemPicker p = new ItemPicker(this, "TAR/TGZ 内文件 (可多选批量提取)");
        if (payloadIdx >= 0) p.add(new ItemPicker.Item(-1,
                "★ payload.bin 内分区 (" + RangeClient.humanSize(tarFiles.get(payloadIdx).size) + ")", "payload", 0, false));
        if (superIdx >= 0) p.add(new ItemPicker.Item(-2,
                "★ super.img 内动态分区 (" + RangeClient.humanSize(tarFiles.get(superIdx).size) + ")", "super", 0, false));
        for (int i = 0; i < tarFiles.size(); i++) {
            TarGz.Entry te = tarFiles.get(i);
            p.add(new ItemPicker.Item(i, "[" + i + "] " + te.name, "tar", te.size, te.dir));
        }
        ui.post(() -> p.show(list -> {
            if (list.isEmpty()) { toast("没有选中任何条目"); return; }
            run("提取 TAR (" + list.size() + " 项)", () -> {
                if (list.size() == 1 && list.get(0) >= 0) { extractTarFile(list.get(0)); return; }
                extractTarBatch(list);
            });
        }));
    }

    /** 批量提取 tar 条目: gzip 只解压一遍 (按 dataOff 顺序分流)。 */
    private void extractTarBatch(List<Integer> idxs) throws Exception {
        File dir = new File(getFilesDir(), "extract/batch_" + System.currentTimeMillis());
        dir.mkdirs();
        log("批量输出目录: " + dir.getAbsolutePath());
        java.util.LinkedHashMap<TarGz.Entry, java.io.OutputStream> jobs = new java.util.LinkedHashMap<>();
        java.util.List<FileOutputStream> opened = new java.util.ArrayList<>();
        long total = 0;
        for (int idx : idxs) {
            TarGz.Entry te = tarFiles.get(idx);
            if (te.dir) continue;
            File out = new File(dir, safeName(te.name, "tarfile" + idx));
            FileOutputStream fos = new FileOutputStream(out);
            opened.add(fos);
            jobs.put(te, fos);
            total += te.size;
        }
        log("共 " + jobs.size() + " 个文件, " + RangeClient.humanSize(total)
                + (tar.isGzip() ? " (gzip 单次解码)" : " (随机读)"));
        long t0 = System.currentTimeMillis();
        try {
            tar.extractMany(jobs);
        } finally {
            for (FileOutputStream fos : opened) try { fos.close(); } catch (Exception ignored) { }
        }
        long ms = System.currentTimeMillis() - t0;
        log("完成, 用时 " + ms + " ms");
        for (TarGz.Entry te : jobs.keySet()) {
            File f = new File(dir, safeName(te.name, "f"));
            log("  ✓ " + f.getName() + "  " + RangeClient.humanSize(f.length()));
        }
        shareFile(dir);
    }

    private void extractTarFile(final int idx) throws Exception {
        TarGz.Entry te = tarFiles.get(idx);
        String base = te.name.substring(te.name.lastIndexOf('/') + 1);
        base = base.replaceAll("[^A-Za-z0-9._-]", "_");
        if (base.isEmpty()) base = "tarfile" + idx + ".bin";
        log("开始提取 [" + idx + "] " + te.name + "  (" + RangeClient.humanSize(te.size) + ") ...");
        File out = new File(getFilesDir(), "extract/" + base);
        tar.extractToFile(te, out);
        log("完成: " + out.getAbsolutePath() + "  (" + RangeClient.humanSize(out.length()) + ")");
        autoContinue(out);
        shareFile(out);
    }

    // ================= LP 动态分区 =================

    private void showLpParts() {
        if (lpParts.isEmpty()) return;
        ItemPicker p = new ItemPicker(this, "动态分区 super 内 (可多选批量提取)");
        for (int i = 0; i < lpParts.size(); i++) {
            LpMetadata.DynamicPartition dp = lpParts.get(i);
            p.add(new ItemPicker.Item(i, "[" + i + "] " + dp.name, "lp", dp.size, dp.size == 0));
        }
        ui.post(() -> p.show(list -> {
            if (list.isEmpty()) { toast("没有选中任何分区"); return; }
            run("提取动态分区 (" + list.size() + " 项)", () -> extractLpBatch(list));
        }));
    }

    /** 批量提取 LP 动态分区: 每分区按 extent 表写, ZERO 段补零。 */
    private void extractLpBatch(List<Integer> idxs) throws Exception {
        File dir = new File(getFilesDir(), "extract/super_" + System.currentTimeMillis());
        dir.mkdirs();
        log("批量输出目录: " + dir.getAbsolutePath());
        int ok = 0, bad = 0;
        for (int idx : idxs) {
            LpMetadata.DynamicPartition dp = lpParts.get(idx);
            if (dp.size == 0) { log("  - " + dp.name + "  (空分区, 跳过)"); continue; }
            File out = new File(dir, safeName(dp.name, "part" + idx) + ".img");
            log("提取 " + dp.name + "  " + RangeClient.humanSize(dp.size) + extentNote(dp) + " ...");
            long t0 = System.currentTimeMillis();
            try (FileOutputStream fos = new FileOutputStream(out)) {
                if (dp.isLinear()) {
                    long done = 0;
                    byte[] buf = new byte[1 << 20];
                    while (done < dp.size) {
                        int want = (int) Math.min(buf.length, dp.size - done);
                        byte[] b = disk.read(dp.physOffset + done, want);
                        if (b.length == 0) break;
                        fos.write(b);
                        done += b.length;
                    }
                } else {
                    lp.extract(dp, fos);
                }
            }
            boolean lenOk = out.length() == dp.size;
            long ms = System.currentTimeMillis() - t0;
            log((lenOk ? "  ✓ " : "  ✗ 长度 " + out.length() + "/" + dp.size + " ")
                    + out.getName() + "  " + ms + " ms");
            if (lenOk) ok++; else bad++;
        }
        log("批量完成: " + ok + " 成功, " + bad + " 失败");
        shareFile(dir);
    }

    private void showLpTools(final int idx) {
        final LpMetadata.DynamicPartition dp = lpParts.get(idx);
        final String[] tools;
        if ("erofs".equals(dp.fsType)) tools = new String[]{"提取分区", "浏览 EROFS 内文件"};
        else if ("ext4".equals(dp.fsType)) tools = new String[]{"提取分区", "浏览 ext4 内文件"};
        else tools = new String[]{"提取分区"};
        ui.post(() -> new AlertDialog.Builder(this)
                .setTitle("动态分区 " + idx + " (" + dp.name + ")")
                .setItems(tools, (d, which) -> {
                    if (which == 0) {
                        String name = dp.name.replaceAll("[^A-Za-z0-9._-]", "_") + ".img";
                        run("提取分区", () -> extractLpPart(idx, name));
                    } else if ("erofs".equals(dp.fsType)) {
                        run("浏览 erofs", () -> browseLpErofs(idx));
                    } else {
                        promptLpFile(idx, dp);
                    }
                })
                .show());
    }

    private void extractLpPart(final int idx, String name) throws Exception {
        LpMetadata.DynamicPartition dp = lpParts.get(idx);
        log("开始提取动态分区 " + dp.name + " (" + RangeClient.humanSize(dp.size) + ") ..."
                + (dp.isLinear() ? "" : "  [多 extent, 含 ZERO 段将补零]"));
        File out = new File(getFilesDir(), "extract/" + name);
        out.getParentFile().mkdirs();
        try (FileOutputStream fos = new FileOutputStream(out)) {
            if (dp.isLinear()) {
                long done = 0, total = dp.size;
                int buf = 8 * 1024 * 1024;
                while (done < total) {
                    int n = (int) Math.min(buf, total - done);
                    byte[] chunk = disk.read(dp.physOffset + done, n);
                    if (chunk.length == 0) throw new Exception("读取提前结束 @ " + done);
                    fos.write(chunk);
                    done += chunk.length;
                    if (done % (buf * 4) == 0) log("  " + RangeClient.humanSize(done) + " / " + RangeClient.humanSize(total));
                }
            } else {
                lp.extract(dp, fos);   // 按 extent 表读, ZERO 段补零
            }
        }
        log("完成: " + out.getAbsolutePath());
        shareFile(out);
    }

    private void browseLpErofs(final int idx) throws Exception {
        LpMetadata.DynamicPartition dp = lpParts.get(idx);
        if (dp.physOffset < 0) throw new Exception("分区物理偏移未知");
        if (!dp.isLinear()) throw new Exception("分区含 ZERO/跳段 extent, EROFS 浏览需连续视图, 请先提取分区");
        browseErofs(disk, dp.physOffset, dp.name);
    }

    private void promptLpFile(final int idx, final LpMetadata.DynamicPartition dp) {
        final EditText et = new EditText(this);
        et.setHint("/etc/build.prop   (分区内路径)");
        et.setSingleLine(true);
        ui.post(() -> new AlertDialog.Builder(this)
                .setTitle("输入 " + dp.name + " 内文件路径")
                .setView(et)
                .setPositiveButton("提取", (d, w) -> {
                    String path = et.getText().toString().trim();
                    if (path.isEmpty()) { toast("路径不能为空"); return; }
                    String name = dp.name + "_" + basename(path);
                    run("提取文件", () -> extractLpFile(idx, dp, path, name));
                })
                .setNegativeButton("取消", null)
                .show());
    }

    private void extractLpFile(int idx, LpMetadata.DynamicPartition dp, String path, String name) throws Exception {
        if ("ext4".equals(dp.fsType)) {
            Ext4 fs = new Ext4(disk, dp.physOffset);
            Ext4.Entry e = fs.find(path);
            if (e == null) throw new Exception("文件不存在: " + path);
            byte[] data = fs.readFile(e);
            saveAndShare(data, name, path);
        } else {
            throw new Exception("动态分区 " + dp.name + " 暂只支持 erofs/ext4 文件级提取");
        }
    }

    /** 浏览裸 EROFS 镜像 (可提取文件)。 */
    private void browseErofs(final RangeClient.Disk src, final long base, final String label) throws Exception {
        Erofs fs = new Erofs(src, base);
        java.util.List<Erofs.Entry> root = fs.listDir(fs.rootNidDbg());
        final StringBuilder sb = new StringBuilder();
        for (Erofs.Entry e : root) {
            if (e.name.equals(".") || e.name.equals("..")) continue;
            sb.append(e.name).append(e.type == 2 ? "/" : "").append("  ").append(RangeClient.humanSize(e.size)).append("\n");
        }
        ui.post(() -> new AlertDialog.Builder(this)
                .setTitle("EROFS " + label + " 根目录 (共 " + root.size() + " 项)")
                .setMessage(sb.toString())
                .setPositiveButton("提取文件", (d, w) -> promptErofsPath(fs, label))
                .setNegativeButton("关闭", null)
                .show());
    }

    private void promptErofsPath(final Erofs fs, final String label) {
        final EditText et = new EditText(this);
        et.setHint("/etc/build.prop   (分区内路径)");
        et.setSingleLine(true);
        ui.post(() -> new AlertDialog.Builder(this)
                .setTitle("输入 EROFS 内文件路径")
                .setView(et)
                .setPositiveButton("提取", (d, w) -> {
                    String path = et.getText().toString().trim();
                    if (path.isEmpty()) { toast("路径不能为空"); return; }
                    String name = label + "_" + basename(path);
                    run("提取文件", () -> extractErofsFile(fs, path, name));
                })
                .setNegativeButton("取消", null)
                .show());
    }

    private void extractErofsFile(Erofs fs, String path, String name) throws Exception {
        Erofs.Entry e = fs.find(path);
        if (e == null) throw new Exception("文件不存在: " + path);
        byte[] data = fs.readFile(fs.readInode(e.nid));
        saveAndShare(data, name, path);
    }

    private void saveAndShare(byte[] data, String name, String path) throws Exception {
        log("定位: " + path + "  (" + RangeClient.humanSize(data.length) + ")");
        File out = new File(getFilesDir(), "extract/" + name);
        out.getParentFile().mkdirs();
        try (FileOutputStream fos = new FileOutputStream(out)) { fos.write(data); }
        log("完成: " + out.getAbsolutePath());
        shareFile(out);
    }

    private void extractFile(int idx, PartitionTable.Part p, String path, String name) throws Exception {
        byte[] data;
        if ("FAT32".equals(p.fsType)) {
            Fat32 fs = new Fat32(disk, p.startByte());
            Fat32.DirEntry e = fs.find(path);
            if (e == null) throw new Exception("文件不存在: " + path);
            data = fs.readFile(e);
        } else if ("NTFS".equals(p.fsType)) {
            Ntfs fs = new Ntfs(disk, p.startByte());
            Ntfs.Entry e = fs.find(path);
            if (e == null) throw new Exception("文件不存在: " + path);
            data = fs.readFile(e);
        } else if (p.fsType.startsWith("ext")) {
            Ext4 fs = new Ext4(disk, p.startByte());
            Ext4.Entry e = fs.find(path);
            if (e == null) throw new Exception("文件不存在: " + path);
            data = fs.readFile(e);
        } else if ("erofs".equals(p.fsType) || "EROFS".equalsIgnoreCase(p.fsType)) {
            Erofs fs = new Erofs(disk, p.startByte());
            Erofs.Entry e = fs.find(path);
            if (e == null) throw new Exception("文件不存在: " + path);
            data = fs.readFile(fs.readInode(e.nid));
        } else {
            throw new Exception("分区 " + idx + " 文件系统(" + p.fsType + ")暂不支持文件级提取");
        }
        log("定位: " + path + "  (" + RangeClient.humanSize(data.length) + ")");
        File out = new File(getFilesDir(), "extract/" + name);
        out.getParentFile().mkdirs();
        try (FileOutputStream fos = new FileOutputStream(out)) {
            fos.write(data);
        }
        log("完成: " + out.getAbsolutePath());
        shareFile(out);
    }

    private void shareFile(File f) {
        Uri uri = Uri.parse("content://com.fj.imgextract.fileprovider/extract/" + Uri.encode(f.getName()));
        Intent it = new Intent(Intent.ACTION_SEND);
        it.setType("application/octet-stream");
        it.putExtra(Intent.EXTRA_STREAM, uri);
        it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        ui.post(() -> startActivity(Intent.createChooser(it, "分享 " + f.getName())));
    }

    private String basename(String p) {
        String s = p.replace('\\', '/');
        int i = s.lastIndexOf('/');
        String b = i >= 0 ? s.substring(i + 1) : s;
        b = b.replaceAll("[^A-Za-z0-9._-]", "_");
        return b.isEmpty() ? "file.bin" : b;
    }

    private void toast(String s) {
        ui.post(() -> Toast.makeText(this, s, Toast.LENGTH_SHORT).show());
    }

    static long le32(byte[] b, int o) {
        return (b[o] & 0xFFL) | ((b[o + 1] & 0xFFL) << 8) | ((b[o + 2] & 0xFFL) << 16) | ((b[o + 3] & 0xFFL) << 24);
    }
}