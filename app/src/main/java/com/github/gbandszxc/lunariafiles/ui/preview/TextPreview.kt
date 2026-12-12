package com.github.gbandszxc.lunariafiles.ui.preview

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.gbandszxc.lunariafiles.data.CodeLanguage
import com.github.gbandszxc.lunariafiles.data.ReadingMode
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutAction
import com.github.gbandszxc.lunariafiles.plugins.PluginActions
import com.github.gbandszxc.lunariafiles.plugins.PluginSurface
import com.github.gbandszxc.lunariafiles.plugins.enabledPlugins
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvSpinner
import com.github.gbandszxc.lunariafiles.ui.components.onShortcutKey
import com.github.gbandszxc.lunariafiles.ui.components.tvClickable
import com.github.gbandszxc.lunariafiles.ui.theme.LocalAppShortcuts
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvFocusStyle
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvPanelShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvPillShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvSizes
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvBackdrop
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass
import com.github.gbandszxc.lunariafiles.ui.theme.tvLuminousFocus
import com.github.gbandszxc.lunariafiles.viewmodel.PreviewState
import com.github.gbandszxc.lunariafiles.viewmodel.ReaderController
import com.github.gbandszxc.lunariafiles.viewmodel.ReaderState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun TextPreview(name: String, state: PreviewState, onBack: () -> Unit) {
    val controller = state.reader ?: return
    key(controller) {
        val reader by controller.state.collectAsState()
        val body = remember { FocusRequester() }
        val toolbar = remember { List(8) { FocusRequester() } }
        var dialog by remember { mutableStateOf<ReaderDialog?>(null) }
        val shortcuts = LocalAppShortcuts.current
        val section = reader.section
        val mode = reader.mode
        val language = reader.language
        val content = if (section == null) null else key(section, mode, language) {
            val result by produceState<ReaderContent?>(null) {
                value = withContext(Dispatchers.Default) { readerContent(section, mode, language) }
            }
            result
        }
        val ready = content != null && reader.error == null
        LaunchedEffect(ready, dialog) {
            if (ready && dialog == null) {
                // 等 BoxWithConstraints 首次测量并挂载正文焦点后再接收方向键。
                withFrameNanos { }
                body.requestFocus()
            }
        }
        Column(
            Modifier.fillMaxSize().tvBackdrop()
                .onShortcutKey(shortcuts.keyCode(ShortcutAction.TextInfo)) { dialog = ReaderDialog.Info }
                .padding(horizontal = TvSpacing.xxl, vertical = TvSpacing.md),
        ) {
            ReaderToolbar(name, reader, controller, toolbar, body, ready, onBack) { dialog = it }
            Spacer(Modifier.height(TvSpacing.md))
            when {
                reader.error != null -> {
                    BackHandler(enabled = section != null) { controller.keepReading() }
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        PreviewErrorPanel(reader.error.orEmpty(), onRetry = controller::retry,
                            onInfo = { dialog = ReaderDialog.Info })
                    }
                }
                content == null -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    TvSpinner(size = PreviewSpinnerSize)
                }
                else -> ReaderViewport(
                    reader, controller, content, body, toolbar[1],
                    Modifier.weight(1f).fillMaxWidth(),
                )
            }
        }
        dialog?.let { ReaderDialogs(it, reader, controller) { dialog = null } }
    }
}

private data class ReaderAction(
    val icon: ImageVector,
    val label: String,
    val selected: Boolean = false,
    val labelMode: TvLabelMode = TvLabelMode.OnFocus,
    val click: () -> Unit,
)

