package com.github.gbandszxc.lunariafiles.browser

import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserNavMode
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserPluginOptions
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserUserAgent
import com.github.gbandszxc.lunariafiles.data.persistence.WebBookmarkEntity
import com.github.gbandszxc.lunariafiles.data.persistence.WebHistoryEntity
import com.github.gbandszxc.lunariafiles.data.persistence.WebSitePreferenceEntity
import com.github.gbandszxc.lunariafiles.domain.Formatters
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvActionTone
import com.github.gbandszxc.lunariafiles.ui.components.TvChip
import com.github.gbandszxc.lunariafiles.ui.components.TvDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvMenuItem
import com.github.gbandszxc.lunariafiles.ui.components.TvMetaRow
import com.github.gbandszxc.lunariafiles.ui.components.TvPercentagePicker
import com.github.gbandszxc.lunariafiles.ui.components.TvSegmentedOption
import com.github.gbandszxc.lunariafiles.ui.components.TvSegmentedPill
import com.github.gbandszxc.lunariafiles.ui.components.TvTextField
import com.github.gbandszxc.lunariafiles.ui.components.tvClickable
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvControlShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvFocusStyle
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvPanelShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvSizes
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass
import com.github.gbandszxc.lunariafiles.ui.theme.tvLuminousFocus
import java.util.Locale

private val LibraryListMaxHeight = 330.dp
private val LibraryRowHeight = 62.dp

/**
 * 浏览器书签管理液态玻璃弹窗：
 * 支持一键收藏当前网页、D-pad 点击打开书签、行内/菜单编辑标题与删除，并在空态下给出明确引导。
 */
