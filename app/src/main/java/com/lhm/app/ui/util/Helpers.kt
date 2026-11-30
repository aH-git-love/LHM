package com.lhm.app.ui.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast

fun copyText(context: Context, label: String, text: String) {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    manager?.setPrimaryClip(ClipData.newPlainText(label, text))
    toast(context, "$label 已复制")
}

fun toast(context: Context, message: String) {
    runCatching { Toast.makeText(context, message, Toast.LENGTH_SHORT).show() }
}

/** 过滤文件名中的非法字符 */
fun safeFileName(raw: String, fallback: String, limit: Int = 60): String {
    val safe = raw.replace(Regex("[\\\\/:*?\"<>|\\n\\r]"), "_").trim().take(limit)
    return safe.ifBlank { fallback }
}

fun openUrl(context: Context, url: String) {
    runCatching {
        context.startActivity(
            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
        )
    }.onFailure { toast(context, "打不开链接：$url") }
}

/** 用系统分享面板发一个或多个文件 */
fun shareFiles(context: Context, title: String, files: List<java.io.File>) {
    val real = files.filter { it.isFile && it.length() > 0 }
    if (real.isEmpty()) return
    runCatching {
        val uris = real.map {
            androidx.core.content.FileProvider.getUriForFile(
                context, "${context.packageName}.fileprovider", it
            )
        }
        val send = android.content.Intent(
            if (uris.size == 1) android.content.Intent.ACTION_SEND
            else android.content.Intent.ACTION_SEND_MULTIPLE
        ).apply {
            type = "*/*"
            if (uris.size == 1) putExtra(android.content.Intent.EXTRA_STREAM, uris[0])
            else putParcelableArrayListExtra(android.content.Intent.EXTRA_STREAM, ArrayList(uris))
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(android.content.Intent.createChooser(send, title))
    }.onFailure { toast(context, "分享失败") }
}
