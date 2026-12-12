package com.webridge.app.data

import android.graphics.Bitmap
import java.io.File

/**
 * TEX → PNG。
 *
 * 桌面端只产生 RGBA8888 / DXT1 / DXT3 / DXT5，全部在 CPU 上解，不需要 GL。
 */
object TexDecoder {

    class UnsupportedException(message: String) : IllegalArgumentException(message)

    /**
     * @param maxDimension 超大贴图降采样到该边长以内，防止 OOM
     */
    fun decode(texFile: File, maxDimension: Int = 4096): Bitmap {
        val tex = Pkg.readTex(texFile)
        return decode(tex, texFile, maxDimension)
    }

    private fun decode(tex: Pkg.TexImage, src: File, maxDimension: Int): Bitmap {
        val w = tex.width
        val h = tex.height
        require(w > 0 && h > 0) { "贴图尺寸异常：${w}x$h" }

        val pixels = when (tex.rawFormatId) {
            0 -> decodeRgba8888(tex, w, h)
            7 -> decodeDxt1(tex, w, h)
            6 -> decodeDxt3(tex, w, h)
            4 -> decodeDxt5(tex, w, h)
            else -> throw UnsupportedException(
                "暂不支持 ${tex.format?.label ?: "格式 ${tex.rawFormatId}"}（${src.name}）"
            )
        }

        var bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)

