package com.github.gbandszxc.lunariafiles.ui.preview

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.FileSource
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.domain.TimedTextCue
import com.github.gbandszxc.lunariafiles.domain.ExternalVideoSubtitle
import com.github.gbandszxc.lunariafiles.ui.theme.TvTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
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
            var selected: ExternalVideoSubtitle? = null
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
                assertEquals(ExternalVideoSubtitle.Plain(listOf(TimedTextCue(1_000, 3_000, "测试字幕"))), selected)
            }
        } finally {
            root.deleteRecursively()
        }
    }

    private fun waitForText(text: String) {
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun clickWhenVisible(label: String) {
        waitForText(label)
        composeRule.onNodeWithContentDescription(label).performClick()
    }
}
