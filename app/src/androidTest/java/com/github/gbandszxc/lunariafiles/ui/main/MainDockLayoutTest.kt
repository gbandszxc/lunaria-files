package com.github.gbandszxc.lunariafiles.ui.main

import android.os.SystemClock
import android.view.KeyEvent
import android.view.ViewConfiguration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.SmbConnectionInfo
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.data.effectiveFontScale
import com.github.gbandszxc.lunariafiles.domain.Formatters
import com.github.gbandszxc.lunariafiles.plugins.LocalEnabledPluginsOverride
import com.github.gbandszxc.lunariafiles.plugins.PluginDescriptor
import com.github.gbandszxc.lunariafiles.plugins.PluginSurface
import com.github.gbandszxc.lunariafiles.ui.browser.BrowserScreen
import com.github.gbandszxc.lunariafiles.ui.theme.TvTheme
import com.github.gbandszxc.lunariafiles.viewmodel.BrowserPreviewMetadataState
import com.github.gbandszxc.lunariafiles.viewmodel.BrowserSort
import com.github.gbandszxc.lunariafiles.viewmodel.BrowserState
import com.github.gbandszxc.lunariafiles.viewmodel.BrowserViewMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MainDockLayoutTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun viewToggleKeepsFocusAfterConfirmation() {
        setBrowserContent()
        composeRule.onNodeWithContentDescription("切换为列表视图")
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.onNodeWithContentDescription("切换为网格视图").assertIsFocused()
    }

    @Test
    fun refreshKeepsFocusAfterConfirmation() {
        setBrowserContent()
        composeRule.onNodeWithContentDescription("刷新")
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.onNodeWithContentDescription("刷新").assertIsFocused()
    }

    @Test
    fun menuUsesDirectoryShortcutsOnToolbarAndItemActionsOnFileRow() {
        setBrowserContent(BrowserViewMode.List, canNavigateUp = false)
        val item = composeRule.onNode(hasText("folder-0") and hasClickAction())
        item.assertIsFocused()
        pressKey(KeyEvent.KEYCODE_MENU)
        composeRule.onNodeWithContentDescription("文件信息").assertIsFocused()
        composeRule.onNodeWithContentDescription("刷新目录").assertDoesNotExist()
        pressKey(KeyEvent.KEYCODE_BACK)
        item.assertIsFocused()

        val refresh = composeRule.onNodeWithContentDescription("刷新")
        refresh.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        pressKey(KeyEvent.KEYCODE_MENU)
        composeRule.onNodeWithContentDescription("刷新目录").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_MENU)
        composeRule.onNodeWithContentDescription("刷新目录").assertDoesNotExist()
        refresh.assertIsFocused()

        composeRule.onNodeWithContentDescription("快捷操作").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("文件操作").assertDoesNotExist()
    }

    @Test
    fun menuOffersCreateFolderInBrowserAndItemActionsWhenEnabled() {
        var createFolderCount = 0
        var allowCreate by mutableStateOf(true)
        var showHub by mutableStateOf(false)
        setBrowserContent(
            BrowserViewMode.List,
            canNavigateUp = false,
            networkHubVisible = { showHub },
            onCreateFolder = { createFolderCount++ },
            allowCreateFolder = { allowCreate },
        )
        val item = composeRule.onNode(hasText("folder-0") and hasClickAction())
        item.assertIsFocused()

        pressKey(KeyEvent.KEYCODE_MENU)
        composeRule.onNodeWithContentDescription("文件信息").assertIsFocused()
        composeRule.onNodeWithContentDescription("新建文件夹").performClick()
        composeRule.runOnIdle { assertEquals(1, createFolderCount) }

        val refresh = composeRule.onNodeWithContentDescription("刷新")
        refresh.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        pressKey(KeyEvent.KEYCODE_MENU)
        composeRule.onNodeWithContentDescription("刷新目录").assertIsFocused()
        composeRule.onNodeWithContentDescription("新建文件夹").performClick()
        composeRule.runOnIdle { assertEquals(2, createFolderCount) }

        allowCreate = false
        composeRule.waitForIdle()
        item.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        pressKey(KeyEvent.KEYCODE_MENU)
        composeRule.onNodeWithContentDescription("文件信息").assertIsFocused()
        composeRule.onNodeWithContentDescription("新建文件夹").assertDoesNotExist()
        pressKey(KeyEvent.KEYCODE_BACK)
        refresh.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        pressKey(KeyEvent.KEYCODE_MENU)
        composeRule.onNodeWithContentDescription("刷新目录").assertIsFocused()
        composeRule.onNodeWithContentDescription("新建文件夹").assertDoesNotExist()
        pressKey(KeyEvent.KEYCODE_BACK)

        showHub = true
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("网络")
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        pressKey(KeyEvent.KEYCODE_MENU)
        composeRule.onNodeWithContentDescription("管理连接").assertIsFocused()
        composeRule.onNodeWithContentDescription("新建文件夹").assertDoesNotExist()
    }

    @Test
    fun holdingEnterOpensActionsForFocusedGridItemWithoutOpeningTheFolder() {
        var opened: FileItem? = null
        setBrowserContent(BrowserViewMode.Grid, canNavigateUp = false, itemCount = 3, onOpen = { opened = it })
        val secondItem = composeRule.onNode(hasText("folder-1") and hasClickAction())
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        secondItem.assertIsFocused()

        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val downTime = SystemClock.uptimeMillis()
        instrumentation.sendKeySync(KeyEvent(downTime, downTime, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0))
        try {
            SystemClock.sleep(ViewConfiguration.getLongPressTimeout().toLong() + 100)
            composeRule.onNodeWithContentDescription("文件信息").assertDoesNotExist()
        } finally {
            val upTime = SystemClock.uptimeMillis()
            instrumentation.sendKeySync(KeyEvent(downTime, upTime, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER, 0))
        }
        composeRule.onNodeWithContentDescription("文件信息").assertIsFocused()
        composeRule.onNodeWithTag("file-info-content").assertDoesNotExist()
        composeRule.runOnIdle { assertEquals(null, opened) }
        pressKey(KeyEvent.KEYCODE_ENTER)
        composeRule.onNodeWithTag("file-info-content").assertExists()
        composeRule.onNode(hasText("folder-1") and hasAnyAncestor(hasTestTag("file-info-content"))).assertExists()
        pressKey(KeyEvent.KEYCODE_BACK)
        secondItem.assertIsFocused()
        pressKey(KeyEvent.KEYCODE_ENTER)
        composeRule.runOnIdle { assertEquals("folder-1", opened?.name) }
    }

    @Test
    fun listItemMovesUpThroughPathBarToSelectedSource() {
        setBrowserContent(BrowserViewMode.List, canNavigateUp = false)

        composeRule.onNode(hasText("folder-0") and hasClickAction()).assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_UP)
        composeRule.onNodeWithContentDescription("编辑路径").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_UP)
        composeRule.onNodeWithContentDescription("本机").assertIsFocused()
    }

    @Test
    fun rootUpButtonStaysVisibleAndDoesNotNavigate() {
        var navigations = 0
        setBrowserContent(path = "", canNavigateUp = false, onNavigateUp = { navigations++ })
        pressKey(KeyEvent.KEYCODE_DPAD_UP)
        pressKey(KeyEvent.KEYCODE_DPAD_LEFT)
        composeRule.onNodeWithContentDescription("返回上级").assertIsFocused().assertIsNotEnabled()
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.runOnIdle { assertEquals(0, navigations) }
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("编辑路径").assertIsFocused()
    }

    @Test
    fun gridFirstRowAlwaysMovesUpToPathBar() {
        // 全宽网格列数最少为 4，4 个项目保证同处首行。
        setBrowserContent(BrowserViewMode.Grid, canNavigateUp = false, itemCount = 4)

        repeat(4) { index ->
            composeRule.onNode(hasText("folder-$index") and hasClickAction())
                .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            pressKey(KeyEvent.KEYCODE_DPAD_UP)
            composeRule.onNodeWithContentDescription("编辑路径").assertIsFocused()
        }
    }

    @Test
    fun topBarMovesInFixedHorizontalOrderAndReturnsToContent() {
        setBrowserContent(BrowserViewMode.Grid, canNavigateUp = false)

        composeRule.onNodeWithContentDescription("本机")
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("网络").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("连接管理").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("音乐").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("历史").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("设置").assertIsFocused()

        pressKey(KeyEvent.KEYCODE_DPAD_DOWN)
        composeRule.onNodeWithContentDescription("编辑路径").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("搜索当前目录").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("排序").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("切换为列表视图").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("刷新").assertIsFocused()

        pressKey(KeyEvent.KEYCODE_DPAD_DOWN)
        composeRule.onNode(hasText("folder-0") and hasClickAction()).assertIsFocused()
    }

    @Test
    fun listRemainsReachableAfterSwitchingFromAnOffscreenGridItem() {
        setBrowserContent(BrowserViewMode.Grid, canNavigateUp = false, itemCount = 40)
        composeRule.onNodeWithTag("browser-items")
            .performScrollToNode(hasText("folder-24"))
        composeRule.onNode(hasText("folder-24") and hasClickAction())
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .assertIsFocused()

        composeRule.onNodeWithContentDescription("切换为列表视图")
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.onNodeWithContentDescription("切换为网格视图").assertIsFocused()

        pressKey(KeyEvent.KEYCODE_DPAD_DOWN)
        composeRule.onNode(hasText("folder-0") and hasClickAction()).assertIsFocused()
    }

    @Test
    fun networkSourceMovesDownToConfigurationAndBackToSource() {
        setNetworkHub()

        composeRule.onNodeWithContentDescription("网络")
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        pressKey(KeyEvent.KEYCODE_DPAD_DOWN)
        composeRule.onNode(hasText("去配置") and hasClickAction()).assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_UP)
        composeRule.onNodeWithContentDescription("网络").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("连接管理").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_MENU)
        composeRule.onNodeWithContentDescription("管理连接").assertIsFocused()
    }

    @Test
    fun searchMovesDownDirectlyToContent() {
        setBrowserContent(BrowserViewMode.List, canNavigateUp = false, searchQuery = "folder")
        composeRule.onNodeWithContentDescription("搜索当前目录")
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .assertIsFocused()

        pressKey(KeyEvent.KEYCODE_DPAD_DOWN)
        composeRule.onNode(hasText("folder-0") and hasClickAction()).assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_UP)
        composeRule.onNodeWithContentDescription("编辑路径").assertIsFocused()
    }

    @Test
    fun pathDownStaysPutWhenDirectoryHasNoFocusableContent() {
        setBrowserContent(BrowserViewMode.List, canNavigateUp = false, itemCount = 0)
        composeRule.onNodeWithContentDescription("编辑路径")
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .assertIsFocused()

        pressKey(KeyEvent.KEYCODE_DPAD_DOWN)
        composeRule.onNodeWithContentDescription("编辑路径").assertIsFocused()
    }

    @Test
    fun listDisplaysNameAndMetadataOnTwoLines() {
        val name = "这是一个用于验证两行布局和走马灯效果的超长文件名称.txt"
        val modifiedAt = 1_700_000_000_000L
        var displayScale by mutableStateOf(0.8f)
        setBrowserContent(
            initialViewMode = BrowserViewMode.List,
            canNavigateUp = false,
            displayScaleProvider = { displayScale },
            itemsOverride = listOf(
                FileItem(
                    name = name,
                    handle = FileHandle("local", SourceKind.Local, name),
                    kind = FileKind.Text,
                    size = 123L,
                    modifiedAtMillis = modifiedAt,
                ),
            ),
        )
        composeRule.onNodeWithContentDescription("编辑路径")
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }

        listOf(0.8f, 1f, 1.2f).forEach { scale ->
            composeRule.runOnIdle { displayScale = scale }
            val inItemList = hasAnyAncestor(hasTestTag("browser-items"))
            val rowBounds = composeRule.onNode(hasText(name) and hasClickAction()).getUnclippedBoundsInRoot()
            val nameBounds = composeRule.onNode(hasText(name) and inItemList, useUnmergedTree = true).getUnclippedBoundsInRoot()
            val sizeBounds = composeRule.onNode(hasText("123 B") and inItemList, useUnmergedTree = true).getUnclippedBoundsInRoot()
            val dateBounds = composeRule.onNode(hasText(Formatters.time(modifiedAt)) and inItemList, useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            val typeBounds = composeRule.onNode(hasText("文本") and inItemList, useUnmergedTree = true).getUnclippedBoundsInRoot()

            assertTrue("名称应位于元信息行之上", nameBounds.bottom <= sizeBounds.top)
            assertTrue("名称应位于元信息行之上", nameBounds.bottom <= dateBounds.top)
            assertTrue("大小应位于日期左侧", sizeBounds.right <= dateBounds.left)
            listOf(nameBounds, sizeBounds, dateBounds, typeBounds).forEach { node ->
                assertTrue("节点应位于行范围内", node.left.value >= rowBounds.left.value - 0.5f)
                assertTrue("节点应位于行范围内", node.right.value <= rowBounds.right.value + 0.5f)
                assertTrue("节点应位于行范围内", node.top.value >= rowBounds.top.value - 0.5f)
                assertTrue("节点应位于行范围内", node.bottom.value <= rowBounds.bottom.value + 0.5f)
            }
        }
    }

    @Test
    fun topBarSourceAndTextWidthsFollowDisplayScale() {
        var displayScale by mutableStateOf(0.8f)
        composeRule.setContent {
            TvTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(
                        density = density.density * displayScale,
                        fontScale = effectiveFontScale(displayScale) / displayScale,
                    ),
                ) {
                    MainDockLayout(
                        networkSelected = true,
                        showNetworkHub = true,
                        connections = emptyList(),
                        onLocal = {},
                        onNetwork = {},
                        onOpenSmb = {},
                        onNetworkHub = {},
                        onConnections = {},
                        onMusic = {},
                        onHistory = {},
                        onSettings = {},
                        browserViewMode = null,
                        onToggleView = {},
                        onRefresh = {},
                        onBack = {},
                    ) {}
                }
            }
        }

        val compactSourceBar = composeRule.onNodeWithTag("source-bar").fetchSemanticsNode().boundsInRoot
        val compactSource = composeRule.onNodeWithContentDescription("本机").fetchSemanticsNode().boundsInRoot
        val compactText = composeRule.onNodeWithText("本机", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

        composeRule.runOnIdle { displayScale = 1.2f }

        composeRule.onNodeWithTag("source-bar").fetchSemanticsNode().boundsInRoot.let {
            assertEquals(1.5f, it.width / compactSourceBar.width, 0.03f)
        }
        composeRule.onNodeWithContentDescription("本机").fetchSemanticsNode().boundsInRoot.let {
            assertEquals(1.5f, it.width / compactSource.width, 0.03f)
        }
        composeRule.onNodeWithText("本机", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.let {
            assertEquals(1.5f, it.width / compactText.width, 0.05f)
        }
    }

    @Test
    fun mainRegionsShareScaledMargins() {
        val displayScale = 1.2f
        val horizontalMargin = 20f
        val verticalMargin = 14f
        val sectionGap = 8f
        setBrowserContent(displayScale = displayScale)

        val root = composeRule.onNodeWithTag("main-layout").getUnclippedBoundsInRoot()
        val source = composeRule.onNodeWithTag("source-bar").getUnclippedBoundsInRoot()
        val pathBar = composeRule.onNodeWithTag("browser-toolbar").getUnclippedBoundsInRoot()
        val content = composeRule.onNodeWithTag("browser-content").getUnclippedBoundsInRoot()

        assertEquals(horizontalMargin, (source.left - root.left).value, 0.5f)
        assertEquals(verticalMargin, (source.top - root.top).value, 0.5f)
        assertEquals(horizontalMargin, (pathBar.left - root.left).value, 0.5f)
        assertEquals(horizontalMargin, (root.right - pathBar.right).value, 0.5f)
        assertEquals(sectionGap, (content.top - pathBar.bottom).value, 0.5f)
        assertEquals(pathBar.left.value, content.left.value, 0.5f)
        assertEquals(pathBar.right.value, content.right.value, 0.5f)
        assertEquals(verticalMargin, (root.bottom - content.bottom).value, 0.5f)
    }

    @Test
    fun previewPanelFollowsDisplayScale() {
        var displayScale by mutableStateOf(0.8f)
        setBrowserContent(initialViewMode = BrowserViewMode.List, displayScaleProvider = { displayScale })

        val compactPanel = composeRule.onNodeWithTag("preview-panel").fetchSemanticsNode().boundsInRoot

        composeRule.runOnIdle { displayScale = 1.2f }

        val expandedPanel = composeRule.onNodeWithTag("preview-panel").fetchSemanticsNode().boundsInRoot
        assertEquals(1.5f, expandedPanel.width / compactPanel.width, 0.02f)
    }

    @Test
    fun gridModeHidesQuickPreview() {
        setBrowserContent(initialViewMode = BrowserViewMode.Grid, canNavigateUp = false)

        composeRule.onNodeWithTag("preview-panel").assertDoesNotExist()
    }

    @Test
    fun quickPreviewContentIsScrollableOnShortScreens() {
        setBrowserContent(initialViewMode = BrowserViewMode.List)

        composeRule.onNodeWithTag("preview-content")
            .assert(hasScrollAction())
    }

    @Test
    fun touchClickFocusesFileBeforeOpeningIt() {
        var opened = 0
        setBrowserContent(
            initialViewMode = BrowserViewMode.List,
            canNavigateUp = false,
            itemCount = 2,
            onOpen = { opened++ },
        )
        val secondItem = composeRule.onNode(hasText("folder-1") and hasClickAction())

        secondItem.performTouchInput { click() }
        secondItem.assertIsFocused()
        composeRule.runOnIdle { assertEquals(0, opened) }

        secondItem.performTouchInput { click() }
        composeRule.runOnIdle { assertEquals(1, opened) }
    }

    @Test
    fun remoteConfirmationStillOpensFocusedFileImmediately() {
        var opened = 0
        setBrowserContent(
            initialViewMode = BrowserViewMode.List,
            canNavigateUp = false,
            onOpen = { opened++ },
        )

        composeRule.onNode(hasText("folder-0") and hasClickAction()).assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)

        composeRule.runOnIdle { assertEquals(1, opened) }
    }

    @Test
    fun remoteConfirmationInstallsPackageDirectlyAndFromTheMenu() {
        val apk = FileItem(
            name = "app.APK",
            handle = FileHandle("smb:nas", SourceKind.Smb, "folder/app.APK"),
            kind = FileKind.Other,
            size = 128,
            modifiedAtMillis = null,
        )
        var opened = false
        val installed = mutableListOf<FileItem>()
        setBrowserContent(
            canNavigateUp = false,
            itemsOverride = listOf(apk),
            onOpen = { opened = true },
            onInstallPackage = { installed.add(it) },
        )

        composeRule.onNode(hasText(apk.name) and hasClickAction()).assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.runOnIdle { assertEquals(listOf(apk), installed) }

        pressKey(KeyEvent.KEYCODE_MENU)
        composeRule.onNodeWithContentDescription("文件信息").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("安装").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)

        composeRule.runOnIdle {
            assertEquals(false, opened)
            assertEquals(listOf(apk, apk), installed)
        }
    }

    @Test
    fun listBackToTopButtonAppearsWhenScrolledAndReturnsFocusToFirstItem() {
        setBrowserContent(BrowserViewMode.List, canNavigateUp = false, itemCount = 40)

        composeRule.onNodeWithTag("back-to-top").assertDoesNotExist()
        composeRule.onNodeWithTag("browser-items")
            .performScrollToNode(hasText("folder-24"))
        composeRule.onNode(hasText("folder-24") and hasClickAction())
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .assertIsFocused()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("back-to-top").assertExists()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("回到顶部").assertIsFocused()

        pressKey(KeyEvent.KEYCODE_DPAD_LEFT)
        composeRule.onNode(hasText("folder-24") and hasClickAction()).assertIsFocused()

        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("回到顶部").assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)

        composeRule.onNode(hasText("folder-0") and hasClickAction()).assertIsFocused()
        composeRule.onNodeWithTag("back-to-top").assertDoesNotExist()
    }

    @Test
    fun sourceConfirmationKeepsFocusWhenTheBrowserIsReplaced() {
        setBrowserContent(BrowserViewMode.List, canNavigateUp = false)

        pressKey(KeyEvent.KEYCODE_DPAD_UP)
        pressKey(KeyEvent.KEYCODE_DPAD_UP)
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        val network = composeRule.onNodeWithContentDescription("网络").assertIsFocused()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val keyDown = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER)
        instrumentation.sendKeySync(keyDown)
        try {
            network.assertIsFocused()
            composeRule.onNode(hasText("folder-0") and hasClickAction()).assertExists()
        } finally {
            instrumentation.sendKeySync(KeyEvent.changeAction(keyDown, KeyEvent.ACTION_UP))
        }

        composeRule.onNode(hasText("network-folder-0") and hasClickAction()).assertExists()
        network.assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_LEFT)
        pressKey(KeyEvent.KEYCODE_ENTER)
        composeRule.onNode(hasText("folder-0") and hasClickAction()).assertExists()
        composeRule.onNodeWithContentDescription("本机").assertIsFocused()
    }

    @Test
    fun networkDirectoryNavigationKeepsFocusInContentWhileLoading() {
        var directory by mutableStateOf("")
        var loading by mutableStateOf(false)
        setBrowserContent(
            initialViewMode = BrowserViewMode.List,
            directoryPath = { directory },
            directoryLoading = { loading },
            onOpen = {
                directory = "child"
                loading = true
            },
            onNavigateUp = {
                directory = ""
                loading = true
            },
        )
        val local = composeRule.onNodeWithContentDescription("本机")
        val network = composeRule.onNodeWithContentDescription("网络")
        network.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        val folder = composeRule.onNode(hasText("network-folder-0") and hasClickAction())
        folder.performSemanticsAction(SemanticsActions.RequestFocus) { it() }

        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        folder.assertDoesNotExist()
        local.assertIsNotFocused()
        network.assertIsSelected().assertIsNotFocused()
        composeRule.runOnIdle { loading = false }
        folder.assertIsFocused()

        pressKey(KeyEvent.KEYCODE_BACK)
        folder.assertDoesNotExist()
        local.assertIsNotFocused()
        network.assertIsSelected().assertIsNotFocused()
        composeRule.runOnIdle { loading = false }
        folder.assertIsFocused()
    }

    @Test
    fun pathBarBackKeepsFocusUntilReturningToNetworkConnections() {
        var directory by mutableStateOf("parent/child")
        var loading by mutableStateOf(false)
        var showNetworkHub by mutableStateOf(false)
        setBrowserContent(
            directoryPath = { directory },
            directoryLoading = { loading },
            networkHubVisible = { showNetworkHub },
            connections = listOf(
                SmbConnectionInfo("nas", "测试共享", "nas.local", share = "media", username = "", password = ""),
            ),
            onNavigateUp = {
                if (directory.isEmpty()) {
                    showNetworkHub = true
                } else {
                    directory = directory.substringBeforeLast('/', "")
                    loading = true
                }
            },
        )
        composeRule.onNodeWithContentDescription("网络")
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        pressKey(KeyEvent.KEYCODE_DPAD_DOWN)
        pressKey(KeyEvent.KEYCODE_DPAD_LEFT)

        val back = composeRule.onNodeWithContentDescription("返回上级")
        back.assertIsFocused()
        repeat(2) {
            pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
            composeRule.onNodeWithTag("browser-items").assertDoesNotExist()
            back.assertIsFocused()
            composeRule.runOnIdle { loading = false }
            composeRule.onNodeWithTag("browser-items").assertExists()
            back.assertIsFocused()
        }

        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.onNode(hasText("测试共享") and hasClickAction()).assertIsFocused()
    }

    @Test
    fun browserErrorMovesFocusFromFileToBackButton() {
        var error by mutableStateOf<String?>(null)
        var path by mutableStateOf("parent/child")
        val item = FileItem(
            name = "file.bin",
            handle = FileHandle("smb:nas", SourceKind.Smb, "parent/child/file.bin"),
            kind = FileKind.Other,
            size = 128,
            modifiedAtMillis = null,
        )
        setBrowserContent(
            itemsOverride = listOf(item),
            directoryPath = { path },
            directoryError = { error },
            onOpen = { error = "暂不支持打开此文件类型" },
            onNavigateUp = {
                path = "parent"
                error = null
            },
        )
        val file = composeRule.onNode(hasText(item.name) and hasClickAction())
        file.performSemanticsAction(SemanticsActions.RequestFocus) { it() }.assertIsFocused()

        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.onNodeWithText("连接或读取失败").assertExists()
        composeRule.onNodeWithContentDescription("返回上级").assertIsFocused()

        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.runOnIdle { assertEquals("parent", path) }
        composeRule.onNodeWithText("连接或读取失败").assertDoesNotExist()
    }

    @Test
    fun rootReadErrorFocusesEditablePathWhenBackIsDisabled() {
        setBrowserContent(path = "", canNavigateUp = false, directoryError = { "无法读取目录" })

        composeRule.onNodeWithText("连接或读取失败").assertExists()
        composeRule.onNodeWithContentDescription("编辑路径").assertIsFocused()
    }

    @Test
    fun returnToTopKeepsNewFocusAfterLeavingContentDuringScroll() {
        setBrowserContent(BrowserViewMode.List, canNavigateUp = false, itemCount = 40)
        composeRule.onNodeWithTag("browser-items").performScrollToNode(hasText("folder-24"))
        composeRule.onNode(hasText("folder-24") and hasClickAction())
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("回到顶部").assertIsFocused()

        composeRule.mainClock.autoAdvance = false
        try {
            pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
            composeRule.mainClock.advanceTimeByFrame()
            pressKey(KeyEvent.KEYCODE_DPAD_UP)
            pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
            composeRule.onNodeWithContentDescription("网络").assertIsFocused()
        } finally {
            composeRule.mainClock.autoAdvance = true
        }

        composeRule.onNodeWithTag("back-to-top").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("网络").assertIsFocused()
    }

    @Test
    fun gridRightmostColumnReachesBackToTopAndCanJumpToTopBar() {
        setBrowserContent(BrowserViewMode.Grid, canNavigateUp = false, itemCount = 40)

        // 默认按文件名字典序排序，folder-9 处于全网格最末位（最右缘）
        composeRule.onNodeWithTag("browser-items")
            .performScrollToNode(hasText("folder-9"))
        composeRule.onNode(hasText("folder-9") and hasClickAction())
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .assertIsFocused()
        composeRule.waitForIdle()

        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        composeRule.onNodeWithContentDescription("回到顶部").assertIsFocused()

        pressKey(KeyEvent.KEYCODE_DPAD_UP)
        composeRule.onNodeWithContentDescription("本机").assertIsFocused()

        composeRule.onNodeWithTag("back-to-top")
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.onNode(hasText("folder-0") and hasClickAction()).assertIsFocused()
    }

    @Test
    fun rootBackPressScrollsToTopBeforeTriggeringSystemBack() {
        var systemBackCount = 0
        setBrowserContent(
            initialViewMode = BrowserViewMode.List,
            path = "",
            canNavigateUp = false,
            itemCount = 40,
            onSystemBack = { systemBackCount++ },
        )

        composeRule.onNodeWithTag("browser-items")
            .performScrollToNode(hasText("folder-24"))
        composeRule.onNode(hasText("folder-24") and hasClickAction())
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .assertIsFocused()

        pressKey(KeyEvent.KEYCODE_BACK)
        composeRule.runOnIdle { assertEquals(0, systemBackCount) }
        composeRule.onNode(hasText("folder-0") and hasClickAction()).assertIsFocused()

        pressKey(KeyEvent.KEYCODE_BACK)
        composeRule.runOnIdle { assertEquals(1, systemBackCount) }
    }

    @Test
    fun returningFromHistoryWithForcedContentFocusMovesFocusFromTopBarToTargetItem() {
        var focusAnchorPath by mutableStateOf<String?>(null)
        var browserEntryNonce by mutableIntStateOf(0)
        var forceFocusContent by mutableStateOf(false)

        setBrowserContent(
            initialViewMode = BrowserViewMode.List,
            path = "Movies",
            canNavigateUp = true,
            itemCount = 3,
            focusAnchorPathProvider = { focusAnchorPath },
            browserEntryNonceProvider = { browserEntryNonce },
            forceFocusContentProvider = { forceFocusContent },
        )

        composeRule.onNodeWithContentDescription("历史")
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .assertIsFocused()

        focusAnchorPath = "folder-0-2"
        forceFocusContent = true
        browserEntryNonce = 1
        composeRule.waitForIdle()

        composeRule.onNode(hasText("folder-2") and hasClickAction()).assertIsFocused()

        // 后续顶栏操作将 forceFocusContent 复位后，仍遵守顶栏保留焦点的规则。
        forceFocusContent = false
        composeRule.waitForIdle()

        composeRule.onNodeWithContentDescription("切换为网格视图")
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.onNodeWithContentDescription("切换为列表视图").assertIsFocused()

        composeRule.onNodeWithContentDescription("刷新")
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.onNodeWithContentDescription("刷新").assertIsFocused()
    }

    @Test
    fun clipboardAppearsOnlyWhenNonEmptyAndRestoresFocusWhenCleared() {
        var clipboardCount by mutableIntStateOf(0)
        var clipboardOpens = 0
        setBrowserContent(
            initialViewMode = BrowserViewMode.Grid,
            canNavigateUp = false,
            clipboardCountProvider = { clipboardCount },
            onClipboard = { clipboardOpens++ },
        )

        composeRule.onNodeWithContentDescription("剪切板，", substring = true).assertDoesNotExist()
        composeRule.onNodeWithContentDescription("剪切板为空").assertDoesNotExist()

        composeRule.runOnIdle { clipboardCount = 2 }

        val clipboardNode = composeRule.onNodeWithContentDescription("剪切板，2 项")
        clipboardNode.assertExists()
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.runOnIdle { assertEquals(1, clipboardOpens) }

        composeRule.runOnIdle { clipboardCount = 0 }
        composeRule.waitForIdle()
        clipboardNode.assertDoesNotExist()
        composeRule.onNodeWithContentDescription("刷新").assertIsFocused()
    }

    @Test
    fun homeExtensionDockDisplaysBrowserAndExternalPlugins() {
        var browserOpens = 0
        var pluginSettingsOpens = 0
        val extPlugin = PluginDescriptor(
            id = "com.example.ext/.HomeActivity",
            name = "外置桌面扩展",
            surfaces = setOf(PluginSurface.Home),
            hasSettings = false,
        )
        setBrowserContent(
            initialViewMode = BrowserViewMode.Grid,
            canNavigateUp = false,
            onOpenWebBrowser = null,
            onOpenBrowserFromDock = { browserOpens++ },
            onOpenPluginSettings = { pluginSettingsOpens++ },
            externalHomePlugins = listOf(extPlugin),
        )

        val extButton = composeRule.onNodeWithContentDescription("扩展")
        extButton.assertExists()
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)

        composeRule.onNodeWithTag("home-extension-dock").assertExists()
        composeRule.onNodeWithText("网页浏览器").assertExists()
        composeRule.onNodeWithText("外置桌面扩展").assertExists()
        composeRule.onNodeWithContentDescription("插件管理").assertExists()

        // 默认聚焦首张扩展卡「网页浏览器」，按确认直接唤起并关闭应用坞。
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.runOnIdle { assertEquals(1, browserOpens) }
        composeRule.onNodeWithTag("home-extension-dock").assertDoesNotExist()

        // 重新打开后进入「插件管理」。
        extButton.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.onNodeWithTag("home-extension-dock").assertExists()
        composeRule.onNodeWithContentDescription("插件管理").performClick()
        composeRule.runOnIdle { assertEquals(1, pluginSettingsOpens) }
    }

    @Test
    fun topAndDirectoryButtonsNeverDeformAtMaxScaleWithExpandedSearch() {
        val extPlugin = PluginDescriptor(
            id = "com.example.ext/.HomeActivity",
            name = "外置桌面扩展",
            surfaces = setOf(PluginSurface.Home),
            hasSettings = false,
        )
        setBrowserContent(
            initialViewMode = BrowserViewMode.Grid,
            canNavigateUp = true,
            searchQuery = "测试",
            displayScale = 1.2f,
            clipboardCountProvider = { 3 },
            onClipboard = {},
            recycleEnabled = true,
            onOpenWebBrowser = {},
            onOpenBrowserFromDock = {},
            externalHomePlugins = listOf(extPlugin),
        )

        // 让会展字的全局入口取得焦点，测试极端条件下所有按钮仍不被挤变形且不越界。
        composeRule.onNodeWithContentDescription("连接管理")
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .assertIsFocused()

        val rootBounds = composeRule.onNodeWithTag("main-layout").getUnclippedBoundsInRoot()
        val searchBounds = composeRule.onNodeWithContentDescription("搜索当前目录").getUnclippedBoundsInRoot()
        assertTrue("展开的搜索栏宽度应充足", (searchBounds.right - searchBounds.left) >= 100.dp)

        listOf("连接管理", "音乐", "历史", "浏览器", "扩展", "设置", "排序", "切换为列表视图", "刷新").forEach { desc ->
            val bounds = composeRule.onNodeWithContentDescription(desc).getUnclippedBoundsInRoot()
            val width = bounds.right - bounds.left
            val height = bounds.bottom - bounds.top
            assertTrue("$desc 不得被横向压扁变形 (w=$width, h=$height)", width >= height - 1.dp)
            assertTrue("$desc 不得超出页面右边界", bounds.right <= rootBounds.right + 0.5.dp)
        }
    }

    @Test
    fun extensionDockAutoDeduplicatesWhenOnlyPinnedBrowserAndSyncsPinToggle() {
        var browserPinned by mutableStateOf(false)
        setBrowserContent(
            initialViewMode = BrowserViewMode.Grid,
            canNavigateUp = false,
            onOpenWebBrowserProvider = { ({}).takeIf { browserPinned } },
            onOpenBrowserFromDock = {},
            onToggleBrowserTopBarEntry = { browserPinned = it },
            externalHomePlugins = emptyList(),
        )

        // 未固定到顶栏时：顶栏展示「扩展」，不展示「浏览器」。
        val extButton = composeRule.onNodeWithContentDescription("扩展")
        extButton.assertExists()
        composeRule.onNodeWithContentDescription("浏览器").assertDoesNotExist()

        extButton.performSemanticsAction(SemanticsActions.RequestFocus) { it() }.assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.onNodeWithTag("home-extension-dock").assertExists()
        composeRule.onNodeWithText("内置扩展 · 收纳于扩展应用坞").assertExists()

        // 按右键聚焦「固定顶栏」，确认后同步更新状态且焦点留在按钮本身。
        val pinToggle = composeRule.onNodeWithContentDescription("固定网页浏览器到顶栏")
        pinToggle.assertExists()
        pressKey(KeyEvent.KEYCODE_DPAD_RIGHT)
        pinToggle.assertIsFocused()
        pressKey(KeyEvent.KEYCODE_DPAD_CENTER)

        composeRule.runOnIdle { assertTrue(browserPinned) }
        composeRule.onNodeWithText("内置扩展 · 已固定在顶栏").assertExists()
        composeRule.onNodeWithContentDescription("取消固定网页浏览器到顶栏").assertIsFocused()

        // 关闭浮层后：仅浏览器且已固定时，「扩展」自动去重隐藏，焦点平滑移至「浏览器」。
        pressKey(KeyEvent.KEYCODE_BACK)
        composeRule.onNodeWithTag("home-extension-dock").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("扩展").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("浏览器").assertIsFocused()

        // 插件设置页同步关闭固定开关后：顶栏立刻收回「浏览器」并恢复「扩展」。
        composeRule.runOnIdle { browserPinned = false }
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("浏览器").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("扩展").assertExists()
    }

    private fun setBrowserContent(
        initialViewMode: BrowserViewMode = BrowserViewMode.Grid,
        path: String = "folder",
        canNavigateUp: Boolean = true,
        itemCount: Int = 1,
        searchQuery: String = "",
        displayScale: Float = 1f,
        itemsOverride: List<FileItem>? = null,
        displayScaleProvider: () -> Float = { displayScale },
        onOpen: (FileItem) -> Unit = {},
        onInstallPackage: ((FileItem) -> Unit)? = null,
        onCreateFolder: (() -> Unit)? = null,
        allowCreateFolder: () -> Boolean = { onCreateFolder != null },
        onSystemBack: (Boolean) -> Unit = {},
        directoryPath: () -> String = { path },
        directoryLoading: () -> Boolean = { false },
        directoryError: () -> String? = { null },
        onNavigateUp: () -> Unit = {},
        networkHubVisible: () -> Boolean = { false },
        connections: List<SmbConnectionInfo> = emptyList(),
        focusAnchorPathProvider: () -> String? = { null },
        browserEntryNonceProvider: () -> Int = { 0 },
        forceFocusContentProvider: () -> Boolean = { false },
        clipboardCountProvider: () -> Int = { 0 },
        onClipboard: (() -> Unit)? = null,
        recycleEnabled: Boolean = false,
        onOpenWebBrowser: (() -> Unit)? = null,
        onOpenWebBrowserProvider: () -> (() -> Unit)? = { onOpenWebBrowser },
        onOpenBrowserFromDock: (() -> Unit)? = onOpenWebBrowser,
        onToggleBrowserTopBarEntry: ((Boolean) -> Unit)? = null,
        onOpenPluginSettings: (() -> Unit)? = null,
        externalHomePlugins: List<PluginDescriptor> = emptyList(),
    ) {
        composeRule.setContent {
            var viewMode by remember { mutableStateOf(initialViewMode) }
            var contentGeneration by remember { mutableIntStateOf(0) }
            var networkSelected by remember { mutableStateOf(false) }
            val items = itemsOverride ?: List(itemCount) { index ->
                FileItem(
                    name = if (networkSelected) "network-folder-$index" else "folder-$index",
                    handle = FileHandle("local", SourceKind.Local, "folder-$contentGeneration-$index"),
                    kind = FileKind.Directory,
                    size = null,
                    modifiedAtMillis = null,
                )
            }

            TvTheme {
                val activeCreateFolder = if (allowCreateFolder()) onCreateFolder else null
                val scale = displayScaleProvider().coerceIn(0.8f, 1.2f)
                val density = LocalDensity.current
                val pluginOverride: ((PluginSurface) -> List<PluginDescriptor>)? =
                    if (externalHomePlugins.isNotEmpty()) {
                        { surface -> if (surface == PluginSurface.Home) externalHomePlugins else emptyList() }
                    } else {
                        null
                    }
                CompositionLocalProvider(
                    LocalDensity provides Density(
                        density = density.density * scale,
                        fontScale = effectiveFontScale(scale) / scale,
                    ),
                    LocalEnabledPluginsOverride provides pluginOverride,
                ) {
                    MainDockLayout(
                        networkSelected = networkSelected,
                        showNetworkHub = networkHubVisible(),
                        connections = connections,
                        onLocal = { networkSelected = false },
                        onNetwork = { networkSelected = true },
                        onOpenSmb = {},
                        onNetworkHub = {},
                        onConnections = {},
                        onMusic = {},
                        onHistory = {},
                        onSettings = {},
                        browserViewMode = viewMode,
                        onToggleView = {
                            viewMode = if (viewMode == BrowserViewMode.Grid) BrowserViewMode.List else BrowserViewMode.Grid
                        },
                        onRefresh = { contentGeneration++ },
                        onBack = { contentGeneration++ },
                        clipboardCount = clipboardCountProvider(),
                        onClipboard = onClipboard,
                        onRecycle = ({}).takeIf { recycleEnabled },
                        onCreateFolder = activeCreateFolder,
                        onOpenWebBrowser = onOpenWebBrowserProvider(),
                        onOpenBrowserFromDock = onOpenBrowserFromDock,
                        onToggleBrowserTopBarEntry = onToggleBrowserTopBarEntry,
                        onOpenPluginSettings = onOpenPluginSettings,
                        browserSearchQuery = searchQuery,
                        onSystemBack = onSystemBack,
                    ) { focusNavigation ->
                        val currentPath = directoryPath()
                        key(networkSelected, currentPath, browserEntryNonceProvider()) {
                            BrowserScreen(
                                path = currentPath,
                                canNavigateUp = canNavigateUp,
                                navigation = focusNavigation,
                                state = BrowserState(loading = directoryLoading(), items = items, error = directoryError()),
                                thumbnails = emptyMap(),
                                viewMode = viewMode,
                                sort = BrowserSort(),
                                searchQuery = searchQuery,
                                searchItems = null,
                                searchLoading = false,
                                previewMetadata = BrowserPreviewMetadataState(),
                                focusAnchorPath = focusAnchorPathProvider(),
                                onOpen = onOpen,
                                onNavigateUp = onNavigateUp,
                                onOpenPath = {},
                                onSortChange = {},
                                onSearchQueryChange = {},
                                onPreviewMetadataRequest = {},
                                onThumbnailVisible = {},
                                onThumbnailHidden = {},
                                onInstallPackage = onInstallPackage,
                                onCreateFolder = activeCreateFolder,
                                forceFocusContent = forceFocusContentProvider(),
                            )
                        }
                    }
                }
            }
        }
    }

    private fun setNetworkHub() {
        composeRule.setContent {
            TvTheme {
                MainDockLayout(
                    networkSelected = true,
                    showNetworkHub = true,
                    connections = emptyList(),
                    onLocal = {},
                    onNetwork = {},
                    onOpenSmb = {},
                    onNetworkHub = {},
                    onConnections = {},
                    onMusic = {},
                    onHistory = {},
                    onSettings = {},
                    browserViewMode = null,
                    onToggleView = {},
                    onRefresh = {},
                    onBack = {},
                ) {}
            }
        }
    }

    private fun pressKey(keyCode: Int) {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(keyCode)
        composeRule.waitForIdle()
    }
}
