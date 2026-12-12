package com.github.gbandszxc.lunariafiles

import android.os.SystemClock
import android.view.KeyEvent
import android.view.ViewConfiguration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.persistence.AppDatabase
import com.github.gbandszxc.lunariafiles.data.persistence.AudioHistoryEntry
import com.github.gbandszxc.lunariafiles.data.persistence.AudioLibraryRepository
import com.github.gbandszxc.lunariafiles.data.persistence.AudioTrack
import com.github.gbandszxc.lunariafiles.data.persistence.FileOpenHistoryEntry
import com.github.gbandszxc.lunariafiles.data.persistence.HistoryRecord
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutAction
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutBindings
import com.github.gbandszxc.lunariafiles.ui.theme.LocalAppShortcuts
import com.github.gbandszxc.lunariafiles.ui.theme.TvTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FileOpenHistoryScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val videoEntry = FileOpenHistoryEntry(
        id = 2L,
        sourceKey = "local",
        sourceTitle = "本地文件",
        path = "Movies/movie.mkv",
        name = "movie.mkv",
        kind = FileKind.Video.name,
        openedAtMillis = 2_000L,
    )
    private val imageEntry = FileOpenHistoryEntry(
        id = 1L,
        sourceKey = "smb:nas",
        sourceTitle = "NAS",
        path = "Photos/photo.jpg",
        name = "photo.jpg",
        kind = FileKind.Image.name,
        openedAtMillis = 1_000L,
    )

    @Test
    fun musicHistoryPaginatesIndependentlyAndPlaysTheFocusedFileNotItsDisplayTitle() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val library = AudioLibraryRepository(db)
            runBlocking {
                db.withTransaction {
                    for (n in 1..51) {
                        val song = AudioTrack("local", "本机", "Music/$n.mp3", "$n.mp3", 8, 9, "曲目 $n", "A", "B")
                        db.audioLibraryDao().record(AudioHistoryEntry(song, n.toLong()))
                    }
                }
            }
            var opened: FileOpenHistoryEntry? = null
            var show by mutableStateOf(true)
            composeRule.setContent {
                TvTheme {
                    if (show) FileOpenHistoryScreen(
                        entries = emptyList(),
                        onBack = {},
                        music = library,
                        initialAudio = true,
                        onPlayMusic = { item, _ -> opened = item },
                    )
                }
            }
            composeRule.waitUntil(5_000) { composeRule.onAllNodes(hasText("1 / 2")).fetchSemanticsNodes().isNotEmpty() }
            composeRule.onNode(hasText("曲目 51") and hasClickAction()).assertIsFocused()
            pressKey(KeyEvent.KEYCODE_PAGE_DOWN)
            composeRule.onNode(hasText("曲目 1") and hasClickAction()).assertIsFocused()
            pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
            composeRule.runOnIdle {
                assertEquals("Music/1.mp3", opened?.path)
                show = false
            }
            composeRule.waitForIdle()
        } finally {
            db.close()
        }
    }

    @Test
    fun confirmOpensDirectlyAndMenuOrLongPressOpensContextActionsDialog() {
        var opened: FileOpenHistoryEntry? = null
        var openedDirectory: FileOpenHistoryEntry? = null
        var shortcuts by mutableStateOf(ShortcutBindings.Default)

        composeRule.setContent {
            TvTheme {
                CompositionLocalProvider(LocalAppShortcuts provides shortcuts) {
                    FileOpenHistoryScreen(
                        entries = listOf(HistoryRecord(imageEntry), HistoryRecord(videoEntry, 23_000L, 60_000L)),
                        onBack = {},
                        onOpen = { opened = it },
                        onOpenDirectory = { openedDirectory = it },
                    )
                }
            }
        }

        // 续播项优先，底部目录随焦点变化，向上回到当前分类。
        val firstRow = composeRule.onNode(hasText("movie.mkv") and hasClickAction())
        firstRow.assertIsFocused()
        composeRule.onNodeWithText("继续观看 · 00:23").assertExists()
        composeRule.onNodeWithText("本地文件 / Movies").assertExists()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithText("NAS / Photos").assertExists()
        pressKey(KeyEvent.KEYCODE_MENU)
        composeRule.onNodeWithContentDescription("跳转到所在目录").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.runOnIdle { assertEquals(imageEntry, openedDirectory) }
        openedDirectory = null
        pressKey(KeyEvent.KEYCODE_DPAD_UP)
        composeRule.onNodeWithContentDescription("全部").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_DOWN)
        firstRow.assertIsFocused()

        // 短按确认直接打开文件，不弹出操作菜单。
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.runOnIdle {
            assertEquals(videoEntry, opened)
            assertNull(openedDirectory)
        }
        composeRule.onNodeWithContentDescription("跳转到所在目录").assertDoesNotExist()
        opened = null

        // 菜单键打开右键操作菜单（不回跳到筛选分类），默认聚焦「跳转到所在目录」。
        pressKey(KeyEvent.KEYCODE_MENU)
        composeRule.onNodeWithContentDescription("跳转到所在目录").assertIsFocused()
        composeRule.onNodeWithContentDescription("全部").assertExists()
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.runOnIdle {
            assertEquals(videoEntry, openedDirectory)
            assertNull(opened)
        }
        composeRule.onNodeWithContentDescription("跳转到所在目录").assertDoesNotExist()
        openedDirectory = null

        // 再次打开菜单并选择「打开」，然后测试 Back 键关闭菜单并恢复原记录行焦点。
        pressKey(KeyEvent.KEYCODE_MENU)
        composeRule.onNodeWithContentDescription("跳转到所在目录").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("打开").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.runOnIdle {
            assertEquals(videoEntry, opened)
            assertNull(openedDirectory)
        }
        opened = null

        pressKey(KeyEvent.KEYCODE_MENU)
        composeRule.onNodeWithContentDescription("跳转到所在目录").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_BACK)
        composeRule.onNodeWithContentDescription("跳转到所在目录").assertDoesNotExist()
        firstRow.assertIsFocused()

        // 长按确认键仅在松开时弹出操作菜单，不直接打开也不自动执行菜单首项。
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val downTime = SystemClock.uptimeMillis()
        instrumentation.sendKeySync(KeyEvent(downTime, downTime, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0))
        try {
            SystemClock.sleep(ViewConfiguration.getLongPressTimeout().toLong() + 100)
            composeRule.onNodeWithContentDescription("跳转到所在目录").assertDoesNotExist()
        } finally {
            val upTime = SystemClock.uptimeMillis()
            instrumentation.sendKeySync(KeyEvent(downTime, upTime, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER, 0))
        }
        composeRule.onNodeWithContentDescription("跳转到所在目录").assertIsFocused()
        composeRule.runOnIdle {
            assertNull(opened)
            assertNull(openedDirectory)
        }
        pressKey(KeyEvent.KEYCODE_BACK)
        firstRow.assertIsFocused()

        // 标题栏按菜单键仍聚焦当前筛选分类，自定义快捷键同步生效。
        shortcuts = ShortcutBindings(mapOf(ShortcutAction.BrowserMenu to KeyEvent.KEYCODE_F2))
        composeRule.waitForIdle()
        pressKey(KeyEvent.KEYCODE_DPAD_UP)
        composeRule.onNodeWithContentDescription("全部").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_LEFT)
        composeRule.onNodeWithContentDescription("返回").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_F2)
        composeRule.onNodeWithContentDescription("全部").assertIsFocused()

        pressKey(KeyEvent.KEYCODE_DPAD_DOWN)
        firstRow.assertIsFocused()
        pressKey(KeyEvent.KEYCODE_F2)
        composeRule.onNodeWithContentDescription("跳转到所在目录").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_BACK)
        firstRow.assertIsFocused()

        // 触屏点击直接打开；触屏长按打开操作菜单。
        val secondRow = composeRule.onNode(hasText("photo.jpg") and hasClickAction())
        secondRow.performClick()
        composeRule.runOnIdle { assertEquals(imageEntry, opened) }
        opened = null

        secondRow.performTouchInput { longClick() }
        composeRule.onNodeWithContentDescription("跳转到所在目录").assertIsFocused()
        composeRule.runOnIdle { assertNull(opened) }
    }

    @Test
    fun sameNamedFilesKeepTheirOwnDirectoryAcrossScrollAndEmptyFilter() {
        val records = List(13) { index ->
            HistoryRecord(videoEntry.copy(id = index + 1L, path = "Shows/Season $index/movie.mkv"))
        }
        var target: FileOpenHistoryEntry? = null
        composeRule.setContent {
            TvTheme {
                FileOpenHistoryScreen(records, onBack = {}, onOpenDirectory = { target = it })
            }
        }
        repeat(2) { pressKey(KeyEvent.KEYCODE_DPAD_DOWN) }
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithText("本地文件 / Shows / Season 9").assertExists()
        pressKey(KeyEvent.KEYCODE_MENU)
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.runOnIdle { assertEquals(records[9].entry, target) }
        repeat(3) { pressKey(KeyEvent.KEYCODE_DPAD_UP) }
        composeRule.onNodeWithContentDescription("全部").assertIsFocused()
        repeat(2) { pressKey(KeyEvent.KEYCODE_DPAD_RIGHT) }
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.onNodeWithText("此类别暂无打开历史").assertExists()
        composeRule.onNodeWithContentDescription("音频").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_LEFT)
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        pressKey(KeyEvent.KEYCODE_DPAD_DOWN)
        composeRule.onNodeWithText("本地文件 / Shows / Season 0").assertExists()
        pressKey(KeyEvent.KEYCODE_MENU)
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.runOnIdle { assertEquals(records.first().entry, target) }
    }

    private fun pressKey(keyCode: Int) {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(keyCode)
        composeRule.waitForIdle()
    }
}
