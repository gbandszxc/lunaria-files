package com.github.gbandszxc.lunariafiles.ui.browser

import androidx.activity.compose.BackHandler
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.github.gbandszxc.lunariafiles.browser.isHtmlDocument
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.domain.supportsThumbnail
import com.github.gbandszxc.lunariafiles.domain.reader.canOpenAsText
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.data.isAndroidPackage
import com.github.gbandszxc.lunariafiles.data.isArchive
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutAction
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutBindings
import com.github.gbandszxc.lunariafiles.domain.FileInfoBuilder
import com.github.gbandszxc.lunariafiles.domain.Formatters
import com.github.gbandszxc.lunariafiles.shouldNavigateUp
import com.github.gbandszxc.lunariafiles.ui.components.FileInfoDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvChip
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvMetaRow
import com.github.gbandszxc.lunariafiles.ui.components.TvSkeleton
import com.github.gbandszxc.lunariafiles.ui.components.TvSpinner
import com.github.gbandszxc.lunariafiles.ui.components.onShortcutKey
import com.github.gbandszxc.lunariafiles.ui.components.tvClickable
import com.github.gbandszxc.lunariafiles.ui.main.BrowserDirectoryActionCluster
import com.github.gbandszxc.lunariafiles.ui.main.BrowserDirectoryToolsState
import com.github.gbandszxc.lunariafiles.ui.main.DirectoryActionId
import com.github.gbandszxc.lunariafiles.ui.main.LocalBrowserDirectoryTools
import com.github.gbandszxc.lunariafiles.ui.main.MainFocusNavigation
import com.github.gbandszxc.lunariafiles.ui.main.planDirectoryToolbarLayout
import com.github.gbandszxc.lunariafiles.ui.theme.LocalAppShortcuts
import com.github.gbandszxc.lunariafiles.ui.theme.LocalTvMotionEnabled
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvControlShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvFileKindColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvFocusStyle
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvInputShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvMotion
import com.github.gbandszxc.lunariafiles.ui.theme.TvPanelShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvPillShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvSizes
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvThumbShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.supportsNativeBackdropBlur
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass
import com.github.gbandszxc.lunariafiles.ui.theme.tvLuminousFocus
import com.github.gbandszxc.lunariafiles.viewmodel.BrowserPreviewMetadataState
import com.github.gbandszxc.lunariafiles.viewmodel.BrowserSort
import com.github.gbandszxc.lunariafiles.viewmodel.BrowserState
import com.github.gbandszxc.lunariafiles.viewmodel.BrowserViewMode
import com.github.gbandszxc.lunariafiles.viewmodel.FileManagement
import com.github.gbandszxc.lunariafiles.viewmodel.MainViewModel
import com.github.gbandszxc.lunariafiles.viewmodel.Screen
import com.github.gbandszxc.lunariafiles.viewmodel.filterAndSortBrowserItems
import java.io.File
import java.util.Locale

private const val NavigateUpFocusKey = "\u0000navigate-up"
private val GridCellMinWidth = 144.dp
private val ListThumbSize = 36.dp
private val StateIconSize = 34.dp
private val ThumbIconSize = 28.dp
private val CompactFocusedThumbBrush by lazy {
    Brush.verticalGradient(listOf(TvColors.OnFocus.copy(alpha = 0.08f), TvColors.OnFocus.copy(alpha = 0.12f)))
}
private val KindBackgroundBrushes: Map<FileKind, Brush> by lazy {
    FileKind.entries.associateWith { kind ->
        val (top, bottom) = when (kind) {
            FileKind.Directory -> TvFileKindColors.DirectoryGradient
            FileKind.Audio -> TvFileKindColors.AudioGradient
            FileKind.Video -> TvFileKindColors.VideoGradient
            FileKind.Text -> TvFileKindColors.TextGradient
            FileKind.Image -> TvFileKindColors.ImageGradient
            FileKind.Other -> TvFileKindColors.OtherGradient
        }
        Brush.linearGradient(listOf(top, bottom))
    }
}

