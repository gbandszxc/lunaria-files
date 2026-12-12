package com.github.gbandszxc.lunariafiles

import android.view.KeyEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.data.ReadingState
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.data.persistence.AppDatabase
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutAction
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutBindings
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutSettingsRepository
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.ui.components.onTvMenuKey
import com.github.gbandszxc.lunariafiles.ui.preview.ImageViewer
import com.github.gbandszxc.lunariafiles.ui.preview.TextPreview
import com.github.gbandszxc.lunariafiles.ui.theme.LocalAppShortcuts
import com.github.gbandszxc.lunariafiles.ui.theme.TvTheme
import com.github.gbandszxc.lunariafiles.viewmodel.PreviewState
import com.github.gbandszxc.lunariafiles.viewmodel.ReaderController
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ShortcutSettingsTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun shortcutSettingsScreen_editsValidatesSwapsWithoutKeyLeakAndResetsAll() {
        val database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java,
        ).allowMainThreadQueries().build()
        val repository = ShortcutSettingsRepository(database)
        var parentMenuLeaks = 0
        try {
            composeRule.setContent {
                val shortcuts by repository.bindings.collectAsState(initial = ShortcutBindings.Default)
                var confirmResetAll by remember { mutableStateOf(false) }
                val menuFocus = remember { FocusRequester() }
                val firstActionFocus = remember { FocusRequester() }
                val resetAllFocus = remember { FocusRequester() }
                TvTheme {
                    Box(Modifier.fillMaxSize().onTvMenuKey { parentMenuLeaks++ }) {
                        Column(Modifier.fillMaxSize()) {
                            SettingsPageHeader("快捷键") {
                                ShortcutSettingsHeaderAction(
                                    hasCustomizations = shortcuts.hasCustomizations(),
                                    menuFocus = menuFocus,
                                    resetAllFocus = resetAllFocus,
                                    firstActionFocus = firstActionFocus,
                                    onRequestResetAll = { confirmResetAll = true },
                                )
                            }
                            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                                ShortcutSettingsContent(
                                    shortcuts = shortcuts,
                                    menuFocus = menuFocus,
                                    firstActionFocus = firstActionFocus,
                                    resetAllFocus = resetAllFocus,
                                    confirmResetAll = confirmResetAll,
                                    onDismissResetAll = { confirmResetAll = false },
                                    onBind = repository::bind,
                                    onClear = repository::clear,
                                    onReset = repository::reset,
                                    onResetAll = repository::resetAll,
                                    onMessage = {},
                                )
                            }
                        }
                    }
                }
            }

            composeRule.onNodeWithText("遥控器基础键位").assertIsDisplayed()
            composeRule.onNodeWithText("文件浏览").assertExists()
            composeRule.onNodeWithText("视频播放").assertExists()
            composeRule.onNodeWithText("图片、文本与音频").assertExists()

            // 普通操作拒绝方向键后仍保持录制，改按功能键 F2 成功保存
            composeRule.onNodeWithText("快捷菜单 / 文件操作").performScrollTo().performClick()
            composeRule.onNodeWithText("更换按键").performClick()
            composeRule.onNodeWithTag("shortcut-capture-box").assertIsFocused()

            pressKey(KeyEvent.KEYCODE_DPAD_DOWN)
            composeRule.onNodeWithText("方向键仅可用于", substring = true).assertIsDisplayed()

            pressKey(KeyEvent.KEYCODE_F2)
            composeRule.onNodeWithTag("shortcut-capture-box").assertDoesNotExist()
            composeRule.onNodeWithText("F2").assertIsDisplayed()

            // 录制菜单键时吞掉后续 KeyUp，不得透传触发外层 onTvMenuKey
            composeRule.onNodeWithText("回到列表顶部").performScrollTo().performClick()
            composeRule.onNodeWithText("更换按键").performClick()
            composeRule.onNodeWithTag("shortcut-capture-box").assertIsFocused()
            pressKey(KeyEvent.KEYCODE_MENU)
            composeRule.onNodeWithTag("shortcut-capture-box").assertDoesNotExist()
            assertEquals(0, parentMenuLeaks)

            // 同作用域互换按键（视频截图 ↔ 播放/暂停）
            composeRule.onNodeWithText("视频截图").performScrollTo().performClick()
            composeRule.onNodeWithText("更换按键").performClick()
            pressKey(KeyEvent.KEYCODE_DPAD_UP)
            composeRule.onNodeWithText("按键冲突").assertIsDisplayed()
            composeRule.onNodeWithText("互换按键").performClick()
            composeRule.waitUntil(3_000) {
                runBlocking {
                    val current = repository.bindings.first()
                    current.keyCode(ShortcutAction.VideoScreenshot) == KeyEvent.KEYCODE_DPAD_UP &&
                        current.keyCode(ShortcutAction.VideoPlayPause) == KeyEvent.KEYCODE_DPAD_DOWN
                }
            }

            // 全部恢复默认
            composeRule.onNodeWithText("全部恢复默认").performClick()
            composeRule.onNodeWithText("恢复默认").performClick()
            composeRule.waitUntil(3_000) {
                runBlocking { repository.bindings.first() == ShortcutBindings.Default }
            }
        } finally {
            database.close()
        }
    }

    @Test
    fun localAppShortcuts_appliesLiveCustomBindingsInImageViewerAndTextPreview() {
        var bindings by mutableStateOf(ShortcutBindings.Default)
        var screen by mutableStateOf("image")
        var previousCount = 0
        var nextCount = 0
        val sampleImages = listOf(
            FileItem("a.jpg", FileHandle("local", SourceKind.Local, "a.jpg"), FileKind.Image, null, null),
            FileItem("b.jpg", FileHandle("local", SourceKind.Local, "b.jpg"), FileKind.Image, null, null),
        )
        val longText = List(120) { index -> "Line ${index + 1}" }.joinToString("\n")

        val cacheDir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val notes = File.createTempFile("notes", ".txt", cacheDir).apply { writeText(longText) }
        val item = FileItem(notes.name, FileHandle("local", SourceKind.Local, notes.name), FileKind.Text, notes.length(), null)
        val reader = ReaderController(StreamingMedia(LocalFileSource(cacheDir), item), { ReadingState() }, {})
        composeRule.setContent {
            TvTheme {
                CompositionLocalProvider(LocalAppShortcuts provides bindings) {
                    if (screen == "image") {
                        ImageViewer(
                            name = "a.jpg",
                            selectedPath = "a.jpg",
                            state = PreviewState(loading = false),
                            images = sampleImages,
                            thumbnails = emptyMap(),
                            onPrevious = { previousCount++ },
                            onNext = { nextCount++ },
                            onSelect = {},
                            onThumbnailVisible = {},
                            onThumbnailHidden = {},
                            onBack = {},
                        )
                    } else {
                        LaunchedEffect(reader) {
                            try {
                                reader.run {}
                            } finally {
                                notes.delete()
                            }
                        }
                        TextPreview(
                            name = "notes.txt",
                            state = PreviewState(reader = reader, media = reader.media),
                            onBack = {},
                        )
                    }
                }
            }
        }

        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.runOnIdle { assertEquals(1, nextCount) }

        composeRule.runOnUiThread {
            bindings = ShortcutBindings(mapOf(ShortcutAction.ImageNext to KeyEvent.KEYCODE_N))
        }
        composeRule.waitForIdle()

        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.runOnIdle { assertEquals(1, nextCount) }

        pressKey(KeyEvent.KEYCODE_N)
        composeRule.runOnIdle {
            assertEquals(2, nextCount)
            assertEquals(0, previousCount)
        }

        // 切到文本预览验证默认别名翻页与自定义改绑即时生效
        composeRule.runOnUiThread {
            bindings = ShortcutBindings.Default
            screen = "text"
        }
        composeRule.waitUntil(5000) {
            composeRule.onAllNodesWithTag("reader-body").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reader-body").assertIsFocused()
        composeRule.onNodeWithTag("reader-controls").assertDoesNotExist()
        assertEquals(0, reader.state.value.location.offset)

        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        val secondPage = reader.state.value.location
        assertTrue(secondPage.offset > 0)

        pressKey(KeyEvent.KEYCODE_DPAD_LEFT)
        assertEquals(0, reader.state.value.location.offset)

        composeRule.runOnUiThread {
            bindings = ShortcutBindings(mapOf(ShortcutAction.TextPageDown to KeyEvent.KEYCODE_N))
        }
        composeRule.waitForIdle()

        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals(0, reader.state.value.location.offset)

        pressKey(KeyEvent.KEYCODE_N)
        assertEquals(secondPage, reader.state.value.location)
        composeRule.onNodeWithTag("reader-controls").assertDoesNotExist()
    }

    private fun pressKey(keyCode: Int) {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(keyCode)
        composeRule.waitForIdle()
    }
}
