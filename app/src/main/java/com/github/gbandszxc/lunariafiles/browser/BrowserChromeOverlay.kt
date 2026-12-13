package com.github.gbandszxc.lunariafiles.browser

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.webkit.WebViewCompat
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserNavMode
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserPluginOptions
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserSearchEngine
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserUserAgent
import com.github.gbandszxc.lunariafiles.data.persistence.WebBrowserRepository
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvActionTone
import com.github.gbandszxc.lunariafiles.ui.components.TvDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvMenuItem
import com.github.gbandszxc.lunariafiles.ui.components.TvMetaRow
import com.github.gbandszxc.lunariafiles.ui.components.TvPercentagePicker
import com.github.gbandszxc.lunariafiles.ui.components.TvSegmentedOption
import com.github.gbandszxc.lunariafiles.ui.components.TvSegmentedPill
import com.github.gbandszxc.lunariafiles.ui.components.TvTextField
import com.github.gbandszxc.lunariafiles.ui.components.TvToggle
import com.github.gbandszxc.lunariafiles.ui.components.tvClickable
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvControlShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvFocusStyle
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvPanelShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvPillShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvSizes
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass
import com.github.gbandszxc.lunariafiles.ui.theme.tvLuminousFocus

private val TabCardWidth = 176.dp
private val TabCardHeight = 92.dp

/**
 * 浏览器悬浮控制台浮层：
 * - 顶部悬浮液态玻璃控制岛（高不透明防 GPU 实时模糊：`TvColors.GlassFallbackOpaque`）
 * - 底部悬浮液态玻璃标签胶卷栏（176x92 预览卡片 + 新建标签 + 关闭控制台）。
 */
