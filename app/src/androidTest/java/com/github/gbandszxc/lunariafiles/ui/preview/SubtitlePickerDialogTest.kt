package com.github.gbandszxc.lunariafiles.ui.preview

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.FileSource
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.domain.TimedTextCue
import com.github.gbandszxc.lunariafiles.domain.ExternalVideoSubtitle
import com.github.gbandszxc.lunariafiles.domain.LoadedVideoSubtitle
import com.github.gbandszxc.lunariafiles.domain.matchVideoSubtitles
import com.github.gbandszxc.lunariafiles.domain.matchVideoAudio
import com.github.gbandszxc.lunariafiles.ui.theme.TvTheme
import com.github.gbandszxc.lunariafiles.viewmodel.PreviewState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.charset.Charset
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SubtitlePickerDialogTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun choosesSubtitleInAnotherDirectoryAndAllowsRetryAfterInvalidFile() {
        val root = File(composeRule.activity.cacheDir, "subtitle-picker-${UUID.randomUUID()}")
        try {
            File(root, "movies").mkdirs()
            File(root, "captions").mkdirs()
            File(root, "captions/invalid.srt").writeText("无时间轴")
            File(root, "captions/中文.SRT").writeText("1\n00:00:01,000 --> 00:00:03,000\n测试字幕")
            val source = object : FileSource by LocalFileSource(root) {
                override val kind = SourceKind.Smb
            }
            val video = FileItem(
                name = "video.mp4",
                handle = FileHandle(source.key, source.kind, "movies/video.mp4"),
                kind = FileKind.Video,
                size = null,
                modifiedAtMillis = null,
            )
            var selected: LoadedVideoSubtitle? = null
            composeRule.setContent {
                TvTheme {
                    SubtitlePickerDialog(StreamingMedia(source, video), onSelect = { selected = it }, onDismiss = {})
                }
            }

            clickWhenVisible("上一级")
            clickWhenVisible("captions")
            clickWhenVisible("invalid.srt")
            waitForText("字幕文件中没有可播放的内容")
            composeRule.runOnIdle { assertNull(selected) }
            clickWhenVisible("中文.SRT")
            composeRule.waitUntil(5_000) { composeRule.runOnUiThread { selected != null } }
            composeRule.runOnIdle {
                assertEquals(ExternalVideoSubtitle.Plain(listOf(TimedTextCue(1_000, 3_000, "测试字幕"))), selected?.content)
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun matchedTracksShowNormalizedLanguageAndSwitchToBig5Subtitle() {
        val root = File(composeRule.activity.cacheDir, "subtitle-picker-${UUID.randomUUID()}")
        try {
            root.mkdirs()
            val source = object : FileSource by LocalFileSource(root) {
                override val kind = SourceKind.Smb
            }
            fun file(name: String, kind: FileKind) = FileItem(
                name, FileHandle(source.key, source.kind, name), kind, null, null,
            )
            val video = file("a.mkv", FileKind.Video)
            val active = file("a.cht.srt", FileKind.Other)
            val next = file("a.big5.srt", FileKind.Other)
            File(root, next.name).writeBytes("1\n00:00:01,000 --> 00:00:03,000\n繁體字幕".toByteArray(Charset.forName("Big5")))
            val matches = matchVideoSubtitles(video, listOf(active, next))
            var selected: LoadedVideoSubtitle? = null

            composeRule.setContent {
                TvTheme {
                    SubtitlePickerDialog(
                        media = StreamingMedia(source, video),
                        onSelect = { selected = it },
                        onDismiss = {},
                        matches = matches,
                        active = active.handle,
                    )
                }
            }

            waitForText(active.name)
            composeRule.onNodeWithContentDescription(active.name).assertIsSelected().assertIsFocused()
            composeRule.onNodeWithContentDescription(next.name)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "繁体中文"))
                .performClick()
            composeRule.waitUntil(5_000) { composeRule.runOnUiThread { selected != null } }
            composeRule.runOnIdle {
                assertEquals(next.handle, selected?.file?.handle)
                assertEquals(ExternalVideoSubtitle.Plain(listOf(TimedTextCue(1_000, 3_000, "繁體字幕"))), selected?.content)
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun videoAutoplaysAndSwitchesBetweenEmbeddedTracksAndAutomaticSidecar() {
        val root = File(composeRule.activity.cacheDir, "subtitle-picker-${UUID.randomUUID()}")
        try {
            root.mkdirs()
            val name = "embedded-ass-srt.mkv"
            val assets = InstrumentationRegistry.getInstrumentation().context.assets
            assets.open("video/$name").use { input ->
                File(root, name).outputStream().use { output -> input.copyTo(output) }
            }
            val source = LocalFileSource(root)
            val sidecar = "embedded-ass-srt.cht.srt"
            File(root, sidecar).writeText("1\n00:00:00,000 --> 00:00:14,000\n已加载外挂字幕")
            fun file(name: String, kind: FileKind) = FileItem(
                name, FileHandle(source.key, source.kind, name), kind, File(root, name).length(), null,
            )
            val video = file(name, FileKind.Video)
            val external = file(sidecar, FileKind.Other)
            val state = PreviewState(
                media = StreamingMedia(source, video),
                videoSubtitle = LoadedVideoSubtitle(external, ExternalVideoSubtitle.Plain(listOf(TimedTextCue(0, 14_000, "已加载外挂字幕")))),
                videoSubtitleMatches = matchVideoSubtitles(video, listOf(external)),
            )
            composeRule.setContent {
                TvTheme {
                    VideoPreview(name, video.handle.path, state, listOf(video),
                        onPrevious = {}, onNext = {}, onSelect = {}, onBack = {}, onRetry = {})
                }
            }

            composeRule.onNodeWithContentDescription("视频预览，点击显示控制栏，左右滑动切换视频").performClick()
            clickWhenVisible("暂停")
            waitForText("播放")
            clickWhenVisible("字幕")
            composeRule.onNodeWithContentDescription(sidecar).assertIsSelected().assertIsFocused()
            composeRule.onNodeWithContentDescription("CHS")
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "内嵌 / 简体中文"))
                .performClick()
            checkCurrentInfo("CHS（内嵌 · 简体中文）")
            clickWhenVisible("字幕")
            composeRule.onNodeWithContentDescription("CHS").assertIsSelected().assertIsFocused()
            clickWhenVisible("Dialogue")
            checkCurrentInfo("Dialogue（内嵌 · 英语）")
            clickWhenVisible("字幕")
            composeRule.onNodeWithContentDescription("Dialogue").assertIsSelected().assertIsFocused()
            clickWhenVisible(sidecar)
            waitForText("已加载外挂字幕")
            waitForText("播放")
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun switchesEmbeddedAndSidecarAudioWithoutResettingPausedVideoOrSubtitle() {
        val root = File(composeRule.activity.cacheDir, "audio-tracks-${UUID.randomUUID()}")
        try {
            root.mkdirs()
            val source = LocalFileSource(root)
            val assets = InstrumentationRegistry.getInstrumentation().context.assets
            fun fixture(name: String, kind: FileKind): FileItem {
                val file = File(root, name)
                assets.open("video/$name").use { input -> file.outputStream().use { input.copyTo(it) } }
                return FileItem(name, FileHandle(source.key, source.kind, name), kind, file.length(), null)
            }
            val video = fixture("audio-tracks.mkv", FileKind.Video)
            val sidecar = fixture("audio-tracks.eng.flac", FileKind.Audio)
            val initialSubtitle = FileItem(
                "audio-tracks.srt", FileHandle(source.key, source.kind, "audio-tracks.srt"), FileKind.Other, null, null,
            )
            val state = PreviewState(
                media = StreamingMedia(source, video),
                videoAudioMatches = matchVideoAudio(video, listOf(video, sidecar)),
                videoSubtitle = LoadedVideoSubtitle(initialSubtitle, ExternalVideoSubtitle.Plain(listOf(TimedTextCue(0, 20_000, "示例字幕")))),
            )
            composeRule.setContent {
                TvTheme {
                    VideoPreview(video.name, video.handle.path, state, listOf(video),
                        onPrevious = {}, onNext = {}, onSelect = {}, onBack = {}, onRetry = {})
                }
            }

            composeRule.onNodeWithContentDescription("视频预览，点击显示控制栏，左右滑动切换视频").performClick()
            clickWhenVisible("暂停")
            clickWhenVisible("+10 秒")
            waitForText("00:10")
            clickWhenVisible("字幕")
            clickWhenVisible("CHT")
            checkCurrentInfo("CHT（内嵌 · 繁体中文）", "日语原声（内嵌 · 日语）")
            clickWhenVisible("音轨")
            clickWhenVisible("普通话")
            checkCurrentInfo("普通话（内嵌 · 中文）")
            clickWhenVisible("音轨")
            clickWhenVisible(sidecar.name)
            checkCurrentInfo("${sidecar.name}（外挂 · 英语）", "CHT（内嵌 · 繁体中文）", expectBitrates = true)
            waitForText("00:10")
            waitForText("播放")
            clickWhenVisible("音轨")
            composeRule.onNodeWithContentDescription(sidecar.name).assertIsSelected().assertIsFocused()
            clickWhenVisible("普通话")
            checkCurrentInfo("普通话（内嵌 · 中文）")
            waitForText("00:10")
        } finally {
            root.deleteRecursively()
        }
    }

    private fun checkCurrentInfo(vararg values: String, expectBitrates: Boolean = false) {
        clickWhenVisible("信息")
        waitForText("当前信息")
        values.forEach(::waitForText)
        if (expectBitrates) {
            waitForText("视频码率")
            waitForText("音频码率")
            composeRule.waitUntil(15_000) {
                composeRule.onAllNodesWithText(" kb/s", substring = true).fetchSemanticsNodes().size >= 2
            }
        }
        clickWhenVisible("关闭")
    }

    private fun waitForText(text: String, timeoutMillis: Long = 25_000L) {
        composeRule.waitUntil(timeoutMillis) { composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun clickWhenVisible(label: String, timeoutMillis: Long = 25_000L) {
        waitForText(label, timeoutMillis)
        composeRule.onNodeWithContentDescription(label).performClick()
    }
}
