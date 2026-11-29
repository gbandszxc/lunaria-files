package com.github.gbandszxc.lunariafiles.ui.preview

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.FileSource
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.videolan.libvlc.util.VLCVideoLayout
import java.io.File
import java.nio.file.Files

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.O)
@OptIn(UnstableApi::class)
class VlcVideoPlayerTest {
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
        val root = Files.createTempDirectory(activity.cacheDir.toPath(), "vlc-audio-").toFile()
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
                VlcVideoPlayer(activity, video, useExternalSubtitles = true, externalAudio = audio).apply {
                    addListener(object : Player.Listener {
                        override fun onRenderedFirstFrame() { firstFrame = true }
                    })
                }
            }
            try {
                composeRule.setContent {
                    AndroidView(
                        factory = { VLCVideoLayout(it) },
                        update = { player.attach(it, VideoScaleMode.Fit) },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                composeRule.runOnIdle {
                    player.seekTo(10_000)
                    player.prepare()
                }
                composeRule.waitUntil(8_000) {
                    composeRule.runOnUiThread {
                        player.playerError != null || firstFrame && player.externalAudioSelected && player.currentPosition >= 9_500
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
                VlcVideoPlayer(activity, StreamingMedia(source, item), useExternalSubtitles = false).apply {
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
                        factory = { VLCVideoLayout(it) },
                        update = { player.attach(it, VideoScaleMode.Fit) },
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
}
