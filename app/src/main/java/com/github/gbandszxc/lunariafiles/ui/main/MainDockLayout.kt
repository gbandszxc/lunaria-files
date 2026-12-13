package com.github.gbandszxc.lunariafiles.ui.main

import com.github.gbandszxc.lunariafiles.plugins.PluginActions
import com.github.gbandszxc.lunariafiles.plugins.PluginSurface
import com.github.gbandszxc.lunariafiles.plugins.externalEnabledPlugins

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.gbandszxc.lunariafiles.data.SmbConnectionInfo
import com.github.gbandszxc.lunariafiles.data.displayTarget
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutAction
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.rememberTvTextEditor
import com.github.gbandszxc.lunariafiles.ui.components.TvActionTone
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvMenu
import com.github.gbandszxc.lunariafiles.ui.components.TvMenuItem
import com.github.gbandszxc.lunariafiles.ui.components.TvSegmentedOption
import com.github.gbandszxc.lunariafiles.ui.components.TvSegmentedPill
import com.github.gbandszxc.lunariafiles.ui.components.onShortcutKey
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
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvBackdrop
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass
import com.github.gbandszxc.lunariafiles.ui.theme.tvLuminousFocus
import com.github.gbandszxc.lunariafiles.viewmodel.BrowserSort
import com.github.gbandszxc.lunariafiles.viewmodel.BrowserSortField
import com.github.gbandszxc.lunariafiles.viewmodel.BrowserViewMode
import com.github.gbandszxc.lunariafiles.viewmodel.SortDirection

