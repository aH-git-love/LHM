package com.lhm.app.ui.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

fun toast(context: Context, message: String) {
    runCatching { Toast.makeText(context, message, Toast.LENGTH_SHORT).show() }
}

fun copyText(context: Context, label: String, text: String) {
    if (text.isBlank()) {
        toast(context, "没有可复制的内容")
        return
    }
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    manager?.setPrimaryClip(ClipData.newPlainText(label, text))
    toast(context, "$label 已复制")
}

fun openUrl(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }.onFailure {
        toast(context, "打不开链接：$url")
    }
}

/** 用系统分享面板发一个或多个文件 */
fun shareFiles(context: Context, title: String, files: List<File>) {
    val real = files.filter { it.isFile && it.length() > 0 }
    if (real.isEmpty()) return
    runCatching {
        val uris = real.map {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", it)
        }
        val send = Intent(
            if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE
        ).apply {
            type = "*/*"
            if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris[0])
            else putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, title))
    }.onFailure {
        toast(context, "分享失败")
    }
}

/** 过滤文件名中的非法字符 */
fun safeFileName(raw: String, fallback: String, limit: Int = 60): String {
    val safe = raw.replace(Regex("[\\\\/:*?\"<>|\\n\\r]"), "_").trim().take(limit)
    return safe.ifBlank { fallback }
}
