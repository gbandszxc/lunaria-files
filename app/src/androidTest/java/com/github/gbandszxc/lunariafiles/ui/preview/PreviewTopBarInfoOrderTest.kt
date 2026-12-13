package com.github.gbandszxc.lunariafiles.ui.preview

import android.view.KeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.data.ReadingState
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.data.persistence.ImageReadingOptions
import com.github.gbandszxc.lunariafiles.domain.ExternalVideoSubtitle
import com.github.gbandszxc.lunariafiles.domain.ImageModel
import com.github.gbandszxc.lunariafiles.domain.ImageSpread
import com.github.gbandszxc.lunariafiles.domain.LoadedVideoSubtitle
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.domain.TimedTextCue
import com.github.gbandszxc.lunariafiles.plugins.LocalEnabledPluginsOverride
import com.github.gbandszxc.lunariafiles.plugins.PluginDescriptor
import com.github.gbandszxc.lunariafiles.plugins.PluginSurface
import com.github.gbandszxc.lunariafiles.plugins.danmakuPlugin
import com.github.gbandszxc.lunariafiles.ui.theme.TvDisplayScale
import com.github.gbandszxc.lunariafiles.ui.theme.TvTheme
import com.github.gbandszxc.lunariafiles.viewmodel.PreviewState
import com.github.gbandszxc.lunariafiles.viewmodel.ReaderController
import java.io.File
import java.util.UUID
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PreviewTopBarInfoOrderTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun externalPlugin(surface: PluginSurface) = PluginDescriptor(
        id = "com.example.ext/.${surface.name}Activity",
        name = "测试扩展",
        surfaces = setOf(surface),
        hasSettings = false,
    )

    @Test
    fun videoTopBar_placesDanmakuOnlyBeforeInfo() {
        runVideoTopBarCase(listOf(danmakuPlugin)) {
            pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
            composeRule.onNodeWithContentDescription("弹幕匹配").assertIsFocused()
            pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
            composeRule.onNodeWithContentDescription("信息").assertIsFocused()
            pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
            composeRule.onNodeWithContentDescription("信息").assertIsFocused()

            assertLeftToRightOrder("截图", "弹幕匹配", "信息")

            pressKey(KeyEvent.KEYCODE_DPAD_LEFT)
            composeRule.onNodeWithContentDescription("弹幕匹配").assertIsFocused()
            pressKey(KeyEvent.KEYCODE_DPAD_LEFT)
            composeRule.onNodeWithContentDescription("截图").assertIsFocused()
        }
    }

    @Test
    fun videoTopBar_placesDanmakuAndExternalExtensionBeforeInfo() {
        runVideoTopBarCase(listOf(danmakuPlugin, externalPlugin(PluginSurface.Video))) {
            pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
            composeRule.onNodeWithContentDescription("弹幕匹配").assertIsFocused()
            pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
            composeRule.onNodeWithContentDescription("扩展").assertIsFocused()
            pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
            composeRule.onNodeWithContentDescription("信息").assertIsFocused()
            pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
            composeRule.onNodeWithContentDescription("信息").assertIsFocused()

            assertLeftToRightOrder("截图", "弹幕匹配", "扩展", "信息")

            pressKey(KeyEvent.KEYCODE_DPAD_LEFT)
            composeRule.onNodeWithContentDescription("扩展").assertIsFocused()
            pressKey(KeyEvent.KEYCODE_DPAD_LEFT)
            composeRule.onNodeWithContentDescription("弹幕匹配").assertIsFocused()
            pressKey(KeyEvent.KEYCODE_DPAD_LEFT)
            composeRule.onNodeWithContentDescription("截图").assertIsFocused()
        }
    }

    @Test
    fun imageToolbar_placesExtensionBeforeInfoInSingleAndDoublePage() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = LocalFileSource(context.cacheDir)
        val item = FileItem("01.jpg", FileHandle(source.key, source.kind, "01.jpg"), FileKind.Image, null, null)
        setScaledContent(PluginSurface.Image) {
            var options by remember { mutableStateOf(ImageReadingOptions()) }
            val modeFocus = remember { FocusRequester() }
            val filmstripFocus = remember { FocusRequester() }
            ImageToolbar(
                image = ImageModel(source, item),
                spread = if (options.doublePage) ImageSpread(0, 1, 0.5f) else ImageSpread(0),
                count = 2,
                options = options,
                pairFromIndex = -1,
                modeFocus = modeFocus,
                filmstripFocus = filmstripFocus,
                onFocus = {},
                onReadingOptionsChange = { options = it },
                onInfo = {},
                onBack = {},
            )
            LaunchedEffect(Unit) {
                withFrameNanos { }
                modeFocus.requestFocus()
            }
        }

        composeRule.onNodeWithContentDescription("单页，切换到双页").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("扩展").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("信息").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("信息").assertIsFocused()
        assertLeftToRightOrder("单页，切换到双页", "扩展", "信息")

        pressKey(KeyEvent.KEYCODE_DPAD_LEFT)
        composeRule.onNodeWithContentDescription("扩展").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_LEFT)
        composeRule.onNodeWithContentDescription("单页，切换到双页").assertIsFocused()

        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.onNodeWithContentDescription("双页，切换到单页").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("从左向右，切换到右起").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("配对").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("扩展").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("信息").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("信息").assertIsFocused()
        assertLeftToRightOrder("配对", "扩展", "信息")

        pressKey(KeyEvent.KEYCODE_DPAD_LEFT)
        composeRule.onNodeWithContentDescription("扩展").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_LEFT)
        composeRule.onNodeWithContentDescription("配对").assertIsFocused()
    }

    @Test
    fun audioTopBar_placesExtensionBeforeInfo() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = LocalFileSource(context.cacheDir)
        val track = FileItem("01.mp3", FileHandle(source.key, source.kind, "Music/01.mp3"), FileKind.Audio, null, null)
        setScaledContent(PluginSurface.Audio) {
            val focus = remember { AudioFocusTargets() }
            AudioTopBar(
                media = StreamingMedia(source, track),
                fileName = track.name,
                path = track.handle.path,
                tracks = listOf(track),
                hasMedia = true,
                focus = focus,
                actions = AudioPlayerActions({}, {}, {}, {}, {}, {}, {}, {}),
                onQueue = {},
                onSettings = {},
                onInfo = {},
            )
            LaunchedEffect(Unit) {
                withFrameNanos { }
                focus.settings.requestFocus()
            }
        }

        composeRule.onNodeWithContentDescription("音频显示").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("扩展").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("信息").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("信息").assertIsFocused()
        assertLeftToRightOrder("音频显示", "扩展", "信息")

        pressKey(KeyEvent.KEYCODE_DPAD_LEFT)
        composeRule.onNodeWithContentDescription("扩展").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_LEFT)
        composeRule.onNodeWithContentDescription("音频显示").assertIsFocused()
    }

    @Test
    fun textPreview_placesExtensionBeforeInfo() {
        val cacheDir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val file = File.createTempFile("preview-order", ".txt", cacheDir).apply {
            writeText("第一行正文\n第二行正文\n")
        }
        val source = LocalFileSource(cacheDir)
        val item = FileItem(file.name, FileHandle(source.key, source.kind, file.name), FileKind.Text, file.length(), null)
        val controller = ReaderController(StreamingMedia(source, item), { ReadingState() }, {})
        try {
            setScaledContent(PluginSurface.Text) {
                LaunchedEffect(controller) { controller.run {} }
                TextPreview(file.name, PreviewState(reader = controller, media = controller.media), {})
            }
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithTag("reader-body").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()

            pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
            composeRule.onNodeWithContentDescription("自动 / 纯文本").assertIsFocused()
            pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
            composeRule.onNodeWithContentDescription("显示行号").assertIsFocused()
            pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
            composeRule.onNodeWithContentDescription("纯文本设置").assertIsFocused()
            pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
            composeRule.onNodeWithContentDescription("编码").assertIsFocused()
            pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
            composeRule.onNodeWithContentDescription("扩展").assertIsFocused()
            pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
            composeRule.onNodeWithContentDescription("信息").assertIsFocused()
            pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
            composeRule.onNodeWithContentDescription("信息").assertIsFocused()
            assertLeftToRightOrder("编码", "扩展", "信息")

            pressKey(KeyEvent.KEYCODE_DPAD_LEFT)
            composeRule.onNodeWithContentDescription("扩展").assertIsFocused()
            pressKey(KeyEvent.KEYCODE_DPAD_LEFT)
            composeRule.onNodeWithContentDescription("编码").assertIsFocused()
        } finally {
            file.delete()
        }
    }

    private fun runVideoTopBarCase(plugins: List<PluginDescriptor>, verify: () -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "video-order-ui-${UUID.randomUUID()}")
        try {
            root.mkdirs()
            val name = "embedded-ass-srt.mkv"
            InstrumentationRegistry.getInstrumentation().context.assets.open("video/$name").use { input ->
                File(root, name).outputStream().use { output -> input.copyTo(output) }
            }
            val source = LocalFileSource(root)
            val file = File(root, name)
            val video = FileItem(name, FileHandle(source.key, source.kind, name), FileKind.Video, file.length(), null)
            val subtitleFile = FileItem(
                "embedded-ass-srt.srt",
                FileHandle(source.key, source.kind, "embedded-ass-srt.srt"),
                FileKind.Other,
                null,
                null,
            )
            val state = PreviewState(
                media = StreamingMedia(source, video),
                videoSubtitle = LoadedVideoSubtitle(
                    subtitleFile,
                    ExternalVideoSubtitle.Plain(listOf(TimedTextCue(0, 20_000, "测试字幕"))),
                ),
            )
            composeRule.setContent {
                TvTheme {
                    TvDisplayScale(1f) {
                        CompositionLocalProvider(
                            LocalEnabledPluginsOverride provides { surface ->
                                if (surface == PluginSurface.Video) plugins else emptyList()
                            },
                        ) {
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
                            )
                        }
                    }
                }
            }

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

            verify()
        } finally {
            root.deleteRecursively()
        }
    }

    private fun setScaledContent(surface: PluginSurface, content: @Composable () -> Unit) {
        val plugin = externalPlugin(surface)
        composeRule.setContent {
            TvTheme {
                TvDisplayScale(1f) {
                    CompositionLocalProvider(
                        LocalEnabledPluginsOverride provides { target ->
                            if (target == surface) listOf(plugin) else emptyList()
                        },
                        content = content,
                    )
                }
            }
        }
    }

    private fun assertLeftToRightOrder(vararg descriptions: String) {
        val boxes = descriptions.map { desc ->
            desc to composeRule.onNodeWithContentDescription(desc).fetchSemanticsNode().boundsInRoot
        }
        for (index in 0 until boxes.lastIndex) {
            val (leftName, leftBox) = boxes[index]
            val (rightName, rightBox) = boxes[index + 1]
            assertTrue(
                "$leftName (${leftBox.right}) 应位于 $rightName (${rightBox.left}) 左侧",
                leftBox.right <= rightBox.left + 0.5f,
            )
        }
    }

    private fun pressKey(keyCode: Int) {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(keyCode)
        composeRule.waitForIdle()
    }
}