@Composable
internal fun BrowserScreen(
    path: String,
    canNavigateUp: Boolean,
    navigation: MainFocusNavigation,
    state: BrowserState,
    thumbnails: Map<String, File>,
    viewMode: BrowserViewMode,
    sort: BrowserSort,
    searchQuery: String,
    searchItems: List<FileItem>?,
    searchLoading: Boolean,
    previewMetadata: BrowserPreviewMetadataState,
    focusAnchorPath: String?,
    onOpen: (FileItem) -> Unit,
    onNavigateUp: () -> Unit,
    onOpenPath: (String) -> Unit,
    onSortChange: (BrowserSort) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onPreviewMetadataRequest: (FileItem) -> Unit,
    onThumbnailVisible: (FileItem) -> Unit,
    onThumbnailHidden: (FileItem) -> Unit,
    management: FileManagement? = null,
    managementTarget: Screen.Browser? = null,
    recycleLocal: Boolean = true,
    onLocalAccess: (Boolean, () -> Unit) -> Unit = { _, action -> action() },
    onInstallPackage: ((FileItem) -> Unit)? = null,
    onCreateFolder: (() -> Unit)? = null,
    forceFocusContent: Boolean = false,
    browserPluginEnabled: Boolean = false,
    onOpenAsWebPage: ((FileItem) -> Unit)? = null,
    onOpenAsText: ((FileItem) -> Unit)? = null,
) {
    var contextMenuItem by remember { mutableStateOf<FileItem?>(null) }
    var fileInfoItem by remember { mutableStateOf<FileItem?>(null) }
    var selection by remember { mutableStateOf<Set<FileHandle>>(emptySet()) }
    var rangeStart by remember { mutableStateOf<FileHandle?>(null) }
    var confirmation by remember { mutableStateOf<FileConfirmation?>(null) }
    var compressItems by remember { mutableStateOf<List<FileItem>>(emptyList()) }
    var initialFocusConsumed by remember(path, focusAnchorPath) { mutableStateOf(false) }
    var isScrolledDown by remember(path, viewMode) { mutableStateOf(false) }
    var showBackToTop by remember(path, viewMode) { mutableStateOf(false) }
    var backToTopFocused by remember { mutableStateOf(false) }
    var scrollToTopToken by remember { mutableIntStateOf(0) }
    val backToTopFocus = remember { FocusRequester() }
    val lastFocusedItemRequester = remember { FocusRequester() }
    val motionEnabled = LocalTvMotionEnabled.current
    val searchableItems = searchItems ?: state.items
    val visibleItems = remember(searchableItems, searchQuery, sort) {
        filterAndSortBrowserItems(searchableItems, searchQuery, sort)
    }
    val selectableItems = remember(visibleItems, management) { visibleItems.filter { management?.canSelect(it) == true } }
    val defaultFocusedPath = remember(visibleItems, focusAnchorPath) {
        visibleItems.firstOrNull { it.handle.path == focusAnchorPath }?.handle?.path
            ?: visibleItems.firstOrNull()?.handle?.path
    }
    var focusedItem by remember(visibleItems, defaultFocusedPath) {
        mutableStateOf(visibleItems.firstOrNull { it.handle.path == defaultFocusedPath })
    }
    val focusedItemIndex = remember(visibleItems, focusedItem) {
        val target = focusedItem ?: return@remember null
        visibleItems.indexOfFirst {
            it.handle.sourceKey == target.handle.sourceKey && it.handle.path == target.handle.path
        }.takeIf { it >= 0 }
    }
    val preview = focusedItem ?: visibleItems.firstOrNull()
    val defaultContentKey = defaultFocusedPath ?: NavigateUpFocusKey.takeIf { canNavigateUp }
    val contentAvailable = !state.loading && state.error == null && defaultContentKey != null
    // 顶栏切换来源或路径栏返回上级时，等用户按向下键再进入内容区。
    val autoFocusOnEntry = remember(forceFocusContent) {
        forceFocusContent || (!navigation.topBarFocused && !navigation.pathBarFocused && !navigation.restoringPathBackFocus)
    }
    val shouldAutoFocusContent = contentAvailable && !initialFocusConsumed && autoFocusOnEntry && (forceFocusContent || (!navigation.topBarFocused && !navigation.pathBarFocused))
    val emptyDirectoryHint = when {
        canNavigateUp && onCreateFolder != null -> "按菜单键新建文件夹，或返回上一级 / 刷新目录。"
        canNavigateUp -> "返回上一级，或点击右上角刷新目录。"
        onCreateFolder != null -> "按菜单键新建文件夹，或点击右上角刷新目录。"
        else -> "点击右上角刷新以重新检查文件。"
    }
    val errorMessage = state.error
    val showingError = !state.loading && errorMessage != null

    LaunchedEffect(selectableItems) {
        val visible = selectableItems.mapTo(hashSetOf()) { it.handle }
        selection = selection.intersect(visible)
        if (rangeStart !in visible) rangeStart = null
    }

    fun toggleItem(item: FileItem) {
        val handle = item.handle
        selection = if (handle in selection) selection - handle else selection + handle
    }

    fun applyRange(item: FileItem) {
        val start = rangeStart ?: return
        selection = selection + selectedRange(selectableItems, start, item.handle).map { it.handle }
        rangeStart = null
    }

    fun installPackage(item: FileItem) {
        val install = onInstallPackage ?: return
        onLocalAccess(item.handle.sourceKind == SourceKind.Local) { install(item) }
    }

    fun openItem(item: FileItem) {
        if (management?.canSelect(item) == true) {
            when {
                rangeStart != null -> {
                    applyRange(item)
                    return
                }
                selection.isNotEmpty() -> {
                    toggleItem(item)
                    return
                }
                item.isArchive() -> {
                    contextMenuItem = item
                    return
                }
            }
        }
        if (onInstallPackage != null && item.isAndroidPackage()) {
            installPackage(item)
            return
        }
        if (item.kind == FileKind.Directory) navigation.preserveContentFocus()
        onOpen(item)
    }

    fun navigateUp() {
        navigation.preserveContentFocus()
        onNavigateUp()
    }

    fun triggerScrollToTop() {
        scrollToTopToken++
    }

    SideEffect {
        navigation.contentAvailable = contentAvailable
        navigation.canNavigateUp = canNavigateUp
    }
    val backNavigatesUp = shouldNavigateUp(path, navigation.contentFocused)
    BackHandler(
        enabled = (backNavigatesUp || (path.isBlank() && isScrolledDown && navigation.contentFocused)) &&
            contextMenuItem == null && fileInfoItem == null,
    ) {
        if (backNavigatesUp) navigateUp() else triggerScrollToTop()
    }
    BackHandler(enabled = selection.isNotEmpty() || rangeStart != null) {
        if (rangeStart != null) rangeStart = null else selection = emptySet()
    }
    LaunchedEffect(viewMode, preview?.handle?.sourceKey, preview?.handle?.path) {
        if (viewMode == BrowserViewMode.List) preview?.let(onPreviewMetadataRequest)
    }
    LaunchedEffect(fileInfoItem?.handle?.sourceKey, fileInfoItem?.handle?.path) {
        fileInfoItem?.let(onPreviewMetadataRequest)
    }
    LaunchedEffect(showingError) {
        if (!showingError && !navigation.restoringPathBackFocus) return@LaunchedEffect
        withFrameNanos { }
        if (showingError || navigation.restoringPathBackFocus) {
            val target = if (canNavigateUp) navigation.back else navigation.path
            target.requestFocus()
        }
    }

    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(TvSpacing.sm),
    ) {
        BrowserPathBar(
            path = path,
            canNavigateUp = canNavigateUp,
            itemCount = if (state.loading || state.error != null) null else visibleItems.size,
            selectedCount = selection.size,
            choosingRange = rangeStart != null,
            focusedItemIndex = focusedItemIndex,
            showPosition = isScrolledDown,
            searchLoading = searchLoading,
            navigation = navigation,
            onNavigateUp = {
                navigation.preservePathBackFocus()
                onNavigateUp()
            },
            onOpenPath = onOpenPath,
        )
        Row(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("browser-content"),
            horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
        ) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                when {
                    state.loading -> LoadingPanel()
                    errorMessage != null -> ErrorPanel(errorMessage)
                    viewMode == BrowserViewMode.List -> BrowserList(
                        visibleItems = visibleItems,
                        selection = selection,
                        directoryEmpty = state.items.isEmpty(),
                        searchLoading = searchLoading,
                        canNavigateUp = canNavigateUp,
                        navigation = navigation,
                        thumbnails = thumbnails,
                        shouldAutoFocusContent = shouldAutoFocusContent,
                        defaultContentKey = defaultContentKey,
                        emptyDirectoryHint = emptyDirectoryHint,
                        scrollToTopToken = scrollToTopToken,
                        lastFocusedItemRequester = lastFocusedItemRequester,
                        backToTopFocus = backToTopFocus,
                        onScrollStateChanged = { scrolled, canShowBackToTop ->
                            isScrolledDown = scrolled
                            showBackToTop = canShowBackToTop
                        },
                        onRequestScrollToTop = ::triggerScrollToTop,
                        onInitialFocus = {
                            initialFocusConsumed = true
                            navigation.releaseTransitionFocus()
                        },
                        onItemFocused = { focusedItem = it },
                        onOpen = ::openItem,
                        onNavigateUp = ::navigateUp,
                        onThumbnailVisible = onThumbnailVisible,
                        onThumbnailHidden = onThumbnailHidden,
                        onItemLongClick = { contextMenuItem = it },
                    )
                    else -> BrowserGrid(
                        visibleItems = visibleItems,
                        selection = selection,
                        directoryEmpty = state.items.isEmpty(),
                        searchLoading = searchLoading,
                        canNavigateUp = canNavigateUp,
                        navigation = navigation,
                        thumbnails = thumbnails,
                        shouldAutoFocusContent = shouldAutoFocusContent,
                        defaultContentKey = defaultContentKey,
                        emptyDirectoryHint = emptyDirectoryHint,
                        scrollToTopToken = scrollToTopToken,
                        lastFocusedItemRequester = lastFocusedItemRequester,
                        backToTopFocus = backToTopFocus,
                        onScrollStateChanged = { scrolled, canShowBackToTop ->
                            isScrolledDown = scrolled
                            showBackToTop = canShowBackToTop
                        },
                        onRequestScrollToTop = ::triggerScrollToTop,
                        onInitialFocus = {
                            initialFocusConsumed = true
                            navigation.releaseTransitionFocus()
                        },
                        onItemFocused = { focusedItem = it },
                        onOpen = ::openItem,
                        onNavigateUp = ::navigateUp,
                        onThumbnailVisible = onThumbnailVisible,
                        onThumbnailHidden = onThumbnailHidden,
                        onItemLongClick = { contextMenuItem = it },
                    )
                }

                androidx.compose.animation.AnimatedVisibility(
                    // 滚到顶部后仍保留持焦按钮，直到首项或用户选中的控件接过焦点。
                    visible = (showBackToTop || backToTopFocused) && !state.loading && errorMessage == null,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 14.dp, bottom = 14.dp),
                    enter = if (motionEnabled) {
                        fadeIn(TvMotion.panelSpring(true)) +
                            scaleIn(TvMotion.panelSpring(true), initialScale = 0.88f) +
                            slideInVertically(TvMotion.panelSpring<IntOffset>(true)) { it / 3 }
                    } else {
                        EnterTransition.None
                    },
                    exit = if (motionEnabled) {
                        fadeOut(TvMotion.collapse()) +
                            scaleOut(TvMotion.collapse(), targetScale = 0.88f) +
                            slideOutVertically(TvMotion.collapse()) { it / 3 }
                    } else {
                        ExitTransition.None
                    },
                ) {
                    TvActionButton(
                        icon = TvIcons.ArrowUpToLine,
                        label = "回到顶部",
                        onClick = ::triggerScrollToTop,
                        labelMode = TvLabelMode.OnFocus,
                        elevated = true,
                        modifier = Modifier
                            .testTag("back-to-top")
                            .focusRequester(backToTopFocus)
                            .focusProperties {
                                left = lastFocusedItemRequester
                                right = FocusRequester.Cancel
                                up = navigation.topBarTarget
                                down = FocusRequester.Cancel
                            }
                            .onPreviewKeyEvent { event ->
                                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                when (event.key) {
                                    Key.DirectionLeft -> {
                                        val restored = runCatching { lastFocusedItemRequester.requestFocus() }.getOrDefault(false)
                                        if (!restored) {
                                            runCatching { navigation.content.requestFocus() }
                                        }
                                        true
                                    }
                                    Key.DirectionUp -> {
                                        runCatching { navigation.topBarTarget.requestFocus() }
                                        true
                                    }
                                    else -> false
                                }
                            }
                            .onFocusChanged {
                                backToTopFocused = it.isFocused
                                if (it.isFocused) navigation.focusContent()
                            },
                    )
                }
            }
            if (viewMode == BrowserViewMode.List) {
                PreviewPanel(
                    item = preview,
                    thumbnail = preview?.let { thumbnails[MainViewModel.thumbKey(it)] },
                    metadata = previewMetadata,
                    onThumbnailVisible = onThumbnailVisible,
                    onThumbnailHidden = onThumbnailHidden,
                )
            }
        }
    }

    contextMenuItem?.let { target ->
        val chosen = if (selection.isEmpty()) listOf(target) else selectableItems.filter { it.handle in selection }
        val options = buildList {
            add(FileMenuAction("文件信息", TvIcons.Info) { fileInfoItem = target })
            if (selection.isEmpty() && rangeStart == null && target.isHtmlDocument() && browserPluginEnabled) {
                add(FileMenuAction("以网页打开", TvIcons.Globe) {
                    onOpenAsWebPage?.invoke(target) ?: onOpen(target)
                })
                if (onOpenAsText != null) {
                    add(FileMenuAction("以文本打开", TvIcons.FileText) { onOpenAsText(target) })
                }
            }
            if (selection.isEmpty() && rangeStart == null && target.canOpenAsText() &&
                !target.isArchive() && !target.isAndroidPackage()
            ) {
                val label = if (target.name.endsWith(".svg", true)) "查看源码" else "以文本打开"
                add(FileMenuAction(label, TvIcons.FileText) { onOpen(target.copy(kind = FileKind.Text)) })
            }
            if (onInstallPackage != null && target.isAndroidPackage() &&
                (selection.isEmpty() || selection.size == 1 && target.handle in selection) && rangeStart == null
            ) {
                add(FileMenuAction("安装", TvIcons.Archive) { installPackage(target) })
            }
            if (management != null && managementTarget != null && target in selectableItems && chosen.isNotEmpty()) {
                add(FileMenuAction(if (target.handle in selection) "取消选中" else "选中", TvIcons.Check) { toggleItem(target) })
                add(FileMenuAction("全选", TvIcons.List) {
                    selection = selectableItems.mapTo(hashSetOf()) { it.handle }
                    rangeStart = null
                })
                if (selectableItems.size > 1) {
                    add(FileMenuAction(if (rangeStart == null) "连续选" else "选到此处", TvIcons.ArrowUpDown) {
                        if (rangeStart == null) rangeStart = target.handle else applyRange(target)
                    })
                }
                add(FileMenuAction("剪切", TvIcons.Scissors) {
                    management.addToClipboard(chosen, cut = true)
                    selection = emptySet()
                    rangeStart = null
                })
                add(FileMenuAction("复制", TvIcons.Copy) {
                    management.addToClipboard(chosen, cut = false)
                    selection = emptySet()
                    rangeStart = null
                })
                add(FileMenuAction("删除", TvIcons.Trash2) {
                    val containsLocal = chosen.any { it.handle.sourceKind == SourceKind.Local }
                    val movesToTrash = recycleLocal && containsLocal
                    val targetText = if (chosen.size == 1) "「${chosen.single().name}」" else "已选的 ${chosen.size} 项"
                    val body = if (movesToTrash) "${targetText}将移到回收站。" else {
                        val prefix = if (containsLocal) "" else "网络位置中的"
                        "${prefix}${targetText}将永久删除，无法还原。"
                    }
                    confirmation = FileConfirmation("删除文件", body, if (movesToTrash) "移到回收站" else "永久删除") {
                        onLocalAccess(containsLocal) {
                            selection = emptySet()
                            rangeStart = null
                            management.delete(chosen, recycleLocal)
                        }
                    }
                })
                if (management.canPaste(managementTarget)) {
                    add(FileMenuAction("压缩为 ZIP", TvIcons.Archive) { compressItems = chosen })
                    if (chosen.size == 1 && chosen.single().isArchive()) {
                        val archive = chosen.single()
                        add(FileMenuAction("智能解压", TvIcons.Folder) {
                            onLocalAccess(archive.handle.sourceKind == SourceKind.Local) {
                                selection = emptySet()
                                rangeStart = null
                                management.extract(managementTarget, archive)
                            }
                        })
                    }
                }
                if (selection.isNotEmpty() || rangeStart != null) {
                    add(FileMenuAction("清除选择", TvIcons.X) { selection = emptySet(); rangeStart = null })
                }
            }
            if (onCreateFolder != null) add(FileMenuAction("新建文件夹", TvIcons.FolderPlus, onCreateFolder))
            if (isScrolledDown) add(FileMenuAction("回到顶部", TvIcons.ArrowUpToLine, ::triggerScrollToTop))
        }
        FileActionsDialog(target.name, options, icon = fileKindIcon(target.kind), selectionCount = selection.size) {
            contextMenuItem = null
        }
    }

    confirmation?.let { FileConfirmationDialog(it) { confirmation = null } }
    if (compressItems.isNotEmpty() && management != null && managementTarget != null) {
        val items = compressItems
        val name = items.singleOrNull()?.let {
            if (it.kind == FileKind.Directory) it.name else it.name.substringBeforeLast('.', it.name).ifBlank { it.name }
        } ?: "压缩文件"
        FileInputDialog(
            title = "压缩为 ZIP",
            label = "压缩包名称",
            action = "压缩",
            initial = "$name.zip",
            onDismiss = { compressItems = emptyList() },
            onSubmit = { entry ->
                compressItems = emptyList()
                onLocalAccess(items.any { it.handle.sourceKind == SourceKind.Local }) {
                    selection = emptySet()
                    rangeStart = null
                    management.compress(managementTarget, items, entry.trim())
                }
            },
            valid = { entry -> entry.isNotBlank() && entry.none { it == '/' || it == '\\' || it == ':' } },
        )
    }

    if (fileInfoItem != null) {
        val currentInfoItem = fileInfoItem!!
        val isPreview = currentInfoItem.handle.path == previewMetadata.itemKey
        FileInfoDialog(
            visible = true,
            info = FileInfoBuilder.build(
                item = currentInfoItem,
                previewMetadata = if (isPreview) previewMetadata.metadata else null,
            ),
            loading = isPreview && previewMetadata.loading,
            onDismissRequest = { fileInfoItem = null },
        )
    }
}

