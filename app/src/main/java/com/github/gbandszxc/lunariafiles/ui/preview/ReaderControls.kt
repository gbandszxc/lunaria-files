package com.github.gbandszxc.lunariafiles.ui.preview

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.gbandszxc.lunariafiles.browser.isHtmlDocument
import com.github.gbandszxc.lunariafiles.data.CodeLanguage
import com.github.gbandszxc.lunariafiles.data.ReadingMode
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.plugins.PluginActions
import com.github.gbandszxc.lunariafiles.plugins.PluginSurface
import com.github.gbandszxc.lunariafiles.plugins.externalEnabledPlugins
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvActionTone
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvPillShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvSizes
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass
import com.github.gbandszxc.lunariafiles.viewmodel.ReaderController
import com.github.gbandszxc.lunariafiles.viewmodel.ReaderState

internal class ReaderFocus(mode: ReadingMode) {
    val back = FocusRequester()
    val modeButton = FocusRequester()
    val chapters = FocusRequester()
    val doublePage = FocusRequester()
    val language = FocusRequester()
    val wrap = FocusRequester()
    val pan = FocusRequester()
    val lineNumbers = FocusRequester()
    val settings = FocusRequester()
    val encoding = FocusRequester()
    val webRender = FocusRequester()
    val info = FocusRequester()
    val plugins = FocusRequester()
    val previous = FocusRequester()
    val next = FocusRequester()
    var lastTop = if (mode == ReadingMode.Novel) chapters else modeButton
    var last = lastTop
}

private data class ReaderAction(
    val focusRequester: FocusRequester,
    val icon: ImageVector,
    val label: String,
    val selected: Boolean = false,
    val enabled: Boolean = true,
    val tone: TvActionTone = TvActionTone.Ghost,
    val labelMode: TvLabelMode = TvLabelMode.OnFocus,
    val click: () -> Unit,
)

