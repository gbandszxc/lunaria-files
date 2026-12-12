package com.github.gbandszxc.lunariafiles.ui.preview

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutAction
import com.github.gbandszxc.lunariafiles.domain.FileInfoBuilder
import com.github.gbandszxc.lunariafiles.domain.FileProperty
import com.github.gbandszxc.lunariafiles.plugins.PluginActions
import com.github.gbandszxc.lunariafiles.plugins.PluginSurface
import com.github.gbandszxc.lunariafiles.plugins.enabledPlugins
import com.github.gbandszxc.lunariafiles.ui.components.FileInfoDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvSpinner
import com.github.gbandszxc.lunariafiles.ui.components.onShortcutKey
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

private const val DefaultTextLinesPerPage = 14

@Composable
fun TextPreview(name: String, state: PreviewState, onBack: () -> Unit) {
    val plugins = enabledPlugins(PluginSurface.Text)
    val pluginFocus = remember { FocusRequester() }
    var page by remember(state.text) { mutableIntStateOf(0) }
    var linesPerPage by remember(state.text) { mutableIntStateOf(DefaultTextLinesPerPage) }
    val pages = remember(state.text, linesPerPage) { textPages(state.text, linesPerPage) }
    val currentPage = page.coerceIn(0, pages.lastIndex)
    LaunchedEffect(pages.size) { page = page.coerceIn(0, pages.lastIndex) }
    val latestPage by rememberUpdatedState(currentPage)
    val latestPages by rememberUpdatedState(pages)
    val pageFocus = remember { FocusRequester() }
    val textBackFocus = remember { FocusRequester() }
    val prevPageFocus = remember { FocusRequester() }
    val nextPageFocus = remember { FocusRequester() }
    var bodyFocused by remember { mutableStateOf(false) }
    var showInfoDialog by remember { mutableStateOf(false) }
    val textInfoFocus = remember { FocusRequester() }
    val shortcuts = LocalAppShortcuts.current
    BackHandler(enabled = showInfoDialog) { showInfoDialog = false }
    LaunchedEffect(state.loading, state.error) {
        if (state.loading) return@LaunchedEffect
        if (state.error != null) textBackFocus.requestFocus() else pageFocus.requestFocus()
    }
    Column(
        Modifier
            .fillMaxSize()
            .onShortcutKey(shortcuts.keyCode(ShortcutAction.TextInfo)) { showInfoDialog = true }
            .tvBackdrop()
            .padding(horizontal = TvSpacing.xxl, vertical = TvSpacing.md),
    ) {
        // 无外框悬浮顶栏
        Row(
            Modifier.fillMaxWidth().height(TvSizes.toolbar),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvActionButton(
                icon = TvIcons.ArrowLeft,
                label = "返回",
                onClick = onBack,
                contentDescription = "返回",
                modifier = Modifier.focusRequester(textBackFocus).focusProperties {
                    right = textInfoFocus
                },
            )
            Spacer(Modifier.width(TvSpacing.lg))
            Text(
                text = name,
                modifier = Modifier.weight(1f),
                color = TvColors.TextPrimary,
                style = TvType.sectionTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(TvSpacing.md))
            AutoWrapHint()
            Spacer(Modifier.width(TvSpacing.md))
            TvActionButton(
                icon = TvIcons.Info,
                label = "信息",
                onClick = { showInfoDialog = true },
                modifier = Modifier.focusRequester(textInfoFocus).focusProperties {
                    left = textBackFocus
                    right = if (plugins.isEmpty()) FocusRequester.Cancel else pluginFocus
                },
            )
            PluginActions(plugins, PluginSurface.Text, name, state.media?.item?.handle?.path.orEmpty(),
                Modifier.padding(start = TvSpacing.sm).focusRequester(pluginFocus).focusProperties { left = textInfoFocus; down = pageFocus }, media = state.media)
        }
        when {
            state.loading -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                TvSpinner(size = PreviewSpinnerSize)
            }
            state.error != null -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                PreviewErrorPanel(state.error)
            }
            else -> Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(top = TvSpacing.md)
                    .focusRequester(pageFocus)
                    .onFocusChanged { bodyFocused = it.isFocused }
                    .focusProperties { up = textBackFocus; down = prevPageFocus }
                    .focusable()
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        if (!bodyFocused) return@onPreviewKeyEvent false
                        val keyCode = event.nativeKeyEvent.keyCode
                        when {
                            shortcuts.matches(ShortcutAction.TextPageUp, keyCode) -> { page = (currentPage - 1).coerceAtLeast(0); true }
                            shortcuts.matches(ShortcutAction.TextPageDown, keyCode) -> { page = (currentPage + 1).coerceAtMost(pages.lastIndex); true }
                            else -> false
                        }
                    }
                    .horizontalSwipe(
                        onPrevious = { page = (latestPage - 1).coerceAtLeast(0) },
                        onNext = { page = (latestPage + 1).coerceAtMost(latestPages.lastIndex) },
                    ),
            ) {
                if (state.truncated) {
                    Text(
                        text = "仅显示前 1MB",
                        color = TvColors.Accent,
                        style = TvType.meta,
                    )
                    Spacer(Modifier.height(TvSpacing.sm))
                }
                BoxWithConstraints(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .tvLuminousFocus(
                            shape = TvPanelShape,
                            focused = bodyFocused,
                            style = TvFocusStyle.OpticalFrame,
                            idleTint = TvColors.GlassPanel,
                            idleRimColor = TvColors.OutlineVariant,
                            idleRimWidth = 0.75.dp,
                            scaleOnFocus = 1f,
                            focusFrameWidth = 1.25.dp,
                            focusRingAlpha = 0.45f,
                            glowAlphaMultiplier = 0.25f,
                            elevationShadow = true,
                        )
                        .clip(TvPanelShape)
                        .padding(horizontal = TvSpacing.xl, vertical = TvSpacing.md),
                ) {
                    val lineHeightDp = with(LocalDensity.current) { TvType.body.lineHeight.toDp() }
                    val computedLinesPerPage = (maxHeight / lineHeightDp).toInt().coerceIn(6, 30)
                    SideEffect {
                        if (computedLinesPerPage != linesPerPage) linesPerPage = computedLinesPerPage
                    }
                    Column(Modifier.fillMaxSize()) {
                        pages[currentPage].forEach { line ->
                            Row(Modifier.fillMaxWidth()) {
                                Text(
                                    text = "${line.number}",
                                    modifier = Modifier.width(48.dp),
                                    color = TvColors.TextMuted,
                                    style = TvType.body,
                                )
                                Text(
                                    text = line.text.ifEmpty { " " },
                                    modifier = Modifier.weight(1f),
                                    color = TvColors.TextPrimary,
                                    style = TvType.body,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(TvSpacing.md))
                // 右下角精致悬浮翻页胶囊，取代整行空旷带框长条
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                    Row(
                        Modifier
                            .tvLiquidGlass(TvPillShape, TvColors.GlassOverlay, elevationShadow = true)
                            .padding(horizontal = TvSpacing.sm, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
                    ) {
                        TvActionButton(
                            icon = TvIcons.ChevronLeft,
                            label = "上一页",
                            onClick = { page = (currentPage - 1).coerceAtLeast(0) },
                            enabled = currentPage > 0,
                            compact = true,
                            modifier = Modifier.focusRequester(prevPageFocus).focusProperties {
                                up = textBackFocus
                                down = FocusRequester.Cancel
                                left = FocusRequester.Cancel
                                right = nextPageFocus
                            },
                        )
                        Text(
                            text = "${currentPage + 1} / ${pages.size}",
                            color = TvColors.TextSecondary,
                            style = TvType.meta,
                            modifier = Modifier.padding(horizontal = TvSpacing.xs),
                        )
                        TvActionButton(
                            icon = TvIcons.ChevronRight,
                            label = "下一页",
                            onClick = { page = (currentPage + 1).coerceAtMost(pages.lastIndex) },
                            enabled = currentPage < pages.lastIndex,
                            compact = true,
                            modifier = Modifier.focusRequester(nextPageFocus).focusProperties {
                                up = textBackFocus
                                down = FocusRequester.Cancel
                                left = prevPageFocus
                                right = FocusRequester.Cancel
                            },
                        )
                    }
                }
            }
        }
    }
    if (showInfoDialog) {
        val bytes = state.text.toByteArray(Charsets.UTF_8).size.toLong()
        val textItem = FileItem(
            name = name,
            handle = FileHandle("", SourceKind.Local, name),
            kind = FileKind.Text,
            size = bytes,
            modifiedAtMillis = null,
        )
        val textLines = state.text.lines().size
        val textChars = state.text.length
        val extraProps = listOf(
            FileProperty("行数", "$textLines 行"),
            FileProperty("字数", "$textChars 字"),
            FileProperty("编码", "UTF-8"),
        )
        FileInfoDialog(
            visible = true,
            info = FileInfoBuilder.build(
                item = textItem,
                extraMediaProperties = extraProps,
            ),
            onDismissRequest = { showInfoDialog = false },
        )
    }
}

@Composable
private fun AutoWrapHint() {
    Row(
        modifier = Modifier
            .tvLiquidGlass(TvPillShape, TvColors.GlassItem, drawRim = false)
            .padding(horizontal = TvSpacing.md, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.xs),
    ) {
        Icon(
            imageVector = TvIcons.WrapText,
            contentDescription = null,
            tint = TvColors.TextSecondary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = "自动换行",
            color = TvColors.TextSecondary,
            style = TvType.caption,
            maxLines = 1,
        )
    }
}

internal data class NumberedLine(val number: Int, val text: String)

internal fun textPages(text: String, linesPerPage: Int = 14): List<List<NumberedLine>> =
    text.split('\n').mapIndexed { index, line -> NumberedLine(index + 1, line.trimEnd('\r')) }
        .chunked(linesPerPage).ifEmpty { listOf(listOf(NumberedLine(1, ""))) }
