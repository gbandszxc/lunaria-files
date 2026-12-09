package com.github.gbandszxc.lunariafiles

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.persistence.DisplaySettingsRepository
import com.github.gbandszxc.lunariafiles.data.persistence.FileOpenHistoryEntry
import com.github.gbandszxc.lunariafiles.data.persistence.FileOpenHistoryRepository
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutAction
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutBindings
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutSettingsRepository
import com.github.gbandszxc.lunariafiles.ui.browser.FileActionsDialog
import com.github.gbandszxc.lunariafiles.ui.browser.FileMenuAction
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.onShortcutKey
import com.github.gbandszxc.lunariafiles.ui.components.tvClickable
import com.github.gbandszxc.lunariafiles.ui.theme.LocalAppShortcuts
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvControlShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvDisplayScale
import com.github.gbandszxc.lunariafiles.ui.theme.TvFocusStyle
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvTheme
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvBackdrop
import com.github.gbandszxc.lunariafiles.ui.theme.tvLuminousFocus
import java.text.DateFormat
import java.util.Date

internal enum class HistoryAction { OpenFile, OpenDirectory }

internal data class HistorySelection(
    val action: HistoryAction,
    val sourceKey: String,
    val path: String,
    val name: String,
)

class FileOpenHistoryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val history = FileOpenHistoryRepository(applicationContext)
        val display = DisplaySettingsRepository(applicationContext)
        val shortcutRepository = ShortcutSettingsRepository(applicationContext)
        setContent {
            TvTheme {
                val scale: Float? by display.fontScale.collectAsState(initial = null)
                val entries: List<FileOpenHistoryEntry>? by history.entries.collectAsState(initial = null)
                val shortcuts by shortcutRepository.bindings.collectAsState(initial = ShortcutBindings.Default)
                TvDisplayScale(fontScale = scale) {
                    CompositionLocalProvider(LocalAppShortcuts provides shortcuts) {
                        FileOpenHistoryScreen(
                            entries = entries,
                            onBack = ::finish,
                            onOpen = { finishWithSelection(HistoryAction.OpenFile, it) },
                            onOpenDirectory = { finishWithSelection(HistoryAction.OpenDirectory, it) },
                        )
                    }
                }
            }
        }
    }

    private fun finishWithSelection(action: HistoryAction, entry: FileOpenHistoryEntry) {
        if (isFinishing) return
        setResult(RESULT_OK, resultIntent(action, entry))
        finish()
    }

    internal companion object {
        const val EXTRA_ACTION = "history_action"
        const val EXTRA_SOURCE_KEY = "history_source_key"
        const val EXTRA_PATH = "history_path"
        const val EXTRA_NAME = "history_name"

        fun resultIntent(action: HistoryAction, entry: FileOpenHistoryEntry): Intent = Intent().apply {
            putExtra(EXTRA_ACTION, action.name)
            putExtra(EXTRA_SOURCE_KEY, entry.sourceKey)
            putExtra(EXTRA_PATH, entry.path)
            putExtra(EXTRA_NAME, entry.name)
        }

        fun parseResult(data: Intent?): HistorySelection? {
            if (data == null) return null
            val actionName = data.getStringExtra(EXTRA_ACTION) ?: return null
            val action = HistoryAction.entries.firstOrNull { it.name == actionName } ?: return null
            val sourceKey = data.getStringExtra(EXTRA_SOURCE_KEY)?.takeIf(String::isNotBlank) ?: return null
            val path = data.getStringExtra(EXTRA_PATH)?.takeIf(String::isNotBlank) ?: return null
            val name = data.getStringExtra(EXTRA_NAME)?.takeIf(String::isNotBlank) ?: path.substringAfterLast('/')
            return HistorySelection(action, sourceKey, path, name)
        }
    }
}

private const val HistoryPageSize = 20
private val historyFilters = listOf(
    null to "全部",
    FileKind.Image to "图片",
    FileKind.Text to "文本",
    FileKind.Audio to "音频",
    FileKind.Video to "视频",
)

