package com.github.gbandszxc.lunariafiles.ui.preview

import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.data.VideoPlayMode
import com.github.gbandszxc.lunariafiles.domain.ExternalVideoSubtitle
import com.github.gbandszxc.lunariafiles.domain.LoadedVideoSubtitle
import com.github.gbandszxc.lunariafiles.domain.SavedVideoScreenshot
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.domain.TimedTextCue
import com.github.gbandszxc.lunariafiles.plugins.LocalEnabledPluginsOverride
import com.github.gbandszxc.lunariafiles.ui.theme.TvTheme
import com.github.gbandszxc.lunariafiles.viewmodel.PreviewState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID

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

    @Test
    fun screenshotToastShowsPreviewOnSuccessAndFailureAndDismissesWithinThreeSeconds() {
        val toastState = VideoScreenshotToastState()
        val sampleBitmap = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color(0xFFA689FA).toArgb())
        }
        val preview = try {
            createScreenshotPreview(sampleBitmap)
        } finally {
            sampleBitmap.recycle()
        }

        composeRule.setContent {
            TvTheme {
                VideoScreenshotToastHost(state = toastState)
            }
        }

        assertTrue(SCREENSHOT_TOAST_DURATION_MS <= 3_000L)
        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.runOnIdle {
                toastState.showSuccess(preview, "JPG · Download/Lunaria Files")
            }
            composeRule.mainClock.advanceTimeBy(400)
            composeRule.onNodeWithTag("video-screenshot-toast").assertIsDisplayed()
            composeRule.onNodeWithContentDescription("截图预览").assertIsDisplayed()
            composeRule.onNodeWithText("截图已保存").assertIsDisplayed()
            composeRule.onNodeWithText("JPG · Download/Lunaria Files").assertIsDisplayed()

            composeRule.mainClock.advanceTimeBy(1_800)
            composeRule.onNodeWithTag("video-screenshot-toast").assertExists()

            composeRule.mainClock.advanceTimeBy(800)
            composeRule.onNodeWithTag("video-screenshot-toast").assertDoesNotExist()

            composeRule.runOnIdle {
                toastState.showFailure("无法保存截图，请检查保存位置")
            }
            composeRule.mainClock.advanceTimeBy(400)
            composeRule.onNodeWithTag("video-screenshot-toast").assertIsDisplayed()
            composeRule.onNodeWithContentDescription("截图预览").assertDoesNotExist()
            composeRule.onNodeWithText("无法保存截图，请检查保存位置").assertIsDisplayed()

            composeRule.mainClock.advanceTimeBy(2_600)
            composeRule.onNodeWithTag("video-screenshot-toast").assertDoesNotExist()
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun changingModeDuringPlaybackLoopsThenAdvancesOnceAndStopsAtListEnd() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val root = File(instrumentation.targetContext.cacheDir, "video-mode-${UUID.randomUUID()}")
        try {
            root.mkdirs()
            val source = LocalFileSource(root)
            val videos = listOf("B.mkv", "A.mkv").map { name ->
                val file = File(root, name)
                instrumentation.context.assets.open("video/hevc-main10.mkv").use { input ->
                    file.outputStream().use { input.copyTo(it) }
                }
                FileItem(name, FileHandle(source.key, source.kind, name), FileKind.Video, file.length(), null)
            }
            var current by mutableStateOf(videos.first())
            var mode by mutableStateOf(VideoPlayMode.Off)
            val selections = mutableListOf<FileItem>()
            composeRule.setContent {
                TvTheme {
                    VideoPreview(
                        name = current.name,
                        selectedPath = current.handle.path,
                        state = PreviewState(media = StreamingMedia(source, current)),
                        videos = videos,
                        onPrevious = {},
                        onNext = {},
                        onSelect = {
                            selections.add(it)
                            current = it
                        },
                        onBack = {},
                        onRetry = {},
                        playMode = mode,
                        onPlayModeChange = { mode = it },
                    )
                }
            }
            fun waitFor(label: String) = composeRule.waitUntil(20_000) {
                composeRule.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
            }

            waitFor("重播")
            composeRule.runOnIdle { assertTrue(selections.isEmpty()) }
            repeat(3) { pressKey(KeyEvent.KEYCODE_DPAD_RIGHT) }
            composeRule.onNodeWithContentDescription("连播方式，不连播").assertIsFocused()
            pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
            composeRule.onNodeWithContentDescription("不连播").assertIsFocused().assertIsSelected()
            pressKey(KeyEvent.KEYCODE_DPAD_DOWN)
            pressKey(KeyEvent.KEYCODE_BACK)
            composeRule.onNodeWithContentDescription("连播方式，不连播").assertIsFocused()
            pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
            pressKey(KeyEvent.KEYCODE_DPAD_DOWN)
            pressKey(KeyEvent.KEYCODE_DPAD_DOWN)
            pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
            composeRule.onNodeWithContentDescription("连播方式，单视频循环").assertIsFocused()
            composeRule.onNodeWithContentDescription("重播").performClick()
            waitFor("00:03")
            waitFor("00:01")
            composeRule.runOnIdle { assertTrue(selections.isEmpty()) }
            composeRule.onNodeWithContentDescription("连播方式，单视频循环").performClick()
            composeRule.onNodeWithContentDescription("列表连播").performClick()
            waitFor(videos.last().name)
            waitFor("重播")
            composeRule.runOnIdle { assertEquals(listOf(videos.last()), selections) }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun videoTopBarIncludesScreenshotButtonForTouchAndDpadNavigation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "video-screenshot-ui-${UUID.randomUUID()}")
        try {
            root.mkdirs()
            val name = "embedded-ass-srt.mkv"
            InstrumentationRegistry.getInstrumentation().context.assets.open("video/$name").use { input ->
                File(root, name).outputStream().use { output -> input.copyTo(output) }
            }
            val source = LocalFileSource(root)
            val file = File(root, name)
            val video = FileItem(name, FileHandle(source.key, source.kind, name), FileKind.Video, file.length(), null)
            val subtitleFile = FileItem("embedded-ass-srt.srt", FileHandle(source.key, source.kind, "embedded-ass-srt.srt"), FileKind.Other, null, null)
            val state = PreviewState(
                media = StreamingMedia(source, video),
                videoSubtitle = LoadedVideoSubtitle(
                    subtitleFile,
                    ExternalVideoSubtitle.Plain(listOf(TimedTextCue(0, 20_000, "截图字幕测试"))),
                ),
            )
            var captureCount = 0

            composeRule.setContent {
                TvTheme {
                    CompositionLocalProvider(LocalEnabledPluginsOverride provides { emptyList() }) {
                        VideoPreviewHost(
                            name = name,
                            selectedPath = video.handle.path,
                            state = state,
                            videos = listOf(video),
                            onPrevious = {},
                            onNext = {},
                            onSelect = {},
                            onBack = {},
                            onRetry = {},
                            saveScreenshot = { _, bitmap, settings ->
                                assertTrue(bitmap.width > 0 && bitmap.height > 0)
                                captureCount += 1
                                SavedVideoScreenshot("shot-$captureCount.${settings.format.extension}", "NAS / Shots")
                            },
                        )
                    }
                }
            }

            // 展开控制栏后先暂停播放避免 250ms 进度刷新阻塞空闲检测，再等待「截图」可用。
            composeRule.onNodeWithContentDescription("视频预览，点击显示控制栏，左右滑动切换视频").performClick()
            composeRule.waitUntil(25_000) {
                composeRule.onAllNodesWithText("暂停").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithContentDescription("暂停").performClick()
            composeRule.waitUntil(10_000) {
                composeRule.onAllNodesWithText("播放").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitUntil(25_000) {
                composeRule.onAllNodes(hasContentDescription("截图") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }

            // 遥控器在顶栏「字幕 ↔ 截图 ↔ 信息」之间导航。
            pressKey(KeyEvent.KEYCODE_DPAD_UP)
            composeRule.onNodeWithContentDescription("返回").assertIsFocused()
            pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
            composeRule.onNodeWithContentDescription("选集").assertIsFocused()
            pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
            composeRule.onNodeWithContentDescription("音轨").assertIsFocused()
            pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
            composeRule.onNodeWithContentDescription("字幕").assertIsFocused()
            pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
            composeRule.onNodeWithContentDescription("截图").assertIsFocused()
            pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
            composeRule.onNodeWithContentDescription("信息").assertIsFocused()
            pressKey(KeyEvent.KEYCODE_DPAD_LEFT)
            composeRule.onNodeWithContentDescription("截图").assertIsFocused()

            // 触屏点击顶栏「截图」按钮触发截图并弹出小窗预览提示。
            composeRule.onNodeWithContentDescription("截图").performClick()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("截图已保存").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithContentDescription("截图预览").assertIsDisplayed()
            composeRule.onNodeWithText("NAS / Shots", substring = true).assertIsDisplayed()
            assertEquals(1, captureCount)

            // 隐藏控制栏后按遥控器下键触发截图，同样弹出成功提示。
            composeRule.mainClock.advanceTimeBy(2_700)
            composeRule.waitForIdle()
            composeRule.onNodeWithText("截图已保存").assertDoesNotExist()
            composeRule.onNodeWithContentDescription("视频预览，点击显示控制栏，左右滑动切换视频").performClick()
            composeRule.waitForIdle()
            pressKey(KeyEvent.KEYCODE_DPAD_DOWN)
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("截图已保存").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithContentDescription("截图预览").assertIsDisplayed()
            assertEquals(2, captureCount)
        } finally {
            root.deleteRecursively()
        }
    }

    private fun pressKey(keyCode: Int) {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(keyCode)
        composeRule.waitForIdle()
    }
}