/**
 * 紧凑无框面包屑路径条：静止态仅展示清晰面包屑与数量，聚焦/编辑态才浮现液态玻璃胶囊。
 */
@Composable
private fun BrowserPathBar(
    path: String,
    canNavigateUp: Boolean,
    itemCount: Int?,
    selectedCount: Int,
    choosingRange: Boolean,
    focusedItemIndex: Int?,
    showPosition: Boolean,
    searchLoading: Boolean,
    navigation: MainFocusNavigation,
    onNavigateUp: () -> Unit,
    onOpenPath: (String) -> Unit,
) {
    val countText = when {
        choosingRange -> "连续选 · 移到末项后按确认"
        selectedCount > 0 -> "已选 $selectedCount 项"
        searchLoading -> "搜索中…"
        itemCount != null && showPosition && focusedItemIndex != null && focusedItemIndex in 0 until itemCount ->
            "${focusedItemIndex + 1} / $itemCount 项"
        itemCount != null -> "$itemCount 项"
        else -> null
    }
    val directoryTools = LocalBrowserDirectoryTools.current
    BrowserToolbar(
        navigation = navigation,
        countText = countText,
        backLabel = "返回上级",
        onBack = onNavigateUp,
        backEnabled = canNavigateUp,
        rightOfBack = navigation.path,
        directoryTools = directoryTools,
    ) { modifier ->
        BreadcrumbPathField(
            path = path,
            navigation = navigation,
            rightFocus = if (directoryTools != null) navigation.search else FocusRequester.Cancel,
            onOpenPath = onOpenPath,
            modifier = modifier,
        )
    }
}

@Composable
internal fun BrowserToolbar(
    navigation: MainFocusNavigation,
    countText: String?,
    backLabel: String,
    onBack: () -> Unit,
    backEnabled: Boolean = true,
    rightOfBack: FocusRequester = FocusRequester.Cancel,
    directoryTools: BrowserDirectoryToolsState? = null,
    pathContent: @Composable (Modifier) -> Unit,
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(TvSizes.pathBar)
            .testTag("browser-toolbar"),
    ) {
        val directoryPlan = directoryTools?.let { tools ->
            val candidates = buildList {
                add(DirectoryActionId.Sort)
                add(DirectoryActionId.View)
                add(DirectoryActionId.Refresh)
                if (tools.onClipboard != null && tools.clipboardCount > 0) {
                    add(DirectoryActionId.Clipboard)
                }
            }
            planDirectoryToolbarLayout(
                totalWidthDp = maxWidth.value,
                actions = candidates,
            )
        }
        Row(
            modifier = Modifier
                .fillMaxSize()
                .focusGroup(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
        ) {
            TvActionButton(
                icon = TvIcons.ArrowLeft,
                label = backLabel,
                onClick = onBack,
                enabled = backEnabled,
                compact = true,
                labelMode = TvLabelMode.Never,
                modifier = Modifier
                    .focusRequester(navigation.back)
                    .focusProperties {
                        up = navigation.topBarTarget
                        down = navigation.contentTarget
                        left = FocusRequester.Cancel
                        right = rightOfBack
                    }
                    .onFocusChanged { if (it.isFocused) navigation.focusPathBar(navigation.back) },
            )
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                pathContent(Modifier.weight(1f))
                if (countText != null) {
                    Text(
                        text = countText,
                        color = TvColors.TextMuted,
                        style = TvType.meta,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = TvSpacing.sm),
                    )
                }
            }
            if (directoryTools != null && directoryPlan != null) {
                Box(
                    Modifier
                        .width(1.dp)
                        .height(14.dp)
                        .background(TvColors.Divider),
                )
                BrowserDirectoryActionCluster(
                    tools = directoryTools,
                    plan = directoryPlan,
                    navigation = navigation,
                    leftOfCluster = navigation.path,
                )
            }
        }
    }
}

