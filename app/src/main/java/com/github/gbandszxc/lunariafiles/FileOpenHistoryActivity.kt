package com.github.gbandszxc.lunariafiles

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.persistence.DisplaySettingsRepository
import com.github.gbandszxc.lunariafiles.data.persistence.FileOpenHistoryEntry
import com.github.gbandszxc.lunariafiles.data.persistence.FileOpenHistoryRepository
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.onTvMenuKey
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

class FileOpenHistoryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val history = FileOpenHistoryRepository(applicationContext)
        val display = DisplaySettingsRepository(applicationContext)
        setContent {
            TvTheme {
                val scale: Float? by display.fontScale.collectAsState(initial = null)
                val entries: List<FileOpenHistoryEntry>? by history.entries.collectAsState(initial = null)
                TvDisplayScale(fontScale = scale) {
                    FileOpenHistoryScreen(entries, ::finish)
                }
            }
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
private fun FileOpenHistoryScreen(entries: List<FileOpenHistoryEntry>?, onBack: () -> Unit) {
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    var requestedPage by rememberSaveable { mutableIntStateOf(0) }
    val filtered = remember(entries, category) {
        entries.orEmpty().filter { category == null || it.kind == category }
    }
    val pageCount = ((filtered.size + HistoryPageSize - 1) / HistoryPageSize).coerceAtLeast(1)
    val page = requestedPage.coerceIn(0, pageCount - 1)
    val categoryFocus = remember { FocusRequester() }
    val backFocus = remember { FocusRequester() }
    val nextPageFocus = remember { FocusRequester() }
    LaunchedEffect(category) { categoryFocus.requestFocus() }

    Column(
        Modifier.fillMaxSize().onTvMenuKey { categoryFocus.requestFocus() }.tvBackdrop().padding(TvSpacing.xxl),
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
        Row(horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm)) {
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
                    }.then(if (selected) Modifier.focusRequester(categoryFocus) else Modifier),
                    labelMode = TvLabelMode.Always,
                    selected = selected,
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
                LazyColumn(Modifier.fillMaxWidth()) {
                    itemsIndexed(filtered.drop(page * HistoryPageSize).take(HistoryPageSize), key = { _, entry -> entry.id }) { index, entry ->
                        HistoryRow(entry, Modifier.focusProperties {
                            if (index == 0) up = categoryFocus
                        })
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryRow(entry: FileOpenHistoryEntry, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    val timestamp = remember(entry.openedAtMillis) {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(entry.openedAtMillis))
    }
    Column(
        modifier.fillMaxWidth()
            .tvLuminousFocus(
                shape = TvControlShape,
                focused = focused,
                style = TvFocusStyle.LuminousPill,
                idleTint = Color.Transparent,
            )
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .padding(horizontal = TvSpacing.md, vertical = TvSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(TvSpacing.xs),
    ) {
        Text(entry.name, color = if (focused) TvColors.OnFocus else TvColors.TextPrimary, style = TvType.rowTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val metaColor = if (focused) TvColors.OnFocusMuted else TvColors.TextSecondary
        Row(horizontalArrangement = Arrangement.spacedBy(TvSpacing.md)) {
            Text(
                "${entry.sourceTitle} / ${entry.path}",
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