private val ConnectionRowHeight = 52.dp
private val SearchExpandedWidth = 220.dp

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
    val settings = FocusRequester()
    val back = FocusRequester()
    val path = FocusRequester()
    val content = FocusRequester()
    val contentTransition = FocusRequester()

    var networkSelected by mutableStateOf(false)
    var recycleSelected by mutableStateOf(false)
    var canNavigateUp by mutableStateOf(false)
    var contentAvailable by mutableStateOf(false)
    private var transitionRegion by mutableStateOf<MainFocusRegion?>(null)
    private var lastRegion by mutableStateOf<MainFocusRegion?>(null)
    private var lastTopBar by mutableStateOf(localSource)

    val topBarFocused: Boolean
        get() = lastRegion == MainFocusRegion.TopBar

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
        get() = lastTopBar

    val contentTarget: FocusRequester
        get() = if (contentAvailable) content else FocusRequester.Cancel

    val contentOrPathTarget: FocusRequester
        get() = if (contentAvailable) content else path

    fun focusTopBar(target: FocusRequester) {
        lastRegion = MainFocusRegion.TopBar
        lastTopBar = target
    }

    fun focusPathBar() {
        lastRegion = MainFocusRegion.PathBar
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
 * - 顶层单行排布：左侧分段液态玻璃胶囊 `[本机 | 网络]`，右侧紧凑工具与全局入口；
 * - 主舞台承载浏览页（含无框面包屑路径条与全宽内容区）或网络中心。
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
    currentPath: String = "",
    content: @Composable (MainFocusNavigation) -> Unit,
) {
    val navigation = remember { MainFocusNavigation() }
    var showQuickActions by remember { mutableStateOf(false) }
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
            currentPath = currentPath,
            networkSelected = networkSelected,
            showNetworkHub = showNetworkHub,
            browserViewMode = browserViewMode,
            browserSort = browserSort,
            browserSearchQuery = browserSearchQuery,
            navigation = navigation,
            onLocal = onLocal,
            onNetwork = onNetwork,
            onToggleView = onToggleView,
            onRefresh = onRefresh,
            onSortChange = onSortChange,
            onSearchQueryChange = onSearchQueryChange,
            onConnections = onConnections,
            onMusic = onMusic,
            onHistory = onHistory,
            onSettings = onSettings,
            recycleSelected = recycleSelected,
            onRecycle = onRecycle,
            clipboardCount = clipboardCount,
            onClipboard = onClipboard,
            onOpenWebBrowser = onOpenWebBrowser,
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
            if (onOpenWebBrowser != null) {
                TvMenuItem(
                    icon = TvIcons.Globe,
                    label = "网页浏览器",
                    onClick = {
                        showQuickActions = false
                        onOpenWebBrowser()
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
    currentPath: String,
    networkSelected: Boolean,
    showNetworkHub: Boolean,
    browserViewMode: BrowserViewMode?,
    browserSort: BrowserSort,
    browserSearchQuery: String,
    navigation: MainFocusNavigation,
    onLocal: () -> Unit,
    onNetwork: () -> Unit,
    onToggleView: () -> Unit,
    onRefresh: () -> Unit,
    onSortChange: (BrowserSort) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onConnections: () -> Unit,
    onMusic: () -> Unit,
    onHistory: () -> Unit,
    onSettings: () -> Unit,
    recycleSelected: Boolean,
    onRecycle: (() -> Unit)?,
    clipboardCount: Int,
    onClipboard: (() -> Unit)?,
    onOpenWebBrowser: (() -> Unit)?,
) {
    val browserMode = !showNetworkHub && browserViewMode != null
    val plugins = externalEnabledPlugins(PluginSurface.Home)
    val pluginFocus = remember { FocusRequester() }
    val downToPathOrContent = when {
        browserMode -> navigation.path
        recycleSelected -> navigation.back
        else -> navigation.contentTarget
    }
    val afterSources = when {
        browserMode -> navigation.view
        onClipboard != null -> navigation.clipboard
        else -> navigation.connections
    }
    val lastSource = if (onRecycle != null) navigation.recycleSource else navigation.networkSource
    val afterSearch = if (onClipboard != null) navigation.clipboard else navigation.connections

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(TvSizes.toolbar)
            .focusGroup(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
    ) {
        TvSegmentedPill(
            modifier = Modifier.testTag("source-bar"),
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
                            right = navigation.networkSource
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
                            right = if (onRecycle != null) navigation.recycleSource else afterSources
                        }
                        .onFocusChanged { if (it.isFocused) navigation.focusTopBar(navigation.networkSource) },
                ),
                )
                if (onRecycle != null) add(TvSegmentedOption(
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
                            right = afterSources
                        }
                        .onFocusChanged { if (it.isFocused) navigation.focusTopBar(navigation.recycleSource) },
                ))
            },
        )

        Spacer(Modifier.weight(1f))

        if (browserMode) {
            val viewLabel = if (browserViewMode == BrowserViewMode.Grid) "切换为列表视图" else "切换为网格视图"
            val viewIcon = if (browserViewMode == BrowserViewMode.Grid) TvIcons.List else TvIcons.Grid
            TvActionButton(
                icon = viewIcon,
                label = viewLabel,
                labelMode = TvLabelMode.Never,
                onClick = {
                    onToggleView()
                    navigation.view.requestFocus()
                },
                modifier = Modifier
                    .focusRequester(navigation.view)
                    .focusProperties {
                        up = FocusRequester.Cancel
                        down = navigation.path
                        left = lastSource
                        right = navigation.refresh
                    }
                    .onFocusChanged { if (it.isFocused) navigation.focusTopBar(navigation.view) },
            )
            TvActionButton(
                icon = TvIcons.RefreshCw,
                label = "刷新",
                labelMode = TvLabelMode.Never,
                onClick = {
                    onRefresh()
                    navigation.refresh.requestFocus()
                },
                modifier = Modifier
                    .focusRequester(navigation.refresh)
                    .focusProperties {
                        up = FocusRequester.Cancel
                        down = navigation.path
                        left = navigation.view
                        right = navigation.sort
                    }
                    .onFocusChanged { if (it.isFocused) navigation.focusTopBar(navigation.refresh) },
            )
            TopSortMenuButton(
                sort = browserSort,
                navigation = navigation,
                onSortChange = onSortChange,
            )
            TopSearchField(
                query = browserSearchQuery,
                navigation = navigation,
                rightFocus = afterSearch,
                onQueryChange = onSearchQueryChange,
            )
            Box(
                Modifier
                    .width(1.dp)
                    .height(18.dp)
                    .background(TvColors.Divider),
            )
        }

        if (onClipboard != null) {
            TvActionButton(
                icon = TvIcons.Clipboard,
                label = "剪切板",
                contentDescription = if (clipboardCount == 0) "剪切板为空" else "剪切板，$clipboardCount 项",
                enabled = clipboardCount > 0,
                labelMode = TvLabelMode.Never,
                onClick = onClipboard,
                modifier = Modifier
                    .focusRequester(navigation.clipboard)
                    .focusProperties {
                        up = FocusRequester.Cancel
                        down = downToPathOrContent
                        left = if (browserMode) navigation.search else lastSource
                        right = navigation.connections
                    }
                    .onFocusChanged { if (it.isFocused) navigation.focusTopBar(navigation.clipboard) },
            )
        }

        TvActionButton(
            icon = TvIcons.Server,
            label = "连接管理",
            labelMode = TvLabelMode.OnFocus,
            onClick = onConnections,
            modifier = Modifier
                .focusRequester(navigation.connections)
                .focusProperties {
                    up = FocusRequester.Cancel
                    down = downToPathOrContent
                    left = if (onClipboard != null) navigation.clipboard else if (browserMode) navigation.search else lastSource
                    right = navigation.music
                }
                .onFocusChanged { if (it.isFocused) navigation.focusTopBar(navigation.connections) },
        )
        TvActionButton(
            icon = TvIcons.AudioLibrary,
            label = "音乐",
            onClick = onMusic,
            modifier = Modifier
                .focusRequester(navigation.music)
                .focusProperties {
                    up = FocusRequester.Cancel
                    down = downToPathOrContent
                    left = navigation.connections
                    right = navigation.history
                }
                .onFocusChanged { if (it.isFocused) navigation.focusTopBar(navigation.music) },
        )
        TvActionButton(
            icon = TvIcons.History,
            label = "历史",
            onClick = onHistory,
            modifier = Modifier
                .focusRequester(navigation.history)
                .focusProperties {
                    up = FocusRequester.Cancel
                    down = downToPathOrContent
                    left = navigation.music
                    right = if (onOpenWebBrowser != null) navigation.browser else navigation.settings
                }
                .onFocusChanged { if (it.isFocused) navigation.focusTopBar(navigation.history) },
        )
        if (onOpenWebBrowser != null) {
            TvActionButton(
                icon = TvIcons.Globe,
                label = "浏览器",
                labelMode = TvLabelMode.OnFocus,
                onClick = onOpenWebBrowser,
                modifier = Modifier
                    .focusRequester(navigation.browser)
                    .focusProperties {
                        up = FocusRequester.Cancel
                        down = downToPathOrContent
                        left = navigation.history
                        right = navigation.settings
                    }
                    .onFocusChanged { if (it.isFocused) navigation.focusTopBar(navigation.browser) },
            )
        }
        TvActionButton(
            icon = TvIcons.Settings,
            label = "设置",
            onClick = onSettings,
            modifier = Modifier
                .focusRequester(navigation.settings)
                .focusProperties {
                    up = FocusRequester.Cancel
                    down = downToPathOrContent
                    left = if (onOpenWebBrowser != null) navigation.browser else navigation.history
                    right = if (plugins.isEmpty()) FocusRequester.Cancel else pluginFocus
                }
                .onFocusChanged { if (it.isFocused) navigation.focusTopBar(navigation.settings) },
        )
        PluginActions(plugins, PluginSurface.Home, path = currentPath,
            modifier = Modifier.focusRequester(pluginFocus).focusProperties {
                left = navigation.settings
                down = downToPathOrContent
            }.onFocusChanged { if (it.isFocused) navigation.focusTopBar(pluginFocus) })
    }
}

