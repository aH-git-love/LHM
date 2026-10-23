package com.lhm.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fj.imgextract.DesktopCore
import com.fj.imgextract.FsBrowser
import com.fj.imgextract.RangeClient
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.progressindicator.LinearProgressIndicator
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

/**
 * 镜像提取页：把 image-extract 的解析内核接到 LHM 的 Material 3 界面上。
 *
 * 和桌面版跑的是同一套 [DesktopCore]（payload / LP / zip / tar / 7z / sparse / 分区表 / 文件系统），
 * 只是把 JTable 换成了 RecyclerView，把 Worker 换成了单线程 Executor。
 *
 * 两条路：
 *   1. 条目提取 —— 打包/容器里的文件，勾选批量导出
 *   2. 文件浏览 —— 进分区看目录树，见 [FsActivity]
 */
class ExtractFragment : Fragment() {

    private lateinit var editUrl: EditText
    private lateinit var btnParse: MaterialButton
    private lateinit var btnLocal: MaterialButton
    private lateinit var cardStatus: MaterialCardView
    private lateinit var tvStatus: TextView
    private lateinit var progressBar: LinearProgressIndicator
    private lateinit var tvListLabel: TextView
    private lateinit var layoutTools: View
    private lateinit var recycler: RecyclerView
    private lateinit var adapter: EntryAdapter
    private lateinit var btnExtract: MaterialButton

    private lateinit var unitBox: View
    private lateinit var unitRecycler: RecyclerView
    private lateinit var unitAdapter: UnitAdapter
    private lateinit var btnBrowseWhole: MaterialButton
    private lateinit var btnCancel: MaterialButton

    /** 解析/提取中途取消 */
    @Volatile
    private var cancelled = false

    private var worker = Executors.newSingleThreadExecutor()
    private var core: DesktopCore? = null
    private var sourceText = ""
    private var shown: List<DesktopCore.Entry> = emptyList()
    private var filter: String = ""

