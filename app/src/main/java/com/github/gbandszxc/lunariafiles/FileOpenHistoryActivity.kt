package com.github.gbandszxc.lunariafiles

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.persistence.AudioHistoryEntry
import com.github.gbandszxc.lunariafiles.data.persistence.AudioLibraryRepository
import com.github.gbandszxc.lunariafiles.data.persistence.AudioTrack
import com.github.gbandszxc.lunariafiles.domain.FileTypeDetector
import com.github.gbandszxc.lunariafiles.data.persistence.DisplaySettingsRepository
import com.github.gbandszxc.lunariafiles.data.persistence.FileOpenHistoryEntry
import com.github.gbandszxc.lunariafiles.data.persistence.FileOpenHistoryRepository
import com.github.gbandszxc.lunariafiles.data.persistence.HistoryRecord
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutAction
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutBindings
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutSettingsRepository
import com.github.gbandszxc.lunariafiles.domain.HistoryThumbnails
import com.github.gbandszxc.lunariafiles.domain.asFileItem
import com.github.gbandszxc.lunariafiles.ui.browser.FileActionsDialog
import com.github.gbandszxc.lunariafiles.ui.browser.FileInputDialog
import com.github.gbandszxc.lunariafiles.ui.browser.FileMenuAction
import com.github.gbandszxc.lunariafiles.ui.browser.FocusPosterTile
import com.github.gbandszxc.lunariafiles.ui.browser.MediaThumb
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.onShortcutKey
import com.github.gbandszxc.lunariafiles.ui.preview.formatVideoTime
import com.github.gbandszxc.lunariafiles.ui.theme.LocalAppShortcuts
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvControlShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvDisplayScale
import com.github.gbandszxc.lunariafiles.ui.theme.TvFocusStyle
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvPillShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvSizes
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvTheme
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvBackdrop
import com.github.gbandszxc.lunariafiles.ui.theme.tvLuminousFocus
import com.github.gbandszxc.lunariafiles.viewmodel.historyParentPath
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.awaitCancellation

internal enum class HistoryAction { OpenFile, OpenDirectory }

internal data class HistorySelection(
    val action: HistoryAction,
    val sourceKey: String,
    val path: String,
    val name: String,
    val asText: Boolean = false,
    val musicQuery: String? = null,
)

class FileOpenHistoryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val history = FileOpenHistoryRepository(applicationContext)
        val music = AudioLibraryRepository(applicationContext)
        val display = DisplaySettingsRepository(applicationContext)
        val shortcutRepository = ShortcutSettingsRepository(applicationContext)
        val thumbnails = HistoryThumbnails(applicationContext)
        setContent {
            LaunchedEffect(thumbnails) {
                try {
                    awaitCancellation()
                } finally {
                    thumbnails.close()
                }
            }
            TvTheme {
                val scale: Float? by display.fontScale.collectAsState(initial = null)
                val records by history.entries.collectAsState(initial = null)
                val shortcuts by shortcutRepository.bindings.collectAsState(initial = ShortcutBindings.Default)
                TvDisplayScale(fontScale = scale) {
                    CompositionLocalProvider(LocalAppShortcuts provides shortcuts) {
                        FileOpenHistoryScreen(
                            entries = records,
                            initialAudio = intent.getBooleanExtra(EXTRA_MUSIC, false),
                            music = music,
                            onPlayMusic = { entry, query -> finishWithSelection(HistoryAction.OpenFile, entry, query) },
                            thumbnails = thumbnails,
                            onBack = ::finish,
                            onOpen = { finishWithSelection(HistoryAction.OpenFile, it) },
                            onOpenDirectory = { finishWithSelection(HistoryAction.OpenDirectory, it) },
                        )
                    }
                }
            }
        }
    }

    private fun finishWithSelection(action: HistoryAction, entry: FileOpenHistoryEntry, musicQuery: String? = null) {
        if (isFinishing) return
        setResult(RESULT_OK, resultIntent(action, entry).putExtra(EXTRA_MUSIC_QUERY, musicQuery))
        finish()
    }

    internal companion object {
        const val EXTRA_ACTION = "history_action"
        const val EXTRA_MUSIC = "history_music"
        const val EXTRA_SOURCE_KEY = "history_source_key"
        const val EXTRA_PATH = "history_path"
        const val EXTRA_NAME = "history_name"
        private const val EXTRA_AS_TEXT = "history_as_text"
        private const val EXTRA_MUSIC_QUERY = "history_music_query"

        fun resultIntent(action: HistoryAction, entry: FileOpenHistoryEntry): Intent = Intent().apply {
            putExtra(EXTRA_ACTION, action.name)
            putExtra(EXTRA_SOURCE_KEY, entry.sourceKey)
            putExtra(EXTRA_PATH, entry.path)
            putExtra(EXTRA_NAME, entry.name)
            putExtra(EXTRA_AS_TEXT, entry.kind == FileKind.Text.name && FileTypeDetector.detect(entry.name, false) != FileKind.Text)
        }

        fun parseResult(data: Intent?): HistorySelection? {
            if (data == null) return null
            val actionName = data.getStringExtra(EXTRA_ACTION) ?: return null
            val action = HistoryAction.entries.firstOrNull { it.name == actionName } ?: return null
            val sourceKey = data.getStringExtra(EXTRA_SOURCE_KEY)?.takeIf(String::isNotBlank) ?: return null
            val path = data.getStringExtra(EXTRA_PATH)?.takeIf(String::isNotBlank) ?: return null
            val name = data.getStringExtra(EXTRA_NAME)?.takeIf(String::isNotBlank) ?: path.substringAfterLast('/')
            return HistorySelection(
                action, sourceKey, path, name, data.getBooleanExtra(EXTRA_AS_TEXT, false),
                data.getStringExtra(EXTRA_MUSIC_QUERY),
            )
        }
    }
}

