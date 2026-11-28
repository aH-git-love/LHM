package com.lhm.app.ui.screen

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.twotone.Close
import androidx.compose.material.icons.twotone.Folder
import androidx.compose.material.icons.twotone.FolderOpen
import androidx.compose.material.icons.twotone.Link
import androidx.compose.material.icons.twotone.SearchOff
import androidx.compose.material.icons.twotone.Storage
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fj.imgextract.DesktopCore
import com.fj.imgextract.FsBrowser
import com.fj.imgextract.RangeClient
import com.lhm.app.Source
import com.lhm.app.ui.component.ChoiceChips
import com.lhm.app.ui.component.EmptyState
import com.lhm.app.ui.component.GroupCard
import com.lhm.app.ui.component.IconTile
import com.lhm.app.ui.component.MuDivider
import com.lhm.app.ui.component.MuLingCard
import com.lhm.app.ui.component.MuLingTextField
import com.lhm.app.ui.component.PageHeader
import com.lhm.app.ui.component.PrimaryButton
import com.lhm.app.ui.component.SecondaryButton
import com.lhm.app.ui.component.SectionHeader
import com.lhm.app.ui.component.SettingRow
import com.lhm.app.ui.component.StatusPill
import com.lhm.app.ui.theme.LocalCardAlpha
import com.lhm.app.ui.util.shareFiles
import com.lhm.app.ui.util.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * 镜像提取页（原 ExtractFragment 的 Compose 版本）。
 *
 * 解析内核不变：仍然调用 image-extract 的 [DesktopCore]，
 * 只是把 RecyclerView + Executor 换成了 LazyColumn + 协程。
 */
class ExtractState(private val context: Context) {

    private val main = Handler(Looper.getMainLooper())
    private val generation = AtomicInteger(0)
    private var job: Job? = null
    @Volatile
    private var cancelled = false
    private var core: DesktopCore? = null

    var input by mutableStateOf("")
    var status by mutableStateOf("输入直链或选择本地镜像，解析后可批量提取")
    var statusVisible by mutableStateOf(false)
    var parsing by mutableStateOf(false)
    var extracting by mutableStateOf(false)
    var indeterminate by mutableStateOf(true)
    var progress by mutableStateOf(0f)
    var progressLabel by mutableStateOf("")
    var hasResult by mutableStateOf(false)
    var kind by mutableStateOf("")
    var units by mutableStateOf<List<FsBrowser.Unit>>(emptyList())
    var shown by mutableStateOf<List<DesktopCore.Entry>>(emptyList())
    var checked by mutableStateOf<Set<DesktopCore.Entry>>(emptySet())
    var filterIndex by mutableIntStateOf(0)
    var sourceText by mutableStateOf("")

    val busy: Boolean get() = parsing || extracting
    val checkedCount: Int get() = checked.size

    private val filterValues = listOf("", "boot", ".img", "payload", "super")

