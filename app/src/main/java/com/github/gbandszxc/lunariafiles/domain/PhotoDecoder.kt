package com.github.gbandszxc.lunariafiles.domain

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.os.Build
import android.util.Size
import androidx.annotation.RequiresApi
import io.github.yuroyami.imagekodec.ColorTarget
import io.github.yuroyami.imagekodec.ImageInfo
import io.github.yuroyami.imagekodec.ImageKodec
import io.github.yuroyami.imagekodec.Orientation
import io.github.yuroyami.imagekodec.heic.ImageKodecHeic
import java.nio.ByteBuffer
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.aomedia.avif.android.AvifDecoder

/** 缩略图、单页和双页共用原图方向、像素预算与解码顺序。 */
internal object PhotoDecoder {
    private const val PROBE_BYTES = 64 * 1024
    private const val LARGE_PHOTO = 8_000_000L
    private val heap = Runtime.getRuntime().maxMemory()
    private val largeSlot = Semaphore(1)
    private val portableSlots = Semaphore(1)

    private val portable by lazy {
        ImageKodecHeic.install()
        ImageKodec
    }

    fun header(format: ImageFormat, bytes: ByteArray): ImageHeader? =
        if (format == ImageFormat.JXL) {
            NativePhotoDecoder.size(bytes.directBuffer(), format)?.header(format)
        } else {
            portable.probeOrNull(bytes)?.let { ImageHeader(it.displayWidth, it.displayHeight, format.mime) }
        }

    suspend fun decode(
        bytes: ByteArray,
        format: ImageFormat,
        target: Size,
        key: String,
        allowPlatform: Boolean = true,
    ): Bitmap {
        val context = currentCoroutineContext()
        context.ensureActive()
        val info = when (format) {
            ImageFormat.HEIF, ImageFormat.AVIF -> probe(bytes)
            else -> null
        }
        // 大图和未知尺寸的照片共用一个工作集，避免快翻或双页将原生内存峰值叠加。
        val image = if (info == null || info.width.toLong() * info.height >= LARGE_PHOTO) {
            largeSlot.withPermit { decodeOne(bytes, format, target, key, info, allowPlatform) }
        } else {
            decodeOne(bytes, format, target, key, info, allowPlatform)
        }
        try {
            context.ensureActive()
            return image
        } catch (cancelled: CancellationException) {
            image.recycle()
            throw cancelled
        }
    }

    private fun probe(bytes: ByteArray): ImageInfo? {
        if (bytes.size > PROBE_BYTES) portable.probeOrNull(bytes.copyOf(PROBE_BYTES))?.let { return it }
        return portable.probeOrNull(bytes)
    }

    // 部分系统读取 HEIC 时只应用旋转，忽略 imir 镜像，或者丢弃透明通道。
    private fun ImageInfo.preferNative(target: Size): Boolean {
        if (orientation.toImageOrientation().flipped) return true
        if (bitDepth != 8) return false
        if (hasAlpha) return true
        if (width.toLong() * height < LARGE_PHOTO) return false
        if (displayWidth <= target.width && displayHeight <= target.height) return false
        val profile = colorProfile ?: return true
        val primaries = profile.cicp?.getOrNull(0)
        val transfer = profile.cicp?.getOrNull(1)
        return profile.icc == null && profile.masteringDisplay == null && profile.contentLight == null &&
            (primaries == null || primaries == 1 || primaries == 2) && transfer != 16 && transfer != 18
    }

    private suspend fun decodeOne(
        bytes: ByteArray,
        format: ImageFormat,
        target: Size,
        key: String,
        info: ImageInfo?,
        allowPlatform: Boolean,
    ): Bitmap {
        if (format == ImageFormat.TIFF) return portableBitmap(bytes, target, format, key)
        val platform = allowPlatform && format != ImageFormat.JXL
        val nativeFirst = info?.preferNative(target) == true
        if (platform && !nativeFirst && Build.VERSION.SDK_INT >= 28) {
            systemPhoto(bytes, format, target, key, info)?.let { return it }
        }
        currentCoroutineContext().ensureActive()
        try {
            nativePhoto(bytes, format, target, key, info?.orientation)?.let { return it }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: LinkageError) {
            // 部分设备不能载入对应 ABI 的原生库。
        } catch (_: RuntimeException) {
            // 该实现不支持此容器或颜色格式。
        }
        // Kotlin 的 JPEG XL 实现需要全幅工作集，不能作为大图失败后的重试路径。
        if (format == ImageFormat.JXL) throw ImageFormatException("无法解码 JPEG XL 图片")
        currentCoroutineContext().ensureActive()
        if (platform && nativeFirst && Build.VERSION.SDK_INT >= 28) {
            systemPhoto(bytes, format, target, key, info)?.let { return it }
        }
        return portableBitmap(bytes, target, format, key)
    }

