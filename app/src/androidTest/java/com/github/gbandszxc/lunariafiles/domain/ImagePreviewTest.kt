package com.github.gbandszxc.lunariafiles.domain

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.Animatable
import android.util.Size
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.DrawableImage
import coil3.Image
import coil3.ImageLoader
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.size.Scale
import coil3.toBitmap
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ImagePreviewTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val directory = File(context.cacheDir, "image-preview-test-${UUID.randomUUID()}")
    private val source = LocalFileSource(directory)
    private val thumbnails = ThumbnailRepository(directory, null, { _, _ -> null }, context)
    private lateinit var loader: ImageLoader

    @Before
    fun setUp() {
        check(directory.mkdirs())
        loader = ImageLoader.Builder(context).diskCache { null }.components {
            add(ImageModelKeyer())
            add(FileSourceImageFetcher.Factory())
        }.build()
    }

    @After
    fun cleanUp() {
        loader.shutdown()
        directory.deleteRecursively()
    }

    @Test
    fun rotatedJfifHasTheSamePortraitGeometryForPairingThumbnailAndFullImage() = runBlocking {
        val file = File(directory, "rotated.jfif")
        val landscape = Bitmap.createBitmap(96, 64, Bitmap.Config.ARGB_8888)
        file.outputStream().use { check(landscape.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
        landscape.recycle()
        ExifInterface(file).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }
        val item = source.list("").single()
        assertEquals(FileKind.Image, item.kind)
        assertEquals(64f / 96f, ImageHeaders.read(source, item)!!.ratio, .001f)
        val full = render(item)
        assertTrue(full.width < full.height)
        val thumb = thumbnail(item)
        assertEquals(64, thumb.width)
        assertEquals(96, thumb.height)
        thumb.recycle()
    }

    @Test
    fun extraContainersDecodeThroughTheSameRouteWithStillThumbnails() = runBlocking {
        // 合成色块。TIFF 第二页与三种动图的第二帧为青色，首图为红色。ICO 带三个尺寸和半透明通道。
        val names = listOf("first.tiff", "icon.ico", "motion.apng", "motion.webp", "motion.gif", "still.avif", "still.heic", "still.jxl")
        names.forEach { copyFixture(it) }
        for (item in source.list("")) {
            assertEquals(item.name, FileKind.Image, item.kind)
            val image = render(item)
            assertTrue(item.name, image.width > 0 && image.height > 0)
            if (item.name == "still.heic") {
                // 编码帧为 64×64，clap 只显示左上角 32×48。旧系统可能返回整帧。
                assertEquals(32, image.width)
                assertEquals(48, image.height)
                assertEquals(32f / 48f, ImageHeaders.read(source, item)!!.ratio, .001f)
            }
            if (item.name.startsWith("motion")) {
                assertTrue(item.name, (image as? DrawableImage)?.drawable is Animatable)
            }
            val thumb = thumbnail(item)
            val pixel = thumb.getPixel(thumb.width / 2, thumb.height / 2)
            if (item.name == "icon.ico") {
                assertEquals(64, thumb.width)
                assertTrue(Color.alpha(pixel) in 125..130)
            } else {
                assertTrue(item.name, thumb.width < thumb.height)
                assertTrue(item.name, Color.red(pixel) > Color.green(pixel))
            }
            thumb.recycle()
        }
    }

    @Test
    fun softwareAvifWhenPlatformDecoderIsUnavailable() = verifySoftwarePhoto("still.avif", ImageFormat.AVIF)

    @Test
    fun softwareHeicWhenPlatformDecoderIsUnavailable() = verifySoftwarePhoto("still.heic", ImageFormat.HEIF)

    @Test
    fun avifCompatibleBrandAndTransformAgreeWithPairingEvenWithHeifSuffix() = runBlocking {
        // mif1 为主品牌，兼容品牌含 avif。旋转后再镜像，左上角应为原图右下角的黄色。
        val bytes = copyFixture("mirrored.heif").readBytes()
        val item = source.list("").single()
        val format = checkNotNull(ImageFormat.sniff(bytes, ImageFormat.fromName(item.name)))
        assertEquals(ImageFormat.AVIF, format)
        assertEquals(ImageHeader(64, 96, format.mime), ImageHeaders.read(source, item))
        val bitmap = PhotoDecoder.decode(bytes, format, Size(32, 48), item.name, allowPlatform = false)
        assertEquals(32, bitmap.width)
        assertEquals(48, bitmap.height)
        val corner = bitmap.getPixel(2, 2)
        assertTrue(Color.red(corner) > 210 && Color.green(corner) > 170 && Color.blue(corner) < 80)
        bitmap.recycle()
    }

    @Test
    fun mirroredHeicKeepsTheSameCornerAfterRotationInPhotoAndThumbnail() = runBlocking {
        // 有的系统只转 90°，返回的尺寸也正确，但左上角为绿色而不是黄色。
        copyFixture("mirrored.heic")
        val item = source.list("").single()
        val image = render(item, 32, 48).toBitmap()
        val thumb = thumbnail(item)
        for (bitmap in listOf(image, thumb)) {
            val pixel = bitmap.getPixel(3, 3)
            assertTrue(Color.red(pixel) > 210 && Color.green(pixel) > 170 && Color.blue(pixel) < 80)
        }
        thumb.recycle()
    }

    @Test
    fun rotatedHeicTilesDiscardPaddingBeforeAveragingAcrossBothSeams() = runBlocking {
        // 2×2 块，每块 64×64，原图 112×96，左转后为 96×112。采样格同时跨越四块。
        val bytes = copyFixture("rotated-grid.heic").readBytes()
        val bitmap = PhotoDecoder.decode(bytes, ImageFormat.HEIF, Size(31, 37), "grid", allowPlatform = false)
        assertEquals(31, bitmap.width)
        assertEquals(36, bitmap.height)
        assertTrue(Color.green(bitmap.getPixel(0, 0)) > 160)
        assertTrue(Color.blue(bitmap.getPixel(30, 35)) > 200)
        val seam = bitmap.getPixel(20, 15)
        assertTrue(Color.red(seam) in 133..143 && Color.green(seam) in 106..116 && Color.blue(seam) in 96..106)
        bitmap.recycle()
    }

    @Test
    fun transparentPixelsDoNotTintTheOddSizedPreviewOrLoseAlpha() = runBlocking {
        // 左上不透明红，左下半透明蓝，右半透明度为零。中心约为 3/8 不透明。
        listOf("edge.avif", "edge.heic", "edge.jxl").forEach { copyFixture(it) }
        for (item in source.list("")) {
            val bitmap = render(item, 17, 15).toBitmap()
            assertEquals(item.name, 17, bitmap.width)
            assertEquals(item.name, 11, bitmap.height)
            assertEquals(item.name, 0, Color.alpha(bitmap.getPixel(15, 7)))
            val center = bitmap.getPixel(8, 5)
            assertTrue(item.name, Color.alpha(center) in 92..100)
            assertTrue(item.name, Color.red(center) > 120 && Color.green(center) < 50 && Color.blue(center) > 110)
        }
    }

    private fun verifySoftwarePhoto(name: String, format: ImageFormat) = runBlocking {
        val bytes = copyFixture(name).readBytes()
        val size = checkNotNull(ExtendedImageDecoder.header(format, bytes)) { name }
        assertEquals(32, size.width)
        assertEquals(48, size.height)
        val sampled = PhotoDecoder.decode(bytes, format, Size(16, 24), name, allowPlatform = false)
        assertEquals(name, 16, sampled.width)
        assertEquals(name, 24, sampled.height)
        val pixel = sampled.getPixel(8, 12)
        assertTrue(name, Color.red(pixel) > Color.green(pixel))
        sampled.recycle()
    }

    @Test
    fun svgAllowsDocumentReferencesAndRejectsExternalContentBeforeRendering() = runBlocking {
        val root = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 32 48">"""
        File(directory, "gradient.svg").writeText(
            root + """<defs><linearGradient id="g"><stop offset="0" stop-color="red"/></linearGradient></defs>
                |<rect width="32" height="48" fill="url(#g)"/></svg>""".trimMargin(),
        )
        val item = source.list("").single()
        assertEquals(ImageHeader(32, 48, ImageFormat.SVG.mime), ImageHeaders.read(source, item))
        val image = render(item)
        assertTrue(image.width < image.height)
        listOf(
            root + """<image href="https://example.invalid/external.png"/></svg>""",
            root + """<script>alert(1)</script></svg>""",
            root + """<style>@import "external.css";</style></svg>""",
            "<!DOCTYPE svg>" + root + "</svg>",
        ).forEach { invalid ->
            val error = runCatching { StaticSvg.validate(invalid.encodeToByteArray()) }.exceptionOrNull()
            assertTrue(error is ImageFormatException)
        }
    }

    private fun copyFixture(name: String): File = File(directory, name).also { target ->
        instrumentation.context.assets.open("image-decoder/$name").use { input ->
            target.outputStream().use { input.copyTo(it) }
        }
    }

    private suspend fun render(item: FileItem, width: Int = 128, height: Int = 128): Image {
        val request = ImageRequest.Builder(context)
            .data(ImageModel(source, item))
            .size(width, height)
            .scale(Scale.FIT)
            .allowHardware(false)
            .build()
        val result = loader.execute(request)
        if (result is ErrorResult) throw AssertionError(item.name, result.throwable)
        return checkNotNull(result.image)
    }

    private suspend fun thumbnail(item: FileItem): Bitmap {
        val file = checkNotNull(thumbnails.thumbnailFile(source, item)) { item.name }
        return checkNotNull(BitmapFactory.decodeFile(file.path)) { item.name }
    }
}