@Composable
internal fun BrowserBookmarksDialog(
    visible: Boolean,
    bookmarks: List<WebBookmarkEntity>,
    currentUrl: String = "",
    currentTitle: String = "",
    onDismissRequest: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onAddBookmark: (url: String, title: String) -> Unit,
    onEditBookmarkTitle: (url: String, title: String) -> Unit,
    onRemoveBookmark: (url: String) -> Unit,
) {
    if (!visible) return

    val trimmedCurrentUrl = remember(currentUrl) { currentUrl.trim() }
    val resolvedCurrentTitle = remember(currentTitle, trimmedCurrentUrl) {
        currentTitle.trim().ifBlank { formatUrlHostAndPath(trimmedCurrentUrl) }
    }
    val canBookmarkCurrent = remember(trimmedCurrentUrl, bookmarks) {
        isBookmarkableUrl(trimmedCurrentUrl) && bookmarks.none { it.url == trimmedCurrentUrl }
    }

    var menuTarget by remember { mutableStateOf<WebBookmarkEntity?>(null) }
    var editingTarget by remember { mutableStateOf<WebBookmarkEntity?>(null) }
    var pendingFocusUrl by remember { mutableStateOf<String?>(null) }
    var returnFocusUrl by remember { mutableStateOf<String?>(null) }
    var previousCanBookmark by remember { mutableStateOf(canBookmarkCurrent) }

    val quickAddFocus = remember { FocusRequester() }
    val firstRowFocus = remember { FocusRequester() }
    val closeFocus = remember { FocusRequester() }
    val rowRequesters = remember { mutableStateMapOf<String, FocusRequester>() }

    LaunchedEffect(Unit) {
        runCatching {
            when {
                bookmarks.isNotEmpty() -> firstRowFocus.requestFocus()
                canBookmarkCurrent -> quickAddFocus.requestFocus()
                else -> closeFocus.requestFocus()
            }
        }
    }

    LaunchedEffect(bookmarks, canBookmarkCurrent) {
        val targetUrl = pendingFocusUrl
        if (targetUrl != null) {
            pendingFocusUrl = null
            val target = rowRequesters[targetUrl]
            runCatching {
                when {
                    target != null -> target.requestFocus()
                    bookmarks.isNotEmpty() -> firstRowFocus.requestFocus()
                    canBookmarkCurrent -> quickAddFocus.requestFocus()
                    else -> closeFocus.requestFocus()
                }
            }
        } else if (previousCanBookmark && !canBookmarkCurrent) {
            runCatching {
                if (bookmarks.isNotEmpty()) {
                    (rowRequesters[trimmedCurrentUrl] ?: firstRowFocus).requestFocus()
                } else {
                    closeFocus.requestFocus()
                }
            }
        }
        previousCanBookmark = canBookmarkCurrent
    }

    LaunchedEffect(menuTarget, editingTarget) {
        if (menuTarget == null && editingTarget == null) {
            val targetUrl = returnFocusUrl ?: return@LaunchedEffect
            returnFocusUrl = null
            runCatching {
                when {
                    rowRequesters[targetUrl] != null -> rowRequesters[targetUrl]?.requestFocus()
                    bookmarks.isNotEmpty() -> firstRowFocus.requestFocus()
                    canBookmarkCurrent -> quickAddFocus.requestFocus()
                    else -> closeFocus.requestFocus()
                }
            }
        }
    }

    fun deleteWithRefocus(index: Int, bookmark: WebBookmarkEntity) {
        pendingFocusUrl = bookmarks.getOrNull(index + 1)?.url
            ?: bookmarks.getOrNull(index - 1)?.url
            ?: ""
        onRemoveBookmark(bookmark.url)
    }

    TvDialog(
        visible = true,
        onDismissRequest = onDismissRequest,
        title = "书签管理",
        icon = TvIcons.BookmarkFilled,
        width = 610.dp,
        titleTrailing = {
            Text(
                text = "${bookmarks.size} 项",
                color = TvColors.TextSecondary,
                style = TvType.meta,
                maxLines = 1,
            )
        },
        content = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(TvSpacing.sm),
            ) {
                if (canBookmarkCurrent) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .tvLiquidGlass(TvControlShape, tint = TvColors.GlassItem)
                            .padding(horizontal = TvSpacing.md, vertical = TvSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = resolvedCurrentTitle,
                                color = TvColors.TextPrimary,
                                style = TvType.label,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = formatUrlHostAndPath(trimmedCurrentUrl),
                                color = TvColors.TextSecondary,
                                style = TvType.caption,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TvActionButton(
                            icon = TvIcons.Bookmark,
                            label = "收藏当前页",
                            onClick = { onAddBookmark(trimmedCurrentUrl, resolvedCurrentTitle) },
                            tone = TvActionTone.Primary,
                            labelMode = TvLabelMode.Always,
                            modifier = Modifier
                                .focusRequester(quickAddFocus)
                                .focusProperties {
                                    up = FocusRequester.Cancel
                                    left = FocusRequester.Cancel
                                    right = FocusRequester.Cancel
                                    if (bookmarks.isEmpty()) down = closeFocus
                                },
                        )
                    }
                }

                if (bookmarks.isEmpty()) {
                    LibraryEmptyState(
                        icon = TvIcons.Bookmark,
                        title = "暂无书签",
                        message = if (canBookmarkCurrent) {
                            "点击上方「收藏当前页」保存当前网页，或浏览时按菜单键收藏。"
                        } else {
                            "浏览网页时按菜单键点击收藏，即可将常用网站添加到这里。"
                        },
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = LibraryListMaxHeight),
                        verticalArrangement = Arrangement.spacedBy(TvSpacing.xs),
                    ) {
                        itemsIndexed(bookmarks, key = { _, item -> item.url }) { index, bookmark ->
                            val rowFocus = remember(bookmark.url) { FocusRequester() }
                            val editFocus = remember(bookmark.url) { FocusRequester() }
                            val deleteFocus = remember(bookmark.url) { FocusRequester() }
                            DisposableEffect(bookmark.url) {
                                rowRequesters[bookmark.url] = rowFocus
                                onDispose { rowRequesters.remove(bookmark.url) }
                            }

                            val displayUrl = remember(bookmark.url) { formatUrlHostAndPath(bookmark.url) }
                            val title = bookmark.title.ifBlank { displayUrl }
                            val isFirst = index == 0
                            val isLast = index == bookmarks.lastIndex
                            val topNeighbor = if (canBookmarkCurrent) quickAddFocus else FocusRequester.Cancel

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
                            ) {
                                LibraryEntryRow(
                                    icon = TvIcons.BookmarkFilled,
                                    title = title,
                                    subtitle = displayUrl,
                                    onClick = {
                                        onDismissRequest()
                                        onOpenUrl(bookmark.url)
                                    },
                                    onLongClick = {
                                        returnFocusUrl = bookmark.url
                                        menuTarget = bookmark
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .then(if (isFirst) Modifier.focusRequester(firstRowFocus) else Modifier)
                                        .focusRequester(rowFocus)
                                        .focusProperties {
                                            left = FocusRequester.Cancel
                                            right = editFocus
                                            if (isFirst) up = topNeighbor
                                            if (isLast) down = closeFocus
                                        },
                                )
                                TvActionButton(
                                    icon = TvIcons.Pencil,
                                    label = "编辑标题",
                                    onClick = {
                                        returnFocusUrl = bookmark.url
                                        editingTarget = bookmark
                                    },
                                    compact = true,
                                    labelMode = TvLabelMode.OnFocus,
                                    contentDescription = "编辑书签标题 $title",
                                    modifier = Modifier
                                        .focusRequester(editFocus)
                                        .focusProperties {
                                            left = rowFocus
                                            right = deleteFocus
                                            if (isFirst) up = topNeighbor
                                            if (isLast) down = closeFocus
                                        },
                                )
                                TvActionButton(
                                    icon = TvIcons.Trash2,
                                    label = "删除",
                                    onClick = { deleteWithRefocus(index, bookmark) },
                                    compact = true,
                                    tone = TvActionTone.Destructive,
                                    labelMode = TvLabelMode.OnFocus,
                                    contentDescription = "删除书签 $title",
                                    modifier = Modifier
                                        .focusRequester(deleteFocus)
                                        .focusProperties {
                                            left = editFocus
                                            right = FocusRequester.Cancel
                                            if (isFirst) up = topNeighbor
                                            if (isLast) down = closeFocus
                                        },
                                )
                            }
                        }
                    }
                }
            }
        },
        actions = {
            TvActionButton(
                icon = TvIcons.X,
                label = "关闭",
                onClick = onDismissRequest,
                labelMode = TvLabelMode.Always,
                modifier = Modifier
                    .focusRequester(closeFocus)
                    .focusProperties {
                        left = FocusRequester.Cancel
                        right = FocusRequester.Cancel
                        down = FocusRequester.Cancel
                        if (bookmarks.isEmpty()) {
                            up = if (canBookmarkCurrent) quickAddFocus else FocusRequester.Cancel
                        }
                    },
            )
        },
    )

    menuTarget?.let { target ->
        val targetIndex = bookmarks.indexOfFirst { it.url == target.url }
        BookmarkContextDialog(
            bookmark = target,
            onDismiss = { menuTarget = null },
            onOpen = {
                returnFocusUrl = null
                menuTarget = null
                onDismissRequest()
                onOpenUrl(target.url)
            },
            onEdit = {
                returnFocusUrl = target.url
                menuTarget = null
                editingTarget = target
            },
            onDelete = {
                returnFocusUrl = null
                menuTarget = null
                if (targetIndex >= 0) {
                    deleteWithRefocus(targetIndex, target)
                } else {
                    onRemoveBookmark(target.url)
                }
            },
        )
    }

    editingTarget?.let { target ->
        EditBookmarkTitleDialog(
            bookmark = target,
            onDismiss = { editingTarget = null },
            onSave = { newTitle ->
                editingTarget = null
                onEditBookmarkTitle(target.url, newTitle)
            },
        )
    }
}