@Composable
internal fun ReaderControls(
    name: String,
    reader: ReaderState,
    controller: ReaderController,
    spread: ReaderSpread,
    novelProgress: String?,
    focus: ReaderFocus,
    busy: Boolean,
    panning: Boolean,
    onPan: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    open: (ReaderDialog) -> Unit,
    onBack: () -> Unit,
    onOpenWebPage: ((StreamingMedia) -> Unit)? = null,
) {
    val hasPrevious = spread.previous != null
    val hasNext = spread.next != null
    val canPan = spread.first.frame.panLimit > 0f
    val down = if (hasPrevious && !hasNext) focus.previous else focus.next
    val status = reader.status(canPan, panning)
    Column(Modifier.fillMaxSize().testTag("reader-controls")) {
        Box(Modifier.fillMaxWidth().padding(horizontal = TvSpacing.xl, vertical = TvSpacing.md)) {
            ReaderToolbar(name, reader, controller, focus, down, canPan, panning, onPan, open, onBack, onOpenWebPage)
        }
        Spacer(Modifier.weight(1f))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = TvSpacing.xl, vertical = TvSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f).padding(end = TvSpacing.md), contentAlignment = Alignment.CenterStart) {
                if (status.isNotBlank()) {
                    Box(
                        Modifier
                            .heightIn(min = TvSizes.action)
                            .tvLiquidGlass(TvPillShape, TvColors.GlassFallbackOpaque, elevationShadow = true)
                            .padding(horizontal = TvSpacing.lg, vertical = TvSpacing.sm),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = status,
                            color = TvColors.TextPrimary,
                            style = TvType.meta,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Row(
                Modifier.tvLiquidGlass(TvPillShape, TvColors.GlassFallbackOpaque, elevationShadow = true)
                    .padding(TvSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
            ) {
                TvActionButton(
                    TvIcons.ChevronLeft, "上一页", onPrevious,
                    enabled = hasPrevious && !busy, compact = true, tone = TvActionTone.Ghost,
                    modifier = Modifier.pageButton(focus, focus.previous, right = focus.next),
                )
                Text(
                    novelProgress ?: spread.counter(reader.mode),
                    modifier = Modifier.testTag("reader-progress").widthIn(min = when (reader.mode) {
                        ReadingMode.Novel -> 176.dp
                        ReadingMode.Code -> 148.dp
                        else -> 84.dp
                    }),
                    textAlign = TextAlign.Center, color = TvColors.TextPrimary, style = TvType.meta, maxLines = 1,
                )
                TvActionButton(
                    TvIcons.ChevronRight, "下一页", onNext,
                    enabled = hasNext && !busy && !spread.pending, compact = true, tone = TvActionTone.Ghost,
                    modifier = Modifier.pageButton(focus, focus.next, left = focus.previous),
                )
            }
            Spacer(Modifier.weight(1f))
        }
    }
}

private fun Modifier.pageButton(
    focus: ReaderFocus,
    button: FocusRequester,
    left: FocusRequester = FocusRequester.Cancel,
    right: FocusRequester = FocusRequester.Cancel,
) = focusRequester(button).focusProperties {
    up = focus.lastTop
    down = FocusRequester.Cancel
    this.left = left
    this.right = right
}.onFocusChanged { if (it.isFocused) focus.last = button }

private fun ReaderState.status(canPan: Boolean, panning: Boolean): String = when {
    panning -> "左右键横向移动 · 返回退出横移"
    canPan -> "保留原行 · 工具栏可开启横移"
    catalog.warning != null -> catalog.warning
    mode == ReadingMode.Novel -> catalog.chapters.getOrNull(currentChapter)?.title
        ?: if (catalog.indexing) "正在查找章节" else info?.title.orEmpty()
    mode == ReadingMode.Code -> if (settings.code.wrapLines) "自动换行" else "保留原行"
    catalog.chapters.size >= 2 -> "检测到章节，可切换至小说模式"
    else -> info?.encoding?.label.orEmpty()
}

private fun ReaderSpread.counter(mode: ReadingMode): String {
    val section = first.section
    val frame = first.frame
    return when {
        mode == ReadingMode.Code -> {
            val end = frame.lines[frame.page.rows.last].sourceLine
            if (frame.line == end) "第 $end 行" else "${frame.line} – $end 行"
        }
        section.next == null && section.previous == null && first.content.windows.size == 1 -> {
            "${frame.pageIndex + 1} / ${frame.pages.size}"
        }
        section.extent == 0.0 -> "第 ${frame.line} 行"
        next == null -> "100%"
        else -> "${section.progress(frame.page.start, first.content.text.length)}%"
    }
}

@Composable
private fun ReaderToolbar(
    name: String,
    reader: ReaderState,
    controller: ReaderController,
    focus: ReaderFocus,
    down: FocusRequester,
    canPan: Boolean,
    panning: Boolean,
    onPan: () -> Unit,
    open: (ReaderDialog) -> Unit,
    onBack: () -> Unit,
    onOpenWebPage: ((StreamingMedia) -> Unit)? = null,
) {
    val plugins = externalEnabledPlugins(PluginSurface.Text)
    val options = reader.options
    val settings = reader.settings
    val actions = buildList {
        val label = if (options.mode == ReadingMode.Auto) "自动 / ${reader.mode.label}" else reader.mode.label
        add(
            ReaderAction(
                focusRequester = focus.modeButton,
                icon = TvIcons.FileText,
                label = label,
                tone = TvActionTone.Neutral,
                labelMode = TvLabelMode.Always,
            ) { open(ReaderDialog.Mode) },
        )
        when (reader.mode) {
            ReadingMode.Novel -> {
                add(ReaderAction(focus.chapters, TvIcons.List, "目录") { open(ReaderDialog.Chapters) })
                val doublePage = settings.novel.doublePage
                add(
                    ReaderAction(
                        focusRequester = focus.doublePage,
                        icon = if (doublePage) TvIcons.DoublePage else TvIcons.SinglePage,
                        label = if (doublePage) "双页" else "单页",
                        selected = doublePage,
                    ) { controller.updateNovelSettings { it.copy(doublePage = !doublePage) } },
                )
                add(ReaderAction(focus.settings, TvIcons.Settings, "小说设置") { open(ReaderDialog.Settings) })
            }
            ReadingMode.Code -> {
                val language = reader.language.takeUnless { it == CodeLanguage.Auto }?.label ?: "选择语言"
                add(
                    ReaderAction(
                        focusRequester = focus.language,
                        icon = TvIcons.File,
                        label = language,
                        tone = TvActionTone.Neutral,
                        labelMode = TvLabelMode.Always,
                    ) { open(ReaderDialog.Language) },
                )
                val wrapLines = settings.code.wrapLines
                add(
                    ReaderAction(focus.wrap, TvIcons.WrapText, "自动换行", selected = wrapLines) {
                        controller.updateCodeSettings { it.copy(wrapLines = !wrapLines) }
                    },
                )
                if (!wrapLines) {
                    add(
                        ReaderAction(
                            focusRequester = focus.pan,
                            icon = TvIcons.ArrowLeftRight,
                            label = if (panning) "退出横移" else "横向移动",
                            enabled = canPan,
                            selected = panning,
                            click = onPan,
                        ),
                    )
                }
                add(ReaderAction(focus.settings, TvIcons.Settings, "代码设置") { open(ReaderDialog.Settings) })
            }
            else -> {
                val showLineNumbers = settings.plain.showLineNumbers
                add(
                    ReaderAction(focus.lineNumbers, TvIcons.List, "显示行号", selected = showLineNumbers) {
                        controller.updatePlainSettings { it.copy(showLineNumbers = !showLineNumbers) }
                    },
                )
                add(ReaderAction(focus.settings, TvIcons.Settings, "纯文本设置") { open(ReaderDialog.Settings) })
            }
        }
        if (controller.supportsEncoding) add(ReaderAction(focus.encoding, TvIcons.Keyboard, "编码") { open(ReaderDialog.Encoding) })
        if (onOpenWebPage != null && controller.media.item.isHtmlDocument()) {
            add(ReaderAction(focus.webRender, TvIcons.Globe, "网页渲染") { onOpenWebPage(controller.media) })
        }
    }
    fun item(target: FocusRequester, left: FocusRequester, right: FocusRequester) =
        Modifier.focusRequester(target).focusProperties {
            up = FocusRequester.Cancel
            this.down = down
            this.left = left
            this.right = right
        }.onFocusChanged {
            if (it.isFocused) {
                focus.last = target
                focus.lastTop = target
            }
        }
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
    ) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            Row(
                Modifier
                    .tvLiquidGlass(TvPillShape, TvColors.GlassFallbackOpaque, elevationShadow = true)
                    .padding(start = TvSpacing.xs, top = TvSpacing.xs, bottom = TvSpacing.xs, end = TvSpacing.lg),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(TvSpacing.xs),
            ) {
                TvActionButton(
                    TvIcons.ArrowLeft, "返回", onBack, tone = TvActionTone.Ghost,
                    modifier = item(focus.back, FocusRequester.Cancel, actions.first().focusRequester),
                )
                Text(
                    name,
                    color = TvColors.TextPrimary,
                    style = TvType.sectionTitle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(
            modifier = Modifier
                .tvLiquidGlass(TvPillShape, TvColors.GlassFallbackOpaque, elevationShadow = true)
                .padding(TvSpacing.xs)
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TvSpacing.xs),
        ) {
            for (index in actions.indices) {
                val action = actions[index]
                val right = when {
                    index < actions.lastIndex -> actions[index + 1].focusRequester
                    plugins.isNotEmpty() -> focus.plugins
                    else -> focus.info
                }
                TvActionButton(
                    icon = action.icon, label = action.label, onClick = action.click,
                    tone = action.tone, selected = action.selected, enabled = action.enabled, labelMode = action.labelMode,
                    modifier = item(
                        action.focusRequester,
                        actions.getOrNull(index - 1)?.focusRequester ?: focus.back,
                        right,
                    ),
                )
            }
            PluginActions(
                plugins, PluginSurface.Text, name, controller.media.item.handle.path,
                item(focus.plugins, actions.last().focusRequester, focus.info),
                media = controller.media,
            )
            TvActionButton(
                icon = TvIcons.Info,
                label = "信息",
                onClick = { open(ReaderDialog.Info) },
                tone = TvActionTone.Ghost,
                labelMode = TvLabelMode.Never,
                modifier = item(
                    focus.info,
                    if (plugins.isNotEmpty()) focus.plugins else actions.last().focusRequester,
                    FocusRequester.Cancel,
                ),
            )
        }
    }
}
