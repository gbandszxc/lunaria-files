package com.github.gbandszxc.lunariafiles.browser

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.webkit.WebViewCompat
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserSearchEngine
import com.github.gbandszxc.lunariafiles.data.persistence.WebBookmarkEntity
import com.github.gbandszxc.lunariafiles.data.persistence.WebBrowserRepository
import com.github.gbandszxc.lunariafiles.data.persistence.WebHistoryEntity
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvActionTone
import com.github.gbandszxc.lunariafiles.ui.components.TvChip
import com.github.gbandszxc.lunariafiles.ui.components.TvDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvMenuItem
import com.github.gbandszxc.lunariafiles.ui.components.TvTextField
import com.github.gbandszxc.lunariafiles.ui.components.tvClickable
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvControlShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvDialogShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvFocusStyle
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvPanelShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvSizes
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvBackdrop
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass
import com.github.gbandszxc.lunariafiles.ui.theme.tvLuminousFocus

private const val MAX_RECENT_HISTORY_ITEMS = 8
private const val BOOKMARK_COLUMNS = 4

/**
 * 网页浏览器极简光学玻璃主页（当活跃标签处于 `isHome == true` 时显示）：
 * - 顶部居中液态玻璃网址 / 搜索胶囊（输入框 + 前往 + 扫码输入 + WebView 内核状态）
 * - 4 列书签宫格（`OpticalFrame` 高亮，支持长按 / 菜单键管理）
 * - 最近访问历史列表（最多 8 条）与首次空态引导。
 */