    fun parse(scope: CoroutineScope) {
        val raw = input.trim()
        if (raw.isEmpty()) {
            toast(context, "先填个直链或选个本地文件")
            return
        }
        val gen = generation.incrementAndGet()
        cancelled = false
        sourceText = raw
        parsing = true
        extracting = false
        statusVisible = true
        indeterminate = true
        progressLabel = "连接中…"
        status = "正在打开源…"
        job?.cancel()

        job = scope.launch {
            try {
                val disk = withContext(Dispatchers.IO) { Source.open(context, raw) }
                if (gen != generation.get()) return@launch
                status = "已连接 ${RangeClient.humanSize(disk.size())}，解析中…"

                val label = if (raw.startsWith("http", ignoreCase = true)) raw else File(raw).name
                val loaded = withContext(Dispatchers.IO) {
                    val c = DesktopCore({ line -> post(gen) { status = line } }, context.cacheDir)
                    c.load(disk, label)
                    c
                }
                if (gen != generation.get()) return@launch

                core = loaded
                kind = loaded.kind
                units = loaded.units
                filterIndex = 0
                checked = emptySet()
                hasResult = true
                rebind(loaded.entries)
                parsing = false
                indeterminate = true
                progressLabel = ""
                status = "${loaded.kind} · ${loaded.entries.size} 个条目 · ${loaded.units.size} 个可浏览单元"
            } catch (e: CancellationException) {
                // 用户主动取消，状态已由 cancel() 重置
            } catch (e: Exception) {
                if (gen != generation.get()) return@launch
                parsing = false
                indeterminate = true
                progressLabel = ""
                status = "解析失败: ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    fun applyFilter(index: Int) {
        filterIndex = index.coerceIn(0, filterValues.lastIndex)
        rebind(core?.entries.orEmpty())
    }

    private fun rebind(all: List<DesktopCore.Entry>) {
        val f = filterValues.getOrElse(filterIndex) { "" }.lowercase(Locale.ROOT)
        shown = if (f.isEmpty()) {
            all.filter { !it.dir }
        } else {
            all.filter {
                !it.dir && (it.name.lowercase(Locale.ROOT).contains(f) ||
                    it.note.lowercase(Locale.ROOT).contains(f))
            }
        }
        // 过滤后仍保留已勾选项，避免切换筛选丢选择
        checked = checked.filter { it in all }.toSet()
    }

    fun toggle(entry: DesktopCore.Entry) {
        checked = if (checked.contains(entry)) checked - entry else checked + entry
    }

    fun selectAll() {
        checked = shown.toSet()
    }

    fun clearSelection() {
        checked = emptySet()
    }

    fun invertSelection() {
        val current = checked
        checked = shown.filter { !current.contains(it) }.toSet()
    }

    fun extract(scope: CoroutineScope) {
        val targets = checked.toList()
        if (targets.isEmpty()) {
            toast(context, "先勾选要提取的条目")
            return
        }
        val gen = generation.incrementAndGet()
        cancelled = false
        val dir = File(context.getExternalFilesDir(null), "extract_" + System.currentTimeMillis() / 1000)
        dir.mkdirs()

        parsing = false
        extracting = true
        statusVisible = true
        indeterminate = false
        progress = 0f
        progressLabel = "提取中 0/${targets.size}"
        job?.cancel()

        job = scope.launch {
            var ok = 0
            var bad = 0
            withContext(Dispatchers.IO) {
                for ((i, entry) in targets.withIndex()) {
                    if (cancelled || gen != generation.get()) break
                    try {
                        val out = File(dir, uniqueName(dir, entry.baseName()))
                        entry.extractTo(out)
                        ok++
                        post(gen) {
                            progress = (i + 1).toFloat() / targets.size
                            progressLabel = "提取中 ${i + 1}/${targets.size} · ${entry.baseName()} " +
                                RangeClient.humanSize(out.length())
                        }
                    } catch (ex: Exception) {
                        bad++
                        post(gen) { progressLabel = "失败 ${entry.baseName()}: ${ex.message}" }
                    }
                }
            }
            if (gen != generation.get()) return@launch
            val stopped = cancelled
            cancelled = false
            extracting = false
            indeterminate = true
            progressLabel = ""
            val head = if (stopped) "已取消" else "提取完成"
            status = "$head: $ok 成功" + if (bad > 0) "，$bad 失败" else ""
            if (ok > 0 && !stopped) {
                shareFiles(
                    context,
                    "分享提取结果",
                    dir.listFiles()?.filter { it.isFile }?.toList().orEmpty()
                )
            }
        }
    }

    fun cancel() {
        cancelled = true
        generation.incrementAndGet()
        job?.cancel()
        job = null
        parsing = false
        extracting = false
        indeterminate = true
        progressLabel = ""
        status = "已取消"
    }

    fun dispose() {
        generation.incrementAndGet()
        cancelled = true
        job?.cancel()
        job = null
    }

    private fun post(gen: Int, block: () -> Unit) {
        main.post { if (gen == generation.get()) block() }
    }

    private fun uniqueName(dir: File, name: String): String {
        var f = File(dir, name)
        if (!f.exists()) return name
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (f.exists()) {
            f = File(dir, "$base($i)$ext")
            i++
        }
        return f.name
    }
}

private val filterLabels = listOf("全部", "boot", ".img", "payload", "super")
private val filterLabels = listOf("全部", "boot", ".img", "payload", "super")

@Composable
fun ExtractScreen(
    topPadding: Dp,
    bottomPadding: Dp,
    state: ExtractState,
    onOpenFs: (source: String, unit: Int) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val pickFile = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        state.input = uri.toString()
        state.parse(scope)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = topPadding + 8.dp,
            bottom = bottomPadding
        )
    ) {
        item {
            PageHeader(
                title = "镜像提取",
                subtitle = "直链 / 本地镜像 · 分区与文件提取",
                icon = Icons.TwoTone.Storage
            )
        }

        item { SectionHeader(title = "来源") }
        item {
            MuLingCard {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    MuLingTextField(
                        value = state.input,
                        onValueChange = { state.input = it },
                        placeholder = "镜像直链 / 本地路径 / content://",
                        leadingIcon = Icons.TwoTone.Link,
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Go,
                        onImeAction = { state.parse(scope) }
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PrimaryButton(
                            text = if (state.parsing) "解析中…" else "解析",
                            modifier = Modifier.weight(1f),
                            loading = state.parsing,
                            enabled = !state.busy,
                            onClick = { state.parse(scope) }
                        )
                        SecondaryButton(
                            text = "本地文件",
                            modifier = Modifier.weight(1f),
                            icon = Icons.TwoTone.FolderOpen,
                            enabled = !state.busy,
                            onClick = { pickFile.launch(arrayOf("*/*")) }
                        )
                    }
                    if (state.busy) {
                        SecondaryButton(
                            text = "取消",
                            icon = Icons.TwoTone.Close,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { state.cancel() }
                        )
                    }
                }
            }
        }

