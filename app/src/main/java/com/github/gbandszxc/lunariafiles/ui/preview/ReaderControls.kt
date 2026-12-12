package com.github.gbandszxc.lunariafiles.ui.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.gbandszxc.lunariafiles.data.CodeLanguage
import com.github.gbandszxc.lunariafiles.data.ReadingMode
import com.github.gbandszxc.lunariafiles.plugins.PluginActions
import com.github.gbandszxc.lunariafiles.plugins.PluginSurface
import com.github.gbandszxc.lunariafiles.plugins.enabledPlugins
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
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
    val toolbar = List(6) { FocusRequester() }
    val plugins = FocusRequester()
    val previous = FocusRequester()
    val next = FocusRequester()
    var lastTop = toolbar[if (mode == ReadingMode.Novel) 1 else 0]
    var last = lastTop
}

private data class ReaderAction(
    val icon: ImageVector,
    val label: String,
    val selected: Boolean = false,
    val enabled: Boolean = true,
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
) {
    val hasPrevious = spread.previous != null
    val hasNext = spread.next != null
    val canPan = spread.first.frame.panLimit > 0f
    val down = if (hasPrevious && !hasNext) focus.previous else focus.next
    // 菜单覆盖在浅色纸面上时，文字和按键背后保持不透明，仅在靠正文一侧淡出。
    val topScrim = Brush.verticalGradient(0f to TvColors.Background, 0.62f to TvColors.Panel, 1f to Color.Transparent)
    val bottomScrim = Brush.verticalGradient(0f to Color.Transparent, 0.38f to TvColors.Panel, 1f to TvColors.Background)
    Column(Modifier.fillMaxSize().testTag("reader-controls")) {
        Box(
            Modifier.fillMaxWidth().background(topScrim)
                .padding(horizontal = TvSpacing.xl).padding(top = TvSpacing.md, bottom = TvSpacing.xxxl),
        ) {
            ReaderToolbar(name, reader, controller, focus, down, canPan, panning, onPan, open, onBack)
        }
        Spacer(Modifier.weight(1f))
        Row(
            Modifier.fillMaxWidth().background(bottomScrim)
                .padding(horizontal = TvSpacing.xl).padding(top = TvSpacing.xxxl, bottom = TvSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = reader.status(canPan, panning),
                modifier = Modifier.weight(1f).padding(end = TvSpacing.md),
                color = TvColors.TextPrimary, style = TvType.meta,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Row(
                Modifier.tvLiquidGlass(TvPillShape, TvColors.GlassOverlay, elevationShadow = true)
                    .padding(horizontal = TvSpacing.sm, vertical = TvSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
            ) {
                TvActionButton(
                    TvIcons.ChevronLeft, "上一页", onPrevious, enabled = hasPrevious && !busy, compact = true,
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
                    TvIcons.ChevronRight, "下一页", onNext, enabled = hasNext && !busy && !spread.pending, compact = true,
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
    mode == ReadingMode.Code -> if (options.wrapCode) "自动换行" else "保留原行"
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
) {
    val plugins = enabledPlugins(PluginSurface.Text)
    val options = reader.options
    val actions = buildList {
        val label = if (options.mode == ReadingMode.Auto) "自动 / ${reader.mode.label}" else reader.mode.label
        add(ReaderAction(TvIcons.FileText, label, labelMode = TvLabelMode.Always) { open(ReaderDialog.Mode) })
        when (reader.mode) {
            ReadingMode.Novel -> {
                add(ReaderAction(TvIcons.List, "目录") { open(ReaderDialog.Chapters) })
                val doublePage = options.novelDoublePage
                add(ReaderAction(
                    if (doublePage) TvIcons.DoublePage else TvIcons.SinglePage,
                    if (doublePage) "双页" else "单页", selected = doublePage,
                ) { controller.setOptions(options.copy(novelDoublePage = !doublePage)) })
                add(ReaderAction(TvIcons.Settings, "排版") { open(ReaderDialog.Typography) })
            }
            ReadingMode.Code -> {
                val language = reader.language.takeUnless { it == CodeLanguage.Auto }?.label ?: "选择语言"
                add(ReaderAction(TvIcons.File, language, labelMode = TvLabelMode.Always) { open(ReaderDialog.Language) })
                add(ReaderAction(TvIcons.WrapText, "自动换行", selected = options.wrapCode) {
                    controller.setOptions(options.copy(wrapCode = !options.wrapCode))
                })
                if (!options.wrapCode) {
                    add(ReaderAction(TvIcons.ArrowLeftRight, if (panning) "退出横移" else "横向移动",
                        enabled = canPan, selected = panning, click = onPan))
                }
            }
            else -> add(ReaderAction(TvIcons.List, "显示行号", selected = options.showLineNumbers) {
                controller.setOptions(options.copy(showLineNumbers = !options.showLineNumbers))
            })
        }
        if (controller.supportsEncoding) add(ReaderAction(TvIcons.Keyboard, "编码") { open(ReaderDialog.Encoding) })
        add(ReaderAction(TvIcons.Info, "信息", labelMode = TvLabelMode.Never) { open(ReaderDialog.Info) })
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
        Modifier.fillMaxWidth().height(TvSizes.toolbar),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
    ) {
        val buttons = focus.toolbar
        TvActionButton(
            TvIcons.ArrowLeft, "返回", onBack,
            modifier = item(focus.back, FocusRequester.Cancel, buttons.first()),
        )
        Text(
            name, modifier = Modifier.weight(1f).padding(horizontal = TvSpacing.sm),
            color = TvColors.TextPrimary, style = TvType.sectionTitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
        ) {
            for (index in actions.indices) {
                val action = actions[index]
                val right = when {
                    index < actions.lastIndex -> buttons[index + 1]
                    plugins.isNotEmpty() -> focus.plugins
                    else -> FocusRequester.Cancel
                }
                TvActionButton(
                    icon = action.icon, label = action.label, onClick = action.click,
                    selected = action.selected, enabled = action.enabled, labelMode = action.labelMode,
                    modifier = item(buttons[index], buttons.getOrNull(index - 1) ?: focus.back, right),
                )
            }
            PluginActions(
                plugins, PluginSurface.Text, name, controller.media.item.handle.path,
                item(focus.plugins, buttons[actions.lastIndex], FocusRequester.Cancel),
                media = controller.media,
            )
        }
    }
}
