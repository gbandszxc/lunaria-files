package com.github.gbandszxc.lunariafiles

import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.SmbConnectionInfo
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.data.persistence.ScreenshotDirectory
import com.github.gbandszxc.lunariafiles.ui.theme.TvTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class ScreenshotDirectoryDialogTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun dualPaneRemoteNavigationSupportsQuickSaveAndBackFocusRestore() {
        val nasBound = SmbConnectionInfo("nas-1", "客厅 NAS", "192.168.1.10", 445, "media", "", "")
        val nasUnbound = SmbConnectionInfo("nas-2", "书房共享", "192.168.1.11", 445, "", "", "")
        val localDirs = (1..20).map { index ->
            val name = "Dir %02d".format(index)
            FileItem(name, FileHandle("local", SourceKind.Local, name), FileKind.Directory, null, null)
        }
        val shares = listOf(
            FileItem("Public", FileHandle("smb:nas-2", SourceKind.Smb, "Public"), FileKind.Directory, null, null),
            FileItem("Shots", FileHandle("smb:nas-2", SourceKind.Smb, "Shots"), FileKind.Directory, null, null),
        )

        var savedDirectory: ScreenshotDirectory? = ScreenshotDirectory("unset", "")
        var closed = false
        var visible by mutableStateOf(true)

        composeRule.setContent {
            TvTheme {
                if (visible) {
                    ScreenshotDirectoryDialog(
                        current = null,
                        connections = listOf(nasBound, nasUnbound),
                        hasLocalAccess = true,
                        onSave = { savedDirectory = it },
                        onClose = {
                            closed = true
                            visible = false
                        },
                        listDirectories = { dir, _ ->
                            when (dir.sourceKey) {
                                "local" -> if (dir.path.isEmpty()) localDirs else emptyList()
                                "smb:nas-2" -> if (dir.path.isEmpty()) shares else emptyList()
                                else -> emptyList()
                            }
                        },
                    )
                }
            }
        }

        // 1. 初始焦点在左栏「本机」，按右直接进入右栏目录列表。
        composeRule.onNodeWithContentDescription("本机").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("Dir 01").assertIsFocused()

        // 2. 向下浏览长目录列表至 Dir 12，按一次右键直达「保存到当前目录」，按上回到原位置 Dir 12。
        repeat(11) { pressKey(KeyEvent.KEYCODE_DPAD_DOWN) }
        composeRule.onNodeWithContentDescription("Dir 12").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("保存到当前目录").assertIsFocused().assertIsEnabled()
        pressKey(KeyEvent.KEYCODE_DPAD_UP)
        composeRule.onNodeWithContentDescription("Dir 12").assertIsFocused()

        // 3. 按左键返回左栏当前来源，再切换至未绑定共享的 SMB 连接。
        pressKey(KeyEvent.KEYCODE_DPAD_LEFT)
        composeRule.onNodeWithContentDescription("本机").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_DOWN)
        composeRule.onNodeWithContentDescription("客厅 NAS").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_DOWN)
        composeRule.onNodeWithContentDescription("书房共享").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)

        // 未绑定共享根目录不允许保存，应聚焦第一项共享并保持保存按钮禁用。
        composeRule.onNodeWithContentDescription("Public").assertIsFocused()
        composeRule.onNodeWithContentDescription("保存到当前目录").assertIsNotEnabled()

        // 4. 进入空白叶子目录 Shots：自动聚焦「保存到当前目录」；按 Back 返回上级并恢复 Shots 焦点。
        pressKey(KeyEvent.KEYCODE_DPAD_DOWN)
        composeRule.onNodeWithContentDescription("Shots").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.onNodeWithContentDescription("保存到当前目录").assertIsFocused().assertIsEnabled()
        pressKey(KeyEvent.KEYCODE_DPAD_UP)
        composeRule.onNodeWithContentDescription("上一级").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_BACK)
        composeRule.onNodeWithContentDescription("Shots").assertIsFocused()

        // 5. 再次进入 Shots 并直接确认保存。
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.onNodeWithContentDescription("保存到当前目录").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)

        composeRule.runOnIdle {
            assertTrue(closed)
            assertEquals(ScreenshotDirectory("smb:nas-2", "Shots"), savedDirectory)
        }
    }

    @Test
    fun initialSavedDirectoryRecoversWithRetryAndDefaultActionSavesNull() {
        val nas = SmbConnectionInfo("nas-1", "客厅 NAS", "192.168.1.10", 445, "media", "", "")
        var attempts = 0
        var savedDirectory: ScreenshotDirectory? = ScreenshotDirectory("unset", "")
        var visible by mutableStateOf(true)

        composeRule.setContent {
            TvTheme {
                if (visible) {
                    ScreenshotDirectoryDialog(
                        current = ScreenshotDirectory("smb:nas-1", "Clips"),
                        connections = listOf(nas),
                        hasLocalAccess = true,
                        onSave = { savedDirectory = it },
                        onClose = { visible = false },
                        listDirectories = { _, _ ->
                            attempts += 1
                            if (attempts == 1) throw IOException("temporary timeout")
                            listOf(
                                FileItem(
                                    "Anime",
                                    FileHandle("smb:nas-1", SourceKind.Smb, "Clips/Anime"),
                                    FileKind.Directory,
                                    null,
                                    null,
                                ),
                            )
                        },
                    )
                }
            }
        }

        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("无法读取此目录").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("重试").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Anime").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("Anime").assertIsFocused()

        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("保存到当前目录").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_LEFT)
        composeRule.onNodeWithContentDescription("使用默认位置").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)

        composeRule.runOnIdle {
            assertEquals(null, savedDirectory)
        }
    }

    @Test
    fun createsNewDirectoryEntersItAndRecoversFromCreationError() {
        val nasUnbound = SmbConnectionInfo("nas-2", "书房共享", "192.168.1.11", 445, "", "", "")
        val shares = listOf(
            FileItem("Shots", FileHandle("smb:nas-2", SourceKind.Smb, "Shots"), FileKind.Directory, null, null),
        )
        val shotChildren = mutableListOf<FileItem>()
        var savedDirectory: ScreenshotDirectory? = null
        var visible by mutableStateOf(true)

        composeRule.setContent {
            TvTheme {
                if (visible) {
                    ScreenshotDirectoryDialog(
                        current = ScreenshotDirectory("smb:nas-2", ""),
                        connections = listOf(nasUnbound),
                        hasLocalAccess = true,
                        onSave = { savedDirectory = it },
                        onClose = { visible = false },
                        listDirectories = { dir, _ ->
                            when (dir.path) {
                                "" -> shares
                                "Shots" -> shotChildren.toList()
                                else -> emptyList()
                            }
                        },
                        createDirectory = { dir, _, rawName ->
                            val name = rawName.trim()
                            if (name == "Dup") throw IllegalArgumentException("已存在同名文件或文件夹：Dup")
                            val createdPath = if (dir.path.isEmpty()) name else "${dir.path}/$name"
                            shotChildren += FileItem(
                                name,
                                FileHandle("smb:nas-2", SourceKind.Smb, createdPath),
                                FileKind.Directory,
                                null,
                                null,
                            )
                            createdPath
                        },
                    )
                }
            }
        }

        // 未绑定共享根目录不允许保存到当前位置，也不允许直接新建目录。
        composeRule.onNodeWithContentDescription("Shots").assertIsFocused()
        composeRule.onNodeWithContentDescription("新建目录").assertIsNotEnabled()

        // 进入可写目录 Shots 后，「新建目录」可用。
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.onNodeWithContentDescription("保存到当前目录").assertIsFocused().assertIsEnabled()
        repeat(3) { pressKey(KeyEvent.KEYCODE_DPAD_LEFT) }
        composeRule.onNodeWithContentDescription("新建目录").assertIsFocused().assertIsEnabled()

        // 打开新建目录弹窗，输入已存在的名称触发行内报错并留在弹窗内修正重试。
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.onNode(hasSetTextAction()).assertIsFocused()
        composeRule.onNodeWithContentDescription("创建").assertIsNotEnabled()
        composeRule.onNode(hasSetTextAction()).performTextInput("Dup")
        composeRule.waitForIdle()
        pressKey(KeyEvent.KEYCODE_DPAD_DOWN)
        composeRule.onNodeWithContentDescription("创建").assertIsFocused().assertIsEnabled()
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("已存在同名文件或文件夹：Dup").fetchSemanticsNodes().isNotEmpty()
        }

        // 修改为新名称并创建后，自动进入新目录并聚焦「保存到当前目录」。
        composeRule.onNode(hasSetTextAction()).performTextReplacement("Anime")
        composeRule.waitForIdle()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("已存在同名文件或文件夹：Dup").fetchSemanticsNodes().isEmpty()
        }
        pressKey(KeyEvent.KEYCODE_DPAD_DOWN)
        composeRule.onNodeWithContentDescription("创建").assertIsFocused().assertIsEnabled()
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("书房共享 › Shots › Anime").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("保存到当前目录").assertIsFocused().assertIsEnabled()

        // 返回上一级应在列表中展示并聚焦刚刚创建的目录，再次进入并保存。
        pressKey(KeyEvent.KEYCODE_BACK)
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Anime").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("Anime").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.onNodeWithContentDescription("保存到当前目录").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)

        composeRule.runOnIdle {
            assertEquals(ScreenshotDirectory("smb:nas-2", "Shots/Anime"), savedDirectory)
        }
    }

    private fun pressKey(keyCode: Int) {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(keyCode)
        composeRule.waitForIdle()
    }
}
