package com.github.gbandszxc.lunariafiles.ui.preview

import android.view.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.ui.theme.TvTheme
import com.github.gbandszxc.lunariafiles.viewmodel.PreviewState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class VideoPreviewRemoteTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun menuFocusesCurrentEpisodeAndBackClosesItBeforeRequestingExit() {
        val episodes = List(50) { index ->
            val name = "Episode ${index + 1}.mp4"
            FileItem(name, FileHandle("local", SourceKind.Local, "series/$name"), FileKind.Video, null, null)
        }
        val current = episodes[39]
        var selected: FileItem? = null
        var exits = 0
        composeRule.setContent {
            TvTheme {
                VideoPreview(
                    name = current.name,
                    selectedPath = current.handle.path,
                    state = PreviewState(loading = true),
                    videos = episodes,
                    onPrevious = {},
                    onNext = {},
                    onSelect = { selected = it },
                    onBack = { exits++ },
                    onRetry = {},
                )
            }
        }

        pressKey(KeyEvent.KEYCODE_MENU)
        composeRule.onNodeWithContentDescription(current.name).assertIsFocused().assertIsSelected()
        pressKey(KeyEvent.KEYCODE_DPAD_DOWN)
        composeRule.onNodeWithContentDescription(episodes[40].name).assertIsFocused()
        pressKey(KeyEvent.KEYCODE_BACK)
        composeRule.onNodeWithContentDescription(current.name).assertDoesNotExist()
        composeRule.onNodeWithText("再按一次返回退出播放").assertDoesNotExist()

        composeRule.onNodeWithContentDescription("选集").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_ENTER)
        composeRule.onNodeWithContentDescription(current.name).assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_DOWN)
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.runOnIdle { assertEquals(episodes[40], selected) }

        pressKey(KeyEvent.KEYCODE_BACK)
        composeRule.onNodeWithText("再按一次返回退出播放").assertExists()
        composeRule.runOnIdle { assertEquals(0, exits) }
        pressKey(KeyEvent.KEYCODE_BACK)
        composeRule.runOnIdle { assertEquals(1, exits) }
    }

    @Test
    fun errorScreenOffersEpisodeSelectionWithUpAndEnter() {
        val video = FileItem("episode.mp4", FileHandle("local", SourceKind.Local, "episode.mp4"), FileKind.Video, null, null)
        composeRule.setContent {
            TvTheme {
                VideoPreview(
                    name = video.name,
                    selectedPath = video.handle.path,
                    state = PreviewState(error = "无法准备视频"),
                    videos = listOf(video),
                    onPrevious = {},
                    onNext = {},
                    onSelect = {},
                    onBack = {},
                    onRetry = {},
                )
            }
        }

        composeRule.onNodeWithContentDescription("重试").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_UP)
        composeRule.onNodeWithContentDescription("选集").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_ENTER)
        composeRule.onNodeWithContentDescription(video.name).assertIsFocused()
    }

    private fun pressKey(keyCode: Int) {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(keyCode)
        composeRule.waitForIdle()
    }
}
