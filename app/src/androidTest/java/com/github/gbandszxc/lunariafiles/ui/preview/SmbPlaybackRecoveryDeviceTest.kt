package com.github.gbandszxc.lunariafiles.ui.preview

import androidx.annotation.OptIn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.test.platform.app.InstrumentationRegistry
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.FileSource
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.data.RandomAccessReader
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.data.VideoPlayMode
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.ui.theme.TvTheme
import com.github.gbandszxc.lunariafiles.viewmodel.PreviewState
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import java.io.FileNotFoundException
import java.net.SocketTimeoutException

@OptIn(UnstableApi::class)
class SmbPlaybackRecoveryDeviceTest {
    @get:Rule val rule = createComposeRule()
    @Volatile private var offline = true

    @Test
    fun media3VideoRecoversWithoutChangingEpisodes() = verifyVideo("test.mkv")

    // 使用优先走 libmpv 的扩展名，解复用器仍按内容识别测试片段。
    @Test
    fun mpvProxyRecoversWithoutReportingFalseEof() = verifyVideo("test.rmvb")

    @Test
    fun missingVideoStopsInsteadOfReconnectingOrAdvancing() = verifyVideo("deleted.mkv", missing = true)

    @Test
    fun missingProxyInputIsAnErrorInsteadOfEof() = verifyVideo("deleted.rm", missing = true)

    private fun verifyVideo(name: String, missing: Boolean = false) {
        val media = fixture("hevc-main10.mkv", name, FileKind.Video, missing)
        rule.setContent {
            TvTheme {
                VideoPreview(
                    name, name, PreviewState(media = media), listOf(media.item, media.item.copy(name = "next.mkv")),
                    onPrevious = {}, onNext = {}, onSelect = { error("unexpected episode change") },
                    onBack = {}, onRetry = { error("unexpected manual retry") },
                    playMode = if (missing) VideoPlayMode.Sequential else VideoPlayMode.Off,
                )
            }
        }
        fun visible(label: String) = rule.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
        if (missing) {
            rule.waitUntil(8_000) { visible("SMB 读取失败，请检查文件或访问权限") }
            assertFalse(visible("正在重连 SMB…"))
            assertFalse(visible("重播"))
            return
        }
        rule.waitUntil(10_000) { visible("正在重连 SMB…") }
        assertFalse(visible("重播"))
        offline = false
        rule.waitUntil(20_000) { visible("重播") }
        assertFalse(visible("正在重连 SMB…"))
    }

    @Test
    fun musicRemainsPausedWhenTheShareBecomesAvailable() {
        val media = fixture("audio-tracks.eng.flac", "song.flac", FileKind.Audio)
        val scope = MainScope()
        val audio = rule.runOnUiThread {
            AudioPlaybackController(InstrumentationRegistry.getInstrumentation().targetContext, scope, {}, {})
                .apply { load(media) }
        }
        try {
            rule.waitUntil(10_000) { audio.state.value.reconnecting }
            rule.runOnUiThread { audio.togglePlayPause() }
            offline = false
            rule.waitUntil(10_000) { rule.runOnUiThread { audio.player.playbackState == Player.STATE_READY } }
            rule.runOnUiThread {
                assertNull(audio.player.playerError)
                assertFalse(audio.player.playWhenReady)
            }
        } finally {
            rule.runOnUiThread { audio.release() }
            scope.cancel()
        }
    }

    private fun fixture(asset: String, name: String, kind: FileKind, missing: Boolean = false): StreamingMedia {
        val data = InstrumentationRegistry.getInstrumentation().context.assets.open("video/$asset").use { it.readBytes() }
        val source = object : FileSource by LocalFileSource() {
            override val kind = SourceKind.Smb
            override fun openRandomAccess(path: String, sizeHint: Long?) = object : RandomAccessReader {
                override fun readAtBlocking(offset: Long, target: ByteArray, targetOffset: Int, maxBytes: Int): Int {
                    if (missing) throw FileNotFoundException()
                    if (offline) throw IllegalStateException(SocketTimeoutException())
                    val start = offset.toInt()
                    val count = minOf(data.size - start, maxBytes)
                    if (count <= 0) return 0
                    data.copyInto(target, targetOffset, start, start + count)
                    return count
                }
                override suspend fun readAt(offset: Long, maxBytes: Int): ByteArray = error("unexpected suspend read")
                override fun close() = Unit
            }
        }
        val handle = FileHandle("smb:test", source.kind, name)
        return StreamingMedia(source, FileItem(name, handle, kind, data.size.toLong(), null))
    }
}
