package com.github.gbandszxc.lunariafiles.ui.main

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.gbandszxc.lunariafiles.data.SmbConnectionInfo
import com.github.gbandszxc.lunariafiles.data.displayTarget
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutAction
import com.github.gbandszxc.lunariafiles.plugins.PluginDescriptor
import com.github.gbandszxc.lunariafiles.plugins.PluginSurface
import com.github.gbandszxc.lunariafiles.plugins.externalEnabledPlugins
import com.github.gbandszxc.lunariafiles.plugins.launchPlugin
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvActionTone
import com.github.gbandszxc.lunariafiles.ui.components.TvDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvMenu
import com.github.gbandszxc.lunariafiles.ui.components.TvMenuItem
import com.github.gbandszxc.lunariafiles.ui.components.TvSegmentedOption
import com.github.gbandszxc.lunariafiles.ui.components.TvSegmentedPill
import com.github.gbandszxc.lunariafiles.ui.components.onShortcutKey
import com.github.gbandszxc.lunariafiles.ui.components.rememberTvTextEditor
import com.github.gbandszxc.lunariafiles.ui.components.tvClickable
import com.github.gbandszxc.lunariafiles.ui.theme.LocalAppShortcuts
import com.github.gbandszxc.lunariafiles.ui.theme.LocalTvMotionEnabled
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvControlShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvFocusStyle
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvMotion
import com.github.gbandszxc.lunariafiles.ui.theme.TvPanelShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvPillShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvSizes
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvThumbShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvBackdrop
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass
import com.github.gbandszxc.lunariafiles.ui.theme.tvLuminousFocus
import com.github.gbandszxc.lunariafiles.viewmodel.BrowserSort
import com.github.gbandszxc.lunariafiles.viewmodel.BrowserSortField
import com.github.gbandszxc.lunariafiles.viewmodel.BrowserViewMode
import com.github.gbandszxc.lunariafiles.viewmodel.SortDirection
import kotlin.math.abs

private val ConnectionRowHeight = 52.dp

@Immutable
internal data class BrowserDirectoryToolsState(
    val viewMode: BrowserViewMode,
    val sort: BrowserSort,
    val searchQuery: String,
    val clipboardCount: Int,
    val onToggleView: () -> Unit,
    val onRefresh: () -> Unit,
    val onSortChange: (BrowserSort) -> Unit,
    val onSearchQueryChange: (String) -> Unit,
    val onClipboard: (() -> Unit)?,
)

internal val LocalBrowserDirectoryTools = compositionLocalOf<BrowserDirectoryToolsState?> { null }

private enum class MainFocusRegion { TopBar, PathBar, Content }

@Stable
internal class MainFocusNavigation {
    val localSource = FocusRequester()
    val networkSource = FocusRequester()
    val recycleSource = FocusRequester()
    val view = FocusRequester()
    val refresh = FocusRequester()
    val sort = FocusRequester()
    val search = FocusRequester()
    val clipboard = FocusRequester()
    val connections = FocusRequester()
    val music = FocusRequester()
    val history = FocusRequester()
    val browser = FocusRequester()
    val extensions = FocusRequester()
    val topMore = FocusRequester()
    val pathMore = FocusRequester()
    val settings = FocusRequester()
    val back = FocusRequester()
    val path = FocusRequester()
    val content = FocusRequester()
    val contentTransition = FocusRequester()

    var networkSelected by mutableStateOf(false)
    var recycleSelected by mutableStateOf(false)
    var canNavigateUp by mutableStateOf(false)
    var contentAvailable by mutableStateOf(false)
    var activeTopBarRequesters by mutableStateOf<Set<FocusRequester>>(emptySet())
    private var transitionRegion by mutableStateOf<MainFocusRegion?>(null)
    private var lastRegion by mutableStateOf<MainFocusRegion?>(null)
    private var lastTopBar by mutableStateOf(localSource)
    var lastPathBarTarget by mutableStateOf(path)
        private set

    val topBarFocused: Boolean
        get() = lastRegion == MainFocusRegion.TopBar

    val pathBarFocused: Boolean
        get() = lastRegion == MainFocusRegion.PathBar

    val contentFocused: Boolean
        get() = lastRegion == MainFocusRegion.Content

    val preservingFocus: Boolean
        get() = transitionRegion != null

    val restoringPathBackFocus: Boolean
        get() = transitionRegion == MainFocusRegion.PathBar

    val selectedSource: FocusRequester
        get() = when {
            recycleSelected -> recycleSource
            networkSelected -> networkSource
            else -> localSource
        }

    val topBarTarget: FocusRequester
        get() = if (lastTopBar in activeTopBarRequesters) lastTopBar else selectedSource

    val contentTarget: FocusRequester
        get() = if (contentAvailable) content else FocusRequester.Cancel

    val contentOrPathTarget: FocusRequester
        get() = if (contentAvailable) content else path

    fun focusTopBar(target: FocusRequester) {
        lastRegion = MainFocusRegion.TopBar
        lastTopBar = target
    }

    fun focusPathBar(target: FocusRequester = path) {
        lastRegion = MainFocusRegion.PathBar
        lastPathBarTarget = target
    }

    fun focusContent() {
        lastRegion = MainFocusRegion.Content
    }

    fun preserveContentFocus() {
        if (contentFocused) preserveFocus(MainFocusRegion.Content)
    }

    fun preservePathBackFocus() = preserveFocus(MainFocusRegion.PathBar)

    private fun preserveFocus(region: MainFocusRegion) {
        if (preservingFocus) return
        transitionRegion = region
        if (!contentTransition.requestFocus()) releaseTransitionFocus()
    }

    fun releaseTransitionFocus() {
        transitionRegion = null
    }
}

/**
 * 主页面顶部悬浮液态玻璃岛架构：
 * - 取消左侧竖条 Dock，100% 释放横向内容宽度；
 * - 第一行纯全局导航：左侧分段胶囊 `[本机 | 网络 | (回收站)]`，右侧常驻全局入口、扩展应用坞与设置（带防变形宽度预算）；
 * - 第二行紧凑目录工具栏由 [LocalBrowserDirectoryTools] 驱动：路径面包屑右侧集成分类排序、视图、刷新、按需剪切板与搜索框。
 */
