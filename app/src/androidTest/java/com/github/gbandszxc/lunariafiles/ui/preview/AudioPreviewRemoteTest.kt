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
import com.github.gbandszxc.lunariafiles.data.persistence.AudioPreferences
import com.github.gbandszxc.lunariafiles.data.persistence.AudioSleepAction
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.domain.TimedTextCue
import com.github.gbandszxc.lunariafiles.ui.theme.TvTheme
import com.github.gbandszxc.lunariafiles.viewmodel.PreviewState
import org.junit.Assert.assertEquals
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
            var favorite by remember { mutableStateOf(false) }
            TvTheme {
                AudioPreview(
                    name = selected.name,
                    selectedPath = selected.handle.path,
                    state = PreviewState(media = StreamingMedia(source, selected)),
                    audio = AudioPlaybackState(playMode = mode, favorite = favorite),
                    tracks = tracks,
                    onSelectTrack = { selected = it },
                    actions = AudioPlayerActions(
                        onPrevious = {}, onNext = {}, onTogglePlayPause = {}, onSeek = {},
                        onCyclePlayMode = { mode = mode.next() }, onStartSleepTimer = {},
                        onCancelSleepTimer = {}, onBack = {}, onToggleFavorite = { favorite = !favorite },
                    ),
                )
            }
        }

        composeRule.onNodeWithContentDescription("播放进度，左右键或触屏拖动调整").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_MENU)
        composeRule.onNodeWithContentDescription("01.mp3").assertIsFocused().assertIsSelected()
        composeRule.onNodeWithText("15 分钟").assertDoesNotExist()
        pressKey(KeyEvent.KEYCODE_DPAD_DOWN)
        pressKey(KeyEvent.KEYCODE_ENTER)
        composeRule.onNodeWithContentDescription("02.mp3").assertDoesNotExist()
        composeRule.onNodeWithText("02.mp3").assertExists()

        repeat(2) { pressKey(KeyEvent.KEYCODE_DPAD_UP) }
        composeRule.onNodeWithContentDescription("选曲").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_ENTER)
        composeRule.onNodeWithContentDescription("02.mp3").assertIsFocused().assertIsSelected()
        pressKey(KeyEvent.KEYCODE_BACK)
        repeat(3) { pressKey(KeyEvent.KEYCODE_DPAD_DOWN) }
        composeRule.onNodeWithContentDescription("播放").assertIsFocused()
        repeat(2) { pressKey(KeyEvent.KEYCODE_DPAD_RIGHT) }
        for (label in listOf("列表非循环", "单曲循环", "列表循环", "随机播放")) {
            composeRule.onNodeWithContentDescription(label).assertIsFocused()
            pressKey(KeyEvent.KEYCODE_ENTER)
        }
        composeRule.onNodeWithContentDescription("列表非循环").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("收藏，长按加入歌单").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_ENTER)
        pressKey(KeyEvent.KEYCODE_MENU)
        composeRule.onNodeWithContentDescription("02.mp3").assertIsFocused().assertIsSelected()
        pressKey(KeyEvent.KEYCODE_BACK)
        composeRule.onNodeWithContentDescription("取消收藏，长按加入歌单").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        pressKey(KeyEvent.KEYCODE_DPAD_UP)
        pressKey(KeyEvent.KEYCODE_DPAD_DOWN)
        composeRule.onNodeWithContentDescription("睡眠定时").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_ENTER)
        composeRule.onNodeWithText("15 分钟").assertExists()
    }

    @Test
    fun coverKeepsFocusAcrossTrackChangeAndLyricsSeekRestoresLastControl() {
        val source = LocalFileSource(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
        val tracks = listOf("01.mp3", "02.mp3").map { name ->
            FileItem(name, FileHandle(source.key, source.kind, "Music/$name"), FileKind.Audio, null, null)
        }
        val cues = listOf(TimedTextCue(1_000, 3_500, "第一句"), TimedTextCue(3_500, Long.MAX_VALUE, "第二句"))
        var toggles = 0
        var lastSeek = -1L
        composeRule.setContent {
            var current by remember { mutableStateOf(tracks.first()) }
            TvTheme {
                AudioPreview(
                    name = current.name,
                    selectedPath = current.handle.path,
                    state = PreviewState(media = StreamingMedia(source, current), timedText = cues),
                    audio = AudioPlaybackState(positionMs = 1_000L, durationMs = 25_000L),
                    tracks = tracks,
                    onSelectTrack = { current = it },
                    actions = AudioPlayerActions(
                        onPrevious = { current = tracks.first() }, onNext = { current = tracks.last() },
                        onTogglePlayPause = { toggles++ }, onSeek = { lastSeek = it },
                        onCyclePlayMode = {}, onStartSleepTimer = {}, onCancelSleepTimer = {}, onBack = {},
                    ),
                )
            }
        }

        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals(6_000L, lastSeek)
        pressKey(KeyEvent.KEYCODE_DPAD_UP)
        pressKey(KeyEvent.KEYCODE_ENTER)
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("全屏封面，确认播放或暂停，左右切歌").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_ENTER)
        assertEquals(1, toggles)
        pressKey(KeyEvent.KEYCODE_BACK)
        composeRule.onNodeWithContentDescription("音频封面，按确认键查看全屏封面").assertIsFocused()
        composeRule.onNodeWithText("02.mp3").assertExists()

        repeat(2) { pressKey(KeyEvent.KEYCODE_DPAD_DOWN) }
        repeat(5) { pressKey(KeyEvent.KEYCODE_DPAD_RIGHT) }
        composeRule.onNodeWithContentDescription("全屏歌词").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_ENTER)
        pressKey(KeyEvent.KEYCODE_DPAD_UP)
        composeRule.onNodeWithContentDescription("歌词，上下选择，确认跳转").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_DOWN)
        pressKey(KeyEvent.KEYCODE_ENTER)
        assertEquals(3_500L, lastSeek)
        pressKey(KeyEvent.KEYCODE_BACK)
        composeRule.onNodeWithContentDescription("全屏歌词").assertIsFocused()
    }

    @Test
    fun customTimerWrapsEachWheelRejectsZeroAndReturnsToLastPreset() {
        var started = 0
        composeRule.setContent {
            TvTheme {
                SleepTimerDialog(
                    remainingMs = 0,
                    settings = AudioPreferences(customMinutes = 23 * 60 + 59),
                    onStart = { minutes, custom, action ->
                        if (custom && action == AudioSleepAction.Stop) started = minutes
                    },
                    onCancelTimer = {},
                    onDismiss = {},
                )
            }
        }
        repeat(4) { pressKey(KeyEvent.KEYCODE_DPAD_RIGHT) }
        pressKey(KeyEvent.KEYCODE_ENTER)
        composeRule.onNodeWithContentDescription("23小时，上下调节").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_DOWN)
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        pressKey(KeyEvent.KEYCODE_DPAD_DOWN)
        composeRule.onNodeWithText("定时至少为 1 分钟").assertExists()
        pressKey(KeyEvent.KEYCODE_ENTER)
        pressKey(KeyEvent.KEYCODE_ENTER)
        assertEquals(0, started)
        pressKey(KeyEvent.KEYCODE_DPAD_LEFT)
        pressKey(KeyEvent.KEYCODE_DPAD_DOWN)
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        pressKey(KeyEvent.KEYCODE_ENTER)
        assertEquals(1, started)
        pressKey(KeyEvent.KEYCODE_BACK)
        composeRule.onNodeWithContentDescription("自定义").assertIsFocused()
    }

    private fun pressKey(keyCode: Int) {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(keyCode)
        composeRule.waitForIdle()
    }
}