@Composable
private fun BreadcrumbPathField(
    path: String,
    navigation: MainFocusNavigation,
    rightFocus: FocusRequester = FocusRequester.Cancel,
    onOpenPath: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val displayPath = if (path.isBlank()) "/" else path
    val segments = remember(path, navigation.networkSelected) {
        val rootLabel = if (navigation.networkSelected) "网络" else "本机"
        val parts = path.trim('/').split('/').filter { it.isNotEmpty() }
        listOf(rootLabel) + parts
    }
    var editing by remember(path) { mutableStateOf(false) }
    var enteredPath by remember(path) { mutableStateOf(TextFieldValue(displayPath)) }
    var restorePathFocus by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val inputFocusRequester = remember { FocusRequester() }

    fun submitPath() {
        editing = false
        restorePathFocus = true
        onOpenPath(enteredPath.text)
    }

    BackHandler(enabled = editing) {
        editing = false
        restorePathFocus = true
    }
    LaunchedEffect(editing, restorePathFocus) {
        when {
            editing -> {
                withFrameNanos { }
                runCatching { inputFocusRequester.requestFocus() }
            }
            restorePathFocus -> {
                navigation.path.requestFocus()
                restorePathFocus = false
            }
        }
    }

    Box(
        modifier = modifier
            .height(TvSizes.pathBar)
            .tvLuminousFocus(
                shape = TvPillShape,
                focused = focused || editing,
                style = TvFocusStyle.OpticalFrame,
                idleTint = Color.Transparent,
                idleRimWidth = 0.dp,
                scaleOnFocus = 1f,
                focusFrameWidth = 1.5.dp,
            )
            .clip(TvPillShape)
            .background(if (focused || editing) TvColors.GlassPill else Color.Transparent)
            .focusRequester(navigation.path)
            .focusProperties {
                up = navigation.topBarTarget
                down = navigation.contentTarget
                left = navigation.back
                right = rightFocus
            }
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) navigation.focusPathBar(navigation.path)
            }
            .focusable()
            .tvClickable(
                onClick = {
                    if (editing) {
                        inputFocusRequester.requestFocus()
                    } else {
                        enteredPath = TextFieldValue(displayPath)
                        editing = true
                    }
                },
            )
            .semantics { contentDescription = "编辑路径" }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
        ) {
            Icon(
                imageVector = TvIcons.Folder,
                contentDescription = null,
                tint = if (focused || editing) TvColors.FocusRing else TvColors.Accent,
                modifier = Modifier.size(16.dp),
            )
            if (editing) {
                BasicTextField(
                    value = enteredPath,
                    onValueChange = { enteredPath = it },
                    modifier = Modifier
                        .weight(1f)
                        .focusProperties {
                            up = navigation.topBarTarget
                            down = navigation.contentTarget
                        }
                        .focusRequester(inputFocusRequester)
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (event.key) {
                                Key.DirectionLeft ->
                                    if (enteredPath.selection.min <= 0) {
                                        navigation.back.requestFocus()
                                        true
                                    } else {
                                        false
                                    }
                                Key.DirectionRight ->
                                    if (enteredPath.selection.max >= enteredPath.text.length) true else false
                                else -> false
                            }
                        }
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyUp && event.key == Key.Enter) {
                                submitPath()
                                true
                            } else {
                                false
                            }
                        },
                    singleLine = true,
                    textStyle = TvType.label.copy(color = TvColors.TextPrimary),
                    cursorBrush = SolidColor(TvColors.Accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { submitPath() }),
                )
            } else {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    segments.forEachIndexed { idx, segment ->
                        val isLast = idx == segments.lastIndex
                        if (idx > 0) {
                            Text(
                                text = "›",
                                color = TvColors.TextMuted,
                                style = TvType.meta,
                            )
                        }
                        Text(
                            text = segment,
                            color = if (isLast) TvColors.TextPrimary else TvColors.TextMuted,
                            style = if (isLast) TvType.label else TvType.meta,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = if (isLast) Modifier.weight(1f, fill = false) else Modifier,
                        )
                    }
                }
                if (focused) {
                    Icon(
                        imageVector = TvIcons.Pencil,
                        contentDescription = null,
                        tint = TvColors.FocusRing,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun BrowserList(
    visibleItems: List<FileItem>,
    selection: Set<FileHandle>,
    directoryEmpty: Boolean,
    searchLoading: Boolean,
    canNavigateUp: Boolean,
    navigation: MainFocusNavigation,
    thumbnails: Map<String, File>,
    shouldAutoFocusContent: Boolean,
    defaultContentKey: String?,
    emptyDirectoryHint: String,
    scrollToTopToken: Int,
    lastFocusedItemRequester: FocusRequester,
    backToTopFocus: FocusRequester,
    onScrollStateChanged: (isScrolledDown: Boolean, showBackToTop: Boolean) -> Unit,
    onRequestScrollToTop: () -> Unit,
    onInitialFocus: () -> Unit,
    onItemFocused: (FileItem) -> Unit,
    onOpen: (FileItem) -> Unit,
    onNavigateUp: () -> Unit,
    onThumbnailVisible: (FileItem) -> Unit,
    onThumbnailHidden: (FileItem) -> Unit,
    onItemLongClick: (FileItem) -> Unit,
) {
    val totalItems = visibleItems.size + if (canNavigateUp) 1 else 0
    val anchorIndex = remember(visibleItems, defaultContentKey, canNavigateUp) {
        if (defaultContentKey == null) {
            -1
        } else if (defaultContentKey == NavigateUpFocusKey) {
            0
        } else {
            val idx = visibleItems.indexOfFirst { it.handle.path == defaultContentKey }
            if (idx >= 0) idx + if (canNavigateUp) 1 else 0 else -1
        }
    }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = anchorIndex.coerceAtLeast(0))
    val motionEnabled = LocalTvMotionEnabled.current
    val jumpFocusRequester = remember { FocusRequester() }
    var focusedPosition by remember { mutableIntStateOf(0) }
    var pendingJumpIndex by remember { mutableStateOf<Int?>(null) }
    var jumpToken by remember { mutableIntStateOf(0) }

    val scrollStatusState = remember {
        derivedStateOf {
            val scrolledDown = listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0
            val canShowBackToTop = listState.firstVisibleItemIndex >= 4
            scrolledDown to canShowBackToTop
        }
    }
    LaunchedEffect(scrollStatusState.value) {
        onScrollStateChanged(scrollStatusState.value.first, scrollStatusState.value.second)
    }
    BrowserJumpEffects(
        navigation = navigation,
        totalItems = totalItems,
        scrollToTopToken = scrollToTopToken,
        jumpToken = jumpToken,
        pendingJumpIndex = pendingJumpIndex,
        motionEnabled = motionEnabled,
        jumpFocusRequester = jumpFocusRequester,
        firstVisibleIndex = { listState.firstVisibleItemIndex },
        scrollToItem = { listState.scrollToItem(it) },
        animateScrollToItem = { listState.animateScrollToItem(it) },
        onSetPendingJump = { pendingJumpIndex = it },
    )

    LaunchedEffect(defaultContentKey, shouldAutoFocusContent) {
        if (!shouldAutoFocusContent || defaultContentKey == null) return@LaunchedEffect
        val targetIndex = if (defaultContentKey == NavigateUpFocusKey) {
            0
        } else {
            val idx = visibleItems.indexOfFirst { it.handle.path == defaultContentKey }
            if (idx >= 0) idx + if (canNavigateUp) 1 else 0 else -1
        }
        if (targetIndex >= 0) {
            listState.scrollToItem(targetIndex)
        }
    }
    LazyColumn(
        state = listState,
        modifier = Modifier
            .testTag("browser-items")
            .focusRequester(navigation.content)
            .focusRestorer()
            .focusGroup()
            .browserPageKeyShortcuts(
                shortcuts = LocalAppShortcuts.current,
                totalItems = totalItems,
                focusedPosition = focusedPosition,
                pageStep = { listState.layoutInfo.visibleItemsInfo.size.coerceAtLeast(1) },
                onRequestScrollToTop = onRequestScrollToTop,
                onRequestJump = { target ->
                    pendingJumpIndex = target
                    jumpToken++
                },
            ),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (canNavigateUp) {
            item(key = "navigate-up") {
                NavigateUpRow(
                    focusModifier = contentFocusModifier(
                        up = navigation.path,
                        down = if (totalItems == 1) FocusRequester.Cancel else FocusRequester.Default,
                        left = FocusRequester.Cancel,
                        right = { if (scrollStatusState.value.second) backToTopFocus else FocusRequester.Cancel },
                        backToTopFocus = backToTopFocus,
                        jumpRequester = jumpFocusRequester.takeIf { pendingJumpIndex == 0 },
                        restoreRequester = lastFocusedItemRequester.takeIf { focusedPosition == 0 },
                        onFocused = {
                            focusedPosition = 0
                            navigation.focusContent()
                        },
                    ),
                    initiallyFocused = shouldAutoFocusContent && defaultContentKey == NavigateUpFocusKey,
                    onInitialFocus = onInitialFocus,
                    onClick = onNavigateUp,
                )
            }
        }
        when {
            directoryEmpty -> item {
                EmptyState(
                    icon = TvIcons.Folder,
                    title = "目录为空",
                    body = emptyDirectoryHint,
                    modifier = Modifier.fillParentMaxWidth().fillParentMaxHeight(0.75f),
                )
            }
            visibleItems.isEmpty() && searchLoading -> item {
                SearchingState(Modifier.fillParentMaxWidth().fillParentMaxHeight(0.75f))
            }
            visibleItems.isEmpty() -> item {
                EmptyState(
                    icon = TvIcons.Search,
                    title = "未找到匹配项目",
                    body = "尝试修改搜索词。",
                    modifier = Modifier.fillParentMaxWidth().fillParentMaxHeight(0.75f),
                )
            }
            else -> itemsIndexed(visibleItems, key = { _, item -> item.handle.sourceKey + item.handle.path }) { index, item ->
                val position = index + if (canNavigateUp) 1 else 0
                FileRow(
                    item = item,
                    selected = item.handle in selection,
                    thumbnail = thumbnails[MainViewModel.thumbKey(item)],
                    onThumbnailVisible = onThumbnailVisible,
                    onThumbnailHidden = onThumbnailHidden,
                    focusModifier = contentFocusModifier(
                        up = if (position == 0) navigation.path else FocusRequester.Default,
                        down = if (position == totalItems - 1) FocusRequester.Cancel else FocusRequester.Default,
                        left = FocusRequester.Cancel,
                        right = { if (scrollStatusState.value.second) backToTopFocus else FocusRequester.Cancel },
                        backToTopFocus = backToTopFocus,
                        jumpRequester = jumpFocusRequester.takeIf { pendingJumpIndex == position },
                        restoreRequester = lastFocusedItemRequester.takeIf { focusedPosition == position },
                        onFocused = {
                            focusedPosition = position
                            navigation.focusContent()
                        },
                    ),
                    initiallyFocused = shouldAutoFocusContent && defaultContentKey == item.handle.path,
                    onInitialFocus = onInitialFocus,
                    onFocus = { onItemFocused(item) },
                    onClick = { onOpen(item) },
                    onLongClick = { onItemLongClick(item) },
                )
            }
        }
    }
}

@Composable
private fun BrowserGrid(
    visibleItems: List<FileItem>,
    selection: Set<FileHandle>,
    directoryEmpty: Boolean,
    searchLoading: Boolean,
    canNavigateUp: Boolean,
    navigation: MainFocusNavigation,
    thumbnails: Map<String, File>,
    shouldAutoFocusContent: Boolean,
    defaultContentKey: String?,
    emptyDirectoryHint: String,
    scrollToTopToken: Int,
    lastFocusedItemRequester: FocusRequester,
    backToTopFocus: FocusRequester,
    onScrollStateChanged: (isScrolledDown: Boolean, showBackToTop: Boolean) -> Unit,
    onRequestScrollToTop: () -> Unit,
    onInitialFocus: () -> Unit,
    onItemFocused: (FileItem) -> Unit,
    onOpen: (FileItem) -> Unit,
    onNavigateUp: () -> Unit,
    onThumbnailVisible: (FileItem) -> Unit,
    onThumbnailHidden: (FileItem) -> Unit,
    onItemLongClick: (FileItem) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = (maxWidth / GridCellMinWidth).toInt().coerceIn(4, 7)
        val totalItems = visibleItems.size + if (canNavigateUp) 1 else 0
        val lastRowStart = if (totalItems == 0) 0 else ((totalItems - 1) / columns) * columns
        val anchorIndex = remember(visibleItems, defaultContentKey, canNavigateUp) {
            if (defaultContentKey == null) {
                -1
            } else if (defaultContentKey == NavigateUpFocusKey) {
                0
            } else {
                val idx = visibleItems.indexOfFirst { it.handle.path == defaultContentKey }
                if (idx >= 0) idx + if (canNavigateUp) 1 else 0 else -1
            }
        }
        val gridState = rememberLazyGridState(initialFirstVisibleItemIndex = anchorIndex.coerceAtLeast(0))
        val motionEnabled = LocalTvMotionEnabled.current
        val jumpFocusRequester = remember { FocusRequester() }
        var focusedPosition by remember { mutableIntStateOf(0) }
        var pendingJumpIndex by remember { mutableStateOf<Int?>(null) }
        var jumpToken by remember { mutableIntStateOf(0) }

        val scrollStatusState = remember(columns) {
            derivedStateOf {
                val scrolledDown = gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0
                val canShowBackToTop = gridState.firstVisibleItemIndex >= columns * 2
                scrolledDown to canShowBackToTop
            }
        }
        LaunchedEffect(scrollStatusState.value) {
            onScrollStateChanged(scrollStatusState.value.first, scrollStatusState.value.second)
        }
        BrowserJumpEffects(
            navigation = navigation,
            totalItems = totalItems,
            scrollToTopToken = scrollToTopToken,
            jumpToken = jumpToken,
            pendingJumpIndex = pendingJumpIndex,
            motionEnabled = motionEnabled,
            jumpFocusRequester = jumpFocusRequester,
            firstVisibleIndex = { gridState.firstVisibleItemIndex },
            scrollToItem = { gridState.scrollToItem(it) },
            animateScrollToItem = { gridState.animateScrollToItem(it) },
            onSetPendingJump = { pendingJumpIndex = it },
        )

        LaunchedEffect(defaultContentKey, shouldAutoFocusContent) {
            if (!shouldAutoFocusContent || defaultContentKey == null) return@LaunchedEffect
            val targetIndex = if (defaultContentKey == NavigateUpFocusKey) {
                0
            } else {
                val idx = visibleItems.indexOfFirst { it.handle.path == defaultContentKey }
                if (idx >= 0) idx + if (canNavigateUp) 1 else 0 else -1
            }
            if (targetIndex >= 0) {
                gridState.scrollToItem(targetIndex)
            }
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = gridState,
            modifier = Modifier
                .testTag("browser-items")
                .focusRequester(navigation.content)
                .focusRestorer()
                .focusGroup()
                .browserPageKeyShortcuts(
                    shortcuts = LocalAppShortcuts.current,
                    totalItems = totalItems,
                    focusedPosition = focusedPosition,
                    pageStep = {
                        val visibleRows = (gridState.layoutInfo.visibleItemsInfo.size / columns).coerceAtLeast(1)
                        visibleRows * columns
                    },
                    onRequestScrollToTop = onRequestScrollToTop,
                    onRequestJump = { target ->
                        pendingJumpIndex = target
                        jumpToken++
                    },
                ),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
            verticalArrangement = Arrangement.spacedBy(TvSpacing.md),
        ) {
            if (canNavigateUp) {
                item(key = "navigate-up") {
                    val isRightEdge = totalItems == 1 || columns == 1
                    NavigateUpTile(
                        focusModifier = contentFocusModifier(
                            up = navigation.path,
                            down = if (lastRowStart == 0) FocusRequester.Cancel else FocusRequester.Default,
                            left = FocusRequester.Cancel,
                            right = {
                                when {
                                    isRightEdge && scrollStatusState.value.second -> backToTopFocus
                                    totalItems == 1 -> FocusRequester.Cancel
                                    else -> FocusRequester.Default
                                }
                            },
                            backToTopFocus = backToTopFocus,
                            jumpRequester = jumpFocusRequester.takeIf { pendingJumpIndex == 0 },
                            restoreRequester = lastFocusedItemRequester.takeIf { focusedPosition == 0 },
                            onFocused = {
                                focusedPosition = 0
                                navigation.focusContent()
                            },
                        ),
                        initiallyFocused = shouldAutoFocusContent && defaultContentKey == NavigateUpFocusKey,
                        onInitialFocus = onInitialFocus,
                        onClick = onNavigateUp,
                    )
                }
            }
            when {
                directoryEmpty -> item(span = { GridItemSpan(maxLineSpan) }) {
                    EmptyState(
                        icon = TvIcons.Folder,
                        title = "目录为空",
                        body = emptyDirectoryHint,
                        modifier = Modifier.fillMaxWidth().height(240.dp),
                    )
                }
                visibleItems.isEmpty() && searchLoading -> item(span = { GridItemSpan(maxLineSpan) }) {
                    SearchingState(Modifier.fillMaxWidth().height(240.dp))
                }
                visibleItems.isEmpty() -> item(span = { GridItemSpan(maxLineSpan) }) {
                    EmptyState(
                        icon = TvIcons.Search,
                        title = "未找到匹配项目",
                        body = "尝试修改搜索词。",
                        modifier = Modifier.fillMaxWidth().height(240.dp),
                    )
                }
                else -> itemsIndexed(visibleItems, key = { _, item -> item.handle.sourceKey + item.handle.path }) { index, item ->
                    val position = index + if (canNavigateUp) 1 else 0
                    val isRightEdge = position % columns == columns - 1 || position == totalItems - 1
                    FileTile(
                        item = item,
                        selected = item.handle in selection,
                        thumbnail = thumbnails[MainViewModel.thumbKey(item)],
                        onThumbnailVisible = onThumbnailVisible,
                        onThumbnailHidden = onThumbnailHidden,
                        focusModifier = contentFocusModifier(
                            up = if (position < columns) navigation.path else FocusRequester.Default,
                            down = if (position >= lastRowStart) FocusRequester.Cancel else FocusRequester.Default,
                            left = if (position % columns == 0) FocusRequester.Cancel else FocusRequester.Default,
                            right = {
                                when {
                                    isRightEdge && scrollStatusState.value.second -> backToTopFocus
                                    isRightEdge -> FocusRequester.Cancel
                                    else -> FocusRequester.Default
                                }
                            },
                            backToTopFocus = backToTopFocus,
                            jumpRequester = jumpFocusRequester.takeIf { pendingJumpIndex == position },
                            restoreRequester = lastFocusedItemRequester.takeIf { focusedPosition == position },
                            onFocused = {
                                focusedPosition = position
                                navigation.focusContent()
                            },
                        ),
                        initiallyFocused = shouldAutoFocusContent && defaultContentKey == item.handle.path,
                        onInitialFocus = onInitialFocus,
                        onFocus = { onItemFocused(item) },
                        onClick = { onOpen(item) },
                        onLongClick = { onItemLongClick(item) },
                    )
                }
            }
        }
    }
}

