package com.lhm.app.ui.screen

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.twotone.ChevronRight
import androidx.compose.material.icons.automirrored.twotone.InsertDriveFile
import androidx.compose.material.icons.twotone.FileDownload
import androidx.compose.material.icons.twotone.Folder
import androidx.compose.material.icons.twotone.FolderOff
import androidx.compose.material.icons.twotone.IosShare
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fj.imgextract.DesktopCore
import com.fj.imgextract.FsBrowser
import com.fj.imgextract.RangeClient
import com.lhm.app.Source
import com.lhm.app.ui.component.EmptyState
import com.lhm.app.ui.component.SecondaryButton
import com.lhm.app.ui.component.SubPageHeader
import com.lhm.app.ui.theme.LocalCardAlpha
import com.lhm.app.ui.util.shareFiles
import com.lhm.app.ui.util.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.RoundedCornerShape
import com.lhm.app.ui.component.MuLingCard
import com.lhm.app.ui.component.StatusPill

/**
 * 文件系统浏览（原 FsActivity 的 Compose 版本）。
 *
 * source：镜像直链 / 本地路径；unit：core.units 的下标，-1 表示把整个镜像当文件系统。
 */
class FsState(
    private val context: Context,
    private val source: String,
    private val unitIndex: Int
) {

    private val main = Handler(Looper.getMainLooper())
    private val history = ArrayDeque<String>()
    private var job: Job? = null
    private var fs: FsBrowser.Fs? = null
    @Volatile
    private var cancelled = false
    private var lastOutDir: File? = null
    private var started = false

    var title by mutableStateOf(if (unitIndex >= 0) "浏览 · 单元 $unitIndex" else "浏览 · 整个镜像")
    var path by mutableStateOf("/")
    var countLabel by mutableStateOf("")
    var status by mutableStateOf("打开源…")
    var loading by mutableStateOf(true)
    var indeterminate by mutableStateOf(true)
    var progress by mutableStateOf(0f)
    var items by mutableStateOf<List<FsBrowser.FsEntry>>(emptyList())
    var exporting by mutableStateOf(false)
    var canShareLast by mutableStateOf(false)

    fun start(scope: CoroutineScope) {
        if (started) return
        started = true
        open(scope)
    }

    private fun open(scope: CoroutineScope) {
        loading = true
        indeterminate = true
        status = "打开源…"
        job?.cancel()
        job = scope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) {
                    val disk = Source.open(context, source)
                    val c = DesktopCore({ line -> post { status = line } }, context.cacheDir)
                    c.load(disk, source)
                    val opened = if (unitIndex >= 0) {
                        c.units.getOrNull(unitIndex)?.let { c.openFs(it) }
                    } else {
                        c.openWholeFs()
                    }
                    opened
                }
                if (loaded == null) {
                    loading = false
                    indeterminate = true
                    status = "这个位置没有可浏览的文件系统"
                    return@launch
                }
                fs = loaded
                goto(scope, "/")
            } catch (e: CancellationException) {
                // ignore
            } catch (e: Exception) {
                loading = false
                status = "打开失败: ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    fun goto(scope: CoroutineScope, dir: String) {
        val f = fs ?: return
        loading = true
        indeterminate = true
        status = "读 $dir …"
        job?.cancel()
        job = scope.launch {
            try {
                val list = withContext(Dispatchers.IO) { f.list(dir) }
                path = dir
                items = list.sortedWith(compareBy({ !it.dir }, { it.name.lowercase(Locale.ROOT) }))
                val dirs = list.count { it.dir }
                countLabel = "$dirs 目录 · ${list.size - dirs} 文件"
                status = "${list.size} 项"
                loading = false
            } catch (e: CancellationException) {
                // ignore
            } catch (e: Exception) {
                loading = false
                status = "读目录失败: ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    fun onEntry(scope: CoroutineScope, entry: FsBrowser.FsEntry) {
        if (entry.dir) {
            history.addLast(path)
            goto(scope, join(path, entry.name))
        } else {
            extractOne(scope, entry)
        }
    }

    /** 返回上一级；已经在根目录则返回 false，交给外层关闭子页面。 */
    fun goUp(scope: CoroutineScope): Boolean {
        if (history.isEmpty()) {
            if (path != "/") {
                goto(scope, "/")
                return true
            }
            return false
        }
        goto(scope, history.removeLast())
        return true
    }

    fun extractOne(scope: CoroutineScope, entry: FsBrowser.FsEntry) {
        val f = fs ?: return
        val dir = File(context.getExternalFilesDir(null), "fs_" + System.currentTimeMillis() / 1000)
        dir.mkdirs()
        loading = true
        indeterminate = true
        status = "提取 ${entry.name} …"
        job?.cancel()
        job = scope.launch {
            try {
                val out = withContext(Dispatchers.IO) {
                    val target = File(dir, sanitize(entry.name.ifEmpty { "file" }))
                    FileOutputStream(target).use { f.readFileTo(entry.path, it) }
                    target
                }
                loading = false
                status = "已提取 ${out.name}  ${RangeClient.humanSize(out.length())}"
                shareFiles(context, "分享 ${out.name}", listOf(out))
            } catch (e: CancellationException) {
                // ignore
            } catch (e: Exception) {
                loading = false
                status = "提取失败: ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    fun exportDir(scope: CoroutineScope) {
        val f = fs ?: return
        if (exporting) return
        cancelled = false
        exporting = true
        loading = true
        indeterminate = true
        status = "统计 $path …"
        val root = path
        val stamp = System.currentTimeMillis() / 1000
        val outRoot = File(context.getExternalFilesDir(null), "dir_$stamp")
        job?.cancel()
        job = scope.launch {
            try {
                val files = withContext(Dispatchers.IO) { collect(f, root) }
                if (files.isEmpty()) {
                    exporting = false
                    loading = false
                    status = "这个目录没有文件"
                    return@launch
                }
                indeterminate = false
                progress = 0f
                status = "共 ${files.size} 个文件，开始导出…"

                var ok = 0
                var bad = 0
                var bytes = 0L
                withContext(Dispatchers.IO) {
                    for ((i, pair) in files.withIndex()) {
                        if (cancelled) break
                        val (rel, entry) = pair
                        try {
                            val target = safeTarget(outRoot, rel)
                            target.parentFile?.mkdirs()
                            FileOutputStream(target).use { f.readFileTo(entry.path, it) }
                            ok++
                            bytes += target.length()
                            post {
                                progress = (i + 1).toFloat() / files.size
                                status = "导出 ${i + 1}/${files.size} · $rel"
                            }
                        } catch (e: Exception) {
                            bad++
                        }
                    }
                }
                val stopped = cancelled
                cancelled = false
                exporting = false
                loading = false
                lastOutDir = outRoot
                canShareLast = ok > 0
                val head = if (stopped) "已取消" else "导出完成"
                status = "$head：$ok 成功" +
                    (if (bad > 0) "，$bad 失败" else "") +
                    "，共 ${RangeClient.humanSize(bytes)}"
                if (ok > 0 && !stopped) shareDir(outRoot)
            } catch (e: CancellationException) {
                // ignore
            } catch (e: Exception) {
                exporting = false
                loading = false
                status = "导出失败: ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    fun cancelExport() {
        cancelled = true
        status = "正在取消…"
    }

    fun shareLast() {
        lastOutDir?.let { shareDir(it) }
    }

    fun dispose() {
        cancelled = true
        job?.cancel()
        job = null
    }

    private fun shareDir(dir: File) {
        val files = dir.walkTopDown().filter { it.isFile && it.length() > 0 }.take(200).toList()
        if (files.isEmpty()) {
            toast(context, "没有可分享的文件")
            return
        }
        shareFiles(context, "分享 ${dir.name}（${files.size} 个文件）", files)
    }

    private fun post(block: () -> Unit) = main.post { block() }

    /** 收集目录下所有文件（相对路径 → 条目），有深度与数量上限。 */
    private fun collect(f: FsBrowser.Fs, root: String): List<Pair<String, FsBrowser.FsEntry>> {
        val out = ArrayList<Pair<String, FsBrowser.FsEntry>>()
        val queue = ArrayDeque<Pair<String, Int>>()
        val seen = HashSet<String>()
        queue.addLast(root to 0)
        while (queue.isNotEmpty() && out.size < MAX_FILES) {
            val (dir, depth) = queue.removeFirst()
            if (depth > MAX_DEPTH || !seen.add(dir)) continue
            val list = try {
                f.list(dir)
            } catch (e: Exception) {
                continue
            }
            for (entry in list) {
                val child = join(dir, entry.name)
                if (entry.dir) {
                    queue.addLast(child to depth + 1)
                } else {
                    val rel = if (root == "/") child.trimStart('/') else
                        child.removePrefix(root).trimStart('/')
                    out.add(rel to entry)
                }
            }
        }
        return out
    }

    private fun safeTarget(outRoot: File, rel: String): File {
        var cur = outRoot
        val segs = rel.split('/').filter { it.isNotEmpty() }
        for (seg in segs) {
            cur = File(cur, sanitize(seg))
        }
        val canonicalRoot = outRoot.canonicalPath
        val canonical = cur.canonicalPath
        if (!canonical.startsWith(canonicalRoot + File.separator) && canonical != canonicalRoot) {
            throw IllegalStateException("路径越界: $rel")
        }
        return cur
    }

    private fun join(base: String, name: String): String =
        if (base == "/" || base.isEmpty()) "/$name" else "$base/$name"

    private fun sanitize(name: String): String {
        val cleaned = buildString {
            for (c in name) {
                if (c.code < 0x20 || c.code == 0x7F) continue
                if (c in "\\:*?\"<>|") continue
                append(c)
            }
        }.trim()
        if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") return "file"
        return if (cleaned.length > 100) cleaned.substring(0, 100) else cleaned
    }

    private companion object {
        const val MAX_FILES = 20000
        const val MAX_DEPTH = 24
    }
}

@Composable
fun FsScreen(
    topPadding: Dp,
    bottomPadding: Dp,
    state: FsState,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { state.start(scope) }
    BackHandler { if (!state.goUp(scope)) onBack() }

    Column(modifier = Modifier.fillMaxSize()) {
        Spacer(modifier = Modifier.height(topPadding))

        Column(modifier = Modifier.padding(horizontal = 16.dp)) {
            SubPageHeader(
                title = state.title,
                subtitle = state.path,
                onBack = { if (!state.goUp(scope)) onBack() }
            )

            MuLingCard {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = state.path,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (state.countLabel.isNotBlank()) {
                            StatusPill(text = state.countLabel)
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.exporting) {
                            SecondaryButton(
                                text = "取消导出",
                                modifier = Modifier.weight(1f),
                                enabled = !state.exporting,
                                onClick = { state.cancelExport() }
                            )
                        } else {
                            SecondaryButton(
                                text = "导出本目录",
                                icon = Icons.TwoTone.FileDownload,
                                modifier = Modifier.weight(1f),
                                onClick = { state.exportDir(scope) }
                            )
                        }
                        SecondaryButton(
                            text = "分享上次导出",
                            icon = Icons.TwoTone.IosShare,
                            modifier = Modifier.weight(1f),
                            enabled = state.canShareLast,
                            onClick = { state.shareLast() }
                        )
                    }
                }
            }

            if (state.loading) {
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

            Text(
                text = state.status,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(vertical = 8.dp)
            )
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomPadding)
        ) {
            if (state.items.isEmpty() && !state.loading) {
                item {
                    EmptyState(
                        icon = Icons.TwoTone.FolderOff,
                        title = "这个目录是空的",
                        subtitle = "返回上一级看看别的目录"
                    )
                }
            }
            items(
                items = state.items,
                key = { System.identityHashCode(it) }
            ) { entry ->
                FsRow(entry = entry, onClick = { state.onEntry(scope, entry) })
            }
        }
    }
}

@Composable
private fun FsRow(entry: FsBrowser.FsEntry, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(scheme.surfaceContainer.copy(alpha = LocalCardAlpha.current))
            .border(
                1.dp,
                scheme.outlineVariant.copy(alpha = 0.3f),
                RoundedCornerShape(20.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = if (entry.dir) Icons.TwoTone.Folder
            else Icons.AutoMirrored.TwoTone.InsertDriveFile,
            contentDescription = null,
            tint = if (entry.dir) scheme.primary else scheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp)
        )
        Text(
            text = entry.name,
            style = MaterialTheme.typography.bodyLarge,
            color = scheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = if (entry.dir) "" else RangeClient.humanSize(entry.size),
            style = MaterialTheme.typography.labelMedium,
            color = scheme.onSurfaceVariant
        )
        if (entry.dir) {
            Icon(
                imageVector = Icons.TwoTone.ChevronRight,
                contentDescription = null,
                tint = scheme.onSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.size(16.dp)
            )
        }
    }
}
