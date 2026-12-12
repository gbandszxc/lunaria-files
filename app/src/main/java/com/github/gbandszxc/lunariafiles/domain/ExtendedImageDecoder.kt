package com.github.gbandszxc.lunariafiles.domain

import android.graphics.BitmapFactory
import android.os.Build
import android.util.Size
import coil3.Image
import coil3.asImage
import coil3.decode.ImageSource
import coil3.request.Options
import coil3.size.Dimension
import coil3.svg.SvgDecoder
import com.github.penfeizhou.animation.apng.APNGDrawable
import com.github.penfeizhou.animation.loader.ByteBufferLoader
import com.github.penfeizhou.animation.webp.WebPDrawable
import java.nio.ByteBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okio.Buffer
import okio.BufferedSource

internal class ImageFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** 需完整容器的格式共用有界读取和解码配额。普通 JPEG、PNG、WebP 等继续通过 Coil 直接读流。 */
internal object ExtendedImageDecoder {
    private const val MIB = 1024 * 1024
    private val heap = Runtime.getRuntime().maxMemory()
    private val capacity = Semaphore(if (heap <= 192L * MIB) 1 else 2)

    suspend fun preview(
        model: ImageModel,
        source: BufferedSource,
        format: ImageFormat,
        prefix: ByteArray,
        options: Options,
    ): Image? {
        val animation = format.animationHeader(prefix)
        if (animation != null) {
            ImageHeaders.remember(model.cacheKey, animation)
            if (animation.tooLargeToAnimate() || (model.item.size ?: 0L) > minOf(16L * MIB, heap / 5)) {
                // 不能将超大动图的压缩流和完整帧缓冲同时留在电视内存中。
                val sample = animation.frameOptions(options.target())
                return BitmapFactory.decodeStream(source.inputStream(), null, sample)?.asImage()
                    ?: throw ImageFormatException("动图过大，无法读取静帧")
            }
        }
        val legacyWebP = format == ImageFormat.WEBP && animation != null && Build.VERSION.SDK_INT < 28
        if (!format.customDecoder && format != ImageFormat.APNG && !legacyWebP) return null
        return decode(model, source, format, options)
    }

    private fun Options.target() = Size(
        (size.width as? Dimension.Pixels)?.px ?: 1920,
        (size.height as? Dimension.Pixels)?.px ?: 1080,
    )

    private fun ImageHeader.tooLargeToAnimate() = width.toLong() * height > minOf(8_000_000L, heap / 32)

    private fun ImageHeader.frameOptions(target: Size) = BitmapFactory.Options().apply {
        val ratio = maxOf(width / target.width, height / target.height, 1)
        inSampleSize = Integer.highestOneBit(ratio)
    }

    fun header(format: ImageFormat, bytes: ByteArray): ImageHeader? = try {
        when (format) {
            ImageFormat.SVG -> StaticSvg.header(bytes)
            ImageFormat.ICO -> WindowsIcon.header(bytes)
            ImageFormat.TIFF, ImageFormat.AVIF, ImageFormat.HEIF, ImageFormat.JXL ->
                PhotoDecoder.header(format, bytes)
            else -> null
        }?.takeIf { it.width > 0 && it.height > 0 }
    } catch (_: LinkageError) {
        null
    } catch (_: Exception) {
        null
    }

    suspend fun decode(
        model: ImageModel,
        source: BufferedSource,
        format: ImageFormat,
        options: Options,
        thumbnail: Boolean = false,
    ): Image = capacity.withPermit {
        val limit = when (format) {
            ImageFormat.SVG -> 4 * MIB
            ImageFormat.APNG, ImageFormat.WEBP, ImageFormat.ICO -> 16 * MIB
            else -> 64 * MIB
        }.coerceAtMost((heap / 5).toInt())
        val bytes = try {
            source.readContainer(model.item.size, limit)
        } catch (failure: OutOfMemoryError) {
            throw ImageFormatException("图片过大，内存不足", failure)
        }
        val target = options.target()
        currentCoroutineContext().ensureActive()
        try {
            when (format) {
                ImageFormat.SVG -> {
                    StaticSvg.validate(bytes)?.let { ImageHeaders.remember(model.cacheKey, it) }
                    ImageSource(Buffer().write(bytes), options.fileSystem).use {
                        SvgDecoder(it, options, renderToBitmap = true).decode().image
                    }
                }
                ImageFormat.ICO -> WindowsIcon.decode(bytes)?.asImage()
                ImageFormat.TIFF, ImageFormat.JXL, ImageFormat.AVIF, ImageFormat.HEIF ->
                    PhotoDecoder.decode(bytes, format, target, model.cacheKey).asImage()
                ImageFormat.APNG, ImageFormat.WEBP -> animation(bytes, format, target, thumbnail)
                else -> null
            } ?: throw ImageFormatException("${format.name} 图片损坏或编码不受支持")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: ImageFormatException) {
            throw failure
        } catch (failure: LinkageError) {
            throw ImageFormatException("此设备无法载入 ${format.name} 解码器", failure)
        } catch (failure: Exception) {
            throw ImageFormatException("${format.name} 图片损坏或编码不受支持", failure)
        } catch (failure: OutOfMemoryError) {
            throw ImageFormatException("图片过大，内存不足", failure)
        }
    }

    private suspend fun BufferedSource.readContainer(size: Long?, limit: Int): ByteArray {
        fun tooLarge(): Nothing = throw ImageFormatException("此格式超过 ${limit / MIB} MiB 解码上限")
        if (size != null && size > limit) tooLarge()
        if (size == null || size <= 0L) {
            if (request(limit + 1L)) tooLarge()
            return readByteArray()
        }
        val bytes = ByteArray(size.toInt())
        var offset = 0
        while (offset < bytes.size) {
            currentCoroutineContext().ensureActive()
            val count = read(bytes, offset, minOf(bytes.size - offset, 64 * 1024))
            if (count <= 0) throw java.io.EOFException()
            offset += count
        }
        return bytes
    }

    private fun animation(bytes: ByteArray, format: ImageFormat, target: Size, thumbnail: Boolean): Image? {
        val header = format.animationHeader(bytes) ?: return null
        val large = header.tooLargeToAnimate()
        if (thumbnail || large) {
            val options = header.frameOptions(target)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.let { return it.asImage() }
            if (large) return null
        }
        val loader = object : ByteBufferLoader() {
            override fun getByteBuffer(): ByteBuffer = ByteBuffer.wrap(bytes)
        }
        val drawable = if (format == ImageFormat.APNG) APNGDrawable(loader) else WebPDrawable(loader)
        if (drawable.intrinsicWidth <= 0 || drawable.intrinsicHeight <= 0) return null
        if (thumbnail) return drawable.frameSeqDecoder.getFrameBitmap(0)?.asImage()
        return drawable.asImage(shareable = false)
    }
}