@Composable
fun BrowserChromeOverlay(
    tabs: List<BrowserTabState>,
    activeTab: BrowserTabState,
    effectiveNavMode: BrowserNavMode,
    isBookmarked: Boolean,
    searchEngine: BrowserSearchEngine,
    sniffedVideoCount: Int,
    onHome: () -> Unit,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onReloadOrStop: () -> Unit,
    onNavigate: (String) -> Unit,
    onOpenCompanion: () -> Unit,
    onCycleNavMode: () -> Unit,
    onToggleBookmark: () -> Unit,
    onReadabilityClick: () -> Unit,
    onOpenSniffedVideo: () -> Unit,
    onOpenTools: () -> Unit,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onNewTab: () -> Unit,
    onCloseControls: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    var addressText by remember(activeTab.id) {
        mutableStateOf(if (activeTab.isHome) "" else activeTab.url)
    }
    var addressFocused by remember { mutableStateOf(false) }

    LaunchedEffect(activeTab.id, activeTab.url, activeTab.isHome) {
        if (!addressFocused) {
            addressText = if (activeTab.isHome) "" else activeTab.url
        }
    }

    val homeFocus = remember { FocusRequester() }
    val backFocus = remember { FocusRequester() }
    val forwardFocus = remember { FocusRequester() }
    val reloadFocus = remember { FocusRequester() }
    val addressFocus = remember { FocusRequester() }
    val goFocus = remember { FocusRequester() }
    val companionFocus = remember { FocusRequester() }
    val navModeFocus = remember { FocusRequester() }
    val bookmarkFocus = remember { FocusRequester() }
    val readabilityFocus = remember { FocusRequester() }
    val sniffFocus = remember { FocusRequester() }
    val toolsFocus = remember { FocusRequester() }
    val filmstripFocus = remember { FocusRequester() }
    val newTabFocus = remember { FocusRequester() }
    val closeControlsFocus = remember { FocusRequester() }

    val filmstripState = rememberLazyListState()
    val activeTabIndex = tabs.indexOfFirst { it.id == activeTab.id }.coerceAtLeast(0)

    LaunchedEffect(Unit) {
        runCatching {
            if (activeTab.isHome) addressFocus.requestFocus() else reloadFocus.requestFocus()
        }
    }

    LaunchedEffect(activeTab.id, tabs.size) {
        if (activeTabIndex in tabs.indices) {
            filmstripState.animateScrollToItem(activeTabIndex)
        }
    }

    fun submitAddress() {
        val raw = addressText.trim()
        if (raw.isEmpty()) return
        keyboard?.hide()
        onNavigate(WebBrowserRepository.buildNavigateTarget(raw, searchEngine))
    }

    val navModeIcon = when (effectiveNavMode) {
        BrowserNavMode.MagneticCursor -> TvIcons.MousePointer
        BrowserNavMode.SpatialFocus -> TvIcons.Compass
        BrowserNavMode.ScrollReader -> TvIcons.BookOpen
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.28f))
            .pointerInput(Unit) {
                detectTapGestures { onCloseControls() }
            },
    ) {
        // 顶部悬浮液态玻璃控制岛
        BoxWithConstraints(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = TvSpacing.xl, vertical = TvSpacing.md)
                .pointerInput(Unit) { detectTapGestures { } },
        ) {
            val showAlwaysNavLabel = maxWidth >= 840.dp || (maxWidth >= 760.dp && sniffedVideoCount == 0)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .tvLiquidGlass(
                        shape = TvPanelShape,
                        tint = TvColors.GlassFallbackOpaque,
                        elevationShadow = true,
                    )
                    .padding(horizontal = TvSpacing.md, vertical = TvSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TvActionButton(
                    icon = TvIcons.Home,
                    label = "主页",
                    onClick = onHome,
                    labelMode = TvLabelMode.Never,
                    modifier = Modifier
                        .focusRequester(homeFocus)
                        .focusProperties {
                            up = FocusRequester.Cancel
                            down = filmstripFocus
                            left = FocusRequester.Cancel
                            right = backFocus
                        },
                )
                TvActionButton(
                    icon = TvIcons.ArrowLeft,
                    label = "后退",
                    onClick = onBack,
                    enabled = activeTab.canGoBack,
                    labelMode = TvLabelMode.Never,
                    modifier = Modifier
                        .focusRequester(backFocus)
                        .focusProperties {
                            up = FocusRequester.Cancel
                            down = filmstripFocus
                            left = homeFocus
                            right = forwardFocus
                        },
                )
                TvActionButton(
                    icon = TvIcons.ArrowRight,
                    label = "前进",
                    onClick = onForward,
                    enabled = activeTab.canGoForward,
                    labelMode = TvLabelMode.Never,
                    modifier = Modifier
                        .focusRequester(forwardFocus)
                        .focusProperties {
                            up = FocusRequester.Cancel
                            down = filmstripFocus
                            left = backFocus
                            right = reloadFocus
                        },
                )
                TvActionButton(
                    icon = if (activeTab.isLoading) TvIcons.X else TvIcons.RefreshCw,
                    label = if (activeTab.isLoading) "停止加载" else "刷新页面",
                    onClick = onReloadOrStop,
                    enabled = !activeTab.isHome,
                    labelMode = TvLabelMode.Never,
                    modifier = Modifier
                        .focusRequester(reloadFocus)
                        .focusProperties {
                            up = FocusRequester.Cancel
                            down = filmstripFocus
                            left = forwardFocus
                            right = addressFocus
                        },
                )

                TvTextField(
                    value = addressText,
                    onValueChange = { addressText = it },
                    label = "",
                    placeholder = "输入网址或搜索内容",
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Go,
                    containerModifier = Modifier
                        .weight(1f)
                        .onPreviewKeyEvent { event ->
                            when (event.key) {
                                Key.DirectionDown -> {
                                    if (event.type == KeyEventType.KeyUp) {
                                        runCatching { filmstripFocus.requestFocus() }
                                    }
                                    true
                                }
                                Key.DirectionUp -> true
                                else -> false
                            }
                        },
                    modifier = Modifier
                        .focusRequester(addressFocus)
                        .onFocusChanged { addressFocused = it.isFocused }
                        .focusProperties {
                            up = FocusRequester.Cancel
                            down = filmstripFocus
                            left = reloadFocus
                            right = goFocus
                        },
                )

                TvActionButton(
                    icon = TvIcons.ArrowRight,
                    label = "前往",
                    onClick = ::submitAddress,
                    enabled = addressText.isNotBlank(),
                    tone = TvActionTone.Primary,
                    labelMode = TvLabelMode.OnFocus,
                    modifier = Modifier
                        .focusRequester(goFocus)
                        .focusProperties {
                            up = FocusRequester.Cancel
                            down = filmstripFocus
                            left = addressFocus
                            right = companionFocus
                        },
                )

                TvActionButton(
                    icon = TvIcons.QrCode,
                    label = "手机协作",
                    onClick = onOpenCompanion,
                    labelMode = TvLabelMode.OnFocus,
                    modifier = Modifier
                        .focusRequester(companionFocus)
                        .focusProperties {
                            up = FocusRequester.Cancel
                            down = filmstripFocus
                            left = goFocus
                            right = navModeFocus
                        },
                )

                TvActionButton(
                    icon = navModeIcon,
                    label = effectiveNavMode.label,
                    onClick = onCycleNavMode,
                    labelMode = if (showAlwaysNavLabel) TvLabelMode.Always else TvLabelMode.OnFocus,
                    modifier = Modifier
                        .focusRequester(navModeFocus)
                        .focusProperties {
                            up = FocusRequester.Cancel
                            down = filmstripFocus
                            left = companionFocus
                            right = bookmarkFocus
                        },
                )

                TvActionButton(
                    icon = if (isBookmarked) TvIcons.BookmarkFilled else TvIcons.Bookmark,
                    label = if (isBookmarked) "取消书签" else "添加书签",
                    onClick = onToggleBookmark,
                    enabled = !activeTab.isHome && activeTab.url.isNotBlank() && !activeTab.isLocalHtml,
                    selected = isBookmarked,
                    labelMode = TvLabelMode.Never,
                    modifier = Modifier
                        .focusRequester(bookmarkFocus)
                        .focusProperties {
                            up = FocusRequester.Cancel
                            down = filmstripFocus
                            left = navModeFocus
                            right = readabilityFocus
                        },
                )

                TvActionButton(
                    icon = TvIcons.BookOpen,
                    label = "净化阅读",
                    onClick = onReadabilityClick,
                    enabled = !activeTab.isHome,
                    labelMode = TvLabelMode.OnFocus,
                    modifier = Modifier
                        .focusRequester(readabilityFocus)
                        .focusProperties {
                            up = FocusRequester.Cancel
                            down = filmstripFocus
                            left = bookmarkFocus
                            right = if (sniffedVideoCount > 0) sniffFocus else toolsFocus
                        },
                )

                if (sniffedVideoCount > 0) {
                    TvActionButton(
                        icon = TvIcons.Film,
                        label = if (sniffedVideoCount > 1) "原生播放 $sniffedVideoCount" else "原生播放",
                        onClick = onOpenSniffedVideo,
                        tone = TvActionTone.Primary,
                        labelMode = TvLabelMode.Always,
                        modifier = Modifier
                            .focusRequester(sniffFocus)
                            .focusProperties {
                                up = FocusRequester.Cancel
                                down = filmstripFocus
                                left = readabilityFocus
                                right = toolsFocus
                            },
                    )
                }

                TvActionButton(
                    icon = TvIcons.Settings,
                    label = "工具",
                    onClick = onOpenTools,
                    labelMode = TvLabelMode.OnFocus,
                    modifier = Modifier
                        .focusRequester(toolsFocus)
                        .focusProperties {
                            up = FocusRequester.Cancel
                            down = filmstripFocus
                            left = if (sniffedVideoCount > 0) sniffFocus else readabilityFocus
                            right = FocusRequester.Cancel
                        },
                )
            }
        }

        // 底部悬浮液态玻璃标签胶卷栏
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = TvSpacing.xl, vertical = TvSpacing.md)
                .pointerInput(Unit) { detectTapGestures { } }
                .tvLiquidGlass(
                    shape = TvPanelShape,
                    tint = TvColors.GlassFallbackOpaque,
                    elevationShadow = true,
                )
                .padding(TvSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
        ) {
            LazyRow(
                state = filmstripState,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                itemsIndexed(tabs, key = { _, item -> item.id }) { index, tab ->
                    val isActive = tab.id == activeTab.id
                    val cardModifier = Modifier
                        .then(if (isActive || (activeTabIndex == 0 && index == 0)) Modifier.focusRequester(filmstripFocus) else Modifier)
                        .focusProperties {
                            up = reloadFocus
                            down = FocusRequester.Cancel
                            if (index == tabs.lastIndex) right = newTabFocus
                        }
                    TabFilmstripCard(
                        tab = tab,
                        isActive = isActive,
                        onSelect = { onSelectTab(tab.id) },
                        onClose = { onCloseTab(tab.id) },
                        modifier = cardModifier,
                    )
                }
            }

            Column(
                verticalArrangement = Arrangement.spacedBy(TvSpacing.sm),
                horizontalAlignment = Alignment.End,
            ) {
                TvActionButton(
                    icon = TvIcons.Plus,
                    label = "新建标签",
                    onClick = onNewTab,
                    tone = TvActionTone.Primary,
                    labelMode = TvLabelMode.Always,
                    modifier = Modifier
                        .focusRequester(newTabFocus)
                        .focusProperties {
                            up = toolsFocus
                            down = closeControlsFocus
                            left = filmstripFocus
                            right = FocusRequester.Cancel
                        },
                )
                TvActionButton(
                    icon = TvIcons.X,
                    label = "关闭控制台",
                    onClick = onCloseControls,
                    labelMode = TvLabelMode.Always,
                    modifier = Modifier
                        .focusRequester(closeControlsFocus)
                        .focusProperties {
                            up = newTabFocus
                            down = FocusRequester.Cancel
                            left = filmstripFocus
                            right = FocusRequester.Cancel
                        },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TabFilmstripCard(
    tab: BrowserTabState,
    isActive: Boolean,
    onSelect: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val touchPressed by interactionSource.collectIsPressedAsState()
    var keyPressed by remember { mutableStateOf(false) }
    val pressed = touchPressed || keyPressed
    val displayTitle = tab.title.ifBlank { if (tab.isHome) "新标签页" else tab.url }

    Box(
        modifier = modifier
            .size(width = TabCardWidth, height = TabCardHeight)
            .tvLuminousFocus(
                shape = TvControlShape,
                focused = focused,
                pressed = pressed,
                style = TvFocusStyle.OpticalFrame,
                idleTint = TvColors.Surface,
                idleRimColor = if (isActive) TvColors.Accent else TvColors.OutlineVariant,
                idleRimWidth = if (isActive) 1.5.dp else 0.75.dp,
                scaleOnFocus = 1.05f,
                elevationShadow = true,
            )
            .clip(TvControlShape)
            .onFocusChanged { focused = it.isFocused }
            .tvClickable(
                role = Role.Tab,
                onClick = onSelect,
                onLongClick = onClose,
                menuOpensLongClick = true,
                interactionSource = interactionSource,
                onKeyPressChange = { keyPressed = it },
            )
            .semantics(mergeDescendants = true) {
                contentDescription = "$displayTitle${if (isActive) " 当前标签" else ""} 长按或按菜单键关闭"
                selected = isActive
            },
    ) {
        if (tab.thumbnail != null) {
            Image(
                bitmap = tab.thumbnail,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(TvColors.Surface),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (tab.isHome) TvIcons.Home else TvIcons.Globe,
                    contentDescription = null,
                    tint = if (isActive) TvColors.Accent else TvColors.TextSecondary,
                    modifier = Modifier.size(24.dp),
                )
            }
        }

        // 底部可读暗幕渐变与标题
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.85f),
                    ),
                )
                .padding(horizontal = TvSpacing.sm, vertical = 6.dp),
        ) {
            Text(
                text = displayTitle,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (focused) Modifier.basicMarquee(iterations = Int.MAX_VALUE) else Modifier),
                color = Color.White,
                style = TvType.caption,
                maxLines = 1,
                overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
            )
        }

        // 当前标签徽章
        if (isActive) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .clip(TvPillShape)
                    .background(TvColors.Accent)
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            ) {
                Text(
                    text = "当前",
                    color = TvColors.OnFocus,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }

        // 触屏 / 鼠标快捷关闭按钮（遥控器可通过菜单键或长按确认键关闭）
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp)
                .size(22.dp)
                .clip(TvPillShape)
                .background(TvColors.GlassOverlay)
                .clickable(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = TvIcons.X,
                contentDescription = "关闭标签页",
                tint = TvColors.TextPrimary,
                modifier = Modifier.size(12.dp),
            )
        }
    }
}