private const val HistoryColumns = 4
private const val MusicHistoryPageSize = 50

private fun AudioHistoryEntry.asRecord(index: Int) = HistoryRecord(
    FileOpenHistoryEntry(
        id = -(index + 1L),
        sourceKey = track.sourceKey, sourceTitle = track.sourceTitle,
        path = track.path, name = track.name, kind = FileKind.Audio.name,
        openedAtMillis = playedAtMillis, size = track.size, modifiedAtMillis = track.modifiedAtMillis,
    ),
)

@Composable
private fun MusicHistoryTools(
    query: String,
    count: Int,
    page: Int,
    pages: Int,
    searchFocus: FocusRequester,
    categoryFocus: FocusRequester,
    contentFocus: FocusRequester,
    onSearch: (String) -> Unit,
    onPage: (Int) -> Unit,
) {
    var editing by remember { mutableStateOf(false) }
    val controls = Modifier.focusProperties {
        up = categoryFocus
        down = contentFocus
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = TvSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
    ) {
        TvActionButton(
            TvIcons.Search, "搜索音乐", { editing = true },
            modifier = controls.focusRequester(searchFocus),
            labelMode = TvLabelMode.Always, compact = true,
        )
        if (query.isNotEmpty()) {
            TvActionButton(TvIcons.X, "清除搜索", { onSearch("") }, modifier = controls, compact = true)
        }
        Text(
            if (query.isEmpty()) "最近播放 · $count 首" else "「$query」 · $count 首",
            modifier = Modifier.weight(1f), color = TvColors.TextSecondary, style = TvType.meta,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (pages > 1) {
            TvActionButton(
                TvIcons.ChevronLeft, "上一页", { onPage(page - 1) },
                modifier = controls, enabled = page > 0, compact = true, labelMode = TvLabelMode.Never,
            )
            Text("${page + 1} / $pages", color = TvColors.TextPrimary, style = TvType.label)
            TvActionButton(
                TvIcons.ChevronRight, "下一页", { onPage(page + 1) },
                modifier = controls, enabled = page + 1 < pages, compact = true, labelMode = TvLabelMode.Never,
            )
        }
    }
    if (editing) {
        FileInputDialog(
            "搜索音乐", "搜索内容", "搜索", initial = query, icon = TvIcons.Search,
            placeholder = "文件名、曲名、歌手或专辑", focusInput = true,
            onDismiss = { editing = false }, valid = { it.length <= 256 },
            onSubmit = {
                editing = false
                onSearch(it.trim())
            },
        )
    }
}

private val historyFilters = listOf(
    null to "全部",
    FileKind.Video to "视频",
    FileKind.Audio to "音频",
    FileKind.Image to "图片",
    FileKind.Text to "文本",
)

@Composable
internal fun FileOpenHistoryScreen(
    entries: List<HistoryRecord>?,
    onBack: () -> Unit,
    onOpen: (FileOpenHistoryEntry) -> Unit = {},
    onOpenDirectory: (FileOpenHistoryEntry) -> Unit = {},
    thumbnails: HistoryThumbnails? = null,
    initialAudio: Boolean = false,
    music: AudioLibraryRepository? = null,
    onPlayMusic: (FileOpenHistoryEntry, String) -> Unit = { entry, _ -> onOpen(entry) },
) {
    var category by rememberSaveable { mutableStateOf(FileKind.Audio.name.takeIf { initialAudio }) }
    var contextMenuEntry by remember { mutableStateOf<FileOpenHistoryEntry?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var requestedPage by rememberSaveable { mutableIntStateOf(0) }
    val musicActive = category == FileKind.Audio.name && music != null
    val audioEntries = if (musicActive) key(query) {
        remember(music, query) { music.history(query) }.collectAsState(initial = null).value
    } else null
    val count = audioEntries?.size ?: 0
    val pages = ((count + MusicHistoryPageSize - 1) / MusicHistoryPageSize).coerceAtLeast(1)
    val page = requestedPage.coerceIn(0, pages - 1)
    val loading = if (musicActive) audioEntries == null else entries == null
    val filtered = remember(entries, category, audioEntries, page) {
        if (musicActive) {
            val first = page * MusicHistoryPageSize
            return@remember audioEntries.orEmpty().drop(first).take(MusicHistoryPageSize)
                .mapIndexed { index, row -> row.asRecord(first + index) }
        }
        val records = entries.orEmpty().filter { category == null || it.entry.kind == category }.toMutableList()
        // 仅将最近一部可续播视频置顶，其他文件保持打开顺序。
        val resumeIndex = records.indexOfFirst { it.positionMs != null }
        if (resumeIndex > 0) records.add(0, records.removeAt(resumeIndex))
        records
    }
    val categoryFocus = remember { FocusRequester() }
    val searchFocus = remember { FocusRequester() }
    val firstCard = remember { FocusRequester() }
    val shortcuts = LocalAppShortcuts.current
    val gridState = remember(category, page, query) { LazyGridState() }
    var focusedId by remember(category, page, query) { mutableStateOf<Long?>(null) }
    var focusFirst by remember { mutableStateOf(true) }
    val current = filtered.firstOrNull { it.entry.id == focusedId } ?: filtered.firstOrNull()

    fun contentFocus() = when {
        filtered.isEmpty() -> FocusRequester.Cancel
        gridState.firstVisibleItemIndex == 0 -> firstCard
        else -> FocusRequester.Default
    }

    fun open(entry: FileOpenHistoryEntry) {
        if (musicActive) onPlayMusic(entry, query) else onOpen(entry)
    }

    fun showPage(index: Int) {
        if (index in 0 until pages && index != page) {
            focusFirst = true
            requestedPage = index
        }
    }

    LaunchedEffect(loading, filtered.isEmpty(), musicActive) {
        if (!loading && filtered.isEmpty()) {
            if (musicActive) searchFocus.requestFocus() else categoryFocus.requestFocus()
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event ->
                if (!musicActive || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.PageUp -> showPage(page - 1)
                    Key.PageDown -> showPage(page + 1)
                    else -> return@onPreviewKeyEvent false
                }
                true
            }
            .onShortcutKey(shortcuts.keyCode(ShortcutAction.BrowserMenu)) { categoryFocus.requestFocus() }
            .tvBackdrop()
            .padding(horizontal = TvSpacing.lg, vertical = TvSpacing.xl),
        verticalArrangement = Arrangement.spacedBy(TvSpacing.md),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = TvSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
        ) {
            TvActionButton(
                TvIcons.ArrowLeft, "返回", onBack,
                modifier = Modifier.focusProperties {
                    left = FocusRequester.Cancel
                    up = FocusRequester.Cancel
                    down = if (musicActive) searchFocus else contentFocus()
                },
            )
            Text("打开历史", color = TvColors.TextPrimary, style = TvType.pageTitle)
            Spacer(Modifier.weight(1f))
            historyFilters.forEachIndexed { index, (kind, label) ->
                val selected = category == kind?.name
                TvActionButton(
                    icon = null,
                    label = label,
                    onClick = { category = kind?.name },
                    modifier = Modifier.focusProperties {
                        up = FocusRequester.Cancel
                        if (index == historyFilters.lastIndex) right = FocusRequester.Cancel
                        down = if (musicActive) searchFocus else contentFocus()
                    }.then(if (selected) Modifier.focusRequester(categoryFocus) else Modifier),
                    labelMode = TvLabelMode.Always,
                    selected = selected,
                )
            }
        }
        if (musicActive) {
            MusicHistoryTools(
                query, count, page, pages, searchFocus, categoryFocus, contentFocus(),
                onSearch = { text ->
                    if (text != query) {
                        focusFirst = true
                        requestedPage = 0
                        query = text
                    }
                },
                onPage = ::showPage,
            )
        }
        if (current == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    when {
                        loading -> "正在读取历史…"
                        musicActive -> if (query.isBlank()) "暂无音乐历史" else "没有匹配的音乐"
                        entries.isNullOrEmpty() -> "暂无打开历史"
                        else -> "此类别暂无打开历史"
                    },
                    color = TvColors.TextSecondary,
                    style = TvType.rowTitle,
                )
            }
        } else {
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                // 保持两行完整卡片，缩放或矮屏下允许内容超出最小高度后自然滚动。
                val rowHeight = (maxHeight - TvSpacing.sm * 2 - TvSpacing.lg) / 2
                LazyVerticalGrid(
                    columns = GridCells.Fixed(HistoryColumns),
                    modifier = Modifier.fillMaxSize(),
                    state = gridState,
                    contentPadding = PaddingValues(TvSpacing.sm),
                    horizontalArrangement = Arrangement.spacedBy(TvSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(TvSpacing.lg),
                ) {
                    itemsIndexed(filtered, key = { _, record -> record.entry.id }) { index, record ->
                        HistoryCard(
                            record = record,
                            track = audioEntries?.getOrNull(page * MusicHistoryPageSize + index)?.track,
                            thumbnails = thumbnails,
                            modifier = Modifier
                                .heightIn(min = rowHeight.coerceAtLeast(0.dp))
                                .wrapContentHeight()
                                .then(if (index == 0) Modifier.focusRequester(firstCard) else Modifier)
                                .focusProperties {
                                    if (index < HistoryColumns) up = if (musicActive) searchFocus else categoryFocus
                                    if (index / HistoryColumns == filtered.lastIndex / HistoryColumns) down = FocusRequester.Cancel
                                    if (index % HistoryColumns == 0) left = FocusRequester.Cancel
                                    if (index % HistoryColumns == HistoryColumns - 1 || index == filtered.lastIndex) {
                                        right = FocusRequester.Cancel
                                    }
                                },
                            initiallyFocused = index == 0 && focusFirst,
                            onFocus = {
                                focusedId = record.entry.id
                                focusFirst = false
                            },
                            onOpen = { open(record.entry) },
                            onMenu = { contextMenuEntry = record.entry },
                        )
                    }
                }
            }
            HistoryLocation(current)
        }
    }

    contextMenuEntry?.let { entry ->
        val entryIcon = historyKindIcon(entry.kind)
        FileActionsDialog(
            title = entry.name,
            options = listOf(
                FileMenuAction("跳转到所在目录", TvIcons.Folder) { onOpenDirectory(entry) },
                FileMenuAction("打开", entryIcon) { open(entry) },
            ),
            description = entry.directoryLabel(),
            icon = entryIcon,
            width = 500.dp,
            onDismiss = { contextMenuEntry = null },
        )
    }
}

