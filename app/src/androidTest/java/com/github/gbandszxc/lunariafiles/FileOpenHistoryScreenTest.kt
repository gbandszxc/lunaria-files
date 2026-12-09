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
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.persistence.FileOpenHistoryEntry
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutAction
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutBindings
import com.github.gbandszxc.lunariafiles.ui.theme.LocalAppShortcuts
import com.github.gbandszxc.lunariafiles.ui.theme.TvTheme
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
    fun confirmOpensDirectlyAndMenuOrLongPressOpensContextActionsDialog() {
        var opened: FileOpenHistoryEntry? = null
        var openedDirectory: FileOpenHistoryEntry? = null
        var shortcuts by mutableStateOf(ShortcutBindings.Default)

        composeRule.setContent {
            TvTheme {
                CompositionLocalProvider(LocalAppShortcuts provides shortcuts) {
                    FileOpenHistoryScreen(
                        entries = listOf(videoEntry, imageEntry),
                        onBack = {},
                        onOpen = { opened = it },
                        onOpenDirectory = { openedDirectory = it },
                    )
                }
            }
        }

        // 默认首焦点落在当前筛选分类「全部」，按 ↓ 进入首条记录。
        composeRule.onNodeWithContentDescription("全部").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_DOWN)
        val firstRow = composeRule.onNode(hasText("movie.mkv") and hasClickAction())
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

        // 非记录行持焦时按菜单键仍聚焦当前筛选分类；自定义快捷键同步生效。
        shortcuts = ShortcutBindings(mapOf(ShortcutAction.BrowserMenu to KeyEvent.KEYCODE_F2))
        composeRule.waitForIdle()
        pressKey(KeyEvent.KEYCODE_DPAD_UP)
        composeRule.onNodeWithContentDescription("全部").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_UP)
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

    private fun pressKey(keyCode: Int) {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(keyCode)
        composeRule.waitForIdle()
    }
}
