package com.github.gbandszxc.lunariafiles.ui.preview

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import com.github.gbandszxc.lunariafiles.data.ReadingMode
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutAction
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvChip
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvSpinner
import com.github.gbandszxc.lunariafiles.ui.components.onShortcutKey
import com.github.gbandszxc.lunariafiles.ui.theme.LocalAppShortcuts
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvPillShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.viewmodel.PreviewState
import com.github.gbandszxc.lunariafiles.viewmodel.ReaderController
import com.github.gbandszxc.lunariafiles.viewmodel.ReaderState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class ReaderFrame(val reader: ReaderState, val content: ReaderContent?)

/** 章节及其分片一起切换。读下一节时保留当前正文和菜单焦点，避免短暂卸载整个阅读页。 */
@Composable
private fun rememberReaderFrame(controller: ReaderController): ReaderFrame {
    val empty = remember { ReaderFrame(ReaderState(), null) }
    val frame by produceState(empty, controller) {
        controller.state.collectLatest { next ->
            val last = value
            val section = next.section
            val content = when {
                section == null -> null
                last.content != null && last.reader.section === section &&
                    last.reader.mode == next.mode && last.reader.language == next.language -> last.content
                else -> withContext(Dispatchers.Default) { readerContent(section, next.mode, next.language) }
            }
            value = ReaderFrame(next, content)
        }
    }
    return frame
}

@Composable
fun TextPreview(
    name: String,
    state: PreviewState,
    onBack: () -> Unit,
    onOpenWebPage: ((StreamingMedia) -> Unit)? = null,
) {
    val controller = state.reader ?: return
    key(controller) {
        val frame = rememberReaderFrame(controller)
        val reader = frame.reader
        val section = reader.section
        val mode = reader.mode
        var dialog by remember { mutableStateOf<ReaderDialog?>(null) }
        var controls by remember { mutableStateOf(false) }
        val paper = reader.settings.novel.paper.takeIf { mode == ReadingMode.Novel }
        val shortcuts = LocalAppShortcuts.current
        Box(
            Modifier.fillMaxSize().background(paper?.background ?: TvColors.Background)
                .onShortcutKey(shortcuts.keyCode(ShortcutAction.TextInfo)) { dialog = ReaderDialog.Info },
            contentAlignment = Alignment.Center,
        ) {
            when {
                reader.error != null -> {
                    BackHandler(enabled = section != null) { controller.keepReading() }
                    PreviewErrorPanel(
                        reader.error.orEmpty(), onRetry = controller::retry,
                        onInfo = { dialog = ReaderDialog.Info },
                    ) {
                        if (controller.supportsEncoding) {
                            TvActionButton(TvIcons.Keyboard, "编码", { dialog = ReaderDialog.Encoding },
                                labelMode = TvLabelMode.Always)
                        }
                    }
                }
                frame.content == null -> TvSpinner(size = PreviewSpinnerSize)
                else -> ReaderViewport(
                    name, reader, controller, frame.content, controls, dialog != null,
                    showControls = { controls = it }, open = { dialog = it }, onBack = onBack,
                    onOpenWebPage = onOpenWebPage,
                )
            }
        }
        dialog?.let {
            ReaderDialogs(it, reader, controller, onRead = { controls = false; dialog = null }) { dialog = null }
        }
    }
}

