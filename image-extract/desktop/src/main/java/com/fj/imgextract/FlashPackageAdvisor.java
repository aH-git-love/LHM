package com.fj.imgextract;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Purely offline filename advice. Never opens a source, invokes an Entry writer or runs a tool. */
public final class FlashPackageAdvisor {
    private static final Pattern BOOT = Pattern.compile("(?:boot|init_boot|vendor_boot|vendor_kernel_boot|recovery)(?:_[ab])?\\.img");
    private static final Pattern VBMETA = Pattern.compile("vbmeta(?:_[a-z0-9]+)*\\.img");
    private static final Pattern LOGICAL = Pattern.compile("(?:system|system_ext|vendor|product|odm|system_dlkm|vendor_dlkm|odm_dlkm)(?:_[ab])?\\.img");
    private static final Pattern SUPER = Pattern.compile("super(?:_[ab])?\\.img");
    private static final Pattern SCRIPT = Pattern.compile("flash_all(?:_[a-z0-9_]+)?\\.(?:bat|sh)");
    private static final Pattern CHUNK = Pattern.compile("super(?:_[ab])?\\.img_sparsechunk\\.\\d+");
    private static final Pattern SCATTER = Pattern.compile("(?:.*_)?android_scatter\\.txt");
    private static final Pattern RAWPROGRAM = Pattern.compile("rawprogram[^/]*\\.xml");
    private static final Pattern PATCH = Pattern.compile("patch[^/]*\\.xml");
    private static final Pattern FIREHOSE = Pattern.compile("prog_firehose[^/]*\\.(?:elf|mbn)");
    private static final String[] SPECIAL = {".ofp", ".ops", ".pac", ".ozip", ".tar.md5"};

    private FlashPackageAdvisor() { }

    /** Analyze only the supplied, preferably complete and unfiltered, entry inventory and label. */
    public static String analyze(List<DesktopCore.Entry> entries, String sourceLabel) {
        Set<String> boot = new LinkedHashSet<>(), vbmeta = new LinkedHashSet<>();
        Set<String> logical = new LinkedHashSet<>(), superImages = new LinkedHashSet<>();
        Set<String> chunks = new LinkedHashSet<>(), scripts = new LinkedHashSet<>();
        Set<String> scatter = new LinkedHashSet<>(), raw = new LinkedHashSet<>();
        Set<String> patch = new LinkedHashSet<>(), firehose = new LinkedHashSet<>();
        Set<String> special = new LinkedHashSet<>(), layers = new LinkedHashSet<>();
        boolean androidInfo = false, payload = false, expandedSuper = false, expandedPayload = false;
        int count = 0;
        if (entries != null) for (DesktopCore.Entry entry : entries) {
            if (entry == null || entry.dir || entry.name == null || entry.name.isBlank()) continue;
            count++;
            String name = leaf(entry.name);
            if (BOOT.matcher(name).matches()) boot.add(name);
            if (VBMETA.matcher(name).matches()) vbmeta.add(name);
            if (LOGICAL.matcher(name).matches()) logical.add(name);
            if (SUPER.matcher(name).matches()) superImages.add(name);
            if (CHUNK.matcher(name).matches()) chunks.add(name);
            if (SCRIPT.matcher(name).matches()) scripts.add(name);
            if (SCATTER.matcher(name).matches()) scatter.add(name);
            if (RAWPROGRAM.matcher(name).matches()) raw.add(name);
            if (PATCH.matcher(name).matches()) patch.add(name);
            if (FIREHOSE.matcher(name).matches()) firehose.add(name);
            androidInfo |= name.equals("android-info.txt");
            payload |= name.equals("payload.bin");
            addSpecial(special, name);
            String group = entry.group == null ? "" : entry.group.toLowerCase(Locale.ROOT);
            if (group.equals("zip") || group.equals("tar") || group.equals("7z")) layers.add(group);
            expandedSuper |= group.equals("super");
            expandedPayload |= group.equals("payload");
        }
        String source = leaf(sourceLabel);
        addSpecial(special, source);
        StringBuilder out = new StringBuilder(1600);
        out.append("刷机包离线诊断\n");
        out.append("仅依据目录/文件名、来源标签及已有解包层特征；并非确认机型、包来源、完整性或官方售后包。\n");
        out.append("只有线刷包也可直接提取其中已有镜像，无需先转换售后包。\n");
        out.append("当前清单：").append(count).append(" 个文件条目");
        if (!layers.isEmpty()) out.append("；已列出外层 ").append(String.join("/", layers));
        out.append("。\n");
        if (count == 0) out.append("空目录或尚未获得清单；来源标签只作格式线索，不代表解包成功。\n");
        describeSource(out, source);
        present(out, "启动/恢复候选", boot);
        present(out, "校验元数据候选", vbmeta);
        present(out, "独立逻辑分区候选", logical);
        present(out, "super 候选", superImages);
        present(out, "分卷 sparsechunk", chunks);
        present(out, "刷写脚本（仅识别名称，未读取/执行）", scripts);
        if (androidInfo) out.append("存在 android-info.txt：可另行读取核对包内要求，本诊断未解析其内容。\n");
        present(out, "MTK scatter 描述候选", scatter);
        present(out, "高通 rawprogram 描述候选", raw);
        present(out, "patch 描述候选", patch);
        present(out, "firehose 程序候选", firehose);
        if (!scatter.isEmpty() || !raw.isEmpty() || !patch.isEmpty() || !firehose.isEmpty()) {
            out.append("scatter/rawprogram/patch/firehose 仅存在不代表布局有效，也不代表能转官方售后授权；本工具不解析或执行刷写流程。\n");
        }
        List<String> absent = new ArrayList<>();
        if (boot.isEmpty()) absent.add("boot/init_boot/vendor_boot/recovery（含 _a/_b）");
        if (vbmeta.isEmpty()) absent.add("vbmeta");
        if (superImages.isEmpty() && chunks.isEmpty() && logical.isEmpty() && !expandedSuper) absent.add("super/system/vendor");
        if (!absent.isEmpty()) out.append("本清单未见候选：").append(String.join("；", absent))
                .append("。这不等于整包缺失，可能尚未展开、被过滤或位于其他层。\n");
        if (!boot.isEmpty() || !vbmeta.isEmpty()) out.append("名称只表示候选；不判断镜像可刷性、设备匹配或 A/B 槽位匹配，保留原名。\n");
        if (!chunks.isEmpty()) out.append("分卷 sparsechunk 需结合各段 sparse 头和分区布局按偏移拼合；现有工具未提供分卷重组，勿直接 concat 伪造 raw 镜像。\n");
        if (!superImages.isEmpty() || expandedSuper) out.append("super：现有内核支持识别后的 LP 动态分区拆分及单个 Android sparse 逻辑视图；可提取 system/vendor 等已展开分区。\n");
        if (expandedSuper) out.append("已有 super 解包层条目；是否齐全仍需核对实际清单和 LP 元数据。\n");
        if (payload || expandedPayload) out.append("payload：现有内核支持 payload 分区提取；如已展开，可直接选择其中镜像。\n");
        if (!special.isEmpty()) {
            out.append("特殊格式线索：").append(String.join("、", special)).append("。\n");
            out.append("当前无 OFP/OPS/PAC/OZIP 专用解密/解包支持；需相应格式解析器或官方工具。tar.md5 无专用尾部校验支持，只有实际内容被识别为 TAR 时才走现有 TAR 提取，扩展名不保证支持。\n");
        }
        out.append("签名/加密专有包需对应格式和官方工具；不能凭空补签名、解密密钥或缺失分区，也不生成售后授权。\n");
        out.append("下一步提取：\n");
        out.append("1. 保留原包，先列完整未过滤清单；ZIP/TAR/TGZ/7z 按实际格式识别后提取，嵌套层未展开时先提取容器再打开。\n");
        out.append("2. 从已有条目选择目标 .img 并导出；super/payload 按已支持的内层识别拆分，单个 sparse 按现有逻辑视图处理，不承诺任意镜像 raw 转换。\n");
        out.append("3. 核对导出名称、大小和已有校验信息；未见分区先检查其他层或完整清单，专有包交给对应工具。\n");
        out.append("本诊断仅在内存中分析，不联网、不下载、不运行 bat/sh，也不访问真实设备。");
        return out.toString();
    }

