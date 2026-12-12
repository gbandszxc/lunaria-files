package com.github.gbandszxc.lunariafiles.domain

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import android.util.Size
import androidx.annotation.RequiresApi
import coil3.Image
import coil3.asImage
import coil3.decode.ImageSource
import coil3.request.Options
import coil3.size.Dimension
import coil3.svg.SvgDecoder
import com.awxkee.jxlcoder.JxlCoder
import com.awxkee.jxlcoder.PreferredColorConfig as JxlColor
import com.github.penfeizhou.animation.apng.APNGDrawable
import com.github.penfeizhou.animation.loader.ByteBufferLoader
import com.github.penfeizhou.animation.webp.WebPDrawable
import com.radzivon.bartoshyk.avif.coder.Coder
import com.radzivon.bartoshyk.avif.coder.PreferredColorConfig as HeifColor
import io.github.yuroyami.kiteimage.KiteImage
import java.nio.ByteBuffer
import kotlin.math.roundToInt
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

    fun needsDecoder(format: ImageFormat, prefix: ByteArray) =
        format.customDecoder || format == ImageFormat.APNG ||
            (format == ImageFormat.WEBP && Build.VERSION.SDK_INT < 28 && prefix.animatedWebP())

    fun header(format: ImageFormat, bytes: ByteArray): ImageHeader? = try {
        when (format) {
            ImageFormat.SVG -> StaticSvg.header(bytes)
            ImageFormat.ICO -> WindowsIcon.header(bytes)
            ImageFormat.TIFF -> KiteImage.probeOrNull(bytes)?.let { ImageHeader(it.displayWidth, it.displayHeight, format.mime) }
            ImageFormat.JXL -> JxlCoder.getSize(bytes)?.header(format)
            ImageFormat.AVIF, ImageFormat.HEIF -> Coder().getSize(bytes)?.header(format)
            else -> null
        }?.takeIf { it.width > 0 && it.height > 0 }
    } catch (_: LinkageError) {
        null
    } catch (_: Exception) {
        null
    }

    private fun Size.header(format: ImageFormat) = ImageHeader(width, height, format.mime)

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
        val width = (options.size.width as? Dimension.Pixels)?.px ?: 1920
        val height = (options.size.height as? Dimension.Pixels)?.px ?: 1080
        val target = Size(width, height)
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
                ImageFormat.TIFF -> tiff(bytes, target, model.cacheKey).asImage()
                ImageFormat.JXL, ImageFormat.AVIF, ImageFormat.HEIF ->
                    photo(bytes, format, target, model.cacheKey).asImage()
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

    private fun photo(bytes: ByteArray, format: ImageFormat, target: Size, key: String): Bitmap {
        if (format != ImageFormat.JXL && Build.VERSION.SDK_INT >= 28) {
            systemPhoto(bytes, format, target, key)?.let { return it }
        }
        val info = header(format, bytes) ?: throw ImageFormatException("无法读取 ${format.name} 图片尺寸")
        ImageHeaders.remember(key, info)
        if (info.width.toLong() * info.height > minOf(64_000_000L, heap / 4)) {
            throw ImageFormatException("${format.name} 分辨率超出软件解码预算")
        }
        val size = target.fit(info.width, info.height)
        return if (format == ImageFormat.JXL) {
            JxlCoder.decodeSampled(bytes, size.width, size.height, JxlColor.RGBA_8888)
        } else {
            Coder().decodeSampled(bytes, size.width, size.height, HeifColor.RGBA_8888)
        }
    }

    @RequiresApi(28)
    private fun systemPhoto(bytes: ByteArray, format: ImageFormat, target: Size, key: String): Bitmap? = try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            ImageHeaders.remember(key, info.size.header(format))
            val size = target.fit(info.size.width, info.size.height)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSize(size.width, size.height)
        }
    } catch (_: java.io.IOException) {
        null
    } catch (_: RuntimeException) {
        null
    }

    private fun tiff(bytes: ByteArray, target: Size, key: String): Bitmap {
        val info = KiteImage.probeOrNull(bytes) ?: throw ImageFormatException("无法读取 TIFF 首图")
        ImageHeaders.remember(key, ImageHeader(info.displayWidth, info.displayHeight, ImageFormat.TIFF.mime))
        if (!info.isDecodable) throw ImageFormatException("暂不支持此 TIFF 压缩方式")
        // 纯 Kotlin 解码器需展开首个 IFD。先约束工作集，再按行输出目标尺寸，避免第二份全大位图。
        if (info.width.toLong() * info.height > minOf(20_000_000L, (heap - bytes.size) / 20)) {
            throw ImageFormatException("TIFF 首图过大，内存不足")
        }
        val decoded = KiteImage.decode(bytes, applyOrientation = true)
        val size = target.fit(decoded.width, decoded.height)
        if (size.width == decoded.width && size.height == decoded.height) {
            return Bitmap.createBitmap(decoded.argb, size.width, size.height, Bitmap.Config.ARGB_8888)
        }
        val result = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
        val row = IntArray(size.width)
        for (y in 0 until size.height) {
            val offset = (y.toLong() * decoded.height / size.height).toInt() * decoded.width
            for (x in row.indices) row[x] = decoded.argb[offset + (x.toLong() * decoded.width / size.width).toInt()]
            result.setPixels(row, 0, row.size, 0, y, row.size, 1)
        }
        return result
    }

    private fun animation(bytes: ByteArray, format: ImageFormat, target: Size, thumbnail: Boolean): Image? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val large = bounds.outWidth.toLong() * bounds.outHeight > minOf(8_000_000L, heap / 32)
        if (thumbnail || large) {
            val options = BitmapFactory.Options().apply {
                while (bounds.outWidth / (inSampleSize.coerceAtLeast(1) * 2) >= target.width ||
                    bounds.outHeight / (inSampleSize.coerceAtLeast(1) * 2) >= target.height
                ) inSampleSize = inSampleSize.coerceAtLeast(1) * 2
            }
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

    private fun Size.fit(sourceWidth: Int, sourceHeight: Int): Size {
        val scale = minOf(1f, width.toFloat() / sourceWidth, height.toFloat() / sourceHeight)
        return Size((sourceWidth * scale).roundToInt().coerceAtLeast(1), (sourceHeight * scale).roundToInt().coerceAtLeast(1))
    }
}
