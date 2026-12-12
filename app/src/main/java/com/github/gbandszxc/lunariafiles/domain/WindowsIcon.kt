package com.github.gbandszxc.lunariafiles.domain

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** ICO 先取最大、色深最高的一项，支持内嵌 PNG 和未压缩的 Windows 位图。 */
internal object WindowsIcon {
    private data class Entry(val width: Int, val height: Int, val depth: Int, val offset: Int, val size: Int)

    fun header(bytes: ByteArray): ImageHeader? = entries(bytes).firstOrNull()?.let {
        ImageHeader(it.width, it.height, ImageFormat.ICO.mime)
    }

    fun decode(bytes: ByteArray): Bitmap? {
        for (entry in entries(bytes)) {
            if (entry.size > bytes.size - entry.offset) continue
            val data = ByteBuffer.wrap(bytes, entry.offset, entry.size).slice().order(ByteOrder.LITTLE_ENDIAN)
            if (data.getInt(0) == 0x474e5089) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, entry.offset, entry.size, bounds)
                if (bounds.outWidth == entry.width && bounds.outHeight == entry.height) {
                    BitmapFactory.decodeByteArray(bytes, entry.offset, entry.size)?.let { return it }
                }
            } else {
                decodeDib(data, entry.width, entry.height)?.let { return it }
            }
        }
        return null
    }

    private fun entries(bytes: ByteArray): List<Entry> {
        if (bytes.size < 22) return emptyList()
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (buffer.getInt(0) != 0x00010000) return emptyList()
        val count = buffer.getShort(4).toInt() and 65535
        if (count !in 1..1024 || 6 + count * 16 > bytes.size) return emptyList()
        fun extent(index: Int) = (buffer[index].toInt() and 255).let { if (it == 0) 256 else it }
        return (0 until count).mapNotNull { i ->
            val pos = 6 + 16 * i
            val size = buffer.getInt(pos + 8)
            val offset = buffer.getInt(pos + 12)
            if (size < 16 || offset < 6 + count * 16) null else Entry(
                extent(pos), extent(pos + 1), buffer.getShort(pos + 6).toInt(), offset, size,
            )
        }.sortedWith(compareByDescending<Entry> { it.width * it.height }.thenByDescending { it.depth })
    }

    private fun decodeDib(data: ByteBuffer, width: Int, height: Int): Bitmap? {
        if (data.limit() < 40 || data.getInt(0) != 40 || data.getInt(16) != 0) return null
        if (data.getInt(4) != width || data.getInt(8) != 2 * height) return null
        val depth = data.getShort(14).toInt()
        if (depth !in listOf(1, 4, 8, 24, 32)) return null
        val colors = if (depth > 8) 0 else data.getInt(32).takeIf { it in 1..(1 shl depth) } ?: (1 shl depth)
        val start = 40 + 4 * colors
        val stride = (width * depth + 31) / 32 * 4
        val mask = start + stride * height
        if (mask > data.limit()) return null
        val pixels = IntArray(width * height)
        var hasAlpha = false
        fun rgb(pos: Int) = (data[pos].toInt() and 255) or
            ((data[pos + 1].toInt() and 255) shl 8) or ((data[pos + 2].toInt() and 255) shl 16)
        for (y in 0 until height) {
            val row = start + (height - 1 - y) * stride
            for (x in 0 until width) {
                val pos = row + x * depth / 8
                pixels[y * width + x] = when (depth) {
                    32 -> data.getInt(pos).also { if ((it ushr 24) != 0) hasAlpha = true }
                    24 -> rgb(pos)
                    else -> {
                        val index = (data[pos].toInt() ushr (8 - depth - x * depth % 8)) and ((1 shl depth) - 1)
                        if (index >= colors) return null
                        rgb(40 + index * 4)
                    }
                }
            }
        }
        if (!hasAlpha) {
            val maskStride = (width + 31) / 32 * 4
            for (y in 0 until height) {
                val row = mask + (height - 1 - y) * maskStride
                for (x in 0 until width) {
                    val pos = row + x / 8
                    if (pos >= data.limit() || (data[pos].toInt() and (128 ushr (x % 8))) == 0) {
                        val i = y * width + x
                        pixels[i] = pixels[i] or (255 shl 24)
                    }
                }
            }
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }
}