    private static void present(StringBuilder out, String title, Set<String> values) {
        if (values.isEmpty()) return;
        out.append(title).append("：");
        int shown = 0;
        for (String value : values) {
            if (shown == 5) { out.append("等 ").append(values.size()).append(" 项"); break; }
            if (shown > 0) out.append("、");
            out.append(value);
            shown++;
        }
        out.append("。\n");
    }

    private static void addSpecial(Set<String> values, String name) {
        for (String ext : SPECIAL) if (name.endsWith(ext)) values.add(ext);
    }

    private static void describeSource(StringBuilder out, String source) {
        if (source.endsWith(".zip") || source.endsWith(".tar") || source.endsWith(".tgz")
                || source.endsWith(".tar.gz") || source.endsWith(".7z")) {
            out.append("来源标签为归档候选：外层按 ZIP/TAR/TGZ/7z 的实际格式识别，标签本身不证明可解包。\n");
        } else if (source.equals("payload.bin")) {
            out.append("来源标签为 payload 候选：实际 CrAU 识别通过后可提取分区。\n");
        } else if (source.matches("super(?:_[ab])?\\.img")) {
            out.append("来源标签为 super 候选：实际 LP/sparse 识别通过后才能展开动态分区。\n");
        } else if (CHUNK.matcher(source).matches()) {
            out.append("来源标签为分卷 sparsechunk：需完整分卷与布局，现有工具未提供分卷重组；勿直接 concat 伪造 raw。\n");
        } else if (source.endsWith(".img")) {
            out.append("来源标签为镜像候选：.img 不等于已识别分区格式，需实际内容识别。\n");
        } else if (source.isEmpty() || !hasSpecial(source)) {
            out.append("来源类型未知：未据标签确认受支持格式。\n");
        }
    }

    private static boolean hasSpecial(String source) {
        for (String ext : SPECIAL) if (source.endsWith(ext)) return true;
        return false;
    }

    private static String leaf(String name) {
        if (name == null) return "";
        String clean = name.replace('\\', '/');
        int suffix = clean.indexOf('?');
        if (suffix >= 0) clean = clean.substring(0, suffix);
        suffix = clean.indexOf('#');
        if (suffix >= 0) clean = clean.substring(0, suffix);
        return clean.substring(clean.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
    }
}