@Composable
private fun ReaderToolbar(
    name: String,
    reader: ReaderState,
    controller: ReaderController,
    buttons: List<FocusRequester>,
    body: FocusRequester,
    canFocusBody: Boolean,
    onBack: () -> Unit,
    open: (ReaderDialog) -> Unit,
) {
    val plugins = enabledPlugins(PluginSurface.Text)
    val pluginFocus = remember { FocusRequester() }
    val options = reader.options
    val actions = buildList {
        add(ReaderAction(TvIcons.ArrowLeft, "返回", labelMode = TvLabelMode.Never, click = onBack))
        val label = if (options.mode == ReadingMode.Auto) "自动 / ${reader.mode.label}" else reader.mode.label
        add(ReaderAction(TvIcons.FileText, label, labelMode = TvLabelMode.Always) { open(ReaderDialog.Mode) })
        when (reader.mode) {
            ReadingMode.Novel -> {
                add(ReaderAction(TvIcons.List, "目录") { open(ReaderDialog.Chapters) })
                add(ReaderAction(TvIcons.Settings, "排版") { open(ReaderDialog.Typography) })
            }
            ReadingMode.Code -> {
                val language = reader.language.takeUnless { it == CodeLanguage.Auto }?.label ?: "选择语言"
                add(ReaderAction(TvIcons.File, language, labelMode = TvLabelMode.Always) { open(ReaderDialog.Language) })
                add(ReaderAction(TvIcons.WrapText, "自动换行", selected = options.wrapCode) {
                    controller.setOptions(options.copy(wrapCode = !options.wrapCode))
                })
            }
            else -> add(ReaderAction(TvIcons.List, "显示行号", selected = options.showLineNumbers) {
                controller.setOptions(options.copy(showLineNumbers = !options.showLineNumbers))
            })
        }
        if (controller.supportsEncoding) {
            add(ReaderAction(TvIcons.Keyboard, "编码") { open(ReaderDialog.Encoding) })
        }
        add(ReaderAction(TvIcons.Info, "信息", labelMode = TvLabelMode.Never) { open(ReaderDialog.Info) })
    }
    Row(
        Modifier.fillMaxWidth().height(TvSizes.toolbar),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
    ) {
        actions.forEachIndexed { index, action ->
            if (index == 1) {
                Text(
                    name, modifier = Modifier.weight(1f).padding(horizontal = TvSpacing.sm),
                    color = TvColors.TextPrimary, style = TvType.sectionTitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            TvActionButton(
                icon = action.icon,
                label = action.label,
                onClick = action.click,
                selected = action.selected,
                labelMode = action.labelMode,
                modifier = Modifier.focusRequester(buttons[index]).focusProperties {
                    up = FocusRequester.Cancel
                    down = if (canFocusBody) body else FocusRequester.Default
                    left = buttons.getOrNull(index - 1) ?: FocusRequester.Cancel
                    right = when {
                        index < actions.lastIndex -> buttons[index + 1]
                        plugins.isNotEmpty() -> pluginFocus
                        else -> FocusRequester.Cancel
                    }
                },
            )
        }
        PluginActions(
            plugins, PluginSurface.Text, name, controller.media.item.handle.path,
            Modifier.focusRequester(pluginFocus).focusProperties {
                left = buttons[actions.lastIndex]
                down = if (canFocusBody) body else FocusRequester.Default
            },
            media = controller.media,
        )
    }
}

@Composable
private fun ReaderViewport(
    reader: ReaderState,
    controller: ReaderController,
    content: ReaderContent,
    body: FocusRequester,
    top: FocusRequester,
    modifier: Modifier,
) {
    val section = reader.section ?: return
    val shortcuts = LocalAppShortcuts.current
    val density = LocalDensity.current
    val prevFocus = remember { FocusRequester() }
    val nextFocus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val fraction = if (reader.mode == ReadingMode.Novel) reader.options.widthPercent / 100f else 1f
    BoxWithConstraints(modifier) {
        val width = with(density) { ((constraints.maxWidth - 2 * TvSpacing.lg.roundToPx()) * fraction).toInt().coerceAtLeast(1) }
        val height = with(density) {
            (constraints.maxHeight - 2 * TvSpacing.md.roundToPx() - TvSpacing.sm.roundToPx() - TvSizes.toolbar.roundToPx())
                .coerceAtLeast(1)
        }
        val frame = rememberPageLayout(content, reader, width, height)
        val hasPrev = frame.previousOffset != null || section.previous != null
        val hasNext = frame.nextOffset != null || section.next != null
        val previous: () -> Unit = {
            if (!reader.loading) {
                frame.previousOffset?.let(controller::moveTo)
                    ?: section.previous?.let { controller.changeSection(it, end = true) }
            }
        }
        val next: () -> Unit = {
            if (!reader.loading) {
                frame.nextOffset?.let(controller::moveTo) ?: section.next?.let { controller.changeSection(it) }
            }
        }
        val prevAction by rememberUpdatedState(previous)
        val nextAction by rememberUpdatedState(next)
        var pan by remember(content, frame.page.start, frame.panLimit) { mutableFloatStateOf(0f) }
        var panning by remember(content, frame.page.start, frame.panLimit) { mutableStateOf(false) }
        val canPan = frame.panLimit > 0f
        BackHandler(enabled = panning) { panning = false }
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(TvSpacing.sm)) {
            Box(
                Modifier.weight(1f).fillMaxWidth()
                    .tvLuminousFocus(
                        shape = TvPanelShape, focused = focused, style = TvFocusStyle.OpticalFrame,
                        idleTint = TvColors.GlassPanel, scaleOnFocus = 1f,
                        focusFrameWidth = 1.dp, focusRingAlpha = if (panning) 1f else 0.38f,
                    )
                    .clip(TvPanelShape)
                    .focusRequester(body)
                    .onFocusChanged {
                        focused = it.isFocused
                        if (!it.isFocused) panning = false
                    }
                    .focusProperties {
                        up = top
                        down = if (hasPrev && !hasNext) prevFocus else nextFocus
                        left = FocusRequester.Cancel
                        right = FocusRequester.Cancel
                    }
                    .onPreviewKeyEvent { event ->
                        if (!focused || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        val code = event.nativeKeyEvent.keyCode
                        when {
                            panning && (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) -> {
                                val direction = if (code == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
                                pan = (pan + direction * width * 0.7f).coerceIn(0f, frame.panLimit)
                                true
                            }
                            shortcuts.matches(ShortcutAction.TextPageUp, code) -> { previous(); true }
                            shortcuts.matches(ShortcutAction.TextPageDown, code) -> { next(); true }
                            else -> false
                        }
                    }
                    .focusable()
                    .then(if (canPan) Modifier.tvClickable(onClick = { panning = !panning }) else Modifier)
                    .then(if (panning) Modifier.pointerInput(frame.panLimit) {
                        detectHorizontalDragGestures { change, amount ->
                            change.consume()
                            pan = (pan - amount).coerceIn(0f, frame.panLimit)
                        }
                    } else Modifier.horizontalSwipe(onPrevious = { prevAction() }, onNext = { nextAction() }))
                    .padding(horizontal = TvSpacing.lg, vertical = TvSpacing.md),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.fillMaxWidth(fraction).fillMaxHeight()) {
                    ReaderPageCanvas(content, frame, pan, controller)
                }
                if (reader.loading) TvSpinner(size = PreviewSpinnerSize)
            }
            val text = when {
                panning -> "左右键横向移动 · 返回退出横移"
                canPan -> "确认进入横移 · 左右键翻页"
                reader.catalog.warning != null -> reader.catalog.warning
                reader.mode == ReadingMode.Novel -> reader.catalog.chapters.getOrNull(reader.currentChapter)?.title
                    ?: if (reader.catalog.indexing) "正在查找章节" else reader.info?.title.orEmpty()
                reader.mode == ReadingMode.Code -> if (reader.options.wrapCode) "自动换行" else "保留原行"
                reader.catalog.chapters.size >= 2 -> "检测到章节，可切换至小说模式"
                else -> reader.info?.encoding?.label.orEmpty()
            }
            val progress = section.progress(frame.page.start, content.text.length)
            val counter = when {
                reader.mode == ReadingMode.Code -> {
                    val end = frame.lines[frame.page.rows.last].sourceLine
                    if (frame.line == end) "第 $end 行" else "${frame.line} – $end 行"
                }
                section.next == null && section.previous == null && content.windows.size == 1 -> "${frame.pageIndex + 1} / ${frame.pages.size}"
                section.extent == 0.0 -> "第 ${frame.line} 行"
                !hasNext -> "100%"
                else -> "$progress%"
            }
            Row(
                Modifier.fillMaxWidth().height(TvSizes.toolbar),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
            ) {
                Text(
                    text, modifier = Modifier.weight(1f).padding(start = TvSpacing.sm), color = TvColors.TextSecondary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = TvType.meta,
                )
                Row(
                    Modifier.tvLiquidGlass(TvPillShape, TvColors.GlassOverlay, elevationShadow = true)
                        .padding(horizontal = TvSpacing.sm, vertical = TvSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
                ) {
                    TvActionButton(
                        icon = TvIcons.ChevronLeft, label = "上一页", onClick = previous,
                        enabled = hasPrev && !reader.loading, compact = true,
                        modifier = Modifier.focusRequester(prevFocus).focusProperties {
                            up = body
                            down = FocusRequester.Cancel
                            left = FocusRequester.Cancel
                            right = nextFocus
                        },
                    )
                    Text(counter, color = TvColors.TextSecondary, style = TvType.meta, maxLines = 1)
                    TvActionButton(
                        icon = TvIcons.ChevronRight, label = "下一页", onClick = next,
                        enabled = hasNext && !reader.loading, compact = true,
                        modifier = Modifier.focusRequester(nextFocus).focusProperties {
                            up = body
                            down = FocusRequester.Cancel
                            left = prevFocus
                            right = FocusRequester.Cancel
                        },
                    )
                }
            }
        }
    }
}
