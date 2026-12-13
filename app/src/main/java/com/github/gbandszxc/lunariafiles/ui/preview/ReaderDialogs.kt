package com.github.gbandszxc.lunariafiles.ui.preview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.gbandszxc.lunariafiles.data.CodeLanguage
import com.github.gbandszxc.lunariafiles.data.CodeReadingSettings
import com.github.gbandszxc.lunariafiles.data.NovelPaper
import com.github.gbandszxc.lunariafiles.data.NovelReadingSettings
import com.github.gbandszxc.lunariafiles.data.PlainReadingSettings
import com.github.gbandszxc.lunariafiles.data.ReadingMode
import com.github.gbandszxc.lunariafiles.data.TextEncoding
import com.github.gbandszxc.lunariafiles.domain.FileInfoBuilder
import com.github.gbandszxc.lunariafiles.domain.FileProperty
import com.github.gbandszxc.lunariafiles.domain.reader.sampleText
import com.github.gbandszxc.lunariafiles.ui.components.FileInfoDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvMenu
import com.github.gbandszxc.lunariafiles.ui.components.TvMenuItem
import com.github.gbandszxc.lunariafiles.ui.components.TvSegmentedOption
import com.github.gbandszxc.lunariafiles.ui.components.TvSegmentedPill
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.viewmodel.ReaderController
import com.github.gbandszxc.lunariafiles.viewmodel.ReaderState

internal enum class ReaderDialog { Mode, Encoding, Language, Chapters, Settings, Info }

@Composable
internal fun ReaderDialogs(
    dialog: ReaderDialog,
    state: ReaderState,
    controller: ReaderController,
    onRead: () -> Unit,
    dismiss: () -> Unit,
) {
    val settings = state.options
    val info = state.info
    when (dialog) {
        ReaderDialog.Mode -> OptionsDialog(
            title = "展示方式",
            labels = ReadingMode.entries.map { it.label },
            selected = settings.mode.ordinal,
            detected = info?.autoMode?.label,
            dismiss = dismiss,
        ) {
            controller.setOptions(settings.copy(mode = ReadingMode.entries[it]))
            onRead()
        }
        ReaderDialog.Encoding -> OptionsDialog(
            title = "字符编码",
            labels = TextEncoding.entries.map { it.label },
            selected = settings.encoding.ordinal,
            detected = remember(info) {
                info?.sample?.let { runCatching { sampleText(it).encoding.label }.getOrNull() } ?: info?.encoding?.label
            },
            preview = info?.sample?.let { bytes ->
                { index ->
                    runCatching { sampleText(bytes, TextEncoding.entries[index]).text.trim().take(96) }
                        .getOrDefault("该编码无法正确解读文件头")
                }
            },
            dismiss = dismiss,
        ) {
            controller.setOptions(settings.copy(encoding = TextEncoding.entries[it]))
            onRead()
        }
        ReaderDialog.Language -> OptionsDialog(
            title = "代码语言",
            labels = CodeLanguage.entries.map { it.label },
            selected = settings.language.ordinal,
            detected = info?.language?.takeUnless { it == CodeLanguage.Auto }?.label ?: "无高亮",
            dismiss = dismiss,
        ) {
            controller.setOptions(settings.copy(language = CodeLanguage.entries[it]))
            onRead()
        }
        ReaderDialog.Chapters -> ChapterMenu(state, controller, onRead, dismiss)
        ReaderDialog.Settings -> when (state.mode) {
            ReadingMode.Novel -> NovelSettingsDialog(
                settings = state.settings.novel,
                isDefault = state.settings.isNovelDefault,
                change = { next -> controller.updateNovelSettings { next } },
                reset = controller::resetNovelSettings,
                onRead = onRead,
                dismiss = dismiss,
            )
            ReadingMode.Code -> CodeSettingsDialog(
                settings = state.settings.code,
                isDefault = state.settings.isCodeDefault,
                change = { next -> controller.updateCodeSettings { next } },
                reset = controller::resetCodeSettings,
                onRead = onRead,
                dismiss = dismiss,
            )
            else -> PlainSettingsDialog(
                settings = state.settings.plain,
                isDefault = state.settings.isPlainDefault,
                change = { next -> controller.updatePlainSettings { next } },
                reset = controller::resetPlainSettings,
                onRead = onRead,
                dismiss = dismiss,
            )
        }
        ReaderDialog.Info -> {
            val item = controller.media.item
            val details = buildList {
                if (info != null) {
                    if (info.title != item.name) add(FileProperty("书名", info.title))
                    if (info.author.isNotBlank()) add(FileProperty("作者", info.author))
                    add(FileProperty("编码", info.encoding.label))
                    add(FileProperty("展示", state.mode.label))
                    if (state.catalog.chapters.isNotEmpty()) {
                        add(FileProperty("目录", "${state.catalog.chapters.size} 个章节" + if (state.catalog.indexing) " · 索引中" else ""))
                    }
                    state.catalog.totalChars?.let { add(FileProperty("字符数", it.toString())) }
                }
            }
            FileInfoDialog(
                visible = true,
                info = FileInfoBuilder.build(item, sourceName = controller.media.source.title, extraMediaProperties = details),
                onDismissRequest = dismiss,
            )
        }
    }
}

