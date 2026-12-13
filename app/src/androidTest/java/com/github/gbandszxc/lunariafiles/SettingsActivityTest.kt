package com.github.gbandszxc.lunariafiles

import android.content.pm.PackageManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsActivityTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<SettingsActivity>()

    @Test
    fun appRunsWithoutStatusBar() {
        val insets = requireNotNull(ViewCompat.getRootWindowInsets(composeRule.activity.window.decorView))

        assertFalse(insets.isVisible(WindowInsetsCompat.Type.statusBars()))
    }

    @Test
    fun everyActivityUsesFullscreenAppTheme() {
        val activity = composeRule.activity
        val activities = requireNotNull(
            activity.packageManager
                .getPackageInfo(activity.packageName, PackageManager.GET_ACTIVITIES)
                .activities,
        ).filter { it.name.startsWith("${MainActivity::class.java.packageName}.") }

        assertTrue(activities.isNotEmpty())
        assertTrue(activities.all { it.themeResource == R.style.AppTheme })
    }

    @Test
    fun initialDisplaySectionIsSelectedAndFocused() {
        waitForDisplayMenuFocused()
        composeRule
            .onNode(hasText("显示设置") and hasClickAction())
            .assertIsSelected()
            .assertIsFocused()
    }

    @Test
    fun touchSelectionMovesFocusToTheSelectedSection() {
        waitForSettingsReady()
        composeRule
            .onNode(hasText("缓存设置") and hasClickAction())
            .performScrollTo()
            .performClick()
            .assertIsSelected()
            .assertIsFocused()
    }

    @Test
    fun aboutRowsExposeStaticAndActionSemantics() {
        waitForDisplayMenuFocused()
        // 侧栏菜单顺序会随功能增减变化（如新增“播放设置”），直接点按“关于”避免依赖 ↓ 次数。
        composeRule
            .onNode(hasText("关于") and hasClickAction())
            .performScrollTo()
            .performClick()
            .assertIsSelected()

        sendKey(Key.DirectionRight)

        composeRule.onNodeWithText("项目信息").assertHasNoClickAction()
        composeRule.onNodeWithText("本地与 SMB / NAS 媒体文件管理器").assertExists()
        composeRule
            .onNode(hasText("检查更新") and hasClickAction())
            .assertHasClickAction()
            .assertIsFocused()
        composeRule
            .onNode(hasText("GitHub") and hasClickAction())
            .assertHasClickAction()
    }

    @Test
    fun updatePreviewShowsDownloadProgressAndRestoresFocusWhenClosed() {
        waitForDisplayMenuFocused()
        composeRule.onNode(hasText("关于") and hasClickAction()).performScrollTo().performClick()
        sendKey(Key.DirectionRight)
        sendKey(Key.DirectionDown)

        val preview = composeRule.onNode(hasText("预览更新样式") and hasClickAction())
        preview.assertIsFocused()
        sendKey(Key.DirectionCenter)

        val cancel = composeRule.onNodeWithContentDescription("取消")
        cancel.assertIsFocused()
        cancel.performKeyInput { pressKey(Key.DirectionRight) }
        val progressBar = composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
        progressBar.assertDoesNotExist()

        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.onNodeWithContentDescription("下载并安装").assertIsFocused().performClick()
            composeRule.mainClock.advanceTimeBy(2_400)
            composeRule.onNodeWithText("正在模拟下载…").assertExists()
            val progress = progressBar.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
            assertTrue(progress > 0f && progress < 1f)

            composeRule.mainClock.advanceTimeBy(4_200)
            composeRule.onNodeWithText("模拟下载完成").assertExists()
            composeRule.onNodeWithText("100%").assertExists()
            composeRule.onNodeWithContentDescription("重新预览").assertHasClickAction()
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
        cancel.performClick()
        preview.assertIsFocused()
    }

    @Test
    fun thirdPartyCreditsSupportRemoteFocusAcrossPanels() {
        waitForDisplayMenuFocused()
        val credits = composeRule.onNode(hasText("第三方致谢") and hasClickAction())
        credits.performScrollTo().performClick().assertIsSelected()

        sendKey(Key.DirectionRight)
        composeRule.onNode(hasText("MiSans") and hasClickAction()).assertIsFocused()
        sendKey(Key.DirectionDown)
        composeRule.onNode(hasText("Lucide") and hasClickAction()).assertIsFocused()
        sendKey(Key.DirectionLeft)
        credits.assertIsFocused()
    }

    @Test
    fun pluginDetailReplacesTheHeadingAndReturnsFocusToItsListRow() {
        waitForDisplayMenuFocused()
        val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        val plugins = composeRule.onNode(hasText("插件") and hasClickAction())
        val danmaku = composeRule.onNode(hasText("动画弹幕") and hasClickAction())
        val enable = composeRule.onNode(hasText("启用插件") and hasClickAction())
        val back = composeRule.onNodeWithContentDescription("返回插件列表")
        val listHeading = composeRule.onNode(heading and hasText("插件"))
        val detailHeading = composeRule.onNode(heading and hasText("动画弹幕"))

        plugins.performScrollTo().performClick()
        val headingTop = listHeading.fetchSemanticsNode().boundsInRoot.top
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodes(hasText("动画弹幕") and hasClickAction()).fetchSemanticsNodes().isNotEmpty()
        }
        sendKey(Key.DirectionRight)
        sendKey(Key.DirectionDown)
        danmaku.assertIsFocused()
        sendKey(Key.DirectionCenter)

        listHeading.assertDoesNotExist()
        detailHeading.assertHasNoClickAction()
        assertEquals(headingTop, detailHeading.fetchSemanticsNode().boundsInRoot.top, 1f)
        for (title in listOf("常规", "显示", "屏蔽")) {
            composeRule.onNode(heading and hasText(title)).assertHasNoClickAction()
        }
        plugins.assertIsSelected()
        enable.assertIsFocused()
        assertEquals(Role.Switch, enable.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role))
        sendKey(Key.DirectionUp)
        back.assertIsFocused()
        sendKey(Key.DirectionDown)
        enable.assertIsFocused()
        sendKey(Key.DirectionLeft)
        plugins.assertIsFocused()
        sendKey(Key.DirectionRight)
        enable.assertIsFocused()
        for (title in listOf("GitHub 账号", "不透明度", "字号", "速度", "显示区域", "截图包含弹幕", "合并重复弹幕")) {
            sendKey(Key.DirectionDown)
            composeRule.onNode(hasText(title) and hasClickAction()).assertIsFocused()
        }
        val filter = composeRule.onNode(hasText("合并重复弹幕") and hasClickAction()).fetchSemanticsNode()
        assertEquals(Role.Switch, filter.config.getOrNull(SemanticsProperties.Role))
        pressBack()
        danmaku.assertIsFocused()

        sendKey(Key.DirectionCenter)
        sendKey(Key.DirectionUp)
        back.assertIsFocused()
        sendKey(Key.DirectionCenter)
        listHeading.assertExists()
        danmaku.assertIsFocused()
    }

    @Test
    fun codecSupportCanBeOpenedAndDismissedFromPlaybackSettings() {
        waitForDisplayMenuFocused()
        composeRule.onNode(hasText("播放设置") and hasClickAction()).performClick()

        sendKey(Key.DirectionRight)
        sendKey(Key.DirectionDown)
        sendKey(Key.DirectionDown)
        val detect = composeRule.onNode(hasText("编码支持") and hasClickAction())
        detect.assertIsFocused()
        sendKey(Key.DirectionCenter)

        composeRule.waitUntil(5_000) {
            composeRule.onAllNodes(hasText("AV1")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("系统硬解").assertExists()
        composeRule.onNodeWithText("系统软解").assertExists()
        composeRule.onNodeWithText("关闭").assertIsFocused().performClick()
        detect.assertIsFocused()
    }

    @Test
    fun textSettingsAppearBelowPlaybackAndSupportAdjustAndReset() {
        waitForDisplayMenuFocused()
        val playbackBounds = composeRule.onNode(hasText("播放设置") and hasClickAction()).fetchSemanticsNode().boundsInRoot
        val textBounds = composeRule.onNode(hasText("文本设置") and hasClickAction()).fetchSemanticsNode().boundsInRoot
        assertTrue(textBounds.top > playbackBounds.bottom)

        composeRule.onNode(hasText("文本设置") and hasClickAction()).performClick()
        composeRule.onNode(hasText("全部恢复默认") and hasClickAction()).assertIsNotEnabled()

        sendKey(Key.DirectionRight)
        composeRule.onNodeWithContentDescription("减小小说字号").assertIsFocused()
        composeRule.onNodeWithText("20 sp").assertExists()
        composeRule.onNodeWithContentDescription("增大小说字号").performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodes(hasText("21 sp")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNode(hasText("全部恢复默认") and hasClickAction()).assertIsEnabled()

        composeRule.onNodeWithContentDescription("增大代码字号").performScrollTo().performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodes(hasText("18 sp")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNode(hasText("恢复代码默认") and hasClickAction()).performScrollTo().assertIsEnabled().performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodes(hasText("18 sp")).fetchSemanticsNodes().isEmpty()
        }

        composeRule.onNodeWithContentDescription("增大纯文本字号").performScrollTo().performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodes(hasText("18 sp")).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNode(hasText("全部恢复默认") and hasClickAction()).performClick()
        composeRule.onNodeWithText("恢复全部默认文本设置？").assertExists()
        composeRule.onNodeWithContentDescription("恢复默认").performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodes(hasText("20 sp")).fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodes(hasText("18 sp")).fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNode(hasText("全部恢复默认") and hasClickAction()).assertIsNotEnabled()
    }

    @Test
    fun imageSettingsAppearBelowTextAndSupportStepPersistAndReset() {
        waitForDisplayMenuFocused()
        val textBounds = composeRule.onNode(hasText("文本设置") and hasClickAction()).fetchSemanticsNode().boundsInRoot
        val imageBounds = composeRule.onNode(hasText("图片设置") and hasClickAction()).fetchSemanticsNode().boundsInRoot
        assertTrue(imageBounds.top > textBounds.bottom)

        composeRule.onNode(hasText("图片设置") and hasClickAction()).performScrollTo().performClick()
        if (composeRule.onAllNodes(hasText("6 张")).fetchSemanticsNodes().isEmpty()) {
            composeRule.onNode(hasText("恢复默认") and hasClickAction()).performClick()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodes(hasText("6 张")).fetchSemanticsNodes().isNotEmpty()
            }
        }
        composeRule.onNode(hasText("恢复默认") and hasClickAction()).assertIsNotEnabled()

        sendKey(Key.DirectionRight)
        composeRule.onNodeWithContentDescription("减少预加载张数").assertIsFocused()
        repeat(6) { sendKey(Key.DirectionCenter) }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodes(hasText("关闭")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("减少预加载张数").assertIsNotEnabled()
        composeRule.onNode(hasText("恢复默认") and hasClickAction()).assertIsEnabled()

        composeRule.activityRule.scenario.recreate()
        waitForDisplayMenuFocused()
        composeRule.onNode(hasText("图片设置") and hasClickAction()).performScrollTo().performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodes(hasText("关闭")).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNode(hasText("恢复默认") and hasClickAction()).performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodes(hasText("6 张")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNode(hasText("恢复默认") and hasClickAction()).assertIsNotEnabled()
    }

    @Test
    fun fontScaleStepperSupportsDpadBoundariesAndReset() {
        // 首帧由持久化比例门控，方向键依赖初始焦点已落到“显示设置”菜单。
        waitForDisplayMenuFocused()
        composeRule
            .onNode(hasText("恢复默认") and hasClickAction())
            .performClick()
        waitForScale("100%")

        sendKey(Key.DirectionRight)
        composeRule
            .onNodeWithContentDescription("缩小界面")
            .assertHasClickAction()
            .assertIsFocused()

        repeat(4) { sendKey(Key.DirectionCenter) }
        waitForScale("80%")
        composeRule
            .onNodeWithContentDescription("缩小界面")
            .assertIsNotEnabled()

        composeRule.activityRule.scenario.recreate()
        // 重建后同样等待持久化比例到达、页面重新组合并恢复初始焦点。
        waitForDisplayMenuFocused()
        composeRule
            .onNode(hasText("显示设置") and hasClickAction())
            .assertIsFocused()
        sendKey(Key.DirectionRight)
        composeRule
            .onNodeWithContentDescription("放大界面")
            .assertIsFocused()

        composeRule
            .onNode(hasText("恢复默认") and hasClickAction())
            .performClick()
        waitForScale("100%")

        listOf("105%", "110%", "115%", "120%").forEach { expected ->
            composeRule
                .onNodeWithContentDescription("放大界面")
                .assertHasClickAction()
                .assertIsEnabled()
                .performClick()
            waitForScale(expected)
        }
        composeRule
            .onNodeWithContentDescription("放大界面")
            .assertIsNotEnabled()

        composeRule
            .onNode(hasText("恢复默认") and hasClickAction())
            .performClick()
        waitForScale("100%")

        val step = { points: Int -> composeRule.onNodeWithContentDescription("步进 $points 个百分点") }
        step(5).assertIsSelected()
        step(1).performClick().assertIsSelected()
        val increase = composeRule.onNodeWithContentDescription("放大界面")
        increase.performClick()
        waitForScale("101%")
        step(10).performClick().assertIsSelected()
        increase.performClick()
        waitForScale("111%")
        increase.performClick()
        waitForScale("120%")
        increase.assertIsNotEnabled()
        composeRule.onNode(hasText("恢复默认") and hasClickAction()).performClick()
        waitForScale("100%")
    }

    @Test
    fun interfaceScaleChangesSettingsDimensionsAndText() {
        waitForSettingsReady()
        composeRule
            .onNode(hasText("恢复默认") and hasClickAction())
            .performClick()
        waitForScale("100%")

        val baseRow = composeRule
            .onNode(hasText("显示设置") and hasClickAction())
            .fetchSemanticsNode()
            .boundsInRoot
        val baseTitle = composeRule
            .onNodeWithText("设置", useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInRoot

        repeat(4) {
            composeRule
                .onNodeWithContentDescription("放大界面")
                .performClick()
        }
        waitForScale("120%")

        val scaledRow = composeRule
            .onNode(hasText("显示设置") and hasClickAction())
            .fetchSemanticsNode()
            .boundsInRoot
        val scaledTitle = composeRule
            .onNodeWithText("设置", useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInRoot
        assertEquals((baseRow.bottom - baseRow.top) * 1.2f, scaledRow.bottom - scaledRow.top, 1f)
        assertTrue(scaledTitle.bottom - scaledTitle.top > baseTitle.bottom - baseTitle.top)

        composeRule
            .onNode(hasText("恢复默认") and hasClickAction())
            .performClick()
        waitForScale("100%")
    }

    /**
     * 页面组合由 Room 中的持久化缩放比例门控，语义树在首帧之后才出现业务节点，
     * 因此所有交互与断言前统一等待“显示设置”菜单项就绪。
     */
    private fun waitForSettingsReady() {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule
                    .onAllNodes(hasText("显示设置") and hasClickAction())
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }.getOrDefault(false)
        }
        composeRule.waitForIdle()
    }

    /** 等待页面就绪并完成初始焦点请求（焦点恢复发生在组合后的效果中）。 */
    private fun waitForDisplayMenuFocused() {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule
                    .onAllNodes(hasText("显示设置") and hasClickAction())
                    .fetchSemanticsNodes()
                    .any { it.config.getOrNull(SemanticsProperties.Focused) == true }
            }.getOrDefault(false)
        }
    }

    private fun sendKey(key: Key) {
        composeRule.onRoot().performKeyInput { pressKey(key) }
        composeRule.waitForIdle()
    }

    private fun waitForScale(text: String) {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
        }
    }

}
