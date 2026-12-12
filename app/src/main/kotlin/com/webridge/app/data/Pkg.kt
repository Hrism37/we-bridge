package com.webridge.app.data

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Wallpaper Engine PKG 容器。
 *
 * 布局：
 *   char[32] magic      "PKGV0001" … "PKGV0024"（按版本递增后三位）
 *   int32    count
 *   count × { char[256] path（\0 补齐）, int32 offset, int32 length }
 *   payload，offset 相对 payload 段起点
 */
object Pkg {

    const val INDEX_ENTRY_BYTES = 256 + 4 + 4
    const val MAX_PACKAGE_BYTES = 4L * 1024 * 1024 * 1024 - 1

    data class Entry(val path: String, val offset: Long, val length: Long)

    data class Container(val magic: String, val entries: List<Entry>, val payloadStart: Long)

    class FormatException(message: String) : IllegalArgumentException(message)

    fun read(file: File): Container {
        RandomAccessFile(file, "r").use { raf ->
            if (raf.length() < 40) throw FormatException("文件太小")
            val head = ByteArray(32).also { raf.readFully(it) }
            val magic = String(head, Charsets.US_ASCII).trimEnd('\u0000')
            if (!magic.startsWith("PKGV") && !magic.startsWith("PKGM")) {
                throw FormatException("不是 PKG：$magic")
            }
            val count = raf.readIntLE()
            if (count < 0 || count > 500_000) throw FormatException("条目数异常：$count")

            val entries = ArrayList<Entry>(count)
            repeat(count) {
                val raw = ByteArray(256).also { raf.readFully(it) }
                val end = raw.indexOf(0).let { if (it < 0) 256 else it }
                val path = String(raw, 0, end, Charsets.UTF_8).replace('\\', '/')
                val offset = raf.readIntLE().toLong() and 0xFFFFFFFFL
                val length = raf.readIntLE().toLong() and 0xFFFFFFFFL
                entries += Entry(path, offset, length)
            }
            return Container(magic, entries, raf.filePointer)
        }
    }

    fun extract(pkgFile: File, destDir: File, onEntry: (String, Long) -> Unit = { _, _ -> }) {
        val container = read(pkgFile)
        destDir.mkdirs()
        RandomAccessFile(pkgFile, "r").use { raf ->
            val buffer = ByteArray(256 * 1024)
            container.entries.forEach { entry ->
                val safe = entry.path.trimStart('/').replace("..", "_")
                val target = File(destDir, safe)
                if (!target.canonicalPath.startsWith(destDir.canonicalPath + File.separator)) {
                    throw FormatException("非法路径：${entry.path}")
                }
                target.parentFile?.mkdirs()
                raf.seek(container.payloadStart + entry.offset)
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

    // ------------------------------------------------------------ TEX

    /** TEX 头里出现的像素格式。来源：repkg 的 TexFormat 枚举。 */
    enum class TexFormat(val id: Int, val label: String, val supported: Boolean) {
        RGBA8888(0, "RGBA8888", true),
        DXT5(4, "DXT5", true),
        DXT3(6, "DXT3", true),
        DXT1(7, "DXT1", true),
        RG88(8, "RG88", false),
        R8(9, "R8", false),

        // WallHub 的移动端扩展，官方桌面端不会产生。
        ETC2_RGBA8_LZ4(5, "ETC2_RGBA8(LZ4)", false),
        ;

        companion object {
            fun of(id: Int): TexFormat? = entries.firstOrNull { it.id == id }
        }
    }

    data class TexImage(
        val format: TexFormat?,
        val rawFormatId: Int,
        val width: Int,
        val height: Int,
        val imageWidth: Int,
        val imageHeight: Int,
        val mipmaps: List<ByteArray>,
        val headerBytes: Int,
    )

    /**
     * 解析 TEX：TEXV0005 + TEXI0001 双魔数，图像数据在头之后；mipmap 只是连续的切片。
     * 这里只切出数据，真解码在 [TexDecoder]。
     */
    fun readTex(file: File): TexImage {
        val bytes = file.readBytes()
        if (bytes.size < 32) throw FormatException("TEX 太小")
        val magic1 = String(bytes, 0, 8, Charsets.US_ASCII)
        val magic2 = String(bytes, 8, 8, Charsets.US_ASCII)
        if (!magic1.startsWith("TEXV")) throw FormatException("不是 TEX：$magic1")
        if (!magic2.startsWith("TEXI")) throw FormatException("TEX 段异常：$magic2")

        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val rawFormat = buf.getInt(16)
        val width = buf.getInt(24)
        val height = buf.getInt(28)
        val imageWidth = buf.getInt(32)
        val imageHeight = buf.getInt(36)

        // 头之后还有一张 freeImage 格式表，逐项探测图像数据的起始位置。
        val dataStart = findTexDataStart(bytes, rawFormat, width, height)
        val data = bytes.copyOfRange(if (dataStart in 0..bytes.size) dataStart else bytes.size, bytes.size)
        return TexImage(
            format = TexFormat.of(rawFormat),
            rawFormatId = rawFormat,
            width = width,
            height = height,
            imageWidth = imageWidth.coerceAtLeast(width),
            imageHeight = imageHeight.coerceAtLeast(height),
            mipmaps = listOf(data),
            headerBytes = dataStart,
        )
    }

    /**
     * TEX 头长度随版本浮动，用「剩余字节数 == 各 mip 尺寸之和」来定位数据段。
     * 找不到时退回最常见的 23 字节头。
     */
    private fun findTexDataStart(bytes: ByteArray, format: Int, width: Int, height: Int): Int {
        val expected = expectedBytesFor(format, width, height)
        if (expected <= 0) return 23
        for (start in TEX_HEADER_CANDIDATES) {
            if (bytes.size - start == expected) return start
        }
        // 允许尾部有少量填充
        for (start in TEX_HEADER_CANDIDATES) {
            if (bytes.size - start >= expected) return start
        }
        return 23
    }

    private fun expectedBytesFor(format: Int, width: Int, height: Int): Int = when (format) {
        0 -> width * height * 4          // RGBA8888
        4, 6 -> (width / 4) * (height / 4) * 16   // DXT1.0? DXT5
        7 -> (width / 4) * (height / 4) * 8       // DXT1
        8 -> width * height * 2          // RG88
        9 -> width * height              // R8
        else -> 0
    }

    private val TEX_HEADER_CANDIDATES = intArrayOf(23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36)
}

internal fun java.io.RandomAccessFile.readIntLE(): Int {
    val b = ByteArray(4).also { readFully(it) }
    return (b[0].toInt() and 0xFF) or
        ((b[1].toInt() and 0xFF) shl 8) or
        ((b[2].toInt() and 0xFF) shl 16) or
        ((b[3].toInt() and 0xFF) shl 24)
}

private fun ByteArray.indexOf(v: Byte): Int {
    for (i in indices) if (this[i] == v) return i
    return -1
}