@Composable
private fun BrowserJumpEffects(
    navigation: MainFocusNavigation,
    totalItems: Int,
    scrollToTopToken: Int,
    jumpToken: Int,
    pendingJumpIndex: Int?,
    motionEnabled: Boolean,
    jumpFocusRequester: FocusRequester,
    firstVisibleIndex: () -> Int,
    scrollToItem: suspend (Int) -> Unit,
    animateScrollToItem: suspend (Int) -> Unit,
    onSetPendingJump: (Int?) -> Unit,
) {
    LaunchedEffect(scrollToTopToken) {
        if (scrollToTopToken <= 0 || totalItems <= 0) return@LaunchedEffect
        onSetPendingJump(0)
        if (motionEnabled) {
            if (firstVisibleIndex() > 12) {
                scrollToItem(12)
            }
            animateScrollToItem(0)
        } else {
            scrollToItem(0)
        }
        repeat(2) { withFrameNanos { } }
        repeat(30) {
            withFrameNanos { }
            if (!navigation.contentFocused || runCatching { jumpFocusRequester.requestFocus() }.getOrDefault(false)) {
                onSetPendingJump(null)
                return@LaunchedEffect
            }
        }
        onSetPendingJump(null)
    }

    LaunchedEffect(jumpToken) {
        if (jumpToken <= 0 || totalItems <= 0) return@LaunchedEffect
        val target = pendingJumpIndex?.coerceIn(0, totalItems - 1) ?: return@LaunchedEffect
        scrollToItem(target)
        repeat(2) { withFrameNanos { } }
        repeat(30) {
            withFrameNanos { }
            if (!navigation.contentFocused || runCatching { jumpFocusRequester.requestFocus() }.getOrDefault(false)) {
                onSetPendingJump(null)
                return@LaunchedEffect
            }
        }
        onSetPendingJump(null)
    }
}

