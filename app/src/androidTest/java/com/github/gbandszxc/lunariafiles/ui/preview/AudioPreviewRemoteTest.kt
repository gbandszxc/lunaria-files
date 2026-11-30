package com.github.gbandszxc.lunariafiles.ui.preview

import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.ui.theme.TvTheme
import com.github.gbandszxc.lunariafiles.viewmodel.PreviewState
import org.junit.Rule
import org.junit.Test

class AudioPreviewRemoteTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun menuAndTopButtonOpenTrackListAndBottomButtonCyclesModes() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val source = LocalFileSource(instrumentation.targetContext.cacheDir)
        val tracks = listOf("01.mp3", "02.mp3").map { name ->
            FileItem(name, FileHandle(source.key, source.kind, "Music/$name"), FileKind.Audio, null, null)
        }
        composeRule.setContent {
            var selected by remember { mutableStateOf(tracks.first()) }
            var mode by remember { mutableStateOf(AudioPlayMode.Sequential) }
            TvTheme {
                AudioPreview(
                    name = selected.name,
                    selectedPath = selected.handle.path,
                    state = PreviewState(media = StreamingMedia(source, selected)),
                    audio = AudioPlaybackState(playMode = mode),
                    tracks = tracks,
                    onSelectTrack = { selected = it },
                    actions = AudioPlayerActions(
                        onPrevious = {}, onNext = {}, onTogglePlayPause = {}, onSeek = {},
                        onCyclePlayMode = { mode = mode.next() }, onStartSleepTimer = {},
                        onCancelSleepTimer = {}, onBack = {},
                    ),
                )
            }
        }

        pressKey(KeyEvent.KEYCODE_MENU)
        composeRule.onNodeWithContentDescription("01.mp3").assertIsFocused().assertIsSelected()
        composeRule.onNodeWithText("15 分钟").assertDoesNotExist()
        pressKey(KeyEvent.KEYCODE_DPAD_DOWN)
        pressKey(KeyEvent.KEYCODE_ENTER)
        composeRule.onNodeWithContentDescription("02.mp3").assertDoesNotExist()
        composeRule.onNodeWithText("02.mp3").assertExists()

        repeat(3) { pressKey(KeyEvent.KEYCODE_DPAD_UP) }
        composeRule.onNodeWithContentDescription("选曲").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_ENTER)
        composeRule.onNodeWithContentDescription("02.mp3").assertIsFocused().assertIsSelected()
        pressKey(KeyEvent.KEYCODE_BACK)
        repeat(2) { pressKey(KeyEvent.KEYCODE_DPAD_DOWN) }
        repeat(2) { pressKey(KeyEvent.KEYCODE_DPAD_RIGHT) }
        for (label in listOf("列表非循环", "单曲循环", "列表循环", "随机播放")) {
            composeRule.onNodeWithContentDescription(label).assertIsFocused()
            pressKey(KeyEvent.KEYCODE_ENTER)
        }
        composeRule.onNodeWithContentDescription("列表非循环").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("定时退出").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_ENTER)
        composeRule.onNodeWithText("15 分钟").assertExists()
    }

    private fun pressKey(keyCode: Int) {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(keyCode)
        composeRule.waitForIdle()
    }
}