@Composable
private fun ReaderViewport(
    name: String,
    reader: ReaderState,
    controller: ReaderController,
    content: ReaderContent,
    controls: Boolean,
    dialogOpen: Boolean,
    showControls: (Boolean) -> Unit,
    open: (ReaderDialog) -> Unit,
    onBack: () -> Unit,
    onOpenWebPage: ((StreamingMedia) -> Unit)? = null,
) {
    val shortcuts = LocalAppShortcuts.current
    val density = LocalDensity.current
    val body = remember { FocusRequester() }
    val focus = remember(reader.mode) { ReaderFocus(reader.mode) }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val area = density.readingArea(constraints.maxWidth, constraints.maxHeight, reader.mode, reader.settings)
        val measurer = rememberReaderMeasurer(reader, area.width, area.height)
        val pager = remember(measurer, controller) { ReaderPager(measurer, controller) }
        val spread = rememberSpread(pager, reader, content, area.doublePage)
        val novelProgress = if (reader.mode == ReadingMode.Novel) {
            rememberNovelProgress(controller, reader, area, spread)
        } else null
        val frame = spread.first.frame
        val scope = rememberCoroutineScope()
        var findingPrevious by remember { mutableStateOf(false) }
        val busy = reader.loading || findingPrevious
        fun previous() {
            if (busy || spread.previous == null) return
            if (!area.doublePage) {
                controller.turnTo(checkNotNull(spread.previous))
                return
            }
            scope.launch {
                findingPrevious = true
                try {
                    val previous = pager.previousSpread(spread.first)
                    val current = controller.state.value
                    if (previous != null && !current.loading && current.location == reader.location &&
                        current.options == reader.options && current.settings == reader.settings
                    ) controller.turnTo(previous)
                } finally {
                    findingPrevious = false
                }
            }
        }
        fun next() {
            if (!busy && !spread.pending) spread.next?.let(controller::turnTo)
        }

        var pan by remember(content, frame.page.start, frame.panLimit) { mutableFloatStateOf(0f) }
        var panning by remember(content, frame.page.start, frame.panLimit) { mutableStateOf(false) }
        // 捕获本次排版的页界。局部函数引用可能判为相等，让手势或按键继续使用上次的页界。
        val prevAction by rememberUpdatedState { previous() }
        val nextAction by rememberUpdatedState { next() }
        val toggleControls by rememberUpdatedState { showControls(!controls) }
        fun togglePan() {
            if (panning) pan = 0f
            panning = !panning
            showControls(false)
        }
        BackHandler(enabled = controls || panning) {
            if (controls) showControls(false) else togglePan()
        }
        LaunchedEffect(controls, dialogOpen) {
            if (!controls && !dialogOpen) body.requestFocus()
        }
        Box(
            Modifier.fillMaxSize().testTag("reader-body")
                .focusRequester(body)
                .focusProperties {
                    left = FocusRequester.Cancel
                    right = FocusRequester.Cancel
                    up = FocusRequester.Cancel
                    down = FocusRequester.Cancel
                }
                .onPreviewKeyEvent { event ->
                    if (controls || dialogOpen) return@onPreviewKeyEvent false
                    val code = event.nativeKeyEvent.keyCode
                    when {
                        event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter -> {
                            if (event.type == KeyEventType.KeyUp && !event.nativeKeyEvent.isCanceled) showControls(true)
                            true
                        }
                        event.type != KeyEventType.KeyDown -> false
                        panning && (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) -> {
                            val step = if (code == KeyEvent.KEYCODE_DPAD_LEFT) -0.7f else 0.7f
                            pan = (pan + step * area.width).coerceIn(0f, frame.panLimit)
                            true
                        }
                        shortcuts.matches(ShortcutAction.TextPageUp, code) -> { previous(); true }
                        shortcuts.matches(ShortcutAction.TextPageDown, code) -> { next(); true }
                        else -> false
                    }
                }
                .focusable()
                .pointerInput(Unit) { detectTapGestures { toggleControls() } }
                .then(if (panning) Modifier.pointerInput(frame.panLimit) {
                    detectHorizontalDragGestures { change, amount ->
                        change.consume()
                        pan = (pan - amount).coerceIn(0f, frame.panLimit)
                    }
                } else Modifier.horizontalSwipe({ prevAction() }, { nextAction() }))
                .semantics {
                    onClick(if (controls) "收起阅读工具栏" else "显示阅读工具栏") { toggleControls(); true }
                },
            contentAlignment = Alignment.Center,
        ) {
            PageContent(area, spread, reader, controller, pan)
            if (busy) TvSpinner(size = PreviewSpinnerSize)
            if (panning && !controls) {
                TvChip("左右键横向移动 · 返回退出横移", Modifier.align(Alignment.BottomCenter)
                    .background(TvColors.GlassFallbackOpaque, TvPillShape))
            }
        }
        PreviewControlsVisibility(visible = controls) {
            LaunchedEffect(controls, dialogOpen) {
                if (controls && !dialogOpen) focus.last.requestFocus()
            }
            ReaderControls(
                name, reader, controller, spread, novelProgress, focus, busy, panning,
                onPan = { togglePan() },
                onPrevious = { previous() }, onNext = { next() }, open = open, onBack = onBack,
                onOpenWebPage = onOpenWebPage,
            )
        }
    }
}

@Composable
private fun PageContent(
    area: ReadingArea,
    spread: ReaderSpread,
    reader: ReaderState,
    controller: ReaderController,
    pan: Float,
) {
    val density = LocalDensity.current
    val ink = if (reader.mode == ReadingMode.Novel) reader.settings.novel.paper.ink else TvColors.TextSecondary
    val page = with(density) { Modifier.size(area.width.toDp(), area.height.toDp()) }
    Row(horizontalArrangement = Arrangement.spacedBy(with(density) { area.gap.toDp() })) {
        Box(page.testTag("reader-page-start")) {
            ReaderPageCanvas(spread.first.content, spread.first.frame, pan, controller, ink)
        }
        if (area.doublePage) {
            Box(page.testTag("reader-page-end"), contentAlignment = Alignment.Center) {
                when {
                    spread.pending -> TvSpinner(size = PreviewSpinnerSize)
                    spread.failed -> Text("下一页暂时无法读取，翻页重试", style = TvType.meta, color = ink)
                    spread.second != null -> ReaderPageCanvas(spread.second.content, spread.second.frame, 0f, controller, ink)
                }
            }
        }
    }
}