@Composable
internal fun MainDockLayout(
    networkSelected: Boolean,
    showNetworkHub: Boolean,
    connections: List<SmbConnectionInfo>,
    onLocal: () -> Unit,
    onNetwork: () -> Unit,
    onOpenSmb: (String) -> Unit,
    onNetworkHub: () -> Unit,
    onConnections: () -> Unit,
    onMusic: () -> Unit,
    onHistory: () -> Unit,
    onSettings: () -> Unit,
    browserViewMode: BrowserViewMode?,
    onToggleView: () -> Unit,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
    browserSort: BrowserSort = BrowserSort(),
    onSortChange: (BrowserSort) -> Unit = {},
    browserSearchQuery: String = "",
    onSearchQueryChange: (String) -> Unit = {},
    onSystemBack: (contentFocused: Boolean) -> Unit = {},
    recycleSelected: Boolean = false,
    onRecycle: (() -> Unit)? = null,
    clipboardCount: Int = 0,
    onClipboard: (() -> Unit)? = null,
    onCreateFolder: (() -> Unit)? = null,
    onOpenWebBrowser: (() -> Unit)? = null,
    onOpenBrowserFromDock: (() -> Unit)? = onOpenWebBrowser,
    onToggleBrowserTopBarEntry: ((Boolean) -> Unit)? = null,
    onOpenPluginSettings: (() -> Unit)? = null,
    currentPath: String = "",
    content: @Composable (MainFocusNavigation) -> Unit,
) {
    val navigation = remember { MainFocusNavigation() }
    var showQuickActions by remember { mutableStateOf(false) }
    var showExtensionDock by remember { mutableStateOf(false) }
    var dockReturnFocus by remember { mutableStateOf<FocusRequester?>(null) }
    var pendingDockReturnFocus by remember { mutableStateOf<FocusRequester?>(null) }
    LaunchedEffect(showExtensionDock) {
        if (!showExtensionDock) {
            val target = pendingDockReturnFocus ?: return@LaunchedEffect
            pendingDockReturnFocus = null
            withFrameNanos { }
            // 当切换固定状态导致「扩展」或「浏览器」之一自动显隐时，把焦点交给替代入口。
            val resolvedTarget = when {
                target in navigation.activeTopBarRequesters -> target
                navigation.extensions in navigation.activeTopBarRequesters -> navigation.extensions
                navigation.browser in navigation.activeTopBarRequesters -> navigation.browser
                navigation.topMore in navigation.activeTopBarRequesters -> navigation.topMore
                else -> navigation.selectedSource
            }
            runCatching { resolvedTarget.requestFocus() }
        }
    }
    val externalHomePlugins = externalEnabledPlugins(PluginSurface.Home)
    val hasAnyHomeExtension = onOpenBrowserFromDock != null || externalHomePlugins.isNotEmpty()
    val hasUnpinnedBrowser = onOpenBrowserFromDock != null && onOpenWebBrowser == null
    // 若唯一已启用的主页扩展（网页浏览器）已固定在顶栏，自动隐藏重复的「扩展」按钮。
    val showExtensionDockButton = hasUnpinnedBrowser || externalHomePlugins.isNotEmpty()
    val directoryTools = remember(
        showNetworkHub,
        browserViewMode,
        browserSort,
        browserSearchQuery,
        clipboardCount,
        onToggleView,
        onRefresh,
        onSortChange,
        onSearchQueryChange,
        onClipboard,
    ) {
        if (!showNetworkHub && browserViewMode != null) {
            BrowserDirectoryToolsState(
                viewMode = browserViewMode,
                sort = browserSort,
                searchQuery = browserSearchQuery,
                clipboardCount = clipboardCount,
                onToggleView = onToggleView,
                onRefresh = onRefresh,
                onSortChange = onSortChange,
                onSearchQueryChange = onSearchQueryChange,
                onClipboard = onClipboard,
            )
        } else {
            null
        }
    }

    BackHandler { onSystemBack(navigation.contentFocused) }
    SideEffect {
        navigation.networkSelected = networkSelected
        navigation.recycleSelected = recycleSelected
        if (showNetworkHub) {
            navigation.contentAvailable = true
            navigation.canNavigateUp = false
        }
    }
    val shortcuts = LocalAppShortcuts.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .onShortcutKey(shortcuts.keyCode(ShortcutAction.BrowserMenu)) { showQuickActions = true }
            .testTag("main-layout")
            .tvBackdrop()
            .padding(horizontal = TvSpacing.xl, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(TvSpacing.sm),
    ) {
        TopNavigationIsland(
            networkSelected = networkSelected,
            showNetworkHub = showNetworkHub,
            browserMode = !showNetworkHub && browserViewMode != null,
            navigation = navigation,
            externalHomePlugins = externalHomePlugins,
            onLocal = onLocal,
            onNetwork = onNetwork,
            onConnections = onConnections,
            onMusic = onMusic,
            onHistory = onHistory,
            onSettings = onSettings,
            recycleSelected = recycleSelected,
            onRecycle = onRecycle,
            onOpenWebBrowser = onOpenWebBrowser,
            hasHomeExtensions = showExtensionDockButton,
            onOpenExtensionDock = { caller ->
                dockReturnFocus = caller
                showExtensionDock = true
            },
        )
        Box(Modifier.weight(1f).fillMaxWidth()) {
            // 目录切换会重建浏览器，用独立的焦点节点接住路径栏或内容区焦点。
            Spacer(
                Modifier.matchParentSize()
                    .focusRequester(navigation.contentTransition)
                    .focusProperties {
                        canFocus = navigation.preservingFocus
                        up = if (showNetworkHub) navigation.selectedSource else navigation.path
                    }
                    .onFocusChanged { if (!it.isFocused) navigation.releaseTransitionFocus() }
                    .focusable(),
            )
            CompositionLocalProvider(LocalBrowserDirectoryTools provides directoryTools) {
                if (showNetworkHub) {
                    NetworkHub(
                        connections = connections,
                        navigation = navigation,
                        onOpenSmb = { id ->
                            navigation.preserveContentFocus()
                            onOpenSmb(id)
                        },
                        onConnections = onConnections,
                    )
                } else {
                    content(navigation)
                }
            }
        }
    }
    if (showExtensionDock) {
        HomeExtensionDockDialog(
            currentPath = currentPath,
            externalPlugins = externalHomePlugins,
            hasPinnedBrowserEntry = onOpenWebBrowser != null,
            onOpenBrowser = onOpenBrowserFromDock,
            onToggleBrowserTopBarEntry = onToggleBrowserTopBarEntry,
            onOpenPluginSettings = onOpenPluginSettings,
            onDismiss = { restoreFocus ->
                pendingDockReturnFocus = if (restoreFocus) dockReturnFocus else null
                dockReturnFocus = null
                showExtensionDock = false
            },
        )
    }
    if (showQuickActions) {
        val firstActionFocus = remember { FocusRequester() }
        val firstAction = if (showNetworkHub) onConnections else onRefresh
        TvMenu(expanded = true, onDismissRequest = { showQuickActions = false },
            toggleKeyCode = shortcuts.keyCode(ShortcutAction.BrowserMenu),
            modifier = Modifier.onShortcutKey(shortcuts.keyCode(ShortcutAction.BrowserMenu)) { showQuickActions = false }) {
            LaunchedEffect(Unit) { firstActionFocus.requestFocus() }
            TvMenuItem(
                icon = if (showNetworkHub) TvIcons.Settings else TvIcons.RefreshCw,
                label = if (showNetworkHub) "管理连接" else "刷新目录",
                focusRequester = firstActionFocus,
                onClick = {
                    showQuickActions = false
                    firstAction()
                },
            )
            if (!showNetworkHub && !recycleSelected && onCreateFolder != null) {
                TvMenuItem(
                    icon = TvIcons.FolderPlus,
                    label = "新建文件夹",
                    onClick = {
                        showQuickActions = false
                        onCreateFolder()
                    },
                )
            }
            if (!showNetworkHub && !recycleSelected) {
                TvMenuItem(
                    icon = TvIcons.List,
                    label = "切换列表 / 网格",
                    onClick = {
                        showQuickActions = false
                        onToggleView()
                    },
                )
            }
            if (!showNetworkHub && !recycleSelected && clipboardCount > 0 && onClipboard != null) {
                TvMenuItem(
                    icon = TvIcons.Clipboard,
                    label = "剪切板 ($clipboardCount)",
                    onClick = {
                        showQuickActions = false
                        onClipboard()
                    },
                )
            }
            TvMenuItem(
                icon = TvIcons.AudioLibrary,
                label = "音乐",
                onClick = {
                    showQuickActions = false
                    onMusic()
                },
            )
            TvMenuItem(
                icon = TvIcons.History,
                label = "打开历史",
                onClick = {
                    showQuickActions = false
                    onHistory()
                },
            )
            if (onOpenBrowserFromDock != null) {
                TvMenuItem(
                    icon = TvIcons.Globe,
                    label = "网页浏览器",
                    onClick = {
                        showQuickActions = false
                        onOpenBrowserFromDock()
                    },
                )
            }
            if (hasAnyHomeExtension) {
                TvMenuItem(
                    icon = TvIcons.Blocks,
                    label = "扩展应用",
                    onClick = {
                        showQuickActions = false
                        dockReturnFocus = if (navigation.topBarFocused) navigation.topBarTarget else null
                        showExtensionDock = true
                    },
                )
            }
            TvMenuItem(
                icon = TvIcons.Settings,
                label = "设置",
                onClick = {
                    showQuickActions = false
                    onSettings()
                },
            )
        }
    }
}