        if (maxOf(w, h) > maxDimension) {
            val scale = maxDimension.toFloat() / maxOf(w, h)
            val nw = (w * scale).toInt().coerceAtLeast(1)
            val nh = (h * scale).toInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(bitmap, nw, nh, true)
            if (scaled !== bitmap) bitmap.recycle()
            bitmap = scaled
        }
        return bitmap
    }

    // ------------------------------------------------------------ RGBA8888

    private fun decodeRgba8888(tex: Pkg.TexImage, w: Int, h: Int): IntArray {
        val data = tex.mipmaps.first()
        val out = IntArray(w * h)
        val n = minOf(out.size, data.size / 4)
        for (i in 0 until n) {
            val p = i * 4
            val r = data[p].toInt() and 0xFF
            val g = data[p + 1].toInt() and 0xFF
            val b = data[p + 2].toInt() and 0xFF
            val a = data[p + 3].toInt() and 0xFF
            out[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        return out
    }

    // ------------------------------------------------------------ DXT1

    private fun decodeDxt1(tex: Pkg.TexImage, w: Int, h: Int): IntArray {
        val data = tex.mipmaps.first()
        val out = IntArray(w * h)
        val c0 = IntArray(4)
        val c1 = IntArray(4)
        var src = 0
        for (by in 0 until h step 4) {
            for (bx in 0 until w step 4) {
                if (src + 8 > data.size) return out
                val color0 = u16(data, src)
                val color1 = u16(data, src + 2)
                val bits = (u32(data, src + 4))
                unpackRgb565(color0, c0)
                unpackRgb565(color1, c1)
                val palette = Array(4) { IntArray(4) }
                recall(c0, c1, palette, dxt1 = true, raw0 = color0, raw1 = color1)
                for (py in 0 until 4) {
                    for (px in 0 until 4) {
                        val x = bx + px
                        val y = by + py
                        if (x >= w || y >= h) continue
                        val idx = (bits ushr (2 * (py * 4 + px))) and 0x3
                        out[y * w + x] = palette[idx].toArgb()
                    }
                }
                src += 8
            }
        }
        return out
    }

    // ------------------------------------------------------------ DXT3 / DXT5

    private fun decodeDxt3(tex: Pkg.TexImage, w: Int, h: Int): IntArray {
        val data = tex.mipmaps.first()
        val out = IntArray(w * h)
        var src = 0
        val palette = Array(4) { IntArray(4) }
        for (by in 0 until h step 4) {
            for (bx in 0 until w step 4) {
                if (src + 16 > data.size) return out
                val alpha = LongArray(4) { 0L }
                for (row in 0 until 4) {
                    var packed = 0L
                    for (col in 0 until 4) {
                        val nib = (data[src + row * 2 + (col / 2)].toInt() ushr (if (col % 2 == 0) 0 else 4)) and 0xF
                        packed = packed or (nib.toLong() shl (4 * col))
                    }
                    alpha[row] = packed
                }
                val color0 = u16(data, src + 8)
                val color1 = u16(data, src + 10)
                val bits = u32(data, src + 12)
                val c0 = IntArray(4)
                val c1 = IntArray(4)
                unpackRgb565(color0, c0)
                unpackRgb565(color1, c1)
                recall(c0, c1, palette, dxt1 = false, raw0 = color0, raw1 = color1)
                for (py in 0 until 4) {
                    for (px in 0 until 4) {
                        val x = bx + px
                        val y = by + py
                        if (x >= w || y >= h) continue
                        val idx = (bits ushr (2 * (py * 4 + px))) and 0x3
                        val a = ((alpha[py] ushr (4 * px)) and 0xF).toInt() * 17
                        out[y * w + x] = palette[idx].toArgb(a)
                    }
                }
                src += 16
            }
        }
        return out
    }

    private fun decodeDxt5(tex: Pkg.TexImage, w: Int, h: Int): IntArray {
        val data = tex.mipmaps.first()
        val out = IntArray(w * h)
        var src = 0
        val palette = Array(4) { IntArray(4) }
        val alphaLut = IntArray(8)
        for (by in 0 until h step 4) {
            for (bx in 0 until w step 4) {
                if (src + 16 > data.size) return out
                alphaLut[0] = data[src].toInt() and 0xFF
                alphaLut[1] = data[src + 1].toInt() and 0xFF
                if (alphaLut[0] > alphaLut[1]) {
                    for (i in 2..7) {
                        alphaLut[i] = ((8 - i) * alphaLut[0] + (i - 1) * alphaLut[1]) / 7
                    }
                } else {
                    for (i in 2..5) {
                        alphaLut[i] = ((6 - i) * alphaLut[0] + (i - 1) * alphaLut[1]) / 5
                    }
                    alphaLut[6] = 0
                    alphaLut[7] = 255
                }
                // 48 bit alpha indices
                var alphaBits = 0L
                for (i in 0 until 6) {
                    alphaBits = alphaBits or ((data[src + 2 + i].toLong() and 0xFF) shl (8 * i))
                }
                val color0 = u16(data, src + 8)
                val color1 = u16(data, src + 10)
                val bits = u32(data, src + 12)
                val c0 = IntArray(4)
                val c1 = IntArray(4)
                unpackRgb565(color0, c0)
                unpackRgb565(color1, c1)
                recall(c0, c1, palette, dxt1 = false, raw0 = color0, raw1 = color1)
                for (py in 0 until 4) {
                    for (px in 0 until 4) {
                        val x = bx + px
                        val y = by + py
                        if (x >= w || y >= h) continue
                        val ci = py * 4 + px
                        val idx = (bits ushr (2 * ci)) and 0x3
                        val ai = ((alphaBits ushr (3 * ci)) and 0x7).toInt()
                        out[y * w + x] = palette[idx].toArgb(alphaLut[ai])
                    }
                }
                src += 16
            }
        }
        return out
    }

    // ------------------------------------------------------------ helpers

    private fun recall(
        c0: IntArray,
        c1: IntArray,
        palette: Array<IntArray>,
        dxt1: Boolean,
        raw0: Int,
        raw1: Int,
    ) {
        palette[0][0] = c0[0]; palette[0][1] = c0[1]; palette[0][2] = c0[2]; palette[0][3] = 255
        palette[1][0] = c1[0]; palette[1][1] = c1[1]; palette[1][2] = c1[2]; palette[1][3] = 255
        if (raw0 > raw1 || !dxt1) {
            palette[2][0] = (2 * c0[0] + c1[0]) / 3
            palette[2][1] = (2 * c0[1] + c1[1]) / 3
            palette[2][2] = (2 * c0[2] + c1[2]) / 3
            palette[2][3] = 255
            palette[3][0] = (c0[0] + 2 * c1[0]) / 3
            palette[3][1] = (c0[1] + 2 * c1[1]) / 3
            palette[3][2] = (c0[2] + 2 * c1[2]) / 3
            palette[3][3] = 255
        } else {
            palette[2][0] = (c0[0] + c1[0]) / 2
            palette[2][1] = (c0[1] + c1[1]) / 2
            palette[2][2] = (c0[2] + c1[2]) / 2
            palette[2][3] = 255
            palette[3][0] = 0; palette[3][1] = 0; palette[3][2] = 0; palette[3][3] = 0
        }
    }

    private fun unpackRgb565(v: Int, out: IntArray) {
        val r = (v shr 11) and 0x1F
        val g = (v shr 5) and 0x3F
        val b = v and 0x1F
        out[0] = (r shl 3) or (r shr 2)
        out[1] = (g shl 2) or (g shr 4)
        out[2] = (b shl 3) or (b shr 2)
        out[3] = 255
    }

    private fun IntArray.toArgb(alpha: Int = 255) =
        (alpha shl 24) or (this[0] shl 16) or (this[1] shl 8) or this[2]

    private fun u16(d: ByteArray, at: Int) =
        (d[at].toInt() and 0xFF) or ((d[at + 1].toInt() and 0xFF) shl 8)

    private fun u32(d: ByteArray, at: Int) =
        (d[at].toInt() and 0xFF) or
            ((d[at + 1].toInt() and 0xFF) shl 8) or
            ((d[at + 2].toInt() and 0xFF) shl 16) or
            ((d[at + 3].toInt() and 0xFF) shl 24)
}