        if (state.statusVisible) {
            item { Spacer(modifier = Modifier.height(12.dp)) }
            item {
                MuLingCard {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (state.busy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text(
                                text = state.progressLabel.ifEmpty { state.status },
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (state.kind.isNotBlank() && !state.busy) {
                                StatusPill(text = state.kind)
                            }
                        }
                        if (state.busy) {
                            Spacer(modifier = Modifier.height(10.dp))
                            if (state.indeterminate) {
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(50))
                                )
                            } else {
                                LinearProgressIndicator(
                                    progress = { state.progress },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(50)),
                                    color = MaterialTheme.colorScheme.primary,
                                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                                )
                            }
                        }
                    }
                }
            }
        }

        if (state.units.isNotEmpty()) {
            item { SectionHeader(title = "可浏览的文件系统") }
            item {
                GroupCard {
                    val units = state.units
                    units.forEachIndexed { index, unit ->
                        SettingRow(
                            title = unit.name,
                            subtitle = buildString {
                                append(unit.kind)
                                append(" · ")
                                append(if (unit.fsType.isNullOrEmpty()) "未知" else unit.fsType)
                                if (!unit.note.isNullOrEmpty()) append(" · ").append(unit.note)
                            },
                            icon = Icons.TwoTone.Folder,
                            trailing = {
                                Text(
                                    text = RangeClient.humanSize(unit.size),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            },
                            onClick = { onOpenFs(state.sourceText, index) }
                        )
                        if (index != units.lastIndex) MuDivider(startIndent = 70.dp)
                    }
                }
            }
        } else if (state.hasResult) {
            item { Spacer(modifier = Modifier.height(12.dp)) }
            item {
                SecondaryButton(
                    text = "整个镜像当文件系统浏览",
                    icon = Icons.TwoTone.Folder,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { onOpenFs(state.sourceText, -1) }
                )
            }
        }

        if (state.shown.isNotEmpty()) {
            item {
                SectionHeader(
                    title = "条目 · " + (if (state.filterIndex == 0) "" else {
                        filterLabels.getOrElse(state.filterIndex) { "" } + " · "
                    }) + state.shown.size
                )
            }
            item {
                ChoiceChips(
                    options = filterLabels,
                    selectedIndex = state.filterIndex,
                    onSelect = { state.applyFilter(it) }
                )
            }
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SecondaryButton(
                        text = "全选",
                        modifier = Modifier.weight(1f),
                        onClick = { state.selectAll() }
                    )
                    SecondaryButton(
                        text = "清空",
                        modifier = Modifier.weight(1f),
                        onClick = { state.clearSelection() }
                    )
                    SecondaryButton(
                        text = "反选",
                        modifier = Modifier.weight(1f),
                        onClick = { state.invertSelection() }
                    )
                }
            }
            item {
                PrimaryButton(
                    text = if (state.checkedCount > 0) "提取 ${state.checkedCount} 项" else "提取选中",
                    modifier = Modifier.padding(top = 10.dp),
                    enabled = state.checkedCount > 0 && !state.busy,
                    loading = state.extracting,
                    onClick = { state.extract(scope) }
                )
            }
            items(
                items = state.shown,
                key = { System.identityHashCode(it) }
            ) { entry ->
                EntryRow(
                    entry = entry,
                    checked = state.checked.contains(entry),
                    modifier = Modifier.padding(top = 8.dp),
                    onToggle = { state.toggle(entry) }
                )
            }
        } else if (state.hasResult) {
            item {
                EmptyState(
                    icon = Icons.TwoTone.SearchOff,
                    title = if (state.filterIndex == 0) "没有可提取的条目" else "该筛选下没有条目",
                    subtitle = "换个筛选条件，或解析别的镜像试试"
                )
            }
        }

        item { SectionHeader(title = "支持的格式") }
        item {
            MuLingCard {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FormatLine("文件系统", "erofs · ext4 · fat32 · ntfs")
                    FormatLine("分区表", "GPT · MBR · EBR")
                    FormatLine("磁盘容器", "VHD · VHDX · sparse · LP super")
                    FormatLine("打包格式", "payload.bin · zip · tar · tar.gz · 7z")
                    FormatLine("压缩流", "bzip2 · lzma · lzma2 · xz")
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun EntryRow(
    entry: DesktopCore.Entry,
    checked: Boolean,
    modifier: Modifier = Modifier,
    onToggle: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(scheme.surfaceContainer.copy(alpha = LocalCardAlpha.current))
            .border(
                1.dp,
                if (checked) scheme.primary.copy(alpha = 0.45f)
                else scheme.outlineVariant.copy(alpha = 0.35f),
                RoundedCornerShape(20.dp)
            )
            .clickable(onClick = onToggle)
            .padding(start = 6.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.baseName(),
                style = MaterialTheme.typography.titleSmall,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = buildString {
                    append(entry.group)
                    if (entry.note.isNotEmpty()) append(" · ").append(entry.note)
                },
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = RangeClient.humanSize(entry.size),
            style = MaterialTheme.typography.labelMedium,
            color = scheme.onSurfaceVariant
        )
    }
}

@Composable
private fun FormatLine(label: String, value: String) {
    Row(verticalAlignment = Alignment.Top) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(72.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
