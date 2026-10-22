package com.lhm.app

import android.content.Context
import android.net.Uri
import com.fj.imgextract.RangeClient
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * Android 侧的统一入口：把「用户输入的东西」变成核心认识的 [RangeClient.Disk]。
 *
 * 三种来源：
 *   http(s)://   远程 Range     -> DesktopCore.open
 *   本地路径       RandomAccessFile -> DesktopCore.open
 *   content://    文件选择器给的 -> 见 [AndroidDisk]
 */
object Source {

    fun open(ctx: Context, raw: String): RangeClient.Disk {
        val t = raw.trim()
        return if (t.startsWith("content://", ignoreCase = true)) {
            AndroidDisk.open(ctx, Uri.parse(t))
        } else {
            DesktopCoreOpen(t)
        }
    }

    private fun DesktopCoreOpen(t: String): RangeClient.Disk =
        com.fj.imgextract.DesktopCore.open(t)

    /** 输入是不是能用一次就完事（content:// 需要重新授权，提示用） */
    fun isTransient(raw: String): Boolean =
        raw.trim().startsWith("content://", ignoreCase = true)
}

/**
 * content:// 的只读随机访问盘。
 *
 * 优先走 [FileChannel]：DocumentsProvider 给的 fd 大多数是普通文件，
 * `channel.read(buf, position)` 不移动游标，多个线程同时读也安全。
 *
 * 硬链接/管道这类不可随机读的，退化成「复制到 cache 再当普通文件读」——
 * 只有无法 seek 时才走这条，正常相册/文件管理器不会。
 */
class AndroidDisk private constructor(
    private val channel: FileChannel?,
    private val raf: RandomAccessFile?,
    private val length: Long
) : RangeClient.Disk {

    override fun size(): Long = length

    override fun read(offset: Long, length: Int): ByteArray {
        if (offset < 0 || length <= 0 || offset >= this.length) return ByteArray(0)
        val span = this.length - offset
        if (span <= 0) return ByteArray(0)
        val want = if (length.toLong() > span) span.toInt() else length

        val buf = ByteBuffer.allocate(want)
        if (channel != null) {
            var pos = offset
            while (buf.hasRemaining()) {
                val n = channel.read(buf, pos)
                if (n <= 0) break
                pos += n
            }
        } else if (raf != null) {
            synchronized(raf) {
                raf.seek(offset)
                val tmp = ByteArray(want)
                var off = 0
                while (off < want) {
                    val n = raf.read(tmp, off, want - off)
                    if (n < 0) break
                    off += n
                }
                return if (off == want) tmp else tmp.copyOf(off)
            }
        }
        return if (buf.position() == want) buf.array() else buf.array().copyOf(buf.position())
    }

    override fun read(offset: Long, length: Long): ByteArray {
        if (length > Int.MAX_VALUE) throw IOException("单次读取过大: $length")
        return read(offset, length.toInt())
    }

    companion object {
        fun open(ctx: Context, uri: Uri): RangeClient.Disk {
            // 1) 试 fd + channel（可随机读，不落盘）
            try {
                val pfd = ctx.contentResolver.openFileDescriptor(uri, "r")
                if (pfd != null) {
                    val statSize = pfd.statSize
                    val fis = FileInputStream(pfd.fileDescriptor)
                    val ch = fis.channel
                    if (statSize > 0 && ch != null && ch.size() == statSize) {
                        return AndroidDisk(ch, null, statSize)
                    }
                    // 尺寸不明或不是普通文件，走复制
                    fis.close()
                    pfd.close()
                }
            } catch (_: Exception) {
                // 落到复制分支
            }

            // 2) 复制到 cache，再当普通文件
            val dir = File(ctx.cacheDir, "src").apply { mkdirs() }
            val dst = File(dir, "src_" + System.currentTimeMillis() + ".bin")
            val total = ctx.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(dst).use { out ->
                    val buf = ByteArray(1 shl 16)
                    var n: Long = 0
                    while (true) {
                        val r = input.read(buf)
                        if (r < 0) break
                        out.write(buf, 0, r)
                        n += r
                    }
                    n
                }
            } ?: throw IOException("打不开内容: $uri")

            val r = RandomAccessFile(dst, "r")
            return AndroidDisk(null, r, total)
        }
    }
}