@Composable
private fun OptionsDialog(
    title: String,
    labels: List<String>,
    selected: Int,
    detected: String?,
    dismiss: () -> Unit,
    preview: ((Int) -> String)? = null,
    choose: (Int) -> Unit,
) {
    val current = remember { FocusRequester() }
    var focused by remember { mutableIntStateOf(selected) }
    var requested by remember { mutableStateOf(false) }
    TvDialog(
        visible = true, title = title, width = 400.dp, onDismissRequest = dismiss,
        content = {
            if (preview != null) {
                Text(
                    text = remember(focused) { preview(focused) },
                    color = TvColors.TextSecondary, style = TvType.meta, maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                )
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 272.dp),
                state = rememberLazyListState(initialFirstVisibleItemIndex = (selected - 1).coerceAtLeast(0)),
                verticalArrangement = Arrangement.spacedBy(TvSpacing.xs),
            ) {
                items(labels.size) { index ->
                    TvMenuItem(
                        icon = if (index == selected) TvIcons.Check else null,
                        label = labels[index],
                        selected = index == selected,
                        trailing = if (index == 0) detected else null,
                        modifier = Modifier.fillMaxWidth().onFocusChanged { if (it.isFocused) focused = index },
                        focusRequester = if (index == selected) current else null,
                        onClick = { choose(index) },
                    )
                    if (index == selected && !requested) LaunchedEffect(Unit) {
                        requested = current.requestFocus()
                    }
                }
            }
        },
        actions = {
            TvActionButton(TvIcons.ArrowLeft, "返回", dismiss, compact = true, labelMode = TvLabelMode.Always)
        },
    )
}