    private fun ByteArray.directBuffer(): ByteBuffer = ByteBuffer.allocateDirect(size).also {
        it.put(this)
        it.flip()
    }

    private fun nativePhoto(
        bytes: ByteArray,
        format: ImageFormat,
        target: Size,
        key: String,
        transform: Orientation?,
    ): Bitmap? {
        val encoded = bytes.directBuffer()
        val avif = if (format == ImageFormat.AVIF) AvifDecoder.Info() else null
        val dimensions = if (avif != null) {
            if (!AvifDecoder.getInfo(encoded, bytes.size, avif)) return null
            Size(avif.width, avif.height)
        } else NativePhotoDecoder.size(encoded, format) ?: return null
        if (dimensions.width <= 0 || dimensions.height <= 0) return null
        // libavif JNI 会裁剪，但不会应用 irot / imir。先按显示方向计算布局和采样比例。
        val orientation = if (avif != null) transform.toImageOrientation() else ImageOrientation()
        val info = (if (orientation.swapAxes) dimensions.swapped() else dimensions).header(format)
        ImageHeaders.remember(key, info)
        if (info.width.toLong() * info.height > minOf(64_000_000L, heap / 4)) {
            if (format == ImageFormat.JXL) throw ImageFormatException("JPEG XL 分辨率超出软件解码预算")
            return null
        }
        val fit = target.fit(info.width, info.height)
        val size = if (orientation.swapAxes) fit.swapped() else fit
        val bitmap = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
        var result: Bitmap? = null
        try {
            val ok = if (avif != null) decodeAvif(encoded, avif, bitmap)
            else NativePhotoDecoder.decode(encoded, format, bitmap)
            if (ok) result = orientation.correct(bitmap)
            return result
        } finally {
            if (bitmap !== result) bitmap.recycle()
        }
    }

    // libavif 对非整数倍率会先缩放色度和透明平面，细线与透明边缘容易偏色。
    // 整数倍预采样后，普通图片用 Lanczos3 保留细节，透明图片按预乘像素面积缩小。
    // 额外位图最多 16 MiB。
    private fun decodeAvif(input: ByteBuffer, info: AvifDecoder.Info, output: Bitmap): Boolean {
        val pixels = info.width.toLong() * info.height
        val threads = if (pixels >= LARGE_PHOTO) Runtime.getRuntime().availableProcessors().coerceIn(1, 4) else 0
        val maxPixels = minOf(4_194_304L, heap / 32)
        val ratio = minOf(info.width / output.width, info.height / output.height)
        val sample = if (info.alphaPresent && pixels <= maxPixels) {
            1
        } else {
            Integer.highestOneBit(ratio.coerceAtLeast(1))
        }
        val w = info.width / sample
        val h = info.height / sample
        if ((w == output.width && h == output.height) || w.toLong() * h > maxPixels) {
            return AvifDecoder.decode(input, input.capacity(), output, threads)
        }
        val intermediate = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            return AvifDecoder.decode(input, input.capacity(), intermediate, threads) &&
                NativePhotoDecoder.reduce(intermediate, output, opaque = !info.alphaPresent)
        } finally {
            intermediate.recycle()
        }
    }

    private fun Size.header(format: ImageFormat) = ImageHeader(width, height, format.mime)
    private fun Size.swapped() = Size(height, width)

    private fun Orientation?.toImageOrientation(): ImageOrientation = when (this) {
        Orientation.FlipHorizontal -> ImageOrientation(0, true)
        Orientation.Rotate180 -> ImageOrientation(180)
        Orientation.FlipVertical -> ImageOrientation(180, true)
        Orientation.Transpose -> ImageOrientation(270, true)
        Orientation.Rotate90 -> ImageOrientation(90)
        Orientation.Transverse -> ImageOrientation(90, true)
        Orientation.Rotate270 -> ImageOrientation(270)
        else -> ImageOrientation()
    }

    @RequiresApi(28)
    private fun systemPhoto(
        bytes: ByteArray,
        format: ImageFormat,
        target: Size,
        key: String,
        expected: ImageInfo?,
    ): Bitmap? = try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            // Android 11 部分 HEIC 解码器会忽略 clap 裁剪区域，返回含补边的编码尺寸。
            // 在分配位图和更新双页尺寸缓存前停止，交给能应用容器变换的解码器。
            if (expected != null &&
                (info.size.width != expected.displayWidth || info.size.height != expected.displayHeight)
            ) throw java.io.IOException("系统解码尺寸与图片显示区域不符")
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

    private fun Size.fit(sourceWidth: Int, sourceHeight: Int): Size {
        val scale = minOf(1f, width.toFloat() / sourceWidth, height.toFloat() / sourceHeight)
        return Size((sourceWidth * scale).roundToInt().coerceAtLeast(1), (sourceHeight * scale).roundToInt().coerceAtLeast(1))
    }
}