@Composable
fun BrowserHomePage(
    bookmarks: List<WebBookmarkEntity>,
    history: List<WebHistoryEntity>,
    searchEngine: BrowserSearchEngine,
    controlsVisible: Boolean,
    onNavigate: (String) -> Unit,
    onOpenCompanion: () -> Unit,
    onRemoveBookmark: (String) -> Unit,
    onRemoveHistory: (String) -> Unit,
    onOpenTools: () -> Unit,
    onOpenBookmarksManager: () -> Unit,
    onOpenHistoryManager: () -> Unit,
    interactive: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    var query by remember { mutableStateOf("") }
    var bookmarkMenuTarget by remember { mutableStateOf<WebBookmarkEntity?>(null) }
    var historyMenuTarget by remember { mutableStateOf<WebHistoryEntity?>(null) }

    val webViewVersionLabel = remember(context) {
        val pkg = runCatching { WebViewCompat.getCurrentWebViewPackage(context) }.getOrNull()
        val version = pkg?.versionName?.substringBefore(' ')?.takeIf { it.isNotBlank() }
        if (version != null) "WebView 内核 $version" else "WebView 内核"
    }

    val recentHistory = remember(history) { history.take(MAX_RECENT_HISTORY_ITEMS) }
    val bookmarkRows = remember(bookmarks) { bookmarks.chunked(BOOKMARK_COLUMNS) }

    val toolsFocus = remember { FocusRequester() }
    val inputFocus = remember { FocusRequester() }
    val goFocus = remember { FocusRequester() }
    val companionFocus = remember { FocusRequester() }
    val firstBookmarkFocus = remember { FocusRequester() }
    val firstHistoryFocus = remember { FocusRequester() }
    val firstContentFocus = when {
        bookmarks.isNotEmpty() -> firstBookmarkFocus
        recentHistory.isNotEmpty() -> firstHistoryFocus
        else -> null
    }

    LaunchedEffect(controlsVisible, interactive) {
        if (interactive && !controlsVisible) {
            runCatching { inputFocus.requestFocus() }
        }
    }

    fun submitQuery() {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        keyboard?.hide()
        onNavigate(WebBrowserRepository.buildNavigateTarget(trimmed, searchEngine))
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .tvBackdrop(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 980.dp),
            contentPadding = PaddingValues(horizontal = TvSpacing.xxl, vertical = TvSpacing.xl),
            verticalArrangement = Arrangement.spacedBy(TvSpacing.lg),
        ) {
            item(key = "header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
                    ) {
                        Icon(
                            imageVector = TvIcons.Globe,
                            contentDescription = null,
                            tint = TvColors.Accent,
                            modifier = Modifier.size(26.dp),
                        )
                        Text(
                            text = "Lunaria Browser",
                            color = TvColors.TextPrimary,
                            style = TvType.pageTitle,
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
                    ) {
                        TvChip(text = webViewVersionLabel, accent = true)
                        TvChip(text = "按菜单键呼出控制台")
                        TvActionButton(
                            icon = TvIcons.Settings,
                            label = "工具",
                            onClick = onOpenTools,
                            labelMode = TvLabelMode.OnFocus,
                            modifier = Modifier
                                .focusRequester(toolsFocus)
                                .focusProperties {
                                    up = FocusRequester.Cancel
                                    down = companionFocus
                                },
                        )
                    }
                }
            }

            item(key = "search-capsule") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .tvLiquidGlass(
                            shape = TvDialogShape,
                            tint = TvColors.GlassFallbackOpaque,
                            elevationShadow = true,
                        )
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
                ) {
                    TvTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = "",
                        placeholder = "输入网址或搜索词（${searchEngine.label}）",
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Go,
                        containerModifier = Modifier
                            .weight(1f)
                            .onPreviewKeyEvent { event ->
                                when (event.key) {
                                    Key.DirectionDown -> {
                                        if (event.type == KeyEventType.KeyUp && firstContentFocus != null) {
                                            runCatching { firstContentFocus.requestFocus() }
                                        }
                                        true
                                    }
                                    Key.DirectionUp -> {
                                        if (event.type == KeyEventType.KeyUp) {
                                            runCatching { toolsFocus.requestFocus() }
                                        }
                                        true
                                    }
                                    else -> false
                                }
                            },
                        modifier = Modifier
                            .focusRequester(inputFocus)
                            .focusProperties {
                                up = toolsFocus
                                down = firstContentFocus ?: FocusRequester.Cancel
                                left = FocusRequester.Cancel
                                right = goFocus
                            },
                    )
                    TvActionButton(
                        icon = TvIcons.ArrowRight,
                        label = "前往",
                        onClick = ::submitQuery,
                        enabled = query.isNotBlank(),
                        tone = TvActionTone.Primary,
                        labelMode = TvLabelMode.Always,
                        modifier = Modifier
                            .focusRequester(goFocus)
                            .focusProperties {
                                up = toolsFocus
                                down = firstContentFocus ?: FocusRequester.Cancel
                                left = inputFocus
                                right = companionFocus
                            },
                    )
                    TvActionButton(
                        icon = TvIcons.QrCode,
                        label = "扫码输入",
                        onClick = onOpenCompanion,
                        labelMode = TvLabelMode.Always,
                        modifier = Modifier
                            .focusRequester(companionFocus)
                            .focusProperties {
                                up = toolsFocus
                                down = firstContentFocus ?: FocusRequester.Cancel
                                left = goFocus
                                right = FocusRequester.Cancel
                            },
                    )
                }
            }

            if (bookmarks.isEmpty() && recentHistory.isEmpty()) {
                item(key = "empty-state") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .tvLiquidGlass(TvPanelShape, tint = TvColors.GlassPanel)
                            .padding(TvSpacing.xxxl),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(TvSpacing.md),
                    ) {
                        Icon(
                            imageVector = TvIcons.Globe,
                            contentDescription = null,
                            tint = TvColors.Accent,
                            modifier = Modifier.size(40.dp),
                        )
                        Text(
                            text = "开始电视网页浏览",
                            color = TvColors.TextPrimary,
                            style = TvType.sectionTitle,
                        )
                        Text(
                            text = "在上方输入网址或关键词，或点击「扫码输入」通过手机快速发送链接；浏览中按遥控器菜单键可随时唤出控制岛与标签胶卷。",
                            color = TvColors.TextSecondary,
                            style = TvType.body,
                        )
                    }
                }
            }

            if (bookmarkRows.isNotEmpty()) {
                item(key = "bookmarks-header") {
                    SectionHeaderRow(
                        icon = TvIcons.BookmarkFilled,
                        title = "书签收藏",
                        countText = "${bookmarks.size} 项 · 长按或菜单键管理",
                        actionLabel = "管理书签",
                        onActionClick = onOpenBookmarksManager,
                    )
                }

                itemsIndexed(
                    items = bookmarkRows,
                    key = { rowIndex, row -> "bookmark-row-$rowIndex-${row.firstOrNull()?.url.orEmpty()}" },
                ) { rowIndex, row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
                    ) {
                        for (colIndex in 0 until BOOKMARK_COLUMNS) {
                            val bookmark = row.getOrNull(colIndex)
                            if (bookmark != null) {
                                val tileModifier = Modifier
                                    .weight(1f)
                                    .then(
                                        if (rowIndex == 0 && colIndex == 0) {
                                            Modifier.focusRequester(firstBookmarkFocus)
                                        } else {
                                            Modifier
                                        },
                                    )
                                    .focusProperties {
                                        if (rowIndex == 0) up = inputFocus
                                        if (rowIndex == bookmarkRows.lastIndex && recentHistory.isEmpty()) {
                                            down = FocusRequester.Cancel
                                        }
                                    }
                                BookmarkGridTile(
                                    bookmark = bookmark,
                                    onClick = { onNavigate(bookmark.url) },
                                    onLongClick = { bookmarkMenuTarget = bookmark },
                                    modifier = tileModifier,
                                )
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }

            if (recentHistory.isNotEmpty()) {
                item(key = "history-header") {
                    SectionHeaderRow(
                        icon = TvIcons.History,
                        title = "最近访问",
                        countText = "最近 ${recentHistory.size} 条",
                        actionLabel = "全部历史",
                        onActionClick = onOpenHistoryManager,
                    )
                }

                itemsIndexed(
                    items = recentHistory,
                    key = { _, entry -> "history-${entry.url}" },
                ) { index, entry ->
                    val rowModifier = Modifier
                        .fillMaxWidth()
                        .then(if (index == 0) Modifier.focusRequester(firstHistoryFocus) else Modifier)
                        .focusProperties {
                            if (index == 0 && bookmarkRows.isEmpty()) up = inputFocus
                            if (index == recentHistory.lastIndex) down = FocusRequester.Cancel
                        }
                    RecentHistoryRow(
                        entry = entry,
                        onClick = { onNavigate(entry.url) },
                        onLongClick = { historyMenuTarget = entry },
                        modifier = rowModifier,
                    )
                }
            }
        }
    }

    bookmarkMenuTarget?.let { target ->
        TvDialog(
            visible = true,
            onDismissRequest = { bookmarkMenuTarget = null },
            title = target.title.ifBlank { target.url },
            icon = TvIcons.BookmarkFilled,
            titleMaxLines = 1,
            content = {
                Text(
                    text = target.url,
                    color = TvColors.TextSecondary,
                    style = TvType.meta,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(TvSpacing.md))
                TvMenuItem(
                    icon = TvIcons.Globe,
                    label = "打开网页",
                    onClick = {
                        bookmarkMenuTarget = null
                        onNavigate(target.url)
                    },
                )
                TvMenuItem(
                    icon = TvIcons.Trash2,
                    label = "移除书签",
                    onClick = {
                        bookmarkMenuTarget = null
                        onRemoveBookmark(target.url)
                    },
                )
            },
            actions = {
                TvActionButton(
                    icon = null,
                    label = "取消",
                    onClick = { bookmarkMenuTarget = null },
                )
            },
        )
    }

    historyMenuTarget?.let { target ->
        TvDialog(
            visible = true,
            onDismissRequest = { historyMenuTarget = null },
            title = target.title.ifBlank { target.url },
            icon = TvIcons.History,
            titleMaxLines = 1,
            content = {
                Text(
                    text = target.url,
                    color = TvColors.TextSecondary,
                    style = TvType.meta,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(TvSpacing.md))
                TvMenuItem(
                    icon = TvIcons.Globe,
                    label = "打开网页",
                    onClick = {
                        historyMenuTarget = null
                        onNavigate(target.url)
                    },
                )
                TvMenuItem(
                    icon = TvIcons.Trash2,
                    label = "删除该条记录",
                    onClick = {
                        historyMenuTarget = null
                        onRemoveHistory(target.url)
                    },
                )
            },
            actions = {
                TvActionButton(
                    icon = null,
                    label = "取消",
                    onClick = { historyMenuTarget = null },
                )
            },
        )
    }
}

