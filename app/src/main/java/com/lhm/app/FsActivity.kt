package com.lhm.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fj.imgextract.DesktopCore
import com.fj.imgextract.FsBrowser
import com.fj.imgextract.RangeClient
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.progressindicator.LinearProgressIndicator
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

/**
 * 文件系统浏览页 —— 桌面版那个「进分区看目录树」的手机版。
 *
 * 传进来的 extras：
 *   [EXTRA_SOURCE]  源（URL 或本地路径），必填
 *   [EXTRA_UNIT]    单元下标（[DesktopCore.units] 的位置），-1 表示整个镜像当 FS
 *
 * 能力：
 *   点目录进去  /  点文件单个提取  /  右上角菜单「导出本目录」整目录递归导出
 *   导出过程中右上角出现「取消」，点了立刻停在当前文件
 */
class FsActivity : AppCompatActivity() {

    private lateinit var bar: MaterialToolbar
    private lateinit var tvPath: TextView
    private lateinit var tvCount: TextView
    private lateinit var tvStatus: TextView
    private lateinit var progress: LinearProgressIndicator
    private lateinit var recycler: RecyclerView
    private lateinit var empty: TextView

    /** 单线程执行器：取消时直接 shutdownNow，再换一个新的 */
    private var worker = Executors.newSingleThreadExecutor()

    private var fs: FsBrowser.Fs? = null
    private var core: DesktopCore? = null
    private var unitIndex = -1

    private val stack = ArrayDeque<String>()
    private var current = "/"

    /** 导出取消标记，工作线程每个文件检查一次 */
    @Volatile
    private var cancelled = false