@Composable
private fun BookmarkContextDialog(
    bookmark: WebBookmarkEntity,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }

    TvDialog(
        visible = true,
        onDismissRequest = onDismiss,
        title = bookmark.title.ifBlank { formatUrlHostAndPath(bookmark.url) },
        icon = TvIcons.BookmarkFilled,
        titleMaxLines = 1,
        content = {
            Text(
                text = bookmark.url,
                color = TvColors.TextSecondary,
                style = TvType.meta,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(TvSpacing.md))
            TvMenuItem(
                icon = TvIcons.Globe,
                label = "打开网页",
                focusRequester = firstFocus,
                onClick = onOpen,
            )
            TvMenuItem(
                icon = TvIcons.Pencil,
                label = "编辑标题",
                onClick = onEdit,
            )
            TvMenuItem(
                icon = TvIcons.Trash2,
                label = "删除书签",
                onClick = onDelete,
            )
        },
        actions = {
            TvActionButton(
                icon = TvIcons.X,
                label = "取消",
                onClick = onDismiss,
                labelMode = TvLabelMode.Always,
            )
        },
    )
}

@Composable
private fun EditBookmarkTitleDialog(
    bookmark: WebBookmarkEntity,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var draftTitle by remember(bookmark.url) { mutableStateOf(bookmark.title) }
    val inputFocus = remember { FocusRequester() }
    val cancelFocus = remember { FocusRequester() }
    val saveFocus = remember { FocusRequester() }
    val canSave = draftTitle.isNotBlank()

    LaunchedEffect(Unit) { runCatching { inputFocus.requestFocus() } }

    TvDialog(
        visible = true,
        onDismissRequest = onDismiss,
        title = "编辑书签标题",
        icon = TvIcons.Pencil,
        width = 460.dp,
        content = {
            Text(
                text = bookmark.url,
                color = TvColors.TextMuted,
                style = TvType.caption,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(TvSpacing.sm))
            TvTextField(
                value = draftTitle,
                onValueChange = { draftTitle = it },
                label = "书签标题",
                placeholder = "输入书签标题",
                imeAction = ImeAction.Done,
                containerModifier = Modifier.onPreviewKeyEvent { event ->
                    when (event.key) {
                        Key.DirectionDown -> {
                            if (event.type == KeyEventType.KeyUp) {
                                runCatching { (if (canSave) saveFocus else cancelFocus).requestFocus() }
                            }
                            true
                        }
                        Key.DirectionUp -> true
                        else -> false
                    }
                },
                modifier = Modifier
                    .focusRequester(inputFocus)
                    .focusProperties { down = if (canSave) saveFocus else cancelFocus },
            )
        },
        actions = {
            TvActionButton(
                icon = TvIcons.X,
                label = "取消",
                onClick = onDismiss,
                labelMode = TvLabelMode.Always,
                modifier = Modifier
                    .focusRequester(cancelFocus)
                    .focusProperties {
                        up = inputFocus
                        left = FocusRequester.Cancel
                        right = saveFocus
                        down = FocusRequester.Cancel
                    },
            )
            TvActionButton(
                icon = TvIcons.Check,
                label = "保存",
                onClick = { onSave(draftTitle.trim()) },
                enabled = canSave,
                tone = TvActionTone.Primary,
                labelMode = TvLabelMode.Always,
                modifier = Modifier
                    .focusRequester(saveFocus)
                    .focusProperties {
                        up = inputFocus
                        left = cancelFocus
                        right = FocusRequester.Cancel
                        down = FocusRequester.Cancel
                    },
            )
        },
    )
}