private fun FileOpenHistoryEntry.directoryLabel(): String {
    val parent = historyParentPath(path)
    return if (parent.isEmpty()) "$sourceTitle /" else "$sourceTitle / ${parent.replace("/", " / ")}"
}

@Composable
private fun HistoryLocation(record: HistoryRecord) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = TvSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
    ) {
        Icon(TvIcons.Folder, null, modifier = Modifier.size(TvSizes.icon), tint = TvColors.TextSecondary)
        Text(
            text = record.entry.directoryLabel(),
            modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE),
            color = TvColors.TextSecondary,
            style = TvType.meta,
            maxLines = 1,
        )
        Text(
            text = if (record.positionMs == null) "确认打开" else "确认续播",
            color = TvColors.TextSecondary,
            style = TvType.caption,
        )
        Text("菜单 / 长按 · 跳转到所在目录", color = TvColors.TextSecondary, style = TvType.caption)
    }
}

private fun historyKindIcon(kind: String): ImageVector = when (kind) {
    FileKind.Image.name -> TvIcons.Image
    FileKind.Text.name -> TvIcons.FileText
    FileKind.Audio.name -> TvIcons.Music
    FileKind.Video.name -> TvIcons.Film
    else -> TvIcons.File
}

@Composable
private fun HistoryCard(
    record: HistoryRecord,
    track: AudioTrack?,
    thumbnails: HistoryThumbnails?,
    modifier: Modifier,
    initiallyFocused: Boolean,
    onFocus: () -> Unit,
    onOpen: () -> Unit,
    onMenu: () -> Unit,
) {
    val entry = record.entry
    val item = remember(entry) { entry.asFileItem() }
    val thumbnail by produceState<File?>(null, thumbnails, item) {
        value = thumbnails?.load(item)
    }
    val subtitle = remember(record, track) {
        track?.let { listOf(it.artist, it.album).filter(String::isNotBlank).joinToString(" · ").takeIf(String::isNotBlank) }
            ?: record.positionMs?.let { "继续观看 · ${formatVideoTime(it)}" }
            ?: "${entry.sourceTitle} · ${historyTime(entry.openedAtMillis)}"
    }
    FocusPosterTile(
        modifier = modifier.fillMaxWidth(),
        initiallyFocused = initiallyFocused,
        onInitialFocus = {},
        onFocus = onFocus,
        onClick = onOpen,
        onLongClick = onMenu,
        thumbContent = { focused, pressed ->
            Box(
                Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                    .tvLuminousFocus(
                        shape = TvControlShape,
                        focused = focused,
                        pressed = pressed,
                        style = TvFocusStyle.OpticalFrame,
                        idleTint = Color.Transparent,
                        scaleOnFocus = 1.06f,
                        focusFrameWidth = 2.dp,
                        elevationShadow = true,
                    ),
            ) {
                MediaThumb(
                    item = item,
                    thumbnail = thumbnail,
                    modifier = Modifier.fillMaxSize(),
                    shape = TvControlShape,
                    onThumbnailVisible = {},
                    onThumbnailHidden = {},
                    focused = focused,
                    fitCover = item.kind == FileKind.Audio || item.kind == FileKind.Text,
                )
                val duration = record.durationMs
                if (record.positionMs != null && duration != null && duration > 0L) {
                    val progress = (record.positionMs.toFloat() / duration).coerceIn(0f, 1f)
                    Box(
                        Modifier.align(Alignment.BottomCenter)
                            .padding(horizontal = TvSpacing.md, vertical = TvSpacing.sm)
                            .fillMaxWidth().height(TvSpacing.xs)
                            .background(TvColors.GlassOverlay, TvPillShape),
                    ) {
                        Box(Modifier.fillMaxWidth(progress).height(TvSpacing.xs).background(TvColors.Accent, TvPillShape))
                    }
                }
            }
        },
        textContent = { focused ->
            Text(
                text = track?.title?.takeIf(String::isNotBlank) ?: entry.name,
                modifier = Modifier.fillMaxWidth()
                    .then(if (focused) Modifier.basicMarquee(iterations = Int.MAX_VALUE) else Modifier),
                color = TvColors.TextPrimary,
                style = TvType.gridTitle,
                maxLines = 1,
                overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                color = if (record.positionMs != null) TvColors.Accent else TvColors.TextSecondary,
                style = TvType.meta,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
    )
}

private fun historyTime(millis: Long): String {
    val opened = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
    val today = LocalDate.now()
    val pattern = when (opened.toLocalDate()) {
        today -> "今天 HH:mm"
        today.minusDays(1) -> "昨天 HH:mm"
        else -> if (opened.year == today.year) "M月d日 HH:mm" else "yyyy年M月d日"
    }
    return opened.format(DateTimeFormatter.ofPattern(pattern))
}
