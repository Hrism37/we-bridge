package com.webridge.app.data

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * MPKG 容器读写。
 *
 * 布局（小端）：
 *   int32 magicLen
 *   byte[magicLen] magic       "PKGM0020" 场景 / "PKGM0014" 视频
 *   int32 count
 *   count × { int32 pathLen, byte[pathLen] path, int32 offset, int32 length }
 *   payload
 *
 * 写入时条目按 path 升序排列，offset 相对 payload 段起点。
 * 读取用于导出自检与本地 MPKG 浏览。
 */
object Mpkg {

    const val MAGIC_SCENE = "PKGM0020"
    const val MAGIC_VIDEO = "PKGM0014"

    /** 官方客户端 2.9.8 新增的魔数，只出现在字符串表里，暂不支持写入。 */
    const val MAGIC_SCENE_V21 = "PKGM0021"

    const val MIME_MPKG = "application/vnd.mpkg"
    const val WE_PACKAGE = "io.wallpaperengine.weclient"
    const val WE_IMPORT_ACTIVITY = "io.wallpaperengine.weclient.BrowseActivity"

    /** 单包上限，官方格式里 offset/length 都是 int32。 */
    const val MAX_PACKAGE_BYTES = 4L * 1024 * 1024 * 1024 - 1

    data class Entry(val path: String, val offset: Long, val length: Long)

    data class Package(
        val magic: String,
        val entries: List<Entry>,
        val payloadStart: Long,
    ) {
        val isScene: Boolean get() = magic.startsWith("PKGM0020") || magic.startsWith("PKGM0021")
        val totalBytes: Long
            get() = entries.maxOfOrNull { it.offset + it.length } ?: 0L
    }

    class FormatException(message: String) : IllegalArgumentException(message)

    // ---------------------------------------------------------------- 读

    fun read(file: File): Package {
        RandomAccessFile(file, "r").use { raf ->
            if (raf.length() < 8) throw FormatException("文件太小")
            val magicLen = raf.readIntLE()
            if (magicLen !in 1..64) throw FormatException("魔数长度异常：$magicLen")
            val magic = ByteArray(magicLen).also { raf.readFully(it) }
                .toString(Charsets.US_ASCII)
            if (!magic.startsWith("PKGM")) throw FormatException("不是 MPKG：$magic")

            val count = raf.readIntLE()
            if (count < 0 || count > 1_000_000) throw FormatException("条目数异常：$count")

            val entries = ArrayList<Entry>(count)
            repeat(count) {
                val pathLen = raf.readIntLE()
                if (pathLen !in 1..4096) throw FormatException("路径长度异常：$pathLen")
                val path = ByteArray(pathLen).also { raf.readFully(it) }.toString(Charsets.UTF_8)
                val offset = raf.readIntLE().toLong() and 0xFFFFFFFFL
                val length = raf.readIntLE().toLong() and 0xFFFFFFFFL
                entries += Entry(path, offset, length)
            }
            return Package(magic, entries, raf.filePointer)
        }
    }

    // ---------------------------------------------------------------- 写

    /**
     * 把一个目录下的所有文件打进 MPKG。
     *
     * @param payloadProvider 给定相对路径，返回该文件的字节来源；允许延迟生成，避免整包驻留内存。
     */
    fun write(
        output: File,
        magic: String,
        files: List<String>,
        payloadProvider: (String) -> Payload,
    ) {
        require(magic.startsWith("PKGM")) { "非法魔数：$magic" }
        val sorted = files.sorted()

        // 先算索引长度，再顺序落盘。
        var indexSize = 4 + magic.length + 4
        sorted.forEach { indexSize += 4 + it.toByteArray(Charsets.UTF_8).size + 8 }

        val payloads = sorted.map(payloadProvider)
        val total = indexSize.toLong() + payloads.sumOf { it.length }
        if (total > MAX_PACKAGE_BYTES) throw FormatException("超过 4GiB 上限")

        var offset = 0L
        output.outputStream().buffered(64 * 1024).use { out ->
            out.writeIntLE(magic.length)
            out.write(magic.toByteArray(Charsets.US_ASCII))
            out.writeIntLE(sorted.size)

            sorted.forEachIndexed { i, path ->
                val nameBytes = path.toByteArray(Charsets.UTF_8)
                out.writeIntLE(nameBytes.size)
                out.write(nameBytes)
                out.writeIntLE(offset.toInt())
                out.writeIntLE(payloads[i].length.toInt())
                offset += payloads[i].length
            }

            payloads.forEachIndexed { i, payload ->
                payload.writeTo(out) { sorted[i] }
            }
        }
    }

    /** 导出：把 MPKG 拆成目录树。 */
    fun extract(packageFile: File, destDir: File, onEntry: (String, Long) -> Unit = { _, _ -> }) {
        val pkg = read(packageFile)
        destDir.mkdirs()
        RandomAccessFile(packageFile, "r").use { raf ->
            val buffer = ByteArray(256 * 1024)
            pkg.entries.forEach { entry ->
                val target = File(destDir, entry.path)
                // 防目录穿越
                if (!target.canonicalPath.startsWith(destDir.canonicalPath + File.separator)) {
                    throw FormatException("非法路径：${entry.path}")
                }
                target.parentFile?.mkdirs()
                raf.seek(pkg.payloadStart + entry.offset)
                var remaining = entry.length
                target.outputStream().buffered(64 * 1024).use { out ->
                    while (remaining > 0) {
                        val n = minOf(remaining, buffer.size.toLong()).toInt()
                        raf.readFully(buffer, 0, n)
                        out.write(buffer, 0, n)
                        remaining -= n
                    }
                }
                onEntry(entry.path, entry.length)
            }
        }
    }
}

/** payload 来源，延迟读取以便大文件不驻留内存。 */
interface Payload {
    val length: Long
    fun writeTo(out: java.io.OutputStream, path: () -> String)
}

class FilePayload(private val file: File) : Payload {
    override val length: Long get() = file.length()
    override fun writeTo(out: java.io.OutputStream, path: () -> String) {
        file.inputStream().buffered(64 * 1024).use { it.copyTo(out, 64 * 1024) }
    }
}

class BytesPayload(private val bytes: ByteArray) : Payload {
    override val length: Long get() = bytes.size.toLong()
    override fun writeTo(out: java.io.OutputStream, path: () -> String) = out.write(bytes)
}

// ---------------------------------------------------------------- 小端工具

private fun java.io.RandomAccessFile.readIntLE(): Int {
    val b = ByteArray(4).also { readFully(it) }
    return (b[0].toInt() and 0xFF) or
        ((b[1].toInt() and 0xFF) shl 8) or
        ((b[2].toInt() and 0xFF) shl 16) or
        ((b[3].toInt() and 0xFF) shl 24)
}

private fun java.io.OutputStream.writeIntLE(v: Int) {
    write(v and 0xFF)
    write((v ushr 8) and 0xFF)
    write((v ushr 16) and 0xFF)
    write((v ushr 24) and 0xFF)
}

internal fun ByteArray.intLE(at: Int): Int =
    (this[at].toInt() and 0xFF) or
        ((this[at + 1].toInt() and 0xFF) shl 8) or
        ((this[at + 2].toInt() and 0xFF) shl 16) or
        ((this[at + 3].toInt() and 0xFF) shl 24)

internal fun ByteBuffer.le(): ByteBuffer = order(ByteOrder.LITTLE_ENDIAN)