/**
 * 浏览器历史记录液态玻璃弹窗：
 * 顶部支持按标题或网址实时过滤，列表展示访问时间与访问次数，支持单条删除与带二次确认的全部清空。
 */
@Composable
internal fun BrowserHistoryDialog(
    visible: Boolean,
    history: List<WebHistoryEntity>,
    onDismissRequest: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onDeleteHistory: (url: String) -> Unit,
    onClearHistory: () -> Unit,
) {
    if (!visible) return

    var query by remember { mutableStateOf("") }
    var confirmClearAll by remember { mutableStateOf(false) }
    var wasConfirmingClear by remember { mutableStateOf(false) }
    var pendingFocusUrl by remember { mutableStateOf<String?>(null) }

    val trimmedQuery = query.trim()
    val filteredHistory = remember(history, trimmedQuery) {
        if (trimmedQuery.isEmpty()) {
            history
        } else {
            history.filter { entry ->
                entry.title.contains(trimmedQuery, ignoreCase = true) ||
                    entry.url.contains(trimmedQuery, ignoreCase = true)
            }
        }
    }

    val searchFocus = remember { FocusRequester() }
    val clearSearchFocus = remember { FocusRequester() }
    val firstRowFocus = remember { FocusRequester() }
    val clearAllFocus = remember { FocusRequester() }
    val closeFocus = remember { FocusRequester() }
    val rowRequesters = remember { mutableStateMapOf<String, FocusRequester>() }

    LaunchedEffect(Unit) {
        runCatching {
            if (filteredHistory.isNotEmpty()) firstRowFocus.requestFocus() else closeFocus.requestFocus()
        }
    }

    LaunchedEffect(filteredHistory) {
        val targetUrl = pendingFocusUrl ?: return@LaunchedEffect
        pendingFocusUrl = null
        val target = rowRequesters[targetUrl]
        runCatching {
            when {
                target != null -> target.requestFocus()
                filteredHistory.isNotEmpty() -> firstRowFocus.requestFocus()
                trimmedQuery.isNotEmpty() -> searchFocus.requestFocus()
                else -> closeFocus.requestFocus()
            }
        }
    }

    LaunchedEffect(confirmClearAll) {
        if (wasConfirmingClear && !confirmClearAll) {
            runCatching {
                (if (history.isNotEmpty()) clearAllFocus else closeFocus).requestFocus()
            }
        }
        wasConfirmingClear = confirmClearAll
    }

    TvDialog(
        visible = true,
        onDismissRequest = onDismissRequest,
        title = "浏览历史",
        icon = TvIcons.History,
        width = 620.dp,
        titleTrailing = {
            Text(
                text = if (trimmedQuery.isEmpty()) "${history.size} 条" else "${filteredHistory.size} / ${history.size} 条",
                color = TvColors.TextSecondary,
                style = TvType.meta,
                maxLines = 1,
            )
        },
        content = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(TvSpacing.sm),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
                ) {
                    TvTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = "",
                        placeholder = "搜索标题或网址…",
                        imeAction = ImeAction.Search,
                        containerModifier = Modifier
                            .weight(1f)
                            .onPreviewKeyEvent { event ->
                                when (event.key) {
                                    Key.DirectionDown -> {
                                        if (event.type == KeyEventType.KeyUp) {
                                            runCatching {
                                                when {
                                                    filteredHistory.isNotEmpty() -> firstRowFocus.requestFocus()
                                                    history.isNotEmpty() -> clearAllFocus.requestFocus()
                                                    else -> closeFocus.requestFocus()
                                                }
                                            }
                                        }
                                        true
                                    }
                                    Key.DirectionUp -> true
                                    else -> false
                                }
                            },
                        modifier = Modifier
                            .focusRequester(searchFocus)
                            .focusProperties {
                                up = FocusRequester.Cancel
                                left = FocusRequester.Cancel
                                right = if (query.isNotEmpty()) clearSearchFocus else FocusRequester.Cancel
                                if (filteredHistory.isEmpty()) {
                                    down = if (history.isNotEmpty()) clearAllFocus else closeFocus
                                }
                            },
                    )
                    if (query.isNotEmpty()) {
                        TvActionButton(
                            icon = TvIcons.X,
                            label = "清空搜索",
                            onClick = {
                                query = ""
                                runCatching { searchFocus.requestFocus() }
                            },
                            compact = true,
                            labelMode = TvLabelMode.OnFocus,
                            modifier = Modifier
                                .focusRequester(clearSearchFocus)
                                .focusProperties {
                                    up = FocusRequester.Cancel
                                    left = searchFocus
                                    right = FocusRequester.Cancel
                                    if (filteredHistory.isEmpty()) {
                                        down = if (history.isNotEmpty()) clearAllFocus else closeFocus
                                    }
                                },
                        )
                    }
                }

                if (history.isEmpty()) {
                    LibraryEmptyState(
                        icon = TvIcons.History,
                        title = "暂无浏览历史",
                        message = "访问网页后将自动记录在此处，本地 HTML 预览与空白主页不会被记录。",
                    )
                } else if (filteredHistory.isEmpty()) {
                    LibraryEmptyState(
                        icon = TvIcons.Search,
                        title = "未找到匹配记录",
                        message = "没有标题或网址包含「$trimmedQuery」的历史记录。",
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = LibraryListMaxHeight),
                        verticalArrangement = Arrangement.spacedBy(TvSpacing.xs),
                    ) {
                        itemsIndexed(filteredHistory, key = { _, entry -> entry.url }) { index, entry ->
                            val rowFocus = remember(entry.url) { FocusRequester() }
                            val deleteFocus = remember(entry.url) { FocusRequester() }
                            DisposableEffect(entry.url) {
                                rowRequesters[entry.url] = rowFocus
                                onDispose { rowRequesters.remove(entry.url) }
                            }

                            val displayUrl = remember(entry.url) { formatUrlHostAndPath(entry.url) }
                            val title = entry.title.ifBlank { displayUrl }
                            val formattedTime = remember(entry.visitedAtMillis) {
                                Formatters.time(entry.visitedAtMillis).ifBlank { "刚刚" }
                            }
                            val visitCountLabel = "${entry.visitCount.coerceAtLeast(1)} 次访问"
                            val isFirst = index == 0
                            val isLast = index == filteredHistory.lastIndex
                            val bottomTarget = if (history.isNotEmpty()) clearAllFocus else closeFocus

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
                            ) {
                                LibraryEntryRow(
                                    icon = TvIcons.Globe,
                                    title = title,
                                    subtitle = displayUrl,
                                    trailingTop = formattedTime,
                                    trailingBottom = visitCountLabel,
                                    onClick = {
                                        onDismissRequest()
                                        onOpenUrl(entry.url)
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .then(if (isFirst) Modifier.focusRequester(firstRowFocus) else Modifier)
                                        .focusRequester(rowFocus)
                                        .focusProperties {
                                            left = FocusRequester.Cancel
                                            right = deleteFocus
                                            if (isFirst) up = searchFocus
                                            if (isLast) down = bottomTarget
                                        },
                                )
                                TvActionButton(
                                    icon = TvIcons.Trash2,
                                    label = "删除",
                                    onClick = {
                                        pendingFocusUrl = filteredHistory.getOrNull(index + 1)?.url
                                            ?: filteredHistory.getOrNull(index - 1)?.url
                                            ?: ""
                                        onDeleteHistory(entry.url)
                                    },
                                    compact = true,
                                    tone = TvActionTone.Destructive,
                                    labelMode = TvLabelMode.OnFocus,
                                    contentDescription = "删除历史记录 $title",
                                    modifier = Modifier
                                        .focusRequester(deleteFocus)
                                        .focusProperties {
                                            left = rowFocus
                                            right = FocusRequester.Cancel
                                            if (isFirst) up = searchFocus
                                            if (isLast) down = bottomTarget
                                        },
                                )
                            }
                        }
                    }
                }
            }
        },
        actions = {
            TvActionButton(
                icon = TvIcons.Trash2,
                label = "清空全部历史",
                onClick = { confirmClearAll = true },
                enabled = history.isNotEmpty(),
                tone = TvActionTone.Destructive,
                labelMode = TvLabelMode.Always,
                modifier = Modifier
                    .focusRequester(clearAllFocus)
                    .focusProperties {
                        left = FocusRequester.Cancel
                        right = closeFocus
                        down = FocusRequester.Cancel
                        if (filteredHistory.isEmpty()) up = searchFocus
                    },
            )
            TvActionButton(
                icon = TvIcons.X,
                label = "关闭",
                onClick = onDismissRequest,
                labelMode = TvLabelMode.Always,
                modifier = Modifier
                    .focusRequester(closeFocus)
                    .focusProperties {
                        left = if (history.isNotEmpty()) clearAllFocus else FocusRequester.Cancel
                        right = FocusRequester.Cancel
                        down = FocusRequester.Cancel
                        if (filteredHistory.isEmpty()) up = searchFocus
                    },
            )
        },
    )

    if (confirmClearAll) {
        val cancelFocus = remember { FocusRequester() }
        val confirmFocus = remember { FocusRequester() }
        LaunchedEffect(Unit) { runCatching { cancelFocus.requestFocus() } }

        TvDialog(
            visible = true,
            onDismissRequest = { confirmClearAll = false },
            title = "清空全部历史？",
            icon = TvIcons.Trash2,
            content = {
                Text(
                    text = "将删除全部 ${history.size} 条浏览历史记录，此操作不可恢复。书签与站点偏好设置会保留。",
                    color = TvColors.TextSecondary,
                    style = TvType.body,
                )
            },
            actions = {
                TvActionButton(
                    icon = TvIcons.X,
                    label = "取消",
                    onClick = { confirmClearAll = false },
                    labelMode = TvLabelMode.Always,
                    modifier = Modifier
                        .focusRequester(cancelFocus)
                        .focusProperties {
                            left = FocusRequester.Cancel
                            right = confirmFocus
                        },
                )
                TvActionButton(
                    icon = TvIcons.Trash2,
                    label = "确认清空",
                    onClick = {
                        confirmClearAll = false
                        onClearHistory()
                    },
                    tone = TvActionTone.Destructive,
                    labelMode = TvLabelMode.Always,
                    modifier = Modifier
                        .focusRequester(confirmFocus)
                        .focusProperties {
                            left = cancelFocus
                            right = FocusRequester.Cancel
                        },
                )
            },
        )
    }
}