private fun Modifier.browserPageKeyShortcuts(
    shortcuts: ShortcutBindings,
    totalItems: Int,
    focusedPosition: Int,
    pageStep: () -> Int,
    onRequestScrollToTop: () -> Unit,
    onRequestJump: (Int) -> Unit,
): Modifier = onPreviewKeyEvent { event ->
    if (event.type != KeyEventType.KeyDown || totalItems <= 0) return@onPreviewKeyEvent false
    val keyCode = event.nativeKeyEvent.keyCode
    when {
        shortcuts.matches(ShortcutAction.BrowserHome, keyCode) -> {
            onRequestScrollToTop()
            true
        }
        shortcuts.matches(ShortcutAction.BrowserPageUp, keyCode) -> {
            val step = pageStep().coerceAtLeast(1)
            onRequestJump((focusedPosition - step).coerceAtLeast(0))
            true
        }
        shortcuts.matches(ShortcutAction.BrowserPageDown, keyCode) -> {
            val step = pageStep().coerceAtLeast(1)
            onRequestJump((focusedPosition + step).coerceAtMost(totalItems - 1))
            true
        }
        else -> false
    }
}

private fun contentFocusModifier(
    up: FocusRequester,
    down: FocusRequester,
    left: FocusRequester,
    right: () -> FocusRequester,
    backToTopFocus: FocusRequester? = null,
    jumpRequester: FocusRequester? = null,
    restoreRequester: FocusRequester? = null,
    onFocused: () -> Unit,
): Modifier = Modifier
    .then(if (jumpRequester != null) Modifier.focusRequester(jumpRequester) else Modifier)
    .then(if (restoreRequester != null) Modifier.focusRequester(restoreRequester) else Modifier)
    .onPreviewKeyEvent { event ->
        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionRight && backToTopFocus != null) {
            if (right() === backToTopFocus) {
                runCatching { backToTopFocus.requestFocus() }.getOrDefault(false)
            } else {
                false
            }
        } else {
            false
        }
    }
    .focusProperties {
        this.up = up
        this.down = down
        this.left = left
        this.right = right()
    }
    .onFocusChanged { if (it.isFocused) onFocused() }

/**
 * 列表行：静止态完全无框无条，聚焦态平滑切换为冰白光学胶囊 + 深墨高对比文字。
 */