@Composable
private fun ChapterMenu(state: ReaderState, controller: ReaderController, onRead: () -> Unit, dismiss: () -> Unit) {
    val chapters = state.catalog.chapters
    val active = state.currentChapter
    val initial = remember { active.coerceAtLeast(0) }
    val current = remember { FocusRequester() }
    var requested by remember { mutableStateOf(false) }
    TvMenu(expanded = true, onDismissRequest = dismiss, slideFromStart = true, width = 338.dp) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(TvSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
        ) {
            state.info?.cover?.let { ReaderIllustration(controller, it, Modifier.size(52.dp, 74.dp)) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(TvSpacing.xs)) {
                Text(state.info?.title.orEmpty(), color = TvColors.TextPrimary, style = TvType.sectionTitle,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!state.info?.author.isNullOrBlank()) {
                    Text(state.info.author, color = TvColors.TextSecondary, style = TvType.meta,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    if (state.catalog.indexing) "正在查找章节 · ${chapters.size}" else "目录 · ${chapters.size} 个章节",
                    style = TvType.caption, color = TvColors.TextSecondary,
                )
            }
        }
        if (chapters.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    state.catalog.warning ?: if (state.catalog.indexing) "正在查找章节" else "未识别到章节，可继续翻页阅读",
                    style = TvType.meta, color = TvColors.TextSecondary,
                )
            }
            TvMenuItem(TvIcons.ArrowLeft, "返回正文", onClick = onRead, focusRequester = current)
            LaunchedEffect(Unit) { current.requestFocus() }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                state = rememberLazyListState(initialFirstVisibleItemIndex = (initial - 2).coerceIn(chapters.indices)),
                verticalArrangement = Arrangement.spacedBy(TvSpacing.xs),
            ) {
                items(chapters.size) { index ->
                    val chapter = chapters[index]
                    TvMenuItem(
                        icon = if (index == active) TvIcons.Check else null,
                        label = chapter.title,
                        selected = index == active,
                        labelOverflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().padding(start = (chapter.depth * 12).dp),
                        focusRequester = if (index == initial) current else null,
                        onClick = { controller.jump(chapter); onRead() },
                    )
                    if (index == initial && !requested) LaunchedEffect(Unit) {
                        requested = current.requestFocus()
                    }
                }
            }
        }
    }
}

@Composable
private fun NovelSettingsDialog(
    settings: NovelReadingSettings,
    isDefault: Boolean,
    change: (NovelReadingSettings) -> Unit,
    reset: () -> Unit,
    onRead: () -> Unit,
    dismiss: () -> Unit,
) {
    val first = remember { FocusRequester() }
    TvDialog(
        visible = true,
        title = "小说设置",
        icon = TvIcons.Settings,
        titleTrailing = { Text("全局生效", color = TvColors.TextSecondary, style = TvType.meta) },
        width = 440.dp,
        onDismissRequest = dismiss,
        content = {
            LaunchedEffect(Unit) { first.requestFocus() }
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Stepper("字号", settings.fontSp, " sp", NovelReadingSettings.FONT_RANGE, 1, first) {
                    change(settings.copy(fontSp = it))
                }
                Stepper("行距", settings.lineHeightPercent, "%", NovelReadingSettings.LINE_HEIGHT_RANGE, 5) {
                    change(settings.copy(lineHeightPercent = it))
                }
                Stepper("段距", settings.paragraphGapDp, " dp", NovelReadingSettings.PARAGRAPH_GAP_RANGE, 2) {
                    change(settings.copy(paragraphGapDp = it))
                }
                Stepper("阅读宽度", settings.widthPercent, "%", NovelReadingSettings.WIDTH_PERCENT_RANGE, 5) {
                    change(settings.copy(widthPercent = it))
                }
                SegmentedOptionRow("纸色") {
                    TvSegmentedPill(options = NovelPaper.entries.map { paper ->
                        TvSegmentedOption(
                            label = paper.label,
                            selected = settings.paper == paper,
                            onClick = { change(settings.copy(paper = paper)) },
                        )
                    })
                }
                BooleanSegmentedRow("横屏双页", settings.doublePage, "双页", "单页") {
                    change(settings.copy(doublePage = it))
                }
            }
        },
        actions = {
            TvActionButton(
                TvIcons.RotateCcw, "恢复默认", reset,
                enabled = !isDefault, compact = true, labelMode = TvLabelMode.Always,
            )
            TvActionButton(TvIcons.Check, "完成", onRead, compact = true, labelMode = TvLabelMode.Always)
        },
    )
}