    /** 上一次导出的目录，用于「分享上一次导出」 */
    private var lastOutDir: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_fs)

        bar = findViewById(R.id.fsBar)
        tvPath = findViewById(R.id.tvPath)
        tvCount = findViewById(R.id.tvCount)
        tvStatus = findViewById(R.id.fsStatus)
        progress = findViewById(R.id.fsProgress)
        recycler = findViewById(R.id.fsList)
        empty = findViewById(R.id.fsEmpty)

        bar.setNavigationOnClickListener { finish() }
        bar.inflateMenu(R.menu.fs_menu)
        bar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_export_dir -> {
                    exportDir(current); true
                }
                R.id.action_cancel -> {
                    cancelled = true
                    tvStatus.text = "正在取消…"
                    true
                }
                R.id.action_share_last -> {
                    lastOutDir?.let { shareDir(it) }; true
                }
                else -> false
            }
        }

        recycler.layoutManager = LinearLayoutManager(this)
        recycler.adapter = FsAdapter(::onEntry)

        val source = intent.getStringExtra(EXTRA_SOURCE)
        unitIndex = intent.getIntExtra(EXTRA_UNIT, -1)
        if (source.isNullOrBlank()) {
            toast("缺少源参数")
            finish()
            return
        }
        installBack()
        load(source)
    }

    override fun onDestroy() {
        cancelled = true
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun menuItem(id: Int) = bar.menu.findItem(id)

    private fun setBusy(on: Boolean) {
        menuItem(R.id.action_cancel)?.isVisible = on
        menuItem(R.id.action_export_dir)?.isVisible = !on
    }

    private fun load(source: String) {
        progress.visibility = View.VISIBLE
        tvStatus.text = "打开源…"
        worker.execute {
            try {
                val disk = Source.open(this, source)
                val c = DesktopCore({ line -> runOnUi { tvStatus.text = line } }, cacheDir)
                runOnUi { tvStatus.text = "识别中… ${RangeClient.humanSize(disk.size())}" }

                val f: FsBrowser.Fs? = if (unitIndex >= 0) {
                    c.load(disk, source)
                    val u = c.units.getOrNull(unitIndex)
                    if (u == null) null else c.openFs(u)
                } else {
                    c.load(disk, source)
                    c.openWholeFs()
                }

                if (f == null) {
                    runOnUi {
                        progress.visibility = View.GONE
                        tvStatus.text = "这个位置没有可浏览的文件系统"
                    }
                    return@execute
                }
                core = c
                runOnUi {
                    fs = f
                    bar.title = if (unitIndex >= 0) "浏览 · 单元 $unitIndex" else "浏览 · 整个镜像"
                    goto("/")
                }
            } catch (e: Exception) {
                Log.e(TAG, "open fs fail", e)
                runOnUi {
                    progress.visibility = View.GONE
                    tvStatus.text = "打开失败: ${e.message}"
                }
            }
        }
    }

    private fun goto(dir: String) {
        val f = fs ?: return
        progress.isIndeterminate = true
        progress.visibility = View.VISIBLE
        tvStatus.text = "读 $dir …"
        worker.execute {
            try {
                val list = f.list(dir)
                runOnUi {
                    current = dir
                    tvPath.text = dir
                    val dirs = list.count { it.dir }
                    val files = list.size - dirs
                    tvCount.text = "$dirs 目录 · $files 文件"
                    recycler.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
                    empty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
                    (recycler.adapter as FsAdapter).submit(list)
                    progress.visibility = View.GONE
                    tvStatus.text = "${list.size} 项"
                }
            } catch (e: Exception) {
                runOnUi {
                    progress.visibility = View.GONE
                    tvStatus.text = "读目录失败: ${e.message}"
                }
            }
        }
    }

    private fun onEntry(e: FsBrowser.FsEntry) {
        if (e.dir) {
            stack.addLast(current)
            goto(join(current, e.name))
        } else {
            extractOne(e)
        }
    }

    private fun back() {
        if (stack.isEmpty()) {
            if (current != "/") goto("/") else finish()
            return
        }
        goto(stack.removeLast())
    }

    /** 返回键：先回上一级目录，到头再退出（兼容 Android 13+ 的预测式返回）。 */
    private fun installBack() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (cancelled) return
                if (stack.isEmpty() && current == "/") {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                } else {
                    back()
                }
            }
        })
    }

    // ==================== 单个文件 ====================

    private fun extractOne(e: FsBrowser.FsEntry) {
        val f = fs ?: return
        val dir = File(getExternalFilesDir(null), "fs_" + System.currentTimeMillis() / 1000)
        dir.mkdirs()
        progress.isIndeterminate = true
        progress.visibility = View.VISIBLE
        tvStatus.text = "提取 ${e.name} …"

        worker.execute {
            try {
                val out = File(dir, sanitize(e.name.ifEmpty { "file" }))
                FileOutputStream(out).use { f.readFileTo(e.path, it) }
                runOnUi {
                    progress.visibility = View.GONE
                    tvStatus.text = "已提取 ${out.name}  ${RangeClient.humanSize(out.length())}"
                    share(out)
                }
            } catch (ex: Exception) {
                Log.e(TAG, "extract fail", ex)
                runOnUi {
                    progress.visibility = View.GONE
                    tvStatus.text = "提取失败: ${ex.message}"
                }
            }
        }
    }

    // ==================== 整目录递归导出 ====================

    /** 收集目录下所有文件（相对路径 → 条目），有深度与数量上限，防炸。 */
    private fun collect(f: FsBrowser.Fs, root: String): List<Pair<String, FsBrowser.FsEntry>> {
        val out = ArrayList<Pair<String, FsBrowser.FsEntry>>()
        val queue = ArrayDeque<Pair<String, Int>>()   // 路径 + 深度
        val seen = HashSet<String>()
        queue.addLast(root to 0)
        while (queue.isNotEmpty() && out.size < MAX_FILES) {
            val (dir, depth) = queue.removeFirst()
            if (depth > MAX_DEPTH || !seen.add(dir)) continue
            val list = try {
                f.list(dir)
            } catch (e: Exception) {
                Log.w(TAG, "跳过 $dir: ${e.message}")
                continue
            }
            for (e in list) {
                val path = join(dir, e.name)
                if (e.dir) {
                    queue.addLast(path to depth + 1)
                } else {
                    val rel = if (root == "/") path.trimStart('/') else
                        path.removePrefix(root).trimStart('/')
                    out.add(rel to e)
                }
            }
        }
        return out
    }

    private fun exportDir(root: String) {
        val f = fs ?: return
        if (cancelled) return
        val stamp = System.currentTimeMillis() / 1000
        val outRoot = File(getExternalFilesDir(null), "dir_$stamp")
        setBusy(true)
        progress.isIndeterminate = true
        progress.visibility = View.VISIBLE
        tvStatus.text = "统计 $root …"

        worker.execute {
            val files = try {
                collect(f, root)
            } catch (e: Exception) {
                Log.e(TAG, "collect fail", e)
                runOnUi {
                    setBusy(false); progress.visibility = View.GONE
                    tvStatus.text = "统计失败: ${e.message}"
                }
                return@execute
            }

            if (files.isEmpty()) {
                runOnUi {
                    setBusy(false); progress.visibility = View.GONE
                    tvStatus.text = "这个目录没有文件"
                }
                return@execute
            }

            runOnUi {
                progress.isIndeterminate = false
                progress.max = files.size
                progress.progress = 0
                tvStatus.text = "共 ${files.size} 个文件，开始导出…"
            }

            var ok = 0
            var bad = 0
            var bytes = 0L
            for ((i, pair) in files.withIndex()) {
                if (cancelled) break
                val (rel, e) = pair
                try {
                    val target = safeTarget(outRoot, rel)
                    target.parentFile?.mkdirs()
                    FileOutputStream(target).use { f.readFileTo(e.path, it) }
                    ok++
                    bytes += target.length()
                    runOnUi {
                        progress.progress = i + 1
                        tvStatus.text = "导出 ${i + 1}/${files.size} · $rel"
                    }
                } catch (ex: Exception) {
                    bad++
                    Log.w(TAG, "导出失败 $rel: ${ex.message}")
                }
            }

            val stopped = cancelled
            cancelled = false
            runOnUi {
                setBusy(false)
                progress.visibility = View.GONE
                lastOutDir = outRoot
                menuItem(R.id.action_share_last)?.isVisible = ok > 0
                val head = if (stopped) "已取消" else "导出完成"
                tvStatus.text = "$head：$ok 成功" +
                        (if (bad > 0) "，$bad 失败" else "") +
                        "，共 ${RangeClient.humanSize(bytes)}"
                if (ok > 0 && !stopped) shareDir(outRoot)
            }
        }
    }

    /** 相对路径拼到输出根目录，逐段做安全处理，绝不超出 outRoot。 */
    private fun safeTarget(outRoot: File, rel: String): File {
        var cur = outRoot
        val segs = rel.split('/').filter { it.isNotEmpty() }
        for ((i, seg) in segs.withIndex()) {
            val name = sanitize(seg)
            cur = if (i == segs.size - 1) File(cur, name) else File(cur, name)
        }
        val canonicalRoot = outRoot.canonicalPath
        val canonical = cur.canonicalPath
        if (!canonical.startsWith(canonicalRoot + File.separator) && canonical != canonicalRoot) {
            throw IllegalStateException("路径越界: $rel")
        }
        return cur
    }

    private fun shareDir(dir: File) {
        try {
            val files = dir.walkTopDown().filter { it.isFile && it.length() > 0 }.take(200).toList()
            if (files.isEmpty()) return
            val uris = files.map {
                FileProvider.getUriForFile(this, "$packageName.fileprovider", it)
            }
            val send = Intent(
                if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE
            ).apply {
                type = "*/*"
                if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris[0])
                else putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, "分享 ${dir.name}（${files.size} 个文件）"))
        } catch (e: Exception) {
            Log.w(TAG, "share dir fail: ${e.message}")
        }
    }

    private fun share(file: File) {
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val i = Intent(Intent.ACTION_SEND).apply {
                type = "*/*"
                putExtra(Intent.EXTRA_STREAM, uri as Uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(i, "分享 ${file.name}"))
        } catch (_: Exception) {
        }
    }

    private fun runOnUi(block: () -> Unit) = runOnUiThread { if (!isFinishing) block() }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()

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

    companion object {
        private const val TAG = "FsActivity"
        private const val MAX_FILES = 20000
        private const val MAX_DEPTH = 24

        const val EXTRA_SOURCE = "source"
        const val EXTRA_UNIT = "unit"

        fun intentFor(ctx: android.content.Context, source: String, unit: Int): Intent =
            Intent(ctx, FsActivity::class.java)
                .putExtra(EXTRA_SOURCE, source)
                .putExtra(EXTRA_UNIT, unit)
    }

    // ============ Adapter ============

    private class FsAdapter(val onClick: (FsBrowser.FsEntry) -> Unit) :
        RecyclerView.Adapter<FsAdapter.VH>() {

        private val data = ArrayList<FsBrowser.FsEntry>()

        fun submit(list: List<FsBrowser.FsEntry>) {
            data.clear()
            data.addAll(list.sortedWith(compareBy({ !it.dir }, { it.name.lowercase() })))
            notifyDataSetChanged()
        }

        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val icon: ImageView = v.findViewById(R.id.ivIcon)
            val name: TextView = v.findViewById(R.id.tvFsName)
            val info: TextView = v.findViewById(R.id.tvFsInfo)
            val size: TextView = v.findViewById(R.id.tvFsSize)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(LayoutInflater.from(parent.context).inflate(R.layout.item_fs, parent, false))

        override fun getItemCount() = data.size

        override fun onBindViewHolder(h: VH, position: Int) {
            val e = data[position]
            h.name.text = e.name
            h.icon.setImageResource(if (e.dir) R.drawable.ic_folder else R.drawable.ic_file)
            h.size.text = if (e.dir) "" else RangeClient.humanSize(e.size)
            h.info.visibility = View.GONE
            h.itemView.setOnClickListener { onClick(e) }
        }
    }
}