@Composable
private fun TopNavigationIsland(
    networkSelected: Boolean,
    showNetworkHub: Boolean,
    browserMode: Boolean,
    navigation: MainFocusNavigation,
    externalHomePlugins: List<PluginDescriptor>,
    onLocal: () -> Unit,
    onNetwork: () -> Unit,
    onConnections: () -> Unit,
    onMusic: () -> Unit,
    onHistory: () -> Unit,
    onSettings: () -> Unit,
    recycleSelected: Boolean,
    onRecycle: (() -> Unit)?,
    onOpenWebBrowser: (() -> Unit)?,
    hasHomeExtensions: Boolean,
    onOpenExtensionDock: (FocusRequester) -> Unit,
) {
    val density = LocalDensity.current
    var sourcePillWidthDp by remember(onRecycle != null) {
        mutableFloatStateOf(if (onRecycle != null) 268f else 180f)
    }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var restoreMoreFocus by remember { mutableStateOf(false) }
    val firstOverflowFocus = remember { FocusRequester() }

    LaunchedEffect(showOverflowMenu, restoreMoreFocus) {
        when {
            showOverflowMenu -> {
                repeat(4) {
                    withFrameNanos { }
                    if (firstOverflowFocus.requestFocus()) return@LaunchedEffect
                }
            }
            restoreMoreFocus -> {
                runCatching { navigation.topMore.requestFocus() }
                restoreMoreFocus = false
            }
        }
    }

    val downToPathOrContent = when {
        browserMode -> navigation.path
        recycleSelected -> navigation.back
        else -> navigation.contentTarget
    }

    val rightCandidates = buildList {
        add(TopBarActionId.Connections)
        add(TopBarActionId.Music)
        add(TopBarActionId.History)
        if (onOpenWebBrowser != null) add(TopBarActionId.Browser)
        if (hasHomeExtensions) add(TopBarActionId.Extensions)
    }

    fun requesterFor(action: TopBarActionId): FocusRequester = when (action) {
        TopBarActionId.Connections -> navigation.connections
        TopBarActionId.Music -> navigation.music
        TopBarActionId.History -> navigation.history
        TopBarActionId.Browser -> navigation.browser
        TopBarActionId.Extensions -> navigation.extensions
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(TvSizes.toolbar),
    ) {
        val availableRightWidthDp = (maxWidth.value - sourcePillWidthDp - 12f).coerceAtLeast(40f)
        val plan = planTopBarLayout(
            availableRightWidthDp = availableRightWidthDp,
            actions = rightCandidates,
        )
        val sourceRequesters = buildList {
            add(navigation.localSource)
            add(navigation.networkSource)
            if (onRecycle != null) add(navigation.recycleSource)
        }
        val rightRequesters = buildList {
            plan.visibleActions.forEach { add(requesterFor(it)) }
            if (plan.overflowActions.isNotEmpty()) add(navigation.topMore)
            add(navigation.settings)
        }
        val orderedRequesters = sourceRequesters + rightRequesters
        SideEffect {
            navigation.activeTopBarRequesters = orderedRequesters.toSet()
        }

        fun leftOf(target: FocusRequester): FocusRequester {
            val idx = orderedRequesters.indexOf(target)
            return if (idx > 0) orderedRequesters[idx - 1] else FocusRequester.Cancel
        }

        fun rightOf(target: FocusRequester): FocusRequester {
            val idx = orderedRequesters.indexOf(target)
            return if (idx in 0 until orderedRequesters.lastIndex) orderedRequesters[idx + 1] else FocusRequester.Cancel
        }

        Row(
            modifier = Modifier
                .fillMaxSize()
                .focusGroup(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
        ) {
            TvSegmentedPill(
                modifier = Modifier
                    .testTag("source-bar")
                    .onSizeChanged { size ->
                        val widthDp = with(density) { size.width.toDp().value }
                        if (widthDp > 0f && abs(widthDp - sourcePillWidthDp) > 0.5f) {
                            sourcePillWidthDp = widthDp
                        }
                    },
                options = buildList {
                    add(
                        TvSegmentedOption(
                            label = "本机",
                            icon = TvIcons.HardDrive,
                            selected = !networkSelected && !recycleSelected,
                            onClick = onLocal,
                            modifier = Modifier
                                .focusRequester(navigation.localSource)
                                .focusProperties {
                                    up = FocusRequester.Cancel
                                    down = downToPathOrContent
                                    left = FocusRequester.Cancel
                                    right = rightOf(navigation.localSource)
                                }
                                .onFocusChanged { if (it.isFocused) navigation.focusTopBar(navigation.localSource) },
                        ),
                    )
                    add(
                        TvSegmentedOption(
                            label = "网络",
                            icon = TvIcons.Server,
                            selected = networkSelected,
                            onClick = onNetwork,
                            modifier = Modifier
                                .focusRequester(navigation.networkSource)
                                .focusProperties {
                                    up = FocusRequester.Cancel
                                    down = downToPathOrContent
                                    left = navigation.localSource
                                    right = rightOf(navigation.networkSource)
                                }
                                .onFocusChanged { if (it.isFocused) navigation.focusTopBar(navigation.networkSource) },
                        ),
                    )
                    if (onRecycle != null) {
                        add(
                            TvSegmentedOption(
                                label = "回收站",
                                icon = TvIcons.Trash2,
                                selected = recycleSelected,
                                onClick = onRecycle,
                                modifier = Modifier
                                    .focusRequester(navigation.recycleSource)
                                    .focusProperties {
                                        up = FocusRequester.Cancel
                                        down = downToPathOrContent
                                        left = navigation.networkSource
                                        right = rightOf(navigation.recycleSource)
                                    }
                                    .onFocusChanged { if (it.isFocused) navigation.focusTopBar(navigation.recycleSource) },
                            ),
                        )
                    }
                },
            )

            Spacer(Modifier.weight(1f))

            val expandMode = if (plan.allowFocusLabels) TvLabelMode.OnFocus else TvLabelMode.Never
            plan.visibleActions.forEach { action ->
                val requester = requesterFor(action)
                val navModifier = Modifier
                    .focusRequester(requester)
                    .focusProperties {
                        up = FocusRequester.Cancel
                        down = downToPathOrContent
                        left = leftOf(requester)
                        right = rightOf(requester)
                    }
                    .onFocusChanged { if (it.isFocused) navigation.focusTopBar(requester) }
                when (action) {
                    TopBarActionId.Connections -> TvActionButton(
                        icon = TvIcons.Server,
                        label = "连接管理",
                        labelMode = expandMode,
                        onClick = onConnections,
                        modifier = navModifier,
                    )
                    TopBarActionId.Music -> TvActionButton(
                        icon = TvIcons.AudioLibrary,
                        label = "音乐",
                        labelMode = TvLabelMode.Never,
                        onClick = onMusic,
                        modifier = navModifier,
                    )
                    TopBarActionId.History -> TvActionButton(
                        icon = TvIcons.History,
                        label = "历史",
                        labelMode = TvLabelMode.Never,
                        onClick = onHistory,
                        modifier = navModifier,
                    )
                    TopBarActionId.Browser -> if (onOpenWebBrowser != null) {
                        TvActionButton(
                            icon = TvIcons.Globe,
                            label = "浏览器",
                            labelMode = expandMode,
                            onClick = onOpenWebBrowser,
                            modifier = navModifier,
                        )
                    }
                    TopBarActionId.Extensions -> TvActionButton(
                        icon = TvIcons.Blocks,
                        label = "扩展",
                        labelMode = expandMode,
                        onClick = { onOpenExtensionDock(navigation.extensions) },
                        modifier = navModifier,
                    )
                }
            }

            if (plan.overflowActions.isNotEmpty()) {
                TvActionButton(
                    icon = TvIcons.MoreHorizontal,
                    label = "更多",
                    labelMode = TvLabelMode.Never,
                    contentDescription = "更多",
                    onClick = { showOverflowMenu = true },
                    modifier = Modifier
                        .focusRequester(navigation.topMore)
                        .focusProperties {
                            up = FocusRequester.Cancel
                            down = downToPathOrContent
                            left = leftOf(navigation.topMore)
                            right = rightOf(navigation.topMore)
                        }
                        .onFocusChanged { if (it.isFocused) navigation.focusTopBar(navigation.topMore) },
                )
            }

            TvActionButton(
                icon = TvIcons.Settings,
                label = "设置",
                labelMode = TvLabelMode.Never,
                onClick = onSettings,
                modifier = Modifier
                    .focusRequester(navigation.settings)
                    .focusProperties {
                        up = FocusRequester.Cancel
                        down = downToPathOrContent
                        left = leftOf(navigation.settings)
                        right = FocusRequester.Cancel
                    }
                    .onFocusChanged { if (it.isFocused) navigation.focusTopBar(navigation.settings) },
            )
        }

        if (showOverflowMenu && plan.overflowActions.isNotEmpty()) {
            TvMenu(
                expanded = true,
                onDismissRequest = {
                    showOverflowMenu = false
                    restoreMoreFocus = true
                },
            ) {
                plan.overflowActions.forEachIndexed { index, action ->
                    val itemFocus = firstOverflowFocus.takeIf { index == 0 }
                    when (action) {
                        TopBarActionId.Connections -> TvMenuItem(
                            icon = TvIcons.Server,
                            label = "连接管理",
                            focusRequester = itemFocus,
                            onClick = {
                                showOverflowMenu = false
                                onConnections()
                            },
                        )
                        TopBarActionId.Music -> TvMenuItem(
                            icon = TvIcons.AudioLibrary,
                            label = "音乐",
                            focusRequester = itemFocus,
                            onClick = {
                                showOverflowMenu = false
                                onMusic()
                            },
                        )
                        TopBarActionId.History -> TvMenuItem(
                            icon = TvIcons.History,
                            label = "打开历史",
                            focusRequester = itemFocus,
                            onClick = {
                                showOverflowMenu = false
                                onHistory()
                            },
                        )
                        TopBarActionId.Browser -> if (onOpenWebBrowser != null) {
                            TvMenuItem(
                                icon = TvIcons.Globe,
                                label = "网页浏览器",
                                focusRequester = itemFocus,
                                onClick = {
                                    showOverflowMenu = false
                                    onOpenWebBrowser()
                                },
                            )
                        }
                        TopBarActionId.Extensions -> TvMenuItem(
                            icon = TvIcons.Blocks,
                            label = "扩展应用",
                            focusRequester = itemFocus,
                            onClick = {
                                showOverflowMenu = false
                                onOpenExtensionDock(navigation.topMore)
                            },
                        )
                    }
                }
            }
        }
    }
}

private data class HomeExtensionCardItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val accent: Boolean,
    val pinned: Boolean? = null,
    val onTogglePin: (() -> Unit)? = null,
    val onClick: () -> Unit,
)