@Composable
private fun CodeSettingsDialog(
    settings: CodeReadingSettings,
    isDefault: Boolean,
    change: (CodeReadingSettings) -> Unit,
    reset: () -> Unit,
    onRead: () -> Unit,
    dismiss: () -> Unit,
) {
    val first = remember { FocusRequester() }
    TvDialog(
        visible = true,
        title = "代码设置",
        icon = TvIcons.Settings,
        titleTrailing = { Text("全局生效", color = TvColors.TextSecondary, style = TvType.meta) },
        width = 420.dp,
        onDismissRequest = dismiss,
        content = {
            LaunchedEffect(Unit) { first.requestFocus() }
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Stepper("字号", settings.fontSp, " sp", CodeReadingSettings.FONT_RANGE, 1, first) {
                    change(settings.copy(fontSp = it))
                }
                BooleanSegmentedRow("自动换行", settings.wrapLines, "开启", "关闭") {
                    change(settings.copy(wrapLines = it))
                }
            }
        },
        actions = {
            TvActionButton(
                TvIcons.RotateCcw, "恢复默认", reset,
                enabled = !isDefault, compact = true, labelMode = TvLabelMode.Always,
            )
            TvActionButton(TvIcons.Check, "完成", onRead, compact = true, labelMode = TvLabelMode.Always)
        },
    )
}

@Composable
private fun PlainSettingsDialog(
    settings: PlainReadingSettings,
    isDefault: Boolean,
    change: (PlainReadingSettings) -> Unit,
    reset: () -> Unit,
    onRead: () -> Unit,
    dismiss: () -> Unit,
) {
    val first = remember { FocusRequester() }
    TvDialog(
        visible = true,
        title = "纯文本设置",
        icon = TvIcons.Settings,
        titleTrailing = { Text("全局生效", color = TvColors.TextSecondary, style = TvType.meta) },
        width = 420.dp,
        onDismissRequest = dismiss,
        content = {
            LaunchedEffect(Unit) { first.requestFocus() }
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Stepper("字号", settings.fontSp, " sp", PlainReadingSettings.FONT_RANGE, 1, first) {
                    change(settings.copy(fontSp = it))
                }
                BooleanSegmentedRow("显示行号", settings.showLineNumbers, "开启", "关闭") {
                    change(settings.copy(showLineNumbers = it))
                }
            }
        },
        actions = {
            TvActionButton(
                TvIcons.RotateCcw, "恢复默认", reset,
                enabled = !isDefault, compact = true, labelMode = TvLabelMode.Always,
            )
            TvActionButton(TvIcons.Check, "完成", onRead, compact = true, labelMode = TvLabelMode.Always)
        },
    )
}

@Composable
private fun BooleanSegmentedRow(
    label: String,
    value: Boolean,
    trueLabel: String,
    falseLabel: String,
    onChange: (Boolean) -> Unit,
) {
    SegmentedOptionRow(label) {
        TvSegmentedPill(
            options = listOf(
                TvSegmentedOption(label = trueLabel, selected = value, onClick = { onChange(true) }),
                TvSegmentedOption(label = falseLabel, selected = !value, onClick = { onChange(false) }),
            ),
        )
    }
}

@Composable
private fun SegmentedOptionRow(
    label: String,
    content: @Composable () -> Unit,
) {
    Row(Modifier.fillMaxWidth().height(46.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = TvType.body, color = TvColors.TextPrimary, modifier = Modifier.weight(1f))
        content()
    }
}

@Composable
private fun Stepper(
    label: String,
    value: Int,
    suffix: String,
    range: IntRange,
    step: Int,
    focus: FocusRequester? = null,
    change: (Int) -> Unit,
) {
    Row(Modifier.fillMaxWidth().height(46.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = TvType.body, color = TvColors.TextPrimary, modifier = Modifier.weight(1f))
        TvActionButton(
            TvIcons.Minus, "减小$label", { change((value - step).coerceIn(range)) },
            modifier = if (focus == null) Modifier else Modifier.focusRequester(focus),
            enabled = value > range.first, labelMode = TvLabelMode.Never, compact = true,
        )
        Text("$value$suffix", Modifier.width(88.dp), textAlign = TextAlign.Center, style = TvType.label, color = TvColors.TextPrimary)
        TvActionButton(TvIcons.Plus, "增大$label", { change((value + step).coerceIn(range)) },
            enabled = value < range.last, labelMode = TvLabelMode.Never, compact = true)
    }
}
