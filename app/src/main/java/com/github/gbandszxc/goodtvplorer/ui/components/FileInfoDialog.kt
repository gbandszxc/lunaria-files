package com.github.gbandszxc.goodtvplorer.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.github.gbandszxc.goodtvplorer.domain.FileInfoModel
import com.github.gbandszxc.goodtvplorer.domain.FileProperty
import com.github.gbandszxc.goodtvplorer.ui.theme.TvColors
import com.github.gbandszxc.goodtvplorer.ui.theme.TvIcons
import com.github.gbandszxc.goodtvplorer.ui.theme.TvRadius
import com.github.gbandszxc.goodtvplorer.ui.theme.TvSpacing
import com.github.gbandszxc.goodtvplorer.ui.theme.TvType

/** 方向键单次滚动步长：约 2-3 行属性，遥控器逐段阅读时既有推进感又不丢上下文。 */
private val ScrollStep = 72.dp

/** 视口尚未测量时 PageUp/PageDown 使用的回退翻页距离。 */
private val ScrollPageFallback = 300.dp

/** 右侧滚动指示条宽度，保持“细”且不抢内容。 */
private val ScrollIndicatorWidth = 3.dp

/** 滚动滑块最小高度，保证电视观看距离下仍可辨认。 */
private val ScrollIndicatorMinThumb = 24.dp

@Composable
fun FileInfoDialog(
    visible: Boolean,
    info: FileInfoModel?,
    onDismissRequest: () -> Unit,
    loading: Boolean = false,
) {
    if (!visible || info == null) return
    val closeFocus = remember { FocusRequester() }
    LaunchedEffect(visible) {
        closeFocus.requestFocus()
    }

    // 关闭按钮持焦，方向键只经过面板的 preview 阶段，因此滚动必须由 TvDialog 上层接管。
    // 弹窗关闭时整个内容随组合销毁，重新打开自然回到顶部；同一窗口内只有媒体元信息续载，
    // 因此不做额外重置，避免用户在读取续载结果时被拉回顶部。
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
                // 其余按键（含 KeyUp）交回默认处理：关闭按钮的确认/返回语义保持不变。
                else -> false
            }
        }
    }
    val scrollable = scrollState.maxValue > 0
    // 仅在正文真的可滚动时提示，提示占据标题行右侧，不额外占用内容区高度。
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
        width = 560.dp,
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
                    PropertyCard("基本信息", info.basicProperties)

                    if (loading) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(TvRadius.md))
                                .background(TvColors.Surface)
                                .border(1.dp, TvColors.OutlineVariant, RoundedCornerShape(TvRadius.md))
                                .padding(TvSpacing.lg),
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
                        PropertyCard("媒体元信息", info.mediaProperties)
                    }
                }
                if (scrollable) {
                    ScrollIndicator(
                        scrollState = scrollState,
                        // 借弹窗 24dp 内边距绘制指示条：既不压住卡片右侧描边，也不挤占正文宽度。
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

/**
 * 右侧细滚动指示条：`OutlineVariant` 轨道 + `Accent` 滑块。
 *
 * 轨道高度取滚动视口高度、滑块按“视口/内容”比例计算，因此随 [scrollState] 的值实时移动，
 * 并且不参与正文布局（仅覆盖绘制），不会额外占用内容区高度。
 */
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
    val shape = RoundedCornerShape(TvRadius.pill)

    Box(
        modifier = modifier
            .width(ScrollIndicatorWidth)
            .height(trackHeight)
            .clip(shape)
            .background(TvColors.OutlineVariant),
    ) {
        Box(
            Modifier
                .offset(y = thumbOffset)
                .fillMaxWidth()
                .height(thumbHeight)
                .clip(shape)
                .background(TvColors.Accent),
        )
    }
}

@Composable
private fun PropertyCard(title: String, properties: List<FileProperty>) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(TvRadius.md))
            .background(TvColors.Surface)
            .border(1.dp, TvColors.OutlineVariant, RoundedCornerShape(TvRadius.md))
            .padding(TvSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(TvSpacing.sm),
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
                // 单行值与标签垂直居中；多行值（长路径）时标签随内容整体居中，避免中英文字形行高差导致的基线错位。
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = prop.label,
                    color = TvColors.TextSecondary,
                    style = TvType.body,
                    maxLines = 1,
                    modifier = Modifier.width(112.dp),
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
