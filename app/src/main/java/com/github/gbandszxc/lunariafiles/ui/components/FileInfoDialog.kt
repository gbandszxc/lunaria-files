package com.github.gbandszxc.lunariafiles.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.github.gbandszxc.lunariafiles.domain.FileInfoModel
import com.github.gbandszxc.lunariafiles.domain.FileProperty
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvPillShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType

private val ScrollStep = 72.dp
private val ScrollPageFallback = 300.dp
private val ScrollIndicatorWidth = 3.dp
private val ScrollIndicatorMinThumb = 24.dp

@Composable
fun FileInfoDialog(
    visible: Boolean,
    info: FileInfoModel?,
    onDismissRequest: () -> Unit,
    loading: Boolean = false,
    currentProperties: List<FileProperty> = emptyList(),
) {
    if (!visible || info == null) return
    val closeFocus = remember { FocusRequester() }
    LaunchedEffect(visible) {
        closeFocus.requestFocus()
    }

    val scrollState = rememberScrollState()
    val density = LocalDensity.current
    val scrollStepPx = with(density) { ScrollStep.toPx() }
    val scrollPageFallbackPx = with(density) { ScrollPageFallback.toPx() }
    val scrollKeyHandler: (KeyEvent) -> Boolean = { event ->
        if (event.type != KeyEventType.KeyDown || scrollState.maxValue <= 0) {
            false
        } else {
            val pagePx = scrollState.viewportSize.takeIf { it > 0 }?.toFloat() ?: scrollPageFallbackPx
            when (event.key) {
                Key.DirectionUp -> {
                    scrollState.dispatchRawDelta(-scrollStepPx)
                    true
                }
                Key.DirectionDown -> {
                    scrollState.dispatchRawDelta(scrollStepPx)
                    true
                }
                Key.PageUp -> {
                    scrollState.dispatchRawDelta(-pagePx)
                    true
                }
                Key.PageDown -> {
                    scrollState.dispatchRawDelta(pagePx)
                    true
                }
                else -> false
            }
        }
    }
    val scrollable = scrollState.maxValue > 0
    val scrollHint: (@Composable () -> Unit)? = if (scrollable) {
        {
            Text(
                text = "按 ↑ ↓ 滚动",
                color = TvColors.TextMuted,
                style = TvType.caption,
            )
        }
    } else {
        null
    }

    TvDialog(
        visible = visible,
        onDismissRequest = onDismissRequest,
        title = "文件信息",
        icon = TvIcons.Info,
        width = 500.dp,
        titleTrailing = scrollHint,
        onPreviewKeyEvent = scrollKeyHandler,
        content = {
            Box(Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp)
                        .verticalScroll(scrollState)
                        .testTag("file-info-content"),
                    verticalArrangement = Arrangement.spacedBy(TvSpacing.md),
                ) {
                    if (currentProperties.isNotEmpty()) {
                        PropertySection("当前信息", currentProperties)
                        Box(Modifier.fillMaxWidth().height(1.dp).background(TvColors.Divider))
                    }
                    PropertySection("基本信息", info.basicProperties)

                    if (loading) {
                        Box(Modifier.fillMaxWidth().height(1.dp).background(TvColors.Divider))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = TvSpacing.sm),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
                        ) {
                            TvSpinner(size = 24.dp)
                            Text(
                                text = "正在读取媒体元信息…",
                                color = TvColors.TextSecondary,
                                style = TvType.body,
                            )
                        }
                    } else if (info.mediaProperties.isNotEmpty()) {
                        Box(Modifier.fillMaxWidth().height(1.dp).background(TvColors.Divider))
                        PropertySection("媒体元信息", info.mediaProperties)
                    }
                }
                if (scrollable) {
                    ScrollIndicator(
                        scrollState = scrollState,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = TvSpacing.sm),
                    )
                }
            }
        },
        actions = {
            TvActionButton(
                icon = null,
                label = "关闭",
                onClick = onDismissRequest,
                labelMode = TvLabelMode.Always,
                tone = TvActionTone.Primary,
                modifier = Modifier.focusRequester(closeFocus),
            )
        },
    )
}

@Composable
private fun ScrollIndicator(
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
) {
    val viewportPx = scrollState.viewportSize
    val contentPx = viewportPx + scrollState.maxValue
    if (viewportPx <= 0 || contentPx <= 0 || scrollState.maxValue <= 0) return
    val density = LocalDensity.current
    val trackHeight = with(density) { viewportPx.toDp() }
    val thumbHeight = (trackHeight * (viewportPx.toFloat() / contentPx.toFloat()))
        .coerceAtLeast(ScrollIndicatorMinThumb)
        .coerceAtMost(trackHeight)
    val thumbOffset = (trackHeight - thumbHeight) *
        (scrollState.value.toFloat() / scrollState.maxValue.toFloat())

    Box(
        modifier = modifier
            .width(ScrollIndicatorWidth)
            .height(trackHeight)
            .background(TvColors.OutlineVariant, TvPillShape),
    ) {
        Box(
            Modifier
                .offset(y = thumbOffset)
                .fillMaxWidth()
                .height(thumbHeight)
                .background(TvColors.Accent, TvPillShape),
        )
    }
}

/** 去除多余的玻璃内框，改用清晰的区块标题与行间排版，避免“弹窗套玻璃盒”。 */
@Composable
private fun PropertySection(title: String, properties: List<FileProperty>) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = title,
            color = TvColors.Accent,
            style = TvType.label.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(TvSpacing.xs))
        properties.forEach { prop ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = prop.label,
                    color = TvColors.TextSecondary,
                    style = TvType.body,
                    maxLines = 1,
                    modifier = Modifier.width(96.dp),
                )
                Text(
                    text = prop.value,
                    color = TvColors.TextPrimary,
                    style = TvType.body,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
