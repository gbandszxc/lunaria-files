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
import io.github.yuroyami.imagekodec.ColorTarget
import io.github.yuroyami.imagekodec.ImageKodec
import io.github.yuroyami.imagekodec.heic.ImageKodecHeic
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
    private val portableSlots = Semaphore(1)

    private val portable by lazy {
        ImageKodecHeic.install()
        ImageKodec
    }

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
            ImageFormat.TIFF, ImageFormat.AVIF, ImageFormat.HEIF ->
                portable.probeOrNull(bytes)?.let { ImageHeader(it.displayWidth, it.displayHeight, format.mime) }
            ImageFormat.JXL -> JxlCoder.getSize(bytes)?.header(format)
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
                ImageFormat.TIFF -> portableBitmap(bytes, target, format, model.cacheKey).asImage()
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

    private suspend fun photo(bytes: ByteArray, format: ImageFormat, target: Size, key: String): Bitmap {
        if (format != ImageFormat.JXL && Build.VERSION.SDK_INT >= 28) {
            systemPhoto(bytes, format, target, key)?.let { return it }
        }
        return softwarePhoto(bytes, format, target, key)
    }

    // 常用 ARM 设备优先走原生采样。x86 也能装载 avif-coder，但缺少其中的 HEVC 后端，
    // getSize 或 decodeSampled 会按容器内容抛异常，不能以能否加载 .so 判断能力。
    internal suspend fun softwarePhoto(bytes: ByteArray, format: ImageFormat, target: Size, key: String): Bitmap {
        if (format == ImageFormat.JXL) return nativePhoto(bytes, format, target, key)
        try {
            return nativePhoto(bytes, format, target, key)
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: ImageFormatException) {
            throw failure
        } catch (_: Exception) {
            // 当前容器或位深不受该原生后端支持。
        } catch (_: LinkageError) {
            // 设备无法载入原生库。
        }
        return portableBitmap(bytes, target, format, key)
    }

    private fun nativePhoto(bytes: ByteArray, format: ImageFormat, target: Size, key: String): Bitmap {
        val dimensions = if (format == ImageFormat.JXL) JxlCoder.getSize(bytes) else Coder().getSize(bytes)
        val info = checkNotNull(dimensions).header(format)
        check(info.width > 0 && info.height > 0)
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

    private suspend fun portableBitmap(
        bytes: ByteArray,
        target: Size,
        format: ImageFormat,
        key: String,
    ): Bitmap = portableSlots.withPermit {
        val info = portable.probeOrNull(bytes) ?: throw ImageFormatException("无法读取 ${format.name} 图片尺寸")
        if (!info.isDecodable) throw ImageFormatException("暂不支持此 ${format.name} 编码")
        ImageHeaders.remember(key, ImageHeader(info.displayWidth, info.displayHeight, format.mime))
        // 网格照片按块解码，其他格式仍可能暂存全幅像素。只允许一张图占用这份工作集。
        val maxPixels = minOf(20_000_000L, (heap - bytes.size) / 20)
        if (info.width.toLong() * info.height > maxPixels) {
            throw ImageFormatException("${format.name} 分辨率超出软件解码预算")
        }
        val context = currentCoroutineContext()
        val decoded = portable.decodeScaled(
            bytes, target.width, target.height,
            applyOrientation = true,
            colorTarget = ColorTarget.Srgb(),
            cancellationCheck = { context.ensureActive() },
        )
        context.ensureActive()
        Bitmap.createBitmap(decoded.argb, decoded.width, decoded.height, Bitmap.Config.ARGB_8888)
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

    private fun Size.fit(sourceWidth: Int, sourceHeight: Int): Size {
        val scale = minOf(1f, width.toFloat() / sourceWidth, height.toFloat() / sourceHeight)
        return Size((sourceWidth * scale).roundToInt().coerceAtLeast(1), (sourceHeight * scale).roundToInt().coerceAtLeast(1))
    }
}