@Composable
private fun TopSortMenuButton(
    sort: BrowserSort,
    navigation: MainFocusNavigation,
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
        contentDescription = "排序",
        modifier = Modifier
            .focusRequester(navigation.sort)
            .focusProperties {
                up = FocusRequester.Cancel
                down = navigation.path
                left = navigation.refresh
                right = navigation.search
            }
            .onFocusChanged { if (it.isFocused) navigation.focusTopBar(navigation.sort) },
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
private fun TopSearchField(
    query: String,
    navigation: MainFocusNavigation,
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
        targetValue = if (expanded) SearchExpandedWidth else TvSizes.action,
        animationSpec = when {
            !motionEnabled -> tween(durationMillis = 0)
            expanded -> TvMotion.expand()
            else -> TvMotion.collapse()
        },
        label = "top-search-width",
    )

    BackHandler(enabled = query.isNotEmpty()) {
        queryValue.setTextAndPlaceCursorAtEnd("")
        navigation.path.requestFocus()
    }

    val iconStart by animateDpAsState(
        targetValue = if (expanded) 4.dp else 3.dp,
        animationSpec = TvMotion.colorSpec(motionEnabled),
        label = "top-search-icon-start",
    )

    Box(
        Modifier
            .width(width)
            .height(TvSizes.action)
            .tvLuminousFocus(
                shape = TvPillShape,
                focused = focused,
                style = TvFocusStyle.OpticalFrame,
                idleTint = TvColors.GlassPill,
                idleRimColor = TvColors.OutlineVariant,
                idleRimWidth = 0.75.dp,
                scaleOnFocus = 1.02f,
                focusFrameWidth = 1.75.dp,
            )
            .clip(TvPillShape)
            .pointerInput(navigation) {
                detectTapGestures {
                    navigation.search.requestFocus()
                    editor.requestKeyboard(keyboard)
                }
            }
            .padding(horizontal = TvSpacing.sm),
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
                .padding(start = if (expanded) 26.dp else 0.dp)
                .focusRequester(navigation.search)
                .focusProperties {
                    up = FocusRequester.Cancel
                    down = navigation.contentOrPathTarget
                    left = navigation.sort
                    right = rightFocus
                }
                .onFocusChanged {
                    editor.onFocusChanged(it.isFocused)
                    if (it.isFocused) navigation.focusTopBar(navigation.search)
                }
                .onPreviewKeyEvent { event ->
                    if (editor.handleConfirm(event, keyboard)) return@onPreviewKeyEvent true
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.DirectionLeft ->
                            if (queryValue.selection.min <= 0) {
                                navigation.sort.requestFocus()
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
                        Key.DirectionUp -> true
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
