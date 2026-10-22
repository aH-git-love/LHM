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
 * 点目录进去，点文件直接提取到 app 外部目录再弹分享。
 */
class FsActivity : AppCompatActivity() {

    private lateinit var bar: MaterialToolbar
    private lateinit var tvPath: TextView
    private lateinit var tvCount: TextView
    private lateinit var tvStatus: TextView
    private lateinit var progress: LinearProgressIndicator
    private lateinit var recycler: RecyclerView
    private lateinit var empty: TextView

    private val worker = Executors.newSingleThreadExecutor()
    private var fs: FsBrowser.Fs? = null
    private var core: DesktopCore? = null
    private var unitIndex = -1

    private val stack = ArrayDeque<String>()
    private var current = "/"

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
        worker.shutdownNow()
        super.onDestroy()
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
            extract(e)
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
                if (stack.isEmpty() && current == "/") {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                } else {
                    back()
                }
            }
        })
    }

    private fun extract(e: FsBrowser.FsEntry) {
        val f = fs ?: return
        val dir = File(getExternalFilesDir(null), "fs_" + System.currentTimeMillis() / 1000)
        dir.mkdirs()
        progress.visibility = View.VISIBLE
        progress.isIndeterminate = true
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

    private fun sanitize(name: String): String =
        name.replace('/', '_').replace('\u0000', '_').let {
            if (it == "." || it == "..") "_" else it
        }

    companion object {
        private const val TAG = "FsActivity"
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