    private val pickFile =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
            if (res.resultCode != android.app.Activity.RESULT_OK) return@registerForActivityResult
            val uri: Uri = res.data?.data ?: return@registerForActivityResult
            try {
                requireContext().contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
            }
            editUrl.setText(uri.toString())
            parse()
        }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, s: Bundle?): View =
        inflater.inflate(R.layout.fragment_extract, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        editUrl = view.findViewById(R.id.editUrl)
        btnParse = view.findViewById(R.id.btnParse)
        btnLocal = view.findViewById(R.id.btnLocal)
        cardStatus = view.findViewById(R.id.cardStatus)
        tvStatus = view.findViewById(R.id.tvStatus)
        progressBar = view.findViewById(R.id.progressBar)
        tvListLabel = view.findViewById(R.id.tvListLabel)
        layoutTools = view.findViewById(R.id.layoutTools)
        recycler = view.findViewById(R.id.recycler)
        btnExtract = view.findViewById(R.id.btnExtract)
        unitBox = view.findViewById(R.id.unitBox)
        unitRecycler = view.findViewById(R.id.unitRecycler)
        btnBrowseWhole = view.findViewById(R.id.btnBrowseWhole)
        btnCancel = view.findViewById(R.id.btnCancel)
        btnCancel.setOnClickListener { cancelWork() }

        adapter = EntryAdapter { refreshButton() }
        recycler.layoutManager = LinearLayoutManager(requireContext())
        recycler.adapter = adapter

        unitAdapter = UnitAdapter { unit -> openUnit(unit) }
        unitRecycler.layoutManager = LinearLayoutManager(requireContext())
        unitRecycler.adapter = unitAdapter

        btnParse.setOnClickListener { parse() }
        btnLocal.setOnClickListener {
            pickFile.launch(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        }
        btnBrowseWhole.setOnClickListener {
            if (core != null) {
                startActivity(FsActivity.intentFor(requireContext(), sourceText, -1))
            }
        }

        view.findViewById<View>(R.id.btnAll).setOnClickListener {
            adapter.setAll { true }
            refreshButton()
        }
        view.findViewById<View>(R.id.btnNone).setOnClickListener {
            adapter.setAll { false }
            refreshButton()
        }
        view.findViewById<View>(R.id.btnInvert).setOnClickListener {
            adapter.invert()
            refreshButton()
        }
        btnExtract.setOnClickListener { extractSelected() }

        view.findViewById<View>(R.id.chipBoot).setOnClickListener { quick("boot") }
        view.findViewById<View>(R.id.chipImg).setOnClickListener { quick(".img") }
        view.findViewById<View>(R.id.chipPayload).setOnClickListener { quick("payload") }
        view.findViewById<View>(R.id.chipSuper).setOnClickListener { quick("super") }
        view.findViewById<View>(R.id.chipAll).setOnClickListener { quick("") }
    }

    override fun onDestroyView() {
        worker.shutdownNow()
        super.onDestroyView()
    }

    // ================= 解析 =================

    private fun parse() {
        val raw = editUrl.text?.toString()?.trim().orEmpty()
        if (raw.isEmpty()) {
            toast("先填个直链或选个本地文件")
            return
        }
        sourceText = raw
        cancelled = false
        Log.i(TAG, "parse start: $raw")
        busy(true, "连接中…")
        showStatus("正在打开源…")

        worker.execute {
            try {
                val disk = Source.open(requireContext(), raw)
                val label = if (raw.startsWith("http")) raw else File(raw).name
                runOnUi { showStatus("已连接 ${RangeClient.humanSize(disk.size())}，解析中…") }

                val c = DesktopCore({ line -> runOnUi { showStatus(line) } }, requireContext().cacheDir)
                c.load(disk, label)
                Log.i(TAG, "parse ok: kind=${c.kind} entries=${c.entries.size} units=${c.units.size}")

                if (cancelled) return@execute
                runOnUi {
                    core = c
                    filter = ""
                    rebind()
                    bindUnits(c.units)
                    busy(false, "解析完成")
                    showStatus(
                        "${c.kind} · ${c.entries.size} 个条目 · ${c.units.size} 个可浏览单元"
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "parse fail", e)
                runOnUi {
                    busy(false, "失败")
                    showStatus("解析失败: ${e.message}")
                }
            }
        }
    }

    // ================= 可浏览单元 =================

    private fun bindUnits(units: List<FsBrowser.Unit>) {
        unitAdapter.submit(units)
        val show = units.isNotEmpty()
        unitBox.visibility = if (show) View.VISIBLE else View.GONE
        view?.findViewById<View>(R.id.tvUnitLabel)?.visibility =
            if (show) View.VISIBLE else View.GONE
        btnBrowseWhole.visibility = if (units.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun openUnit(u: FsBrowser.Unit) {
        val idx = core?.units?.indexOf(u) ?: -1
        startActivity(FsActivity.intentFor(requireContext(), sourceText, idx))
    }

    // ================= 列表 =================

    private fun quick(q: String) {
        filter = q
        rebind()
    }

    private fun rebind() {
        val c = core ?: return
        val f = filter.lowercase(Locale.ROOT)
        shown = if (f.isEmpty()) c.entries.filter { !it.dir }
        else c.entries.filter {
            !it.dir && (it.name.lowercase(Locale.ROOT).contains(f) ||
                    it.note.lowercase(Locale.ROOT).contains(f))
        }

        adapter.submit(shown)
        val visible = shown.isNotEmpty()
        recycler.visibility = if (visible) View.VISIBLE else View.GONE
        layoutTools.visibility = if (visible) View.VISIBLE else View.GONE
        tvListLabel.visibility = if (visible) View.VISIBLE else View.GONE
        tvListLabel.text = if (f.isEmpty()) "条目 · ${shown.size}"
        else "条目 · $f · ${shown.size}"
        refreshButton()
    }

    private fun refreshButton() {
        val n = adapter.checkedCount()
        btnExtract.text = if (n > 0) "提取 $n 项" else "提取选中"
        btnExtract.isEnabled = n > 0
    }

    // ================= 提取 =================

    private fun extractSelected() {
        core ?: return
        val targets = adapter.checkedEntries()
        if (targets.isEmpty()) {
            toast("先勾选要提取的条目")
            return
        }
        val dir = File(requireContext().getExternalFilesDir(null),
            "extract_" + System.currentTimeMillis() / 1000)
        dir.mkdirs()

        cancelled = false
        busy(true, "提取中 0/${targets.size}")
        progressBar.isIndeterminate = false
        progressBar.max = targets.size
        progressBar.progress = 0

        worker.execute {
            var ok = 0
            var bad = 0
            targets.forEachIndexed { i, e ->
                if (cancelled) return@forEachIndexed
                try {
                    val out = File(dir, uniqueName(dir, e.baseName()))
                    e.extractTo(out)
                    ok++
                    runOnUi {
                        progressBar.progress = i + 1
                        tvStatus.text = "提取中 ${i + 1}/${targets.size} · ${e.baseName()} " +
                                RangeClient.humanSize(out.length())
                    }
                } catch (ex: Exception) {
                    bad++
                    Log.e(TAG, "extract fail: ${e.name}", ex)
                    runOnUi { tvStatus.text = "失败 ${e.baseName()}: ${ex.message}" }
                }
            }
            val stopped = cancelled
            cancelled = false
            runOnUi {
                busy(false, "完成")
                progressBar.isIndeterminate = true
                val head = if (stopped) "已取消" else "提取完成"
                showStatus("$head: $ok 成功" + if (bad > 0) "，$bad 失败" else "")
                if (ok > 0 && !stopped) shareResult(dir)
            }
        }
    }

    private fun shareResult(dir: File) {
        try {
            val files = dir.listFiles()?.filter { it.isFile && it.length() > 0 }.orEmpty()
            if (files.isEmpty()) return
            val uris = files.map {
                FileProvider.getUriForFile(requireContext(),
                    "${requireContext().packageName}.fileprovider", it)
            }
            val send = Intent(
                if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE
            ).apply {
                type = "*/*"
                if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris[0])
                else putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, "分享提取结果"))
        } catch (_: Exception) {
        }
    }

    // ================= UI 小工具 =================

    private fun cancelWork() {
        cancelled = true
        worker.shutdownNow()
        worker = Executors.newSingleThreadExecutor()
        tvStatus.text = "正在取消…"
        busy(false, "已取消")
        progressBar.visibility = View.GONE
    }

    private fun busy(on: Boolean, text: String) {
        btnParse.isEnabled = !on
        btnLocal.isEnabled = !on
        btnCancel.visibility = if (on) View.VISIBLE else View.GONE
        btnExtract.isEnabled = !on && adapter.checkedCount() > 0
        progressBar.visibility = if (on) View.VISIBLE else View.GONE
        if (on) progressBar.isIndeterminate = true
        if (text.isNotEmpty()) tvStatus.text = text
    }

    private fun showStatus(text: String) {
        cardStatus.visibility = View.VISIBLE
        tvStatus.text = text
    }

    private fun runOnUi(block: () -> Unit) {
        val act = activity ?: return
        act.runOnUiThread { if (isAdded) block() }
    }

    private fun toast(msg: String) {
        activity?.let { Toast.makeText(it, msg, Toast.LENGTH_SHORT).show() }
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

    companion object {
        private const val TAG = "Extract"
        fun newInstance() = ExtractFragment()
    }

    // ================= 条目 Adapter =================

    private class EntryAdapter(val onChange: () -> Unit) : RecyclerView.Adapter<EntryAdapter.VH>() {

        private val data = ArrayList<DesktopCore.Entry>()
        private val checked = HashSet<Int>()

        fun submit(list: List<DesktopCore.Entry>) {
            data.clear()
            data.addAll(list)
            notifyDataSetChanged()
        }

        fun setAll(pred: (DesktopCore.Entry) -> Boolean) {
            checked.clear()
            data.forEach { if (pred(it)) checked.add(it.index) }
            notifyDataSetChanged()
        }

        fun invert() {
            data.forEach {
                if (checked.contains(it.index)) checked.remove(it.index) else checked.add(it.index)
            }
            notifyDataSetChanged()
        }

        fun checkedCount(): Int = data.count { checked.contains(it.index) }

        fun checkedEntries(): List<DesktopCore.Entry> = data.filter { checked.contains(it.index) }

        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val cb: MaterialCheckBox = v.findViewById(R.id.cbItem)
            val name: TextView = v.findViewById(R.id.tvName)
            val info: TextView = v.findViewById(R.id.tvInfo)
            val size: TextView = v.findViewById(R.id.tvSize)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(LayoutInflater.from(parent.context)
                .inflate(R.layout.item_extract, parent, false))

        override fun getItemCount(): Int = data.size

        override fun onBindViewHolder(h: VH, position: Int) {
            val e = data[position]
            h.name.text = e.baseName()
            h.info.text = buildString {
                append(e.group)
                if (e.note.isNotEmpty()) append(" · ").append(e.note)
            }
            h.size.text = RangeClient.humanSize(e.size)
            h.cb.setOnCheckedChangeListener(null)
            h.cb.isChecked = checked.contains(e.index)
            h.cb.setOnCheckedChangeListener { _, isChecked ->
                if (isChecked) checked.add(e.index) else checked.remove(e.index)
                onChange()
            }
            h.itemView.setOnClickListener { h.cb.isChecked = !h.cb.isChecked }
        }
    }

    // ================= 单元 Adapter =================

    private class UnitAdapter(val onClick: (FsBrowser.Unit) -> Unit) :
        RecyclerView.Adapter<UnitAdapter.VH>() {

        private val data = ArrayList<FsBrowser.Unit>()

        fun submit(list: List<FsBrowser.Unit>) {
            data.clear()
            data.addAll(list)
            notifyDataSetChanged()
        }

        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val name: TextView = v.findViewById(R.id.tvUnitName)
            val info: TextView = v.findViewById(R.id.tvUnitInfo)
            val size: TextView = v.findViewById(R.id.tvUnitSize)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(LayoutInflater.from(parent.context)
                .inflate(R.layout.item_unit, parent, false))

        override fun getItemCount() = data.size

        override fun onBindViewHolder(h: VH, position: Int) {
            val u = data[position]
            h.name.text = u.name
            h.info.text = buildString {
                append(u.kind)
                append(" · ")
                append(if (u.fsType.isNullOrEmpty()) "未知" else u.fsType)
                if (!u.note.isNullOrEmpty()) append(" · ").append(u.note)
            }
            h.size.text = RangeClient.humanSize(u.size)
            h.itemView.setOnClickListener { onClick(data[position]) }
        }
    }
}