/**
 * 主页「扩展应用」光学液态玻璃浮层：
 * - 统一收纳内置扩展（如网页浏览器）与外部 Home 插件，避免顶栏无止境膨胀；
 * - 支持参考 Chrome 扩展页在右侧直接切换「固定顶栏 / 已固定」，与插件独立设置开关双向实时同步。
 */
@Composable
private fun HomeExtensionDockDialog(
    currentPath: String,
    externalPlugins: List<PluginDescriptor>,
    hasPinnedBrowserEntry: Boolean,
    onOpenBrowser: (() -> Unit)?,
    onToggleBrowserTopBarEntry: ((Boolean) -> Unit)?,
    onOpenPluginSettings: (() -> Unit)?,
    onDismiss: (restoreFocus: Boolean) -> Unit,
) {
    val context = LocalContext.current
    var launchFailed by remember { mutableStateOf(false) }
    val pluginLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}

    val cards = buildList {
        if (onOpenBrowser != null) {
            add(
                HomeExtensionCardItem(
                    id = "builtin.browser",
                    title = "网页浏览器",
                    subtitle = if (hasPinnedBrowserEntry) "内置扩展 · 已固定在顶栏" else "内置扩展 · 收纳于扩展应用坞",
                    icon = TvIcons.Globe,
                    accent = true,
                    pinned = hasPinnedBrowserEntry,
                    onTogglePin = onToggleBrowserTopBarEntry?.let { toggle ->
                        { toggle(!hasPinnedBrowserEntry) }
                    },
                    onClick = {
                        onDismiss(false)
                        onOpenBrowser()
                    },
                ),
            )
        }
        externalPlugins.forEach { plugin ->
            add(
                HomeExtensionCardItem(
                    id = plugin.id,
                    title = plugin.name,
                    subtitle = "外部扩展",
                    icon = TvIcons.Link,
                    accent = false,
                    onClick = {
                        val launched = launchPlugin(
                            context = context,
                            plugin = plugin,
                            surface = PluginSurface.Home.name.lowercase(),
                            name = "",
                            path = currentPath,
                        ) { intent -> pluginLauncher.launch(intent) }
                        if (launched) {
                            launchFailed = false
                            onDismiss(false)
                        } else {
                            launchFailed = true
                        }
                    },
                ),
            )
        }
    }

    val firstCardFocus = remember { FocusRequester() }
    val closeFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        repeat(4) {
            withFrameNanos { }
            val target = if (cards.isNotEmpty()) firstCardFocus else closeFocus
            if (target.requestFocus()) return@LaunchedEffect
        }
    }

    TvDialog(
        visible = true,
        onDismissRequest = { onDismiss(true) },
        title = "扩展应用",
        icon = TvIcons.Blocks,
        width = 500.dp,
        modifier = Modifier.testTag("home-extension-dock"),
        content = {
            if (cards.isEmpty()) {
                Text(
                    text = "暂无已启用的主页扩展。",
                    color = TvColors.TextSecondary,
                    style = TvType.body,
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 280.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(TvSpacing.sm),
                ) {
                    cards.forEachIndexed { index, card ->
                        key(card.id) {
                            val cardFocus = if (index == 0) firstCardFocus else remember { FocusRequester() }
                            val pinFocus = remember { FocusRequester() }
                            val pinned = card.pinned
                            val onTogglePin = card.onTogglePin
                            val hasPinToggle = pinned != null && onTogglePin != null
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
                            ) {
                                ExtensionDockCard(
                                    card = card,
                                    modifier = Modifier
                                        .weight(1f)
                                        .focusRequester(cardFocus)
                                        .focusProperties {
                                            left = FocusRequester.Cancel
                                            if (hasPinToggle) right = pinFocus
                                        },
                                )
                                if (hasPinToggle) {
                                    TvActionButton(
                                        icon = TvIcons.Pin,
                                        label = if (pinned) "已固定" else "固定顶栏",
                                        contentDescription = if (pinned) "取消固定${card.title}到顶栏" else "固定${card.title}到顶栏",
                                        tone = if (pinned) TvActionTone.Primary else TvActionTone.Neutral,
                                        selected = pinned,
                                        labelMode = TvLabelMode.Always,
                                        onClick = onTogglePin,
                                        modifier = Modifier
                                            .focusRequester(pinFocus)
                                            .focusProperties {
                                                left = cardFocus
                                                right = FocusRequester.Cancel
                                            },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (launchFailed) {
                Text(
                    text = "无法打开扩展，请在「设置 → 插件」中检查安装状态。",
                    color = TvColors.Error,
                    style = TvType.caption,
                    modifier = Modifier.padding(top = TvSpacing.sm),
                )
            }
        },
        actions = {
            if (onOpenPluginSettings != null) {
                TvActionButton(
                    icon = TvIcons.Settings,
                    label = "插件管理",
                    labelMode = TvLabelMode.Always,
                    onClick = {
                        onDismiss(false)
                        onOpenPluginSettings()
                    },
                )
            }
            TvActionButton(
                icon = null,
                label = "关闭",
                labelMode = TvLabelMode.Always,
                onClick = { onDismiss(true) },
                modifier = Modifier.focusRequester(closeFocus),
            )
        },
    )
}

@Composable
private fun ExtensionDockCard(
    card: HomeExtensionCardItem,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val motionEnabled = LocalTvMotionEnabled.current
    val iconBg by animateColorAsState(
        targetValue = when {
            focused -> TvColors.OnFocus.copy(alpha = 0.12f)
            card.accent -> TvColors.AccentSoft
            else -> TvColors.GlassSelected
        },
        animationSpec = TvMotion.colorSpec(motionEnabled),
        label = "ext-card-icon-bg",
    )
    val iconTint by animateColorAsState(
        targetValue = when {
            focused -> TvColors.OnFocus
            card.accent -> TvColors.Accent
            else -> TvColors.TextPrimary
        },
        animationSpec = TvMotion.colorSpec(motionEnabled),
        label = "ext-card-icon-tint",
    )

    Row(
        modifier = modifier
            .height(76.dp)
            .tvLuminousFocus(
                shape = TvControlShape,
                focused = focused,
                style = TvFocusStyle.LuminousPill,
                idleTint = TvColors.GlassItem,
                scaleOnFocus = 1.02f,
            )
            .clip(TvControlShape)
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .tvClickable(role = Role.Button, onClick = card.onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = "${card.title}，${card.subtitle}"
            }
            .padding(horizontal = TvSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(TvThumbShape)
                .background(iconBg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = card.icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(TvSizes.iconLarge),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = card.title,
                color = if (focused) TvColors.OnFocus else TvColors.TextPrimary,
                style = TvType.rowTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = card.subtitle,
                color = if (focused) TvColors.OnFocusMuted else TvColors.TextSecondary,
                style = TvType.caption,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 目录工具集群（位于第二行路径栏右侧，32dp 紧凑尺寸）：
 * `[搜索] [排序] [切换视图] [刷新] ([剪切板 N]) ([···])`。
 * 搜索栏展开时仅向左挤占面包屑弹性留白，右侧按钮全程定宽不移位。
 */
@Composable
internal fun BrowserDirectoryActionCluster(
    tools: BrowserDirectoryToolsState,
    plan: DirectoryToolbarLayoutPlan,
    navigation: MainFocusNavigation,
    leftOfCluster: FocusRequester,
) {
    var showOverflow by remember { mutableStateOf(false) }
    var restoreMoreFocus by remember { mutableStateOf(false) }
    var overflowSortOpen by remember { mutableStateOf(false) }
    val firstOverflowFocus = remember { FocusRequester() }
    val selectedOverflowSortFocus = remember { FocusRequester() }
    var wasClipboardFocused by remember { mutableStateOf(false) }
    var pendingClipboardFocusRestore by remember { mutableStateOf(false) }
    var previousClipboardVisible by remember { mutableStateOf(false) }

    val clipboardVisible = DirectoryActionId.Clipboard in plan.visibleActions &&
        tools.onClipboard != null &&
        tools.clipboardCount > 0

    if (previousClipboardVisible && !clipboardVisible) {
        if (wasClipboardFocused || (navigation.pathBarFocused && navigation.lastPathBarTarget == navigation.clipboard)) {
            pendingClipboardFocusRestore = true
        }
        wasClipboardFocused = false
    }
    previousClipboardVisible = clipboardVisible

    LaunchedEffect(pendingClipboardFocusRestore) {
        if (!pendingClipboardFocusRestore) return@LaunchedEffect
        pendingClipboardFocusRestore = false
        val target = if (DirectoryActionId.Refresh in plan.visibleActions) navigation.refresh else navigation.path
        if (!target.requestFocus()) {
            withFrameNanos { }
            if (!target.requestFocus()) navigation.path.requestFocus()
        }
    }
    LaunchedEffect(showOverflow, restoreMoreFocus) {
        when {
            showOverflow -> {
                repeat(4) {
                    withFrameNanos { }
                    if (firstOverflowFocus.requestFocus()) return@LaunchedEffect
                }
            }
            restoreMoreFocus -> {
                runCatching { navigation.pathMore.requestFocus() }
                restoreMoreFocus = false
            }
        }
    }
    LaunchedEffect(overflowSortOpen) {
        if (!overflowSortOpen) return@LaunchedEffect
        repeat(5) {
            withFrameNanos { }
            if (selectedOverflowSortFocus.requestFocus()) return@LaunchedEffect
        }
    }

    fun requesterFor(id: DirectoryActionId): FocusRequester = when (id) {
        DirectoryActionId.Sort -> navigation.sort
        DirectoryActionId.View -> navigation.view
        DirectoryActionId.Refresh -> navigation.refresh
        DirectoryActionId.Clipboard -> navigation.clipboard
    }

    val orderedRequesters = buildList {
        add(navigation.search)
        plan.visibleActions.forEach { action ->
            if (action != DirectoryActionId.Clipboard || clipboardVisible) {
                add(requesterFor(action))
            }
        }
        if (plan.overflowActions.isNotEmpty()) add(navigation.pathMore)
    }

    fun leftOf(target: FocusRequester): FocusRequester {
        val idx = orderedRequesters.indexOf(target)
        return if (idx > 0) orderedRequesters[idx - 1] else leftOfCluster
    }

    fun rightOf(target: FocusRequester): FocusRequester {
        val idx = orderedRequesters.indexOf(target)
        return if (idx in 0 until orderedRequesters.lastIndex) orderedRequesters[idx + 1] else FocusRequester.Cancel
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
    ) {
        DirectorySearchField(
            query = tools.searchQuery,
            expandedWidth = plan.searchExpandedWidthDp.dp,
            navigation = navigation,
            leftFocus = leftOfCluster,
            rightFocus = rightOf(navigation.search),
            onQueryChange = tools.onSearchQueryChange,
        )

        plan.visibleActions.forEach { action ->
            val requester = requesterFor(action)
            when (action) {
                DirectoryActionId.Sort -> DirectorySortMenuButton(
                    sort = tools.sort,
                    navigation = navigation,
                    leftFocus = leftOf(navigation.sort),
                    rightFocus = rightOf(navigation.sort),
                    onSortChange = tools.onSortChange,
                )
                DirectoryActionId.View -> {
                    val viewLabel = if (tools.viewMode == BrowserViewMode.Grid) "切换为列表视图" else "切换为网格视图"
                    val viewIcon = if (tools.viewMode == BrowserViewMode.Grid) TvIcons.List else TvIcons.Grid
                    TvActionButton(
                        icon = viewIcon,
                        label = viewLabel,
                        labelMode = TvLabelMode.Never,
                        compact = true,
                        onClick = {
                            tools.onToggleView()
                            navigation.view.requestFocus()
                        },
                        modifier = Modifier
                            .focusRequester(navigation.view)
                            .focusProperties {
                                up = navigation.topBarTarget
                                down = navigation.contentTarget
                                left = leftOf(navigation.view)
                                right = rightOf(navigation.view)
                            }
                            .onFocusChanged { if (it.isFocused) navigation.focusPathBar(navigation.view) },
                    )
                }
                DirectoryActionId.Refresh -> TvActionButton(
                    icon = TvIcons.RefreshCw,
                    label = "刷新",
                    labelMode = TvLabelMode.Never,
                    compact = true,
                    onClick = {
                        tools.onRefresh()
                        navigation.refresh.requestFocus()
                    },
                    modifier = Modifier
                        .focusRequester(navigation.refresh)
                        .focusProperties {
                            up = navigation.topBarTarget
                            down = navigation.contentTarget
                            left = leftOf(navigation.refresh)
                            right = rightOf(navigation.refresh)
                        }
                        .onFocusChanged { if (it.isFocused) navigation.focusPathBar(navigation.refresh) },
                )
                DirectoryActionId.Clipboard -> if (clipboardVisible) {
                    TvActionButton(
                        icon = TvIcons.Clipboard,
                        label = "${tools.clipboardCount}",
                        contentDescription = "剪切板，${tools.clipboardCount} 项",
                        tone = TvActionTone.Primary,
                        labelMode = TvLabelMode.Always,
                        compact = true,
                        onClick = tools.onClipboard,
                        modifier = Modifier
                            .focusRequester(navigation.clipboard)
                            .focusProperties {
                                up = navigation.topBarTarget
                                down = navigation.contentTarget
                                left = leftOf(navigation.clipboard)
                                right = rightOf(navigation.clipboard)
                            }
                            .onFocusChanged { state ->
                                wasClipboardFocused = state.isFocused
                                if (state.isFocused) navigation.focusPathBar(navigation.clipboard)
                            },
                    )
                }
            }
        }

        if (plan.overflowActions.isNotEmpty()) {
            TvActionButton(
                icon = TvIcons.MoreHorizontal,
                label = "更多目录操作",
                labelMode = TvLabelMode.Never,
                contentDescription = "更多目录操作",
                compact = true,
                onClick = { showOverflow = true },
                modifier = Modifier
                    .focusRequester(navigation.pathMore)
                    .focusProperties {
                        up = navigation.topBarTarget
                        down = navigation.contentTarget
                        left = leftOf(navigation.pathMore)
                        right = FocusRequester.Cancel
                    }
                    .onFocusChanged { if (it.isFocused) navigation.focusPathBar(navigation.pathMore) },
            )
        }
    }

    if (showOverflow && plan.overflowActions.isNotEmpty()) {
        TvMenu(
            expanded = true,
            onDismissRequest = {
                showOverflow = false
                restoreMoreFocus = true
            },
        ) {
            plan.overflowActions.forEachIndexed { index, action ->
                val itemFocus = firstOverflowFocus.takeIf { index == 0 }
                when (action) {
                    DirectoryActionId.Sort -> TvMenuItem(
                        icon = TvIcons.ArrowUpDown,
                        label = "排序：${tools.sort.fieldLabel()} ${tools.sort.directionArrow()}",
                        focusRequester = itemFocus,
                        onClick = {
                            showOverflow = false
                            overflowSortOpen = true
                        },
                    )
                    DirectoryActionId.View -> TvMenuItem(
                        icon = if (tools.viewMode == BrowserViewMode.Grid) TvIcons.List else TvIcons.Grid,
                        label = if (tools.viewMode == BrowserViewMode.Grid) "切换为列表视图" else "切换为网格视图",
                        focusRequester = itemFocus,
                        onClick = {
                            showOverflow = false
                            tools.onToggleView()
                            restoreMoreFocus = true
                        },
                    )
                    DirectoryActionId.Refresh -> TvMenuItem(
                        icon = TvIcons.RefreshCw,
                        label = "刷新",
                        focusRequester = itemFocus,
                        onClick = {
                            showOverflow = false
                            tools.onRefresh()
                            restoreMoreFocus = true
                        },
                    )
                    DirectoryActionId.Clipboard -> if (tools.onClipboard != null && tools.clipboardCount > 0) {
                        TvMenuItem(
                            icon = TvIcons.Clipboard,
                            label = "剪切板 (${tools.clipboardCount})",
                            focusRequester = itemFocus,
                            onClick = {
                                showOverflow = false
                                tools.onClipboard.invoke()
                            },
                        )
                    }
                }
            }
        }
    }

    if (overflowSortOpen) {
        TvMenu(
            expanded = true,
            onDismissRequest = {
                overflowSortOpen = false
                restoreMoreFocus = true
            },
        ) {
            sortOptions.forEach { option ->
                TvMenuItem(
                    icon = option.fieldIcon(),
                    label = option.fieldLabel(),
                    selected = option == tools.sort,
                    trailing = option.directionArrow(),
                    onClick = {
                        tools.onSortChange(option)
                        overflowSortOpen = false
                        restoreMoreFocus = true
                    },
                    focusRequester = selectedOverflowSortFocus.takeIf { option == tools.sort },
                )
            }
        }
    }
}

@Composable
private fun DirectorySortMenuButton(
    sort: BrowserSort,
    navigation: MainFocusNavigation,
    leftFocus: FocusRequester,
    rightFocus: FocusRequester,
    onSortChange: (BrowserSort) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var restoreFocus by remember { mutableStateOf(false) }
    val selectedOptionFocus = remember { FocusRequester() }
    LaunchedEffect(expanded, restoreFocus) {
        if (!expanded && restoreFocus) {
            navigation.sort.requestFocus()
            restoreFocus = false
        }
    }
    LaunchedEffect(expanded) {
        if (!expanded) return@LaunchedEffect
        repeat(5) {
            withFrameNanos {}
            if (selectedOptionFocus.requestFocus()) return@LaunchedEffect
        }
    }
    TvActionButton(
        icon = TvIcons.ArrowUpDown,
        label = "排序：${sort.fieldLabel()} ${sort.directionArrow()}",
        onClick = { expanded = true },
        labelMode = TvLabelMode.Never,
        compact = true,
        contentDescription = "排序",
        modifier = Modifier
            .focusRequester(navigation.sort)
            .focusProperties {
                up = navigation.topBarTarget
                down = navigation.contentTarget
                left = leftFocus
                right = rightFocus
            }
            .onFocusChanged { if (it.isFocused) navigation.focusPathBar(navigation.sort) },
    )
    TvMenu(
        expanded = expanded,
        onDismissRequest = {
            expanded = false
            restoreFocus = true
        },
    ) {
        sortOptions.forEach { option ->
            TvMenuItem(
                icon = option.fieldIcon(),
                label = option.fieldLabel(),
                selected = option == sort,
                trailing = option.directionArrow(),
                onClick = {
                    onSortChange(option)
                    expanded = false
                    restoreFocus = true
                },
                focusRequester = selectedOptionFocus.takeIf { option == sort },
            )
        }
    }
}

@Composable
private fun DirectorySearchField(
    query: String,
    expandedWidth: Dp,
    navigation: MainFocusNavigation,
    leftFocus: FocusRequester,
    rightFocus: FocusRequester,
    onQueryChange: (String) -> Unit,
) {
    val editor = rememberTvTextEditor(query, onQueryChange)
    val focused = editor.focused
    val motionEnabled = LocalTvMotionEnabled.current
    val queryValue = editor.field
    val keyboard = LocalSoftwareKeyboardController.current
    val expanded = focused || query.isNotEmpty()
    val width by animateDpAsState(
        targetValue = if (expanded) expandedWidth else TvSizes.pathBar,
        animationSpec = when {
            !motionEnabled -> tween(durationMillis = 0)
            expanded -> TvMotion.expand()
            else -> TvMotion.collapse()
        },
        label = "directory-search-width",
    )

    BackHandler(enabled = query.isNotEmpty()) {
        queryValue.setTextAndPlaceCursorAtEnd("")
        navigation.path.requestFocus()
    }

    val iconStart by animateDpAsState(
        targetValue = if (expanded) 3.dp else 0.dp,
        animationSpec = TvMotion.colorSpec(motionEnabled),
        label = "directory-search-icon-start",
    )

    Box(
        Modifier
            .width(width)
            .height(TvSizes.pathBar)
            .tvLuminousFocus(
                shape = TvPillShape,
                focused = focused,
                style = TvFocusStyle.OpticalFrame,
                idleTint = TvColors.GlassPill,
                idleRimColor = TvColors.OutlineVariant,
                idleRimWidth = 0.75.dp,
                scaleOnFocus = 1.02f,
                focusFrameWidth = 1.5.dp,
            )
            .clip(TvPillShape)
            .pointerInput(navigation) {
                detectTapGestures {
                    navigation.search.requestFocus()
                    editor.requestKeyboard(keyboard)
                }
            }
            .padding(horizontal = 7.dp),
    ) {
        BasicTextField(
            state = queryValue,
            keyboardOptions = KeyboardOptions(showKeyboardOnFocus = editor.keyboardRequested, imeAction = ImeAction.Search),
            onKeyboardAction = {
                keyboard?.hide()
                navigation.contentOrPathTarget.requestFocus()
            },
            modifier = Modifier
                .fillMaxSize()
                .padding(start = if (expanded) 27.dp else 0.dp)
                .focusRequester(navigation.search)
                .focusProperties {
                    up = navigation.topBarTarget
                    down = navigation.contentOrPathTarget
                    left = leftFocus
                    right = rightFocus
                }
                .onFocusChanged {
                    editor.onFocusChanged(it.isFocused)
                    if (it.isFocused) navigation.focusPathBar(navigation.search)
                }
                .onPreviewKeyEvent { event ->
                    if (editor.handleConfirm(event, keyboard)) return@onPreviewKeyEvent true
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.DirectionLeft ->
                            if (queryValue.selection.min <= 0) {
                                leftFocus.requestFocus()
                                true
                            } else {
                                false
                            }
                        Key.DirectionRight ->
                            if (queryValue.selection.max >= queryValue.text.length) {
                                rightFocus.requestFocus()
                                true
                            } else {
                                false
                            }
                        Key.DirectionUp -> {
                            navigation.topBarTarget.requestFocus()
                            true
                        }
                        Key.DirectionDown -> {
                            navigation.contentOrPathTarget.requestFocus()
                            true
                        }
                        else -> false
                    }
                }
                .semantics { contentDescription = "搜索当前目录" },
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = TvType.label.copy(color = TvColors.TextPrimary),
            cursorBrush = SolidColor(TvColors.Accent),
            decorator = { innerTextField ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isBlank() && expanded) {
                        Text(
                            text = "搜索当前目录",
                            color = TvColors.TextMuted,
                            style = TvType.label,
                            maxLines = 1,
                        )
                    }
                    innerTextField()
                }
            },
        )
        Icon(
            imageVector = TvIcons.Search,
            contentDescription = null,
            tint = if (focused) TvColors.FocusRing else TvColors.TextSecondary,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = iconStart)
                .size(TvSizes.icon),
        )
    }
}

@Composable
private fun NetworkHub(
    connections: List<SmbConnectionInfo>,
    navigation: MainFocusNavigation,
    onOpenSmb: (String) -> Unit,
    onConnections: () -> Unit,
) {
    var focusedConnectionId by remember { mutableStateOf(connections.firstOrNull()?.id) }
    val entryConnectionId = focusedConnectionId?.takeIf { id -> connections.any { it.id == id } }
        ?: connections.firstOrNull()?.id
    LaunchedEffect(Unit) {
        if (!navigation.preservingFocus) return@LaunchedEffect
        withFrameNanos { }
        if (navigation.preservingFocus) navigation.content.requestFocus()
    }
    if (connections.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                Modifier
                    .tvLiquidGlass(TvPanelShape, tint = TvColors.GlassPanel, elevationShadow = true)
                    .padding(horizontal = TvSpacing.xxxl, vertical = TvSpacing.xxl),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(TvSpacing.lg),
            ) {
                Text("尚未配置 SMB / NAS", color = TvColors.TextPrimary, style = TvType.sectionTitle)
                Text("添加连接后即可浏览网络媒体库。", color = TvColors.TextSecondary, style = TvType.body)
                TvActionButton(
                    icon = TvIcons.Plus,
                    label = "去配置",
                    onClick = onConnections,
                    labelMode = TvLabelMode.Always,
                    tone = TvActionTone.Primary,
                    modifier = Modifier
                        .focusRequester(navigation.content)
                        .focusProperties {
                            up = navigation.selectedSource
                            down = FocusRequester.Cancel
                            left = FocusRequester.Cancel
                            right = FocusRequester.Cancel
                        }
                        .onFocusChanged { if (it.isFocused) navigation.focusContent() },
                )
            }
        }
    } else {
        Column(
            modifier = Modifier.fillMaxSize().padding(top = TvSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(TvSpacing.md),
        ) {
            Text(
                text = "网络位置",
                color = TvColors.TextSecondary,
                style = TvType.sectionTitle,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .focusRestorer(fallback = navigation.content)
                    .focusGroup(),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(TvSpacing.sm),
            ) {
                itemsIndexed(connections, key = { _, conn -> conn.id }) { index, connection ->
                    val entryModifier = if (connection.id == entryConnectionId) Modifier.focusRequester(navigation.content) else Modifier
                    ConnectionRow(
                        connection = connection,
                        focusModifier = Modifier
                            .fillMaxWidth()
                            .focusProperties {
                                if (index == 0) up = navigation.selectedSource
                                if (index == connections.lastIndex) down = FocusRequester.Cancel
                                left = FocusRequester.Cancel
                                right = FocusRequester.Cancel
                            }
                            .then(entryModifier),
                        onFocused = {
                            focusedConnectionId = connection.id
                            navigation.focusContent()
                        },
                        onClick = { onOpenSmb(connection.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ConnectionRow(
    connection: SmbConnectionInfo,
    focusModifier: Modifier,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val motionEnabled = LocalTvMotionEnabled.current
    val name = connection.name
    val target = connection.displayTarget()
    val iconColor by animateColorAsState(
        targetValue = if (focused) TvColors.OnFocus else TvColors.Accent,
        animationSpec = TvMotion.colorSpec(motionEnabled),
        label = "hub-conn-icon",
    )
    Row(
        modifier = focusModifier
            .height(ConnectionRowHeight)
            .tvLuminousFocus(
                shape = TvControlShape,
                focused = focused,
                style = TvFocusStyle.LuminousPill,
                idleTint = TvColors.GlassItem,
                scaleOnFocus = 1.01f,
            )
            .clip(TvControlShape)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .focusable()
            .tvClickable(onClick = onClick)
            .semantics { contentDescription = "$name $target" }
            .padding(horizontal = TvSpacing.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
    ) {
        Icon(
            imageVector = TvIcons.Server,
            contentDescription = null,
            tint = iconColor,
            modifier = Modifier.size(TvSizes.iconLarge),
        )
        Column(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = name,
                color = if (focused) TvColors.OnFocus else TvColors.TextPrimary,
                style = TvType.rowTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = target,
                color = if (focused) TvColors.OnFocusMuted else TvColors.TextSecondary,
                style = TvType.meta,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val sortOptions = BrowserSortField.entries.flatMap { field ->
    SortDirection.entries.map { direction -> BrowserSort(field, direction) }
}

private fun BrowserSort.fieldLabel(): String = when (field) {
    BrowserSortField.Name -> "文件名"
    BrowserSortField.Size -> "文件大小"
    BrowserSortField.ModifiedTime -> "最后修改时间"
}

private fun BrowserSort.directionArrow(): String = if (direction == SortDirection.Ascending) "↑" else "↓"

private fun BrowserSort.fieldIcon(): ImageVector = when (field) {
    BrowserSortField.Name -> TvIcons.FileText
    BrowserSortField.Size -> TvIcons.Database
    BrowserSortField.ModifiedTime -> TvIcons.Timer
}