/**
 * 浏览器「更多工具」液态玻璃弹窗：
 * 包含页面缩放、UA 切换、广告拦截、扩展管理入口、本地 HTML 源码回退与 WebView 内核信息。
 */
@Composable
internal fun BrowserToolsDialog(
    visible: Boolean,
    tab: BrowserTabState,
    effectiveZoomPercent: Int,
    effectiveUserAgent: BrowserUserAgent,
    effectiveAdBlockEnabled: Boolean,
    onDismissRequest: () -> Unit,
    onZoomPercentChange: (Int) -> Unit,
    onUserAgentChange: (BrowserUserAgent) -> Unit,
    onAdBlockChange: (Boolean) -> Unit,
    onOpenBookmarksManager: () -> Unit,
    onOpenHistoryManager: () -> Unit,
    onOpenSiteSettings: () -> Unit,
    onOpenDownloadsManager: () -> Unit,
    onOpenLocalHtmlAsText: () -> Unit,
) {
    if (!visible) return

    val context = LocalContext.current
    val webViewSummary = remember(context) {
        val pkg = runCatching { WebViewCompat.getCurrentWebViewPackage(context) }.getOrNull()
        val pkgName = pkg?.packageName ?: "系统 WebView"
        val version = pkg?.versionName?.takeIf { it.isNotBlank() } ?: "未知版本"
        "$pkgName · $version · 硬件加速已开启"
    }
    val host = remember(tab.url) { extractHost(tab.url) }

    TvDialog(
        visible = true,
        onDismissRequest = onDismissRequest,
        title = "网页工具",
        icon = TvIcons.Settings,
        width = 520.dp,
        content = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(TvSpacing.md),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(TvSpacing.xs)) {
                    Text(
                        text = "页面缩放",
                        color = TvColors.TextSecondary,
                        style = TvType.label,
                    )
                    TvPercentagePicker(
                        value = effectiveZoomPercent,
                        range = BrowserPluginOptions.ZOOM_RANGE,
                        onValueChange = onZoomPercentChange,
                        decreaseLabel = "缩小页面",
                        increaseLabel = "放大页面",
                        trailingAction = {
                            TvActionButton(
                                icon = null,
                                label = "重置 100%",
                                onClick = { onZoomPercentChange(BrowserPluginOptions.DEFAULT_ZOOM_PERCENT) },
                                enabled = effectiveZoomPercent != BrowserPluginOptions.DEFAULT_ZOOM_PERCENT,
                                compact = true,
                            )
                        },
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(TvSpacing.xs)) {
                    Text(
                        text = "浏览器标识",
                        color = TvColors.TextSecondary,
                        style = TvType.label,
                    )
                    TvSegmentedPill(
                        options = listOf(
                            BrowserUserAgent.Desktop to "桌面",
                            BrowserUserAgent.Mobile to "移动",
                            BrowserUserAgent.Tv to "电视",
                        ).map { (ua, shortLabel) ->
                            TvSegmentedOption(
                                label = shortLabel,
                                selected = effectiveUserAgent == ua,
                                onClick = { onUserAgentChange(ua) },
                                contentDescription = ua.label,
                            )
                        },
                    )
                }

                TvToggle(
                    checked = effectiveAdBlockEnabled,
                    onCheckedChange = onAdBlockChange,
                    label = if (host.isNotBlank()) "广告拦截（$host）" else "广告拦截",
                    modifier = Modifier.fillMaxWidth(),
                )

                Column(verticalArrangement = Arrangement.spacedBy(TvSpacing.xs)) {
                    TvMenuItem(
                        icon = TvIcons.Bookmark,
                        label = "书签管理",
                        onClick = {
                            onDismissRequest()
                            onOpenBookmarksManager()
                        },
                    )
                    TvMenuItem(
                        icon = TvIcons.History,
                        label = "浏览历史",
                        onClick = {
                            onDismissRequest()
                            onOpenHistoryManager()
                        },
                    )
                    TvMenuItem(
                        icon = TvIcons.Globe,
                        label = "站点设置",
                        trailing = host.ifBlank { "全局默认" },
                        onClick = {
                            onDismissRequest()
                            onOpenSiteSettings()
                        },
                    )
                    TvMenuItem(
                        icon = TvIcons.Download,
                        label = "下载管理",
                        onClick = {
                            onDismissRequest()
                            onOpenDownloadsManager()
                        },
                    )
                    if (tab.isLocalHtml) {
                        TvMenuItem(
                            icon = TvIcons.FileText,
                            label = "以文本 / 源码打开",
                            trailing = tab.localFileName,
                            onClick = {
                                onDismissRequest()
                                onOpenLocalHtmlAsText()
                            },
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .tvLiquidGlass(TvControlShape, tint = TvColors.GlassItem, drawRim = false)
                        .padding(horizontal = TvSpacing.md, vertical = TvSpacing.sm),
                ) {
                    TvMetaRow(
                        icon = TvIcons.Info,
                        text = webViewSummary,
                    )
                }
            }
        },
        actions = {
            TvActionButton(
                icon = null,
                label = "关闭",
                onClick = onDismissRequest,
                tone = TvActionTone.Primary,
            )
        },
    )
}