/**
 * 单站点偏好覆盖液态玻璃弹窗：
 * 按域名（忽略空白主页与本地回环地址）覆盖默认导航模式、浏览器标识、页面缩放与广告弹窗拦截策略。
 */
@Composable
internal fun BrowserSiteSettingsDialog(
    visible: Boolean,
    host: String,
    sitePreference: WebSitePreferenceEntity?,
    defaultOptions: BrowserPluginOptions = BrowserPluginOptions(),
    onDismissRequest: () -> Unit,
    onSavePreference: (WebSitePreferenceEntity) -> Unit,
    onClearPreference: (host: String) -> Unit,
) {
    if (!visible) return

    val normalizedHost = remember(host) { host.trim().lowercase(Locale.ROOT) }
    val isSupported = remember(normalizedHost) { isSupportedSiteHost(normalizedHost) }

    var navMode by remember(normalizedHost, sitePreference) {
        mutableStateOf(
            sitePreference?.navMode?.let { raw ->
                BrowserNavMode.entries.firstOrNull { it.storageValue == raw }
            },
        )
    }
    var userAgent by remember(normalizedHost, sitePreference) {
        mutableStateOf(
            sitePreference?.userAgent?.let { raw ->
                BrowserUserAgent.entries.firstOrNull { it.storageValue == raw }
            },
        )
    }
    var zoomPercent by remember(normalizedHost, sitePreference) {
        mutableStateOf(sitePreference?.zoomPercent?.coerceIn(BrowserPluginOptions.ZOOM_RANGE))
    }
    var adBlockEnabled by remember(normalizedHost, sitePreference) {
        mutableStateOf(sitePreference?.adBlockEnabled)
    }

    val hasAnyOverride = navMode != null || userAgent != null || zoomPercent != null || adBlockEnabled != null
    val canReset = isSupported && (sitePreference != null || hasAnyOverride)

    val firstOptionFocus = remember { FocusRequester() }
    val resetFocus = remember { FocusRequester() }
    val closeFocus = remember { FocusRequester() }
    val saveFocus = remember { FocusRequester() }

    LaunchedEffect(isSupported) {
        runCatching {
            (if (isSupported) firstOptionFocus else closeFocus).requestFocus()
        }
    }

    TvDialog(
        visible = true,
        onDismissRequest = onDismissRequest,
        title = "站点设置",
        icon = TvIcons.Settings,
        width = 560.dp,
        titleTrailing = if (isSupported) {
            { TvChip(text = normalizedHost, accent = true) }
        } else {
            null
        },
        content = {
            if (!isSupported) {
                LibraryEmptyState(
                    icon = TvIcons.Globe,
                    title = "不支持站点设置",
                    message = "仅支持对 HTTP/HTTPS 网页域名保存独立配置；空白主页与本地预览页面沿用全局默认设置。",
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(TvSpacing.md),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .tvLiquidGlass(TvControlShape, tint = TvColors.GlassItem, drawRim = false)
                            .padding(horizontal = TvSpacing.md, vertical = TvSpacing.sm),
                    ) {
                        TvMetaRow(
                            icon = TvIcons.Globe,
                            text = "当前域名：$normalizedHost",
                        )
                    }

                    SiteSettingSection(
                        title = "导航模式",
                        status = if (navMode == null) "跟随默认（${defaultOptions.defaultNavMode.label}）" else "站点自定义",
                    ) {
                        val topUpClamp = Modifier.focusProperties { up = FocusRequester.Cancel }
                        TvSegmentedPill(
                            options = listOf(
                                TvSegmentedOption(
                                    label = "跟随默认",
                                    selected = navMode == null,
                                    onClick = { navMode = null },
                                    modifier = Modifier.focusRequester(firstOptionFocus).then(topUpClamp),
                                ),
                                TvSegmentedOption(
                                    label = BrowserNavMode.MagneticCursor.label,
                                    selected = navMode == BrowserNavMode.MagneticCursor,
                                    onClick = { navMode = BrowserNavMode.MagneticCursor },
                                    modifier = topUpClamp,
                                ),
                                TvSegmentedOption(
                                    label = BrowserNavMode.SpatialFocus.label,
                                    selected = navMode == BrowserNavMode.SpatialFocus,
                                    onClick = { navMode = BrowserNavMode.SpatialFocus },
                                    modifier = topUpClamp,
                                ),
                                TvSegmentedOption(
                                    label = BrowserNavMode.ScrollReader.label,
                                    selected = navMode == BrowserNavMode.ScrollReader,
                                    onClick = { navMode = BrowserNavMode.ScrollReader },
                                    modifier = topUpClamp,
                                ),
                            ),
                        )
                    }

                    SiteSettingSection(
                        title = "浏览器标识",
                        status = if (userAgent == null) "跟随默认（${defaultOptions.defaultUserAgent.label}）" else "站点自定义",
                    ) {
                        TvSegmentedPill(
                            options = listOf(
                                TvSegmentedOption(
                                    label = "跟随默认",
                                    selected = userAgent == null,
                                    onClick = { userAgent = null },
                                ),
                                TvSegmentedOption(
                                    label = "桌面",
                                    selected = userAgent == BrowserUserAgent.Desktop,
                                    onClick = { userAgent = BrowserUserAgent.Desktop },
                                    contentDescription = BrowserUserAgent.Desktop.label,
                                ),
                                TvSegmentedOption(
                                    label = "移动",
                                    selected = userAgent == BrowserUserAgent.Mobile,
                                    onClick = { userAgent = BrowserUserAgent.Mobile },
                                    contentDescription = BrowserUserAgent.Mobile.label,
                                ),
                                TvSegmentedOption(
                                    label = "电视",
                                    selected = userAgent == BrowserUserAgent.Tv,
                                    onClick = { userAgent = BrowserUserAgent.Tv },
                                    contentDescription = BrowserUserAgent.Tv.label,
                                ),
                            ),
                        )
                    }

                    SiteSettingSection(
                        title = "页面缩放",
                        status = if (zoomPercent == null) {
                            "跟随默认（${defaultOptions.defaultZoomPercent}%）"
                        } else {
                            "站点自定义 ${zoomPercent}%"
                        },
                    ) {
                        TvSegmentedPill(
                            options = listOf(
                                TvSegmentedOption(
                                    label = "跟随默认",
                                    selected = zoomPercent == null,
                                    onClick = { zoomPercent = null },
                                ),
                                TvSegmentedOption(
                                    label = "自定义",
                                    selected = zoomPercent != null,
                                    onClick = {
                                        if (zoomPercent == null) {
                                            zoomPercent = defaultOptions.defaultZoomPercent
                                        }
                                    },
                                ),
                            ),
                        )
                        zoomPercent?.let { currentZoom ->
                            Spacer(Modifier.height(TvSpacing.xs))
                            TvPercentagePicker(
                                value = currentZoom,
                                range = BrowserPluginOptions.ZOOM_RANGE,
                                onValueChange = { zoomPercent = it },
                                decreaseLabel = "缩小页面",
                                increaseLabel = "放大页面",
                            )
                        }
                    }

                    SiteSettingSection(
                        title = "广告与弹窗拦截",
                        status = when (adBlockEnabled) {
                            null -> "跟随默认（${if (defaultOptions.adBlockEnabled) "开启" else "关闭"}）"
                            true -> "站点自定义 开启"
                            false -> "站点自定义 关闭"
                        },
                    ) {
                        TvSegmentedPill(
                            options = listOf(
                                TvSegmentedOption(
                                    label = "跟随默认",
                                    selected = adBlockEnabled == null,
                                    onClick = { adBlockEnabled = null },
                                ),
                                TvSegmentedOption(
                                    label = "开启",
                                    selected = adBlockEnabled == true,
                                    onClick = { adBlockEnabled = true },
                                ),
                                TvSegmentedOption(
                                    label = "关闭",
                                    selected = adBlockEnabled == false,
                                    onClick = { adBlockEnabled = false },
                                ),
                            ),
                        )
                    }
                }
            }
        },
        actions = {
            if (!isSupported) {
                TvActionButton(
                    icon = TvIcons.X,
                    label = "关闭",
                    onClick = onDismissRequest,
                    labelMode = TvLabelMode.Always,
                    modifier = Modifier
                        .focusRequester(closeFocus)
                        .focusProperties {
                            up = FocusRequester.Cancel
                            down = FocusRequester.Cancel
                            left = FocusRequester.Cancel
                            right = FocusRequester.Cancel
                        },
                )
            } else {
                TvActionButton(
                    icon = TvIcons.RotateCcw,
                    label = "恢复默认",
                    onClick = {
                        navMode = null
                        userAgent = null
                        zoomPercent = null
                        adBlockEnabled = null
                        onClearPreference(normalizedHost)
                        onDismissRequest()
                    },
                    enabled = canReset,
                    labelMode = TvLabelMode.Always,
                    modifier = Modifier
                        .focusRequester(resetFocus)
                        .focusProperties {
                            left = FocusRequester.Cancel
                            right = closeFocus
                            down = FocusRequester.Cancel
                        },
                )
                TvActionButton(
                    icon = TvIcons.X,
                    label = "关闭",
                    onClick = onDismissRequest,
                    labelMode = TvLabelMode.Always,
                    modifier = Modifier
                        .focusRequester(closeFocus)
                        .focusProperties {
                            left = resetFocus
                            right = saveFocus
                            down = FocusRequester.Cancel
                        },
                )
                TvActionButton(
                    icon = TvIcons.Check,
                    label = "保存",
                    onClick = {
                        if (hasAnyOverride) {
                            onSavePreference(
                                WebSitePreferenceEntity(
                                    host = normalizedHost,
                                    userAgent = userAgent?.storageValue,
                                    zoomPercent = zoomPercent?.coerceIn(BrowserPluginOptions.ZOOM_RANGE),
                                    navMode = navMode?.storageValue,
                                    adBlockEnabled = adBlockEnabled,
                                    updatedAtMillis = System.currentTimeMillis(),
                                ),
                            )
                        } else {
                            onClearPreference(normalizedHost)
                        }
                        onDismissRequest()
                    },
                    tone = TvActionTone.Primary,
                    labelMode = TvLabelMode.Always,
                    modifier = Modifier
                        .focusRequester(saveFocus)
                        .focusProperties {
                            left = closeFocus
                            right = FocusRequester.Cancel
                            down = FocusRequester.Cancel
                        },
                )
            }
        },
    )
}