@Composable
private fun FileRow(
    item: FileItem,
    selected: Boolean,
    thumbnail: File?,
    onThumbnailVisible: (FileItem) -> Unit,
    onThumbnailHidden: (FileItem) -> Unit,
    focusModifier: Modifier,
    initiallyFocused: Boolean,
    onInitialFocus: () -> Unit,
    onFocus: () -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val shortcuts = LocalAppShortcuts.current
    FocusPillRow(
        modifier = Modifier.fillMaxWidth().then(focusModifier)
            .semantics { this.selected = selected }
            .onShortcutKey(shortcuts.keyCode(ShortcutAction.BrowserMenu), onLongClick),
        initiallyFocused = initiallyFocused,
        onInitialFocus = onInitialFocus,
        onFocus = onFocus,
        onClick = onClick,
        onLongClick = onLongClick,
        touchFocusFirst = true,
    ) { focused ->
        Row(
            Modifier
                .heightIn(min = TvSizes.rowMin)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (selected) Icon(TvIcons.Check, null, tint = if (focused) TvColors.OnFocus else TvColors.Accent)
            MediaThumb(
                item = item,
                thumbnail = thumbnail,
                modifier = Modifier.size(ListThumbSize),
                shape = TvThumbShape,
                onThumbnailVisible = onThumbnailVisible,
                onThumbnailHidden = onThumbnailHidden,
                focused = focused,
                compact = true,
            )
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = item.name,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (focused) Modifier.basicMarquee(iterations = Int.MAX_VALUE) else Modifier),
                    color = if (focused) TvColors.OnFocus else TvColors.TextPrimary,
                    style = TvType.rowTitle,
                    maxLines = 1,
                    overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    metaEntries(item).forEach { entry ->
                        Text(
                            text = entry,
                            color = if (focused) TvColors.OnFocusMuted else TvColors.TextSecondary,
                            style = TvType.meta,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NavigateUpRow(
    focusModifier: Modifier,
    initiallyFocused: Boolean,
    onInitialFocus: () -> Unit,
    onClick: () -> Unit,
) {
    FocusPillRow(
        modifier = Modifier.fillMaxWidth().then(focusModifier),
        initiallyFocused = initiallyFocused,
        onInitialFocus = onInitialFocus,
        onFocus = {},
        onClick = onClick,
    ) { focused ->
        Row(
            Modifier
                .heightIn(min = TvSizes.rowMin)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier
                    .size(ListThumbSize)
                    .background(
                        if (focused) TvColors.OnFocus.copy(alpha = 0.08f) else TvColors.GlassItem,
                        TvThumbShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = TvIcons.FolderUp,
                    contentDescription = null,
                    tint = if (focused) TvColors.OnFocus else TvColors.Accent,
                    modifier = Modifier.size(TvSizes.iconLarge),
                )
            }
            Text(
                text = "返回上一级",
                color = if (focused) TvColors.OnFocus else TvColors.TextPrimary,
                style = TvType.rowTitle,
                maxLines = 1,
            )
        }
    }
}

/**
 * 网格卡片：去外框海报流布局。
 * 16:10 缩略图使用 OpticalFrame（弹簧放大 1.06x + 冰白高光棱环 + 柔和投影），
 * 下方直接无框排布文件名与元信息。
 */
@Composable
private fun NavigateUpTile(
    focusModifier: Modifier,
    initiallyFocused: Boolean,
    onInitialFocus: () -> Unit,
    onClick: () -> Unit,
) {
    FocusPosterTile(
        modifier = Modifier.fillMaxWidth().then(focusModifier),
        initiallyFocused = initiallyFocused,
        onInitialFocus = onInitialFocus,
        onFocus = {},
        onClick = onClick,
        thumbContent = { focused, pressed ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 10f)
                    .tvLuminousFocus(
                        shape = TvControlShape,
                        focused = focused,
                        pressed = pressed,
                        style = TvFocusStyle.OpticalFrame,
                        idleTint = TvColors.Surface,
                        idleRimColor = TvColors.OutlineVariant,
                        idleRimWidth = 0.75.dp,
                        scaleOnFocus = 1.06f,
                        focusFrameWidth = 2.dp,
                        elevationShadow = true,
                    )
                    .clip(TvControlShape)
                    .background(kindBackgroundBrush(FileKind.Directory)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = TvIcons.FolderUp,
                    contentDescription = null,
                    tint = if (focused) Color.White else TvColors.Accent,
                    modifier = Modifier.size(ThumbIconSize),
                )
            }
        },
        textContent = { focused ->
            Text(
                text = "返回上一级",
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (focused) Modifier.basicMarquee(iterations = Int.MAX_VALUE) else Modifier),
                color = if (focused) Color.White else TvColors.TextPrimary,
                style = TvType.gridTitle,
                maxLines = 1,
                overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
            )
            Text(
                text = " ",
                color = TvColors.TextMuted,
                style = TvType.meta,
                maxLines = 1,
            )
        },
    )
}

@Composable
private fun FileTile(
    item: FileItem,
    selected: Boolean,
    thumbnail: File?,
    onThumbnailVisible: (FileItem) -> Unit,
    onThumbnailHidden: (FileItem) -> Unit,
    focusModifier: Modifier,
    initiallyFocused: Boolean,
    onInitialFocus: () -> Unit,
    onFocus: () -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val shortcuts = LocalAppShortcuts.current
    FocusPosterTile(
        modifier = Modifier.fillMaxWidth().then(focusModifier)
            .semantics { this.selected = selected }
            .onShortcutKey(shortcuts.keyCode(ShortcutAction.BrowserMenu), onLongClick),
        initiallyFocused = initiallyFocused,
        onInitialFocus = onInitialFocus,
        onFocus = onFocus,
        onClick = onClick,
        onLongClick = onLongClick,
        touchFocusFirst = true,
        thumbContent = { focused, pressed ->
            MediaThumb(
                item = item,
                thumbnail = thumbnail,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 10f)
                    .tvLuminousFocus(
                        shape = TvControlShape,
                        focused = focused,
                        pressed = pressed,
                        style = TvFocusStyle.OpticalFrame,
                        idleTint = Color.Transparent,
                        idleRimColor = if (selected) TvColors.Accent else TvColors.OutlineVariant,
                        idleRimWidth = 0.75.dp,
                        scaleOnFocus = 1.06f,
                        focusFrameWidth = 2.dp,
                        elevationShadow = true,
                    ),
                shape = TvControlShape,
                onThumbnailVisible = onThumbnailVisible,
                onThumbnailHidden = onThumbnailHidden,
                focused = focused,
            )
        },
        textContent = { focused ->
            Text(
                text = item.name,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (focused) Modifier.basicMarquee(iterations = Int.MAX_VALUE) else Modifier),
                color = if (focused) Color.White else TvColors.TextPrimary,
                style = TvType.gridTitle,
                maxLines = 1,
                overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
            )
            Text(
                text = if (selected) "已选 · ${gridMeta(item)}" else gridMeta(item),
                color = if (focused) TvColors.TextSecondary else TvColors.TextMuted,
                style = TvType.meta,
                maxLines = 1,
            )
        },
    )
}

@Composable
private fun FocusPillRow(
    modifier: Modifier,
    initiallyFocused: Boolean,
    onInitialFocus: () -> Unit,
    onFocus: () -> Unit,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    touchFocusFirst: Boolean = false,
    content: @Composable (Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val interactionSource = remember { MutableInteractionSource() }
    val touchPressed by interactionSource.collectIsPressedAsState()
    var keyPressed by remember { mutableStateOf(false) }

    LaunchedEffect(initiallyFocused) {
        if (!initiallyFocused) return@LaunchedEffect
        repeat(30) {
            withFrameNanos { }
            if (runCatching { focusRequester.requestFocus() }.getOrDefault(false)) {
                onInitialFocus()
                return@LaunchedEffect
            }
        }
    }

    Box(
        modifier
            .tvLuminousFocus(
                shape = TvControlShape,
                focused = focused,
                pressed = touchPressed || keyPressed,
                style = TvFocusStyle.LuminousPill,
                idleTint = Color.Transparent,
                scaleOnFocus = 1.01f,
            )
            .clip(TvControlShape)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocus()
            }
            .focusRequester(focusRequester)
            .focusable()
            .tvClickable(
                onClick = onClick,
                onTouchClick = {
                    if (touchFocusFirst && !focused) focusRequester.requestFocus() else onClick()
                },
                onLongClick = onLongClick,
                interactionSource = interactionSource,
                onKeyPressChange = { keyPressed = it },
            ),
    ) {
        content(focused)
    }
}

@Composable
internal fun FocusPosterTile(
    modifier: Modifier,
    initiallyFocused: Boolean,
    onInitialFocus: () -> Unit,
    onFocus: () -> Unit,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    touchFocusFirst: Boolean = false,
    thumbContent: @Composable (focused: Boolean, pressed: Boolean) -> Unit,
    textContent: @Composable (focused: Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val interactionSource = remember { MutableInteractionSource() }
    val touchPressed by interactionSource.collectIsPressedAsState()
    var keyPressed by remember { mutableStateOf(false) }

    LaunchedEffect(initiallyFocused) {
        if (!initiallyFocused) return@LaunchedEffect
        repeat(30) {
            withFrameNanos { }
            if (runCatching { focusRequester.requestFocus() }.getOrDefault(false)) {
                onInitialFocus()
                return@LaunchedEffect
            }
        }
    }

    Column(
        modifier = modifier
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocus()
            }
            .focusRequester(focusRequester)
            .focusable()
            .tvClickable(
                onClick = onClick,
                onTouchClick = {
                    if (touchFocusFirst && !focused) focusRequester.requestFocus() else onClick()
                },
                onLongClick = onLongClick,
                interactionSource = interactionSource,
                onKeyPressChange = { keyPressed = it },
            ),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        thumbContent(focused, touchPressed || keyPressed)
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            textContent(focused)
        }
    }
}

