package com.github.gbandszxc.lunariafiles.ui.preview

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.FileSource
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.plugins.danmaku.Comment
import com.github.gbandszxc.lunariafiles.plugins.danmaku.DanmakuLayer
import com.github.gbandszxc.lunariafiles.plugins.danmaku.DanmakuOptions
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class MpvVideoPlayerTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun av1_10_bit_buffers_a_frame_and_seeks_over_range_reads() {
        verifyPlayback("av1-main10.mkv")
    }

    @Test
    fun hevc_main10_buffers_a_frame_and_seeks_over_range_reads() {
        verifyPlayback("hevc-main10.mkv")
    }

    @Test
    fun externalAudioSelectsOnASeekableSourceWhileVideoRemainsPaused() {
        val activity = composeRule.activity
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val root = Files.createTempDirectory(activity.cacheDir.toPath(), "mpv-audio-").toFile()
        try {
            // Use proxy file descriptors with range reads for both inputs, as for SMB.
            val source = object : FileSource by LocalFileSource(root) {}
            fun stream(name: String, kind: FileKind): StreamingMedia {
                val file = File(root, name)
                assets.open("video/$name").use { input -> file.outputStream().use { input.copyTo(it) } }
                return StreamingMedia(source, FileItem(name, FileHandle(source.key, source.kind, name), kind, file.length(), null))
            }
            val video = stream("audio-tracks.mkv", FileKind.Video)
            val audio = stream("audio-tracks.eng.flac", FileKind.Audio)
            var firstFrame = false
            val player = composeRule.runOnUiThread {
                MpvVideoPlayer(activity, video, useExternalSubtitles = true, externalAudio = audio).apply {
                    addListener(object : Player.Listener {
                        override fun onRenderedFirstFrame() { firstFrame = true }
                    })
                }
            }
            try {
                composeRule.setContent {
                    AndroidView(
                        factory = { SurfaceView(it) },
                        update = { player.attach(it, VideoScaleMode.Fit) },
                        onRelease = { player.detach(it) },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                composeRule.runOnIdle {
                    player.seekTo(10_000)
                    player.prepare()
                }
                composeRule.waitUntil(8_000) {
                    composeRule.runOnUiThread {
                        player.playerError != null || (firstFrame && player.externalAudioSelected && player.currentPosition >= 9_500)
                    }
                }
                composeRule.runOnIdle {
                    assertNull(player.playerError)
                    assertFalse(player.playWhenReady)
                    assertEquals(2, player.embeddedAudioTracks.size)
                    player.play()
                }
                composeRule.waitUntil(8_000) {
                    composeRule.runOnUiThread { player.externalAudioSelected && player.currentPosition > 10_500 }
                }
            } finally {
                composeRule.runOnUiThread { player.release() }
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rendersAssSubtitlesDanmakuAndCapturesScreenshotConsistently() {
        val activity = composeRule.activity
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val root = Files.createTempDirectory(activity.cacheDir.toPath(), "mpv-ass-danmaku-").toFile()
        try {
            val file = File(root, "embedded-ass-srt.mkv")
            assets.open("video/embedded-ass-srt.mkv").use { input -> file.outputStream().use { input.copyTo(it) } }
            val source = object : FileSource by LocalFileSource(root) {}
            val item = FileItem("embedded-ass-srt.mkv", FileHandle(source.key, source.kind, file.name), FileKind.Video, file.length(), null)
            val media = StreamingMedia(source, item)

            var firstFrame = false
            var videoSize = VideoSize.UNKNOWN
            val assSubtitles = composeRule.runOnUiThread { AssSubtitles(activity.resources) }
            val subtitleResources = mutableListOf<AutoCloseable>()
            val subtitleReader = composeRule.runOnUiThread {
                createVideoSubtitleReader(activity, media, assSubtitles, subtitleResources)
            }
            val player = composeRule.runOnUiThread {
                MpvVideoPlayer(activity, media, useExternalSubtitles = true).apply {
                    addListener(object : Player.Listener {
                        override fun onRenderedFirstFrame() { firstFrame = true }
                        override fun onVideoSizeChanged(newSize: VideoSize) { videoSize = newSize }
                    })
                }
            }

            var surfaceView: View? = null
            var assView: View? = null
            var danmakuView: View? = null
            var viewport = Rect()
            var readerTracks by mutableStateOf(Tracks.EMPTY)
            var useSidecarAss by mutableStateOf(false)
            val comments = listOf(Comment(time = 0L, mode = 5, rgb = 0xFF00FF, text = "顶部弹幕测试"))

            try {
                composeRule.setContent {
                    DisposableEffect(subtitleReader) {
                        val listener = object : Player.Listener {
                            override fun onTracksChanged(tracks: Tracks) { readerTracks = tracks }
                        }
                        subtitleReader.addListener(listener)
                        subtitleReader.prepare()
                        onDispose { subtitleReader.removeListener(listener) }
                    }
                    val embeddedTrack = remember(readerTracks, assSubtitles) {
                        readerTracks.videoTracks(C.TRACK_TYPE_TEXT, merged = false)
                            .firstOrNull { it.selected }
                            ?.let { assSubtitles.selectEmbedded(it.format, merged = false) }
                    }
                    val activeAssTrack = if (useSidecarAss) remember(assSubtitles) { assSubtitles.sidecar(SIDECAR_ASS) } else embeddedTrack
                    Box(
                        Modifier.fillMaxSize().onGloballyPositioned {
                            val pos = it.positionInWindow()
                            val x = pos.x.roundToInt()
                            val y = pos.y.roundToInt()
                            viewport = Rect(x, y, x + it.size.width, y + it.size.height)
                        },
                    ) {
                        AndroidView(
                            factory = { SurfaceView(it) },
                            update = {
                                player.attach(it, VideoScaleMode.Fit)
                                surfaceView = it
                            },
                            onRelease = {
                                player.detach(it)
                                surfaceView = null
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                        DanmakuLayer(player, comments, shiftMs = 0L, options = DanmakuOptions()) {
                            danmakuView = it
                        }
                        if (activeAssTrack != null) {
                            AssSubtitleLayer(assSubtitles, activeAssTrack, player, videoSize, VideoScaleMode.Fit) {
                                assView = it
                            }
                        }
                    }
                }

                composeRule.runOnIdle { player.prepare() }
                composeRule.waitUntil(8_000) {
                    composeRule.runOnUiThread {
                        player.playerError != null || (firstFrame && surfaceView != null && danmakuView != null && assView != null)
                    }
                }
                composeRule.runOnIdle {
                    assertNull(player.playerError)
                    assertNull(player.selectedSubtitleId)
                    assertTrue(videoSize.width > 0 && videoSize.height > 0)
                    assertNotNull(player.videoFormat)
                }

                // 验证弹幕与内嵌 ASS 特效字幕均实际渲染出可见像素，且截图可同时采集视频表面与叠层视图。
                composeRule.waitUntil(8_000) {
                    composeRule.runOnUiThread {
                        viewHasVisiblePixels(requireNotNull(danmakuView)) && textureHasVisiblePixels(assView)
                    }
                }
                val withOverlays = captureOnMain {
                    captureVideoScreenshot(
                        requireNotNull(surfaceView),
                        viewport,
                        listOfNotNull(danmakuView, assView),
                        null,
                        androidx.compose.ui.geometry.Offset.Zero,
                    )
                }
                try {
                    assertTrue(withOverlays.width > 0 && withOverlays.height > 0)
                    assertTrue(bitmapHasNonBlackPixels(withOverlays))
                } finally {
                    withOverlays.recycle()
                }

                // 切换到外挂 ASS 并跳转到 10 秒后，顶部弹幕超时退出（>4s）但外挂 ASS（0..20s）仍保持渲染。
                composeRule.runOnIdle {
                    useSidecarAss = true
                    player.seekTo(10_000)
                }
                composeRule.waitUntil(8_000) {
                    composeRule.runOnUiThread {
                        player.currentPosition >= 9_500 &&
                            !viewHasVisiblePixels(requireNotNull(danmakuView)) &&
                            textureHasVisiblePixels(assView)
                    }
                }
                val videoOnly = captureOnMain {
                    captureVideoScreenshot(
                        requireNotNull(surfaceView),
                        viewport,
                        emptyList(),
                        null,
                        androidx.compose.ui.geometry.Offset.Zero,
                    )
                }
                try {
                    assertTrue(bitmapHasNonBlackPixels(videoOnly))
                } finally {
                    videoOnly.recycle()
                }
            } finally {
                composeRule.runOnUiThread {
                    player.release()
                    subtitleReader.release()
                    subtitleResources.forEach { runCatching { it.close() } }
                    assSubtitles.release()
                }
            }
        } finally {
            root.deleteRecursively()
        }
    }

    private fun verifyPlayback(name: String) {
        val activity = composeRule.activity
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val file = File.createTempFile("video-fixture-", ".mkv", activity.cacheDir)
        try {
            assets.open("video/$name").use { input ->
                file.outputStream().use { output -> input.copyTo(output) }
            }
            val local = LocalFileSource(activity.cacheDir)
            // Exercise the same seekable descriptor and range reads as SMB.
            val source = object : FileSource by local {}
            val item = FileItem(
                name, FileHandle(source.key, SourceKind.Local, file.name), FileKind.Video,
                size = file.length(), modifiedAtMillis = null,
            )
            var firstFrame = false
            val player = composeRule.runOnUiThread {
                MpvVideoPlayer(activity, StreamingMedia(source, item), useExternalSubtitles = false).apply {
                    addListener(object : Player.Listener {
                        override fun onRenderedFirstFrame() {
                            firstFrame = true
                        }
                    })
                }
            }
            try {
                composeRule.setContent {
                    AndroidView(
                        factory = { SurfaceView(it) },
                        update = { player.attach(it, VideoScaleMode.Fit) },
                        onRelease = { player.detach(it) },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                composeRule.runOnIdle { player.prepare() }
                composeRule.waitUntil(8_000) { composeRule.runOnUiThread { firstFrame || player.playerError != null } }
                composeRule.runOnIdle {
                    assertNull(player.playerError)
                    assertFalse(player.playWhenReady)
                    player.play()
                }
                composeRule.waitUntil(8_000) { composeRule.runOnUiThread { player.currentPosition > 250 } }
                composeRule.runOnIdle {
                    player.pause()
                    player.seekTo(2_000)
                }
                composeRule.waitUntil(8_000) { composeRule.runOnUiThread { player.currentPosition >= 1_500 } }
                composeRule.runOnIdle {
                    player.seekTo(3_000)
                    player.play()
                }
                composeRule.waitUntil(8_000) { composeRule.runOnUiThread { player.playbackState == Player.STATE_ENDED } }
                composeRule.runOnIdle {
                    player.seekTo(0)
                    player.play()
                }
                composeRule.waitUntil(8_000) { composeRule.runOnUiThread { player.isPlaying && player.currentPosition in 200L..2_000L } }
            } finally {
                composeRule.runOnUiThread { player.release() }
            }
        } finally {
            file.delete()
        }
    }

    private fun captureOnMain(block: suspend () -> Bitmap): Bitmap = runBlocking {
        val deferred = CompletableDeferred<Bitmap>()
        CoroutineScope(Dispatchers.Main).launch {
            try {
                deferred.complete(block())
            } catch (t: Throwable) {
                deferred.completeExceptionally(t)
            }
        }
        withTimeout(8_000) { deferred.await() }
    }

    private fun textureHasVisiblePixels(view: View?): Boolean {
        val texture = view as? TextureView ?: return false
        if (!texture.isAvailable || texture.width <= 0 || texture.height <= 0) return false
        val bitmap = texture.getBitmap() ?: return false
        return try {
            bitmapHasVisiblePixels(bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    private fun viewHasVisiblePixels(view: View): Boolean {
        if (view.width <= 0 || view.height <= 0) return false
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            view.draw(canvas)
            return bitmapHasVisiblePixels(bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    private fun bitmapHasVisiblePixels(bitmap: Bitmap): Boolean {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return pixels.any { Color.alpha(it) > 0 }
    }

    private fun bitmapHasNonBlackPixels(bitmap: Bitmap): Boolean {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return pixels.any { (it and 0x00FFFFFF) != 0 }
    }

    private companion object {
        val SIDECAR_ASS = """
            [Script Info]
            ScriptType: v4.00+
            PlayResX: 640
            PlayResY: 360

            [V4+ Styles]
            Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
            Style: Default,Arial,28,&H0000FFFF,&H00FFFFFF,&H00000000,&H00000000,0,0,0,0,100,100,0,0,1,2,2,2,10,10,10,1

            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:00.00,0:00:20.00,Default,,0,0,0,,外挂特效字幕测试
        """.trimIndent()
    }
}