@Composable
private fun SiteSettingSection(
    title: String,
    status: String,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(TvSpacing.xs),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                color = TvColors.TextPrimary,
                style = TvType.label,
                maxLines = 1,
            )
            Text(
                text = status,
                color = TvColors.TextSecondary,
                style = TvType.caption,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        content()
    }
}

@Composable
private fun LibraryEmptyState(
    icon: ImageVector,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .tvLiquidGlass(TvPanelShape, tint = TvColors.GlassItem)
            .padding(horizontal = TvSpacing.xl, vertical = TvSpacing.xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(TvSpacing.sm),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = TvColors.Accent,
            modifier = Modifier.size(28.dp),
        )
        Text(
            text = title,
            color = TvColors.TextPrimary,
            style = TvType.rowTitle,
        )
        Text(
            text = message,
            color = TvColors.TextSecondary,
            style = TvType.meta,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibraryEntryRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailingTop: String? = null,
    trailingBottom: String? = null,
    onLongClick: (() -> Unit)? = null,
) {
    var focused by remember { mutableStateOf(false) }
    val titleColor = if (focused) TvColors.OnFocus else TvColors.TextPrimary
    val metaColor = if (focused) TvColors.OnFocusMuted else TvColors.TextSecondary
    val description = buildString {
        append(title)
        append(' ')
        append(subtitle)
        if (!trailingTop.isNullOrBlank()) {
            append(' ')
            append(trailingTop)
        }
        if (!trailingBottom.isNullOrBlank()) {
            append(' ')
            append(trailingBottom)
        }
    }

    Row(
        modifier = modifier
            .height(LibraryRowHeight)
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
            .focusable()
            .tvClickable(
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick,
                menuOpensLongClick = onLongClick != null,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = description
            }
            .padding(horizontal = TvSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (focused) TvColors.OnFocus else TvColors.Accent,
            modifier = Modifier.size(TvSizes.icon),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                modifier = if (focused) Modifier.basicMarquee(iterations = Int.MAX_VALUE) else Modifier,
                color = titleColor,
                style = TvType.rowTitle,
                maxLines = 1,
                overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                color = metaColor,
                style = TvType.caption,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!trailingTop.isNullOrBlank() || !trailingBottom.isNullOrBlank()) {
            Column(horizontalAlignment = Alignment.End) {
                if (!trailingTop.isNullOrBlank()) {
                    Text(
                        text = trailingTop,
                        color = metaColor,
                        style = TvType.caption,
                        maxLines = 1,
                    )
                }
                if (!trailingBottom.isNullOrBlank()) {
                    Text(
                        text = trailingBottom,
                        color = metaColor,
                        style = TvType.caption,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

private fun isSupportedSiteHost(host: String): Boolean {
    val normalized = host.trim().lowercase(Locale.ROOT)
    return normalized.isNotBlank() &&
        normalized != "127.0.0.1" &&
        normalized != "localhost" &&
        normalized != "::1" &&
        normalized != "[::1]"
}

private fun isBookmarkableUrl(url: String): Boolean {
    val trimmed = url.trim()
    val lower = trimmed.lowercase(Locale.ROOT)
    if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
    return isSupportedSiteHost(extractHost(trimmed))
}

private fun formatUrlHostAndPath(url: String): String {
    val trimmed = url.trim()
    val parsed = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return trimmed
    val host = parsed.host?.takeIf { it.isNotBlank() } ?: return trimmed
    val portSuffix = if (parsed.port != -1) ":${parsed.port}" else ""
    val path = parsed.encodedPath.orEmpty()
    val query = parsed.encodedQuery?.takeIf { it.isNotBlank() }?.let { "?$it" }.orEmpty()
    val suffix = if (path == "/" && query.isEmpty()) "" else "$path$query"
    return "$host$portSuffix$suffix"
}