@Composable
private fun SectionHeaderRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    countText: String,
    actionLabel: String,
    onActionClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = TvColors.Accent,
                modifier = Modifier.size(TvSizes.iconLarge),
            )
            Text(
                text = title,
                color = TvColors.TextPrimary,
                style = TvType.sectionTitle,
            )
            Text(
                text = countText,
                color = TvColors.TextMuted,
                style = TvType.meta,
            )
        }
        TvActionButton(
            icon = null,
            label = actionLabel,
            onClick = onActionClick,
            compact = true,
            tone = TvActionTone.Ghost,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookmarkGridTile(
    bookmark: WebBookmarkEntity,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val host = remember(bookmark.url) { extractHost(bookmark.url).ifBlank { bookmark.url } }
    val title = bookmark.title.ifBlank { host }

    Column(
        modifier = modifier
            .height(94.dp)
            .tvLuminousFocus(
                shape = TvControlShape,
                focused = focused,
                style = TvFocusStyle.OpticalFrame,
                idleTint = TvColors.GlassPanel,
                idleRimColor = TvColors.OutlineVariant,
                idleRimWidth = 0.75.dp,
                scaleOnFocus = 1.04f,
                elevationShadow = true,
            )
            .clip(TvControlShape)
            .onFocusChanged { focused = it.isFocused }
            .tvClickable(
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = "$title $host"
            }
            .padding(TvSpacing.md),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
        ) {
            Icon(
                imageVector = TvIcons.Globe,
                contentDescription = null,
                tint = if (focused) Color.White else TvColors.Accent,
                modifier = Modifier.size(TvSizes.icon),
            )
            Text(
                text = host,
                color = if (focused) TvColors.TextPrimary else TvColors.TextMuted,
                style = TvType.caption,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = title,
            modifier = Modifier
                .fillMaxWidth()
                .then(if (focused) Modifier.basicMarquee(iterations = Int.MAX_VALUE) else Modifier),
            color = if (focused) Color.White else TvColors.TextPrimary,
            style = TvType.gridTitle,
            maxLines = 1,
            overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecentHistoryRow(
    entry: WebHistoryEntity,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val host = remember(entry.url) { extractHost(entry.url).ifBlank { entry.url } }
    val title = entry.title.ifBlank { host }

    Row(
        modifier = modifier
            .height(TvSizes.rowMin)
            .tvLuminousFocus(
                shape = TvControlShape,
                focused = focused,
                style = TvFocusStyle.LuminousPill,
                idleTint = TvColors.GlassItem,
                idleRimColor = TvColors.OutlineVariant,
                idleRimWidth = 0.75.dp,
                scaleOnFocus = 1.015f,
            )
            .clip(TvControlShape)
            .onFocusChanged { focused = it.isFocused }
            .tvClickable(
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = "$title $host"
            }
            .padding(horizontal = TvSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
    ) {
        Icon(
            imageVector = TvIcons.Globe,
            contentDescription = null,
            tint = if (focused) TvColors.OnFocus else TvColors.Accent,
            modifier = Modifier.size(TvSizes.icon),
        )
        Text(
            text = title,
            modifier = Modifier
                .weight(1f)
                .then(if (focused) Modifier.basicMarquee(iterations = Int.MAX_VALUE) else Modifier),
            color = if (focused) TvColors.OnFocus else TvColors.TextPrimary,
            style = TvType.rowTitle,
            maxLines = 1,
            overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(TvSpacing.sm))
        Text(
            text = host,
            color = if (focused) TvColors.OnFocusMuted else TvColors.TextSecondary,
            style = TvType.meta,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 260.dp),
        )
    }
}