@Composable
internal fun FileOpenHistoryScreen(
    entries: List<FileOpenHistoryEntry>?,
    onBack: () -> Unit,
    onOpen: (FileOpenHistoryEntry) -> Unit = {},
    onOpenDirectory: (FileOpenHistoryEntry) -> Unit = {},
) {
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    var requestedPage by rememberSaveable { mutableIntStateOf(0) }
    var contextMenuEntry by remember { mutableStateOf<FileOpenHistoryEntry?>(null) }
    val filtered = remember(entries, category) {
        entries.orEmpty().filter { category == null || it.kind == category }
    }
    val pageCount = ((filtered.size + HistoryPageSize - 1) / HistoryPageSize).coerceAtLeast(1)
    val page = requestedPage.coerceIn(0, pageCount - 1)
    val pageEntries = remember(filtered, page) {
        filtered.drop(page * HistoryPageSize).take(HistoryPageSize)
    }
    val shortcuts = LocalAppShortcuts.current
    val categoryFocus = remember { FocusRequester() }
    val backFocus = remember { FocusRequester() }
    val nextPageFocus = remember { FocusRequester() }
    val firstRowFocus = remember { FocusRequester() }
    val listState = remember(category, page) { LazyListState() }
    LaunchedEffect(category) { categoryFocus.requestFocus() }

    Column(
        Modifier
            .fillMaxSize()
            .onShortcutKey(shortcuts.keyCode(ShortcutAction.BrowserMenu)) { categoryFocus.requestFocus() }
            .tvBackdrop()
            .padding(TvSpacing.xxl),
        verticalArrangement = Arrangement.spacedBy(TvSpacing.md),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
        ) {
            TvActionButton(
                TvIcons.ArrowLeft, "返回", onBack,
                modifier = Modifier.focusRequester(backFocus).focusProperties { down = categoryFocus },
            )
            Text("打开历史", color = TvColors.TextPrimary, style = TvType.pageTitle)
            Spacer(Modifier.weight(1f))
            TvActionButton(
                TvIcons.ChevronLeft, "上一页", { requestedPage = page - 1 },
                modifier = Modifier.focusProperties { down = categoryFocus },
                enabled = page > 0, labelMode = TvLabelMode.Always,
            )
            Text("${page + 1} / $pageCount", color = TvColors.TextSecondary, style = TvType.meta)
            TvActionButton(
                TvIcons.ChevronRight, "下一页", { requestedPage = page + 1 },
                modifier = Modifier.focusRequester(nextPageFocus).focusProperties { down = categoryFocus },
                enabled = page + 1 < pageCount, labelMode = TvLabelMode.Always,
            )
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
        ) {
            historyFilters.forEachIndexed { index, (kind, label) ->
                val selected = category == kind?.name
                TvActionButton(
                    icon = null,
                    label = label,
                    onClick = {
                        category = kind?.name
                        requestedPage = 0
                    },
                    modifier = Modifier.focusProperties {
                        up = if (index == historyFilters.lastIndex) nextPageFocus else backFocus
                        down = when {
                            pageEntries.isEmpty() -> FocusRequester.Cancel
                            listState.firstVisibleItemIndex == 0 -> firstRowFocus
                            else -> FocusRequester.Default
                        }
                    }.then(if (selected) Modifier.focusRequester(categoryFocus) else Modifier),
                    labelMode = TvLabelMode.Always,
                    selected = selected,
                )
            }
            if (filtered.isNotEmpty()) {
                Spacer(Modifier.weight(1f))
                Text(
                    text = "确认打开 · 菜单 / 长按打开操作菜单",
                    color = TvColors.TextMuted,
                    style = TvType.caption,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (filtered.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    when {
                        entries == null -> "正在读取历史…"
                        entries.isEmpty() -> "暂无打开历史"
                        else -> "此类别暂无打开历史"
                    },
                    color = TvColors.TextSecondary,
                    style = TvType.rowTitle,
                )
            }
        } else {
            key(category, page) {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth(),
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    itemsIndexed(pageEntries, key = { _, entry -> entry.id }) { index, entry ->
                        HistoryRow(
                            entry = entry,
                            onClick = { onOpen(entry) },
                            onLongClick = { contextMenuEntry = entry },
                            modifier = Modifier
                                .then(if (index == 0) Modifier.focusRequester(firstRowFocus) else Modifier)
                                .focusProperties {
                                    if (index == 0) up = categoryFocus
                                    if (index == pageEntries.lastIndex) down = FocusRequester.Cancel
                                    left = FocusRequester.Cancel
                                    right = FocusRequester.Cancel
                                },
                        )
                    }
                }
            }
        }
    }

    contextMenuEntry?.let { entry ->
        val locationText = if (entry.path.isBlank()) entry.sourceTitle else "${entry.sourceTitle} / ${entry.path}"
        val entryIcon = historyKindIcon(entry.kind)
        val actions = listOf(
            FileMenuAction("跳转到所在目录", TvIcons.Folder) { onOpenDirectory(entry) },
            FileMenuAction("打开", entryIcon) { onOpen(entry) },
        )
        FileActionsDialog(
            title = entry.name,
            options = actions,
            description = locationText,
            icon = entryIcon,
            // 长文件名与长来源路径并排展示，比浏览器文件操作弹窗更宽以避免过度拥挤。
            width = 500.dp,
            onDismiss = { contextMenuEntry = null },
        )
    }
}

private fun historyKindIcon(kind: String): ImageVector = when (kind) {
    FileKind.Image.name -> TvIcons.Image
    FileKind.Text.name -> TvIcons.FileText
    FileKind.Audio.name -> TvIcons.Music
    FileKind.Video.name -> TvIcons.Film
    else -> TvIcons.File
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HistoryRow(
    entry: FileOpenHistoryEntry,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val touchPressed by interactionSource.collectIsPressedAsState()
    var keyPressed by remember { mutableStateOf(false) }
    val timestamp = remember(entry.openedAtMillis) {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(entry.openedAtMillis))
    }
    val locationText = if (entry.path.isBlank()) entry.sourceTitle else "${entry.sourceTitle} / ${entry.path}"
    Column(
        modifier
            .fillMaxWidth()
            .tvLuminousFocus(
                shape = TvControlShape,
                focused = focused,
                pressed = touchPressed || keyPressed,
                style = TvFocusStyle.LuminousPill,
                idleTint = Color.Transparent,
                scaleOnFocus = 1.01f,
            )
            .clip(TvControlShape)
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .tvClickable(
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick,
                interactionSource = interactionSource,
                onKeyPressChange = { keyPressed = it },
            )
            .padding(horizontal = TvSpacing.md, vertical = TvSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(TvSpacing.xs),
    ) {
        Text(
            text = entry.name,
            modifier = Modifier
                .fillMaxWidth()
                .then(if (focused) Modifier.basicMarquee(iterations = Int.MAX_VALUE) else Modifier),
            color = if (focused) TvColors.OnFocus else TvColors.TextPrimary,
            style = TvType.rowTitle,
            maxLines = 1,
            overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
        )
        val metaColor = if (focused) TvColors.OnFocusMuted else TvColors.TextSecondary
        Row(horizontalArrangement = Arrangement.spacedBy(TvSpacing.md)) {
            Text(
                locationText,
                modifier = Modifier.weight(1f),
                color = metaColor,
                style = TvType.meta,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(timestamp, color = metaColor, style = TvType.meta, maxLines = 1)
        }
    }
}