@Composable
private fun PreviewPanel(
    item: FileItem?,
    thumbnail: File?,
    metadata: BrowserPreviewMetadataState,
    onThumbnailVisible: (FileItem) -> Unit,
    onThumbnailHidden: (FileItem) -> Unit,
) {
    Column(
        Modifier
            .width(TvSizes.previewPanel)
            .fillMaxHeight()
            .testTag("preview-panel")
            .tvLiquidGlass(TvPanelShape, tint = TvColors.GlassPanel, elevationShadow = true)
            .clip(TvPanelShape)
            .padding(14.dp),
    ) {
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .testTag("preview-content"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (item == null) {
                Box(Modifier.fillMaxWidth().padding(top = TvSpacing.xl), contentAlignment = Alignment.Center) {
                    Text("选择文件后显示详情", color = TvColors.TextSecondary, style = TvType.body)
                }
                return@Column
            }
            MediaThumb(
                item = item,
                thumbnail = thumbnail,
                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 10f),
                shape = TvInputShape,
                onThumbnailVisible = onThumbnailVisible,
                onThumbnailHidden = onThumbnailHidden,
            )
            Column(verticalArrangement = Arrangement.spacedBy(TvSpacing.sm)) {
                Text(
                    text = item.name,
                    color = TvColors.TextPrimary,
                    style = TvType.rowTitle,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                TvChip(kindLabel(item.kind), accent = true)
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(TvColors.Divider))
            Column(verticalArrangement = Arrangement.spacedBy(TvSpacing.sm)) {
                val size = Formatters.size(item.size)
                if (size.isNotBlank()) TvMetaRow(TvIcons.Database, size)
                val time = Formatters.time(item.modifiedAtMillis)
                if (time.isNotBlank()) TvMetaRow(TvIcons.Timer, time)
                val metadataMatchesItem = metadata.itemKey == MainViewModel.thumbKey(item)
                val textSnippet = metadata.textSnippet
                when {
                    metadataMatchesItem && metadata.loading -> Row(
                        Modifier.fillMaxWidth().padding(top = TvSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
                    ) {
                        TvSpinner(size = TvSizes.icon)
                        Text("正在读取媒体信息…", color = TvColors.TextMuted, style = TvType.caption)
                    }
                    metadataMatchesItem && textSnippet != null -> Box(
                        Modifier
                            .fillMaxWidth()
                            .background(TvColors.GlassSunken, TvInputShape)
                            .padding(TvSpacing.md),
                    ) {
                        Text(
                            text = textSnippet,
                            color = TvColors.TextSecondary,
                            style = TvType.meta,
                            maxLines = 6,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    metadataMatchesItem && metadata.metadata.entries.isNotEmpty() -> metadata.metadata.entries.forEach { entry ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm)) {
                            Text(
                                text = entry.label,
                                modifier = Modifier.width(56.dp),
                                color = TvColors.Accent,
                                style = TvType.meta,
                                maxLines = 1,
                            )
                            Text(
                                text = entry.value,
                                modifier = Modifier.weight(1f),
                                color = TvColors.TextSecondary,
                                style = TvType.meta,
                                maxLines = 2,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun MediaThumb(
    item: FileItem,
    thumbnail: File?,
    modifier: Modifier,
    shape: androidx.compose.ui.graphics.Shape,
    onThumbnailVisible: (FileItem) -> Unit,
    onThumbnailHidden: (FileItem) -> Unit,
    focused: Boolean = false,
    compact: Boolean = false,
    fitCover: Boolean = item.kind == FileKind.Text,
) {
    DisposableEffect(item, thumbnail) {
        val requested = item.supportsThumbnail() && thumbnail == null
        if (requested) onThumbnailVisible(item)
        onDispose { if (requested) onThumbnailHidden(item) }
    }
    val model: Any? = thumbnail

    Box(
        modifier
            .clip(shape)
            .background(
                if (compact && focused) {
                    CompactFocusedThumbBrush
                } else {
                    kindBackgroundBrush(item.kind)
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (model != null) {
            if (fitCover && supportsNativeBackdropBlur()) {
                AsyncImage(
                    model = model,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize().blur(TvSpacing.lg),
                    contentScale = ContentScale.Crop,
                    alpha = 0.55f,
                )
            }
            AsyncImage(
                model = model,
                contentDescription = item.name,
                modifier = Modifier.fillMaxSize(),
                contentScale = if (fitCover) ContentScale.Fit else ContentScale.Crop,
            )
        } else {
            val motionEnabled = LocalTvMotionEnabled.current
            val placeholderIconColor by animateColorAsState(
                targetValue = when {
                    compact && focused -> TvColors.OnFocus
                    focused -> Color.White
                    else -> kindAccentTint(item.kind)
                },
                animationSpec = TvMotion.colorSpec(motionEnabled),
                label = "thumb-icon-tint",
            )
            Icon(
                imageVector = fileKindIcon(item.kind),
                contentDescription = kindLabel(item.kind),
                tint = placeholderIconColor,
                modifier = Modifier.size(if (compact) 20.dp else ThumbIconSize),
            )
            if (!compact && item.kind != FileKind.Directory) {
                val ext = item.name.substringAfterLast('.', "")
                    .takeIf { it.isNotEmpty() && it.length <= 5 && it != item.name }
                    ?.uppercase(Locale.ROOT)
                if (ext != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(6.dp)
                            .background(Color.Black.copy(alpha = 0.42f), TvPillShape)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = ext,
                            color = TvColors.TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

private fun kindBackgroundBrush(kind: FileKind): Brush = KindBackgroundBrushes.getValue(kind)

private fun kindAccentTint(kind: FileKind): Color = when (kind) {
    FileKind.Directory -> TvFileKindColors.DirectoryIcon
    FileKind.Audio -> TvFileKindColors.AudioIcon
    FileKind.Video -> TvFileKindColors.VideoIcon
    FileKind.Text -> TvFileKindColors.TextIcon
    FileKind.Image -> TvFileKindColors.ImageIcon
    FileKind.Other -> TvFileKindColors.OtherIcon
}

@Composable
internal fun LoadingPanel(label: String = "正在读取目录…") {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        repeat(8) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = TvSizes.rowMin)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TvSkeleton(Modifier.size(ListThumbSize))
                Column(
                    Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    TvSkeleton(Modifier.fillMaxWidth(0.55f).height(15.dp))
                    TvSkeleton(Modifier.fillMaxWidth(0.32f).height(12.dp))
                }
            }
        }
        Spacer(Modifier.weight(1f))
        Text(
            text = label,
            modifier = Modifier.align(Alignment.CenterHorizontally),
            color = TvColors.TextMuted,
            style = TvType.caption,
        )
        Spacer(Modifier.height(TvSpacing.md))
    }
}

@Composable
private fun ErrorPanel(cause: String) {
    Box(
        Modifier
            .fillMaxSize()
            .tvLiquidGlass(TvPanelShape, tint = TvColors.GlassPanel),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(TvSpacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(TvSpacing.sm),
        ) {
            Icon(
                imageVector = TvIcons.AlertTriangle,
                contentDescription = null,
                tint = TvColors.Error,
                modifier = Modifier.size(StateIconSize),
            )
            Text("连接或读取失败", color = TvColors.Error, style = TvType.sectionTitle)
            Text(cause, color = TvColors.TextPrimary, style = TvType.body)
            Text("点击右上角刷新按钮重试", color = TvColors.TextMuted, style = TvType.caption)
        }
    }
}

@Composable
internal fun EmptyState(icon: ImageVector, title: String, body: String, modifier: Modifier = Modifier) {
    Box(
        modifier.tvLiquidGlass(TvPanelShape, tint = TvColors.GlassPanel),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(TvSpacing.sm),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = TvColors.Accent,
                modifier = Modifier.size(StateIconSize),
            )
            Text(title, color = TvColors.TextPrimary, style = TvType.sectionTitle)
            Text(body, color = TvColors.TextSecondary, style = TvType.body)
        }
    }
}

@Composable
private fun SearchingState(modifier: Modifier) {
    Box(
        modifier.tvLiquidGlass(TvPanelShape, tint = TvColors.GlassPanel),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(TvSpacing.sm),
        ) {
            TvSpinner(size = TvSizes.iconLarge)
            Text("正在递归搜索", color = TvColors.TextPrimary, style = TvType.sectionTitle)
            Text("正在检索当前目录及其子目录。", color = TvColors.TextSecondary, style = TvType.body)
        }
    }
}

private fun metaEntries(item: FileItem): List<String> = buildList {
    if (item.kind == FileKind.Directory) {
        add(kindLabel(item.kind))
        Formatters.time(item.modifiedAtMillis).takeIf { it.isNotBlank() }?.let { add(it) }
    } else {
        Formatters.size(item.size).takeIf { it.isNotBlank() }?.let { add(it) }
        Formatters.time(item.modifiedAtMillis).takeIf { it.isNotBlank() }?.let { add(it) }
        add(kindLabel(item.kind))
    }
}

private fun gridMeta(item: FileItem): String = Formatters.size(item.size).ifBlank { kindLabel(item.kind) }

private fun kindLabel(kind: FileKind): String = when (kind) {
    FileKind.Directory -> "文件夹"
    FileKind.Image -> "图片"
    FileKind.Text -> "文本"
    FileKind.Audio -> "音频"
    FileKind.Video -> "视频"
    FileKind.Other -> "文件"
}

/** 每种文件类型对应的 Lucide 图标，列表/网格缩略图占位共用。 */
internal fun fileKindIcon(kind: FileKind): ImageVector = when (kind) {
    FileKind.Directory -> TvIcons.Folder
    FileKind.Image -> TvIcons.Image
    FileKind.Text -> TvIcons.FileText
    FileKind.Audio -> TvIcons.Disc
    FileKind.Video -> TvIcons.Film
    FileKind.Other -> TvIcons.File
}
