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

    private fun verifySoftwarePhoto(name: String, format: ImageFormat) = runBlocking {
        val bytes = copyFixture(name).readBytes()
        val size = checkNotNull(ExtendedImageDecoder.header(format, bytes)) { name }
        assertEquals(32, size.width)
        assertEquals(48, size.height)
        val sampled = ExtendedImageDecoder.softwarePhoto(bytes, format, Size(16, 24), name)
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

    private suspend fun render(item: FileItem): Image {
        val request = ImageRequest.Builder(context)
            .data(ImageModel(source, item))
            .size(128, 128)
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
