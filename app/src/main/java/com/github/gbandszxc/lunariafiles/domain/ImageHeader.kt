package com.github.gbandszxc.lunariafiles.domain

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileSource
import com.github.gbandszxc.lunariafiles.data.RandomAccessReader
import com.github.gbandszxc.lunariafiles.data.cacheKey
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class ImageOrientation(val degrees: Int = 0, val flipped: Boolean = false) {
    val swapAxes get() = degrees == 90 || degrees == 270

    fun correct(bitmap: Bitmap): Bitmap {
        if (degrees == 0 && !flipped) return bitmap
        val matrix = Matrix().apply {
            if (flipped) postScale(-1f, 1f)
            postRotate(degrees.toFloat())
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }
}

internal data class ImageHeader(val width: Int, val height: Int, val mimeType: String?) {
    val ratio get() = width.toFloat() / height
}

/** 共享方向校正后的尺寸，不保留原始字节、连接或位图。 */
internal object ImageHeaders {
    private const val INITIAL_BYTES = 64 * 1024
    private const val MAX_BYTES = 256 * 1024
    private val cache = object : LinkedHashMap<String, ImageHeader>(128, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageHeader>?) = size > 512
    }

    suspend fun aspect(source: FileSource, item: FileItem): Float? = try {
        read(source, item)?.ratio
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // 范围读取失败仍可尝试流式打开，缺少尺寸时本页独占。
        null
    }

    suspend fun read(source: FileSource, item: FileItem): ImageHeader? {
        val key = item.cacheKey()
        synchronized(cache) { cache[key] }?.let { return it }
        return withContext(Dispatchers.IO) {
            val maxBytes = item.size?.coerceAtMost(MAX_BYTES.toLong())?.toInt() ?: MAX_BYTES
            if (maxBytes <= 0) return@withContext null
            source.openRandomAccess(item.handle.path, item.size).use { reader ->
                val initial = readUpTo(reader, 0, minOf(INITIAL_BYTES, maxBytes))
                val format = ImageFormat.sniff(initial, ImageFormat.fromName(item.name))
                decode(key, initial, format)?.let { return@use it }
                if (initial.size < INITIAL_BYTES || initial.size >= maxBytes) return@use null
                val extra = readUpTo(reader, initial.size.toLong(), maxBytes - initial.size)
                if (extra.isEmpty()) null else decode(key, initial + extra, format)
            }
        }
    }

    private fun decode(key: String, bytes: ByteArray, format: ImageFormat?): ImageHeader? {
        if (bytes.isEmpty()) return null
        format?.animationHeader(bytes)?.let { return remember(key, it) }
        // BitmapFactory 在部分设备上返回 irot 之前的尺寸，双页判断应与实际显示方向一致。
        if (format?.customDecoder == true) {
            ExtendedImageDecoder.header(format, bytes)?.let { return remember(key, it) }
            if (format == ImageFormat.ICO) return null
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val orientation = orientation(bytes, format)
        return remember(key, bounds, orientation, format)
    }

    fun remember(
        key: String,
        bounds: BitmapFactory.Options,
        orientation: ImageOrientation,
        format: ImageFormat?,
    ): ImageHeader {
        val mime = if (format == ImageFormat.APNG) format.mime else bounds.outMimeType ?: format?.mime
        val header = if (orientation.swapAxes) {
            ImageHeader(bounds.outHeight, bounds.outWidth, mime)
        } else {
            ImageHeader(bounds.outWidth, bounds.outHeight, mime)
        }
        return remember(key, header)
    }

    fun remember(key: String, header: ImageHeader): ImageHeader {
        synchronized(cache) { cache[key] = header }
        return header
    }

    fun orientation(prefix: ByteArray, format: ImageFormat?): ImageOrientation {
        if (format != ImageFormat.JPEG && format != ImageFormat.PNG && format != ImageFormat.WEBP) return ImageOrientation()
        return try {
            val exif = ExifInterface(prefix.inputStream())
            ImageOrientation(exif.rotationDegrees, exif.isFlipped)
        } catch (_: IOException) {
            ImageOrientation()
        } catch (_: RuntimeException) {
            ImageOrientation()
        }
    }
}

/** 部分远端实现一次 readAt 不一定返回全部所需字节。 */
internal suspend fun readUpTo(reader: RandomAccessReader, offset: Long, maxBytes: Int): ByteArray {
    if (maxBytes <= 0) return ByteArray(0)
    val out = ByteArrayOutputStream(minOf(maxBytes, 64 * 1024))
    while (out.size() < maxBytes) {
        currentCoroutineContext().ensureActive()
        val chunk = reader.readAt(offset + out.size(), maxBytes - out.size())
        if (chunk.isEmpty()) break
        if (out.size() == 0 && chunk.size == maxBytes) return chunk
        out.write(chunk)
    }
    return out.toByteArray()
}
