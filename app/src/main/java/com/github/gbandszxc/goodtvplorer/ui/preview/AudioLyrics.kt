package com.github.gbandszxc.goodtvplorer.ui.preview

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.gbandszxc.goodtvplorer.domain.TimedTextCue
import com.github.gbandszxc.goodtvplorer.domain.currentCueIndex
import com.github.gbandszxc.goodtvplorer.ui.components.TvActionButton
import com.github.gbandszxc.goodtvplorer.ui.components.TvSpinner
import com.github.gbandszxc.goodtvplorer.ui.theme.TvColors
import com.github.gbandszxc.goodtvplorer.ui.theme.TvIcons
import com.github.gbandszxc.goodtvplorer.ui.theme.TvSpacing
import com.github.gbandszxc.goodtvplorer.ui.theme.TvType
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val FOLLOW_RESUME_DELAY_MS = 4_000L
private const val NEARBY_CUE_COUNT = 3

private val PanelCurrentStyle = TvType.body.copy(
    fontSize = 30.sp,
    lineHeight = 42.sp,
    fontWeight = FontWeight.Bold,
)
private val PanelOtherStyle = TvType.body.copy(
    fontSize = 22.sp,
    lineHeight = 34.sp,
)

private val FullscreenCurrentStyle = TvType.body.copy(
    fontSize = 36.sp,
    lineHeight = 50.sp,
    fontWeight = FontWeight.Bold,
)
private val FullscreenOtherStyle = TvType.body.copy(
    fontSize = 26.sp,
    lineHeight = 40.sp,
)

/** 垂直边缘羽化渐隐遮罩：让歌词自然淡入淡出，无需外层玻璃盒子边框。 */
private fun Modifier.lyricsVerticalFadeMask(): Modifier = this
    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
    .drawWithContent {
        drawContent()
        drawRect(
            brush = Brush.verticalGradient(
                0f to Color.Transparent,
                0.12f to Color.Black,
                0.86f to Color.Black,
                1f to Color.Transparent,
            ),
            blendMode = BlendMode.DstIn,
        )
    }

@Composable
fun AudioLyricsPanel(
    cues: List<TimedTextCue>,
    positionMs: Long,
    loading: Boolean,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val currentIndex = currentCueIndex(cues, positionMs)
    val following = rememberFollowEnabled(listState)
    FollowCurrentCue(listState, currentIndex, following)
    Box(
        modifier
            .fillMaxSize()
            .padding(vertical = TvSpacing.sm),
    ) {
        if (cues.isEmpty()) {
            LyricsPlaceholder(
                loading = loading,
                titleStyle = TvType.body,
                hintStyle = TvType.meta,
                spinnerSize = 28.dp,
                iconSize = 32.dp,
                modifier = Modifier.align(Alignment.Center),
            )
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .lyricsVerticalFadeMask(),
                contentPadding = PaddingValues(vertical = TvSpacing.xxxl),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                itemsIndexed(cues) { index, cue ->
                    val current = index == currentIndex
                    Text(
                        text = cue.text,
                        color = if (current) Color.White else TvColors.TextSecondary.copy(alpha = 0.55f),
                        style = if (current) PanelCurrentStyle else PanelOtherStyle,
                    )
                }
            }
        }
    }
}

@Composable
fun AudioLyricsFullscreen(
    title: String,
    cues: List<TimedTextCue>,
    positionMs: Long,
    loading: Boolean,
    onSeek: (Long) -> Unit,
    onBack: () -> Unit,
    backButtonFocus: FocusRequester,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val currentIndex = currentCueIndex(cues, positionMs)
    val following = rememberFollowEnabled(listState)
    FollowCurrentCue(listState, currentIndex, following)
    Box(modifier.fillMaxSize().padding(horizontal = TvSpacing.xxxl, vertical = TvSpacing.xxl)) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TvActionButton(
                    icon = TvIcons.ArrowLeft,
                    label = "返回",
                    onClick = onBack,
                    modifier = Modifier.focusRequester(backButtonFocus),
                )
                Spacer(Modifier.width(TvSpacing.md))
                Text(
                    text = "歌词全屏 · $title",
                    modifier = Modifier.weight(1f),
                    color = TvColors.TextPrimary,
                    style = TvType.sectionTitle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (cues.isEmpty()) {
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    LyricsPlaceholder(
                        loading = loading,
                        titleStyle = TvType.sectionTitle,
                        hintStyle = TvType.meta,
                        spinnerSize = 36.dp,
                        iconSize = 48.dp,
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 48.dp)
                        .lyricsVerticalFadeMask(),
                    contentPadding = PaddingValues(vertical = TvSpacing.xxxl),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    itemsIndexed(cues) { index, cue ->
                        val current = index == currentIndex
                        val seekable = cue.startMs > 0 || cues.size > 1
                        Text(
                            text = cue.text,
                            modifier = Modifier
                                .fillMaxWidth()
                                .pointerInput(cue.startMs, seekable) {
                                    detectTapGestures { if (seekable) onSeek(cue.startMs) }
                                }
                                .padding(vertical = TvSpacing.xs),
                            color = if (current) Color.White else TvColors.TextSecondary.copy(alpha = 0.55f),
                            style = if (current) FullscreenCurrentStyle else FullscreenOtherStyle,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricsPlaceholder(
    loading: Boolean,
    titleStyle: TextStyle,
    hintStyle: TextStyle,
    spinnerSize: Dp,
    iconSize: Dp,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(TvSpacing.sm),
    ) {
        if (loading) {
            TvSpinner(size = spinnerSize)
            Text(
                text = "歌词加载中…",
                color = TvColors.TextPrimary,
                style = titleStyle,
            )
        } else {
            Icon(
                imageVector = TvIcons.Music,
                contentDescription = null,
                tint = TvColors.TextMuted,
                modifier = Modifier.size(iconSize),
            )
            Text(
                text = "未找到歌词",
                color = TvColors.TextPrimary,
                style = titleStyle,
            )
            Text(
                text = "支持同名 .lrc 或内嵌歌词",
                color = TvColors.TextSecondary,
                style = hintStyle,
            )
        }
    }
}

@Composable
private fun rememberFollowEnabled(listState: LazyListState): Boolean {
    var following by remember(listState) { mutableStateOf(true) }
    LaunchedEffect(listState) {
        coroutineScope {
            var userDragging = false
            var resumePending = false
            launch {
                listState.interactionSource.interactions.collect { interaction ->
                    when (interaction) {
                        is DragInteraction.Start -> {
                            userDragging = true
                            resumePending = true
                            following = false
                        }
                        is DragInteraction.Stop, is DragInteraction.Cancel -> userDragging = false
                    }
                }
            }
            snapshotFlow { listState.isScrollInProgress }
                .distinctUntilChanged()
                .collectLatest { scrolling ->
                    if (!scrolling && resumePending && !userDragging) {
                        delay(FOLLOW_RESUME_DELAY_MS)
                        resumePending = false
                        following = true
                    }
                }
        }
    }
    return following
}

@Composable
private fun FollowCurrentCue(
    listState: LazyListState,
    currentIndex: Int,
    following: Boolean,
) {
    LaunchedEffect(listState, currentIndex, following) {
        if (!following || currentIndex < 0) return@LaunchedEffect
        val viewportHeight = snapshotFlow { listState.layoutInfo.viewportSize.height }
            .first { it > 0 }
        val offset = -(viewportHeight / 3)
        if (abs(currentIndex - listState.firstVisibleItemIndex) <= NEARBY_CUE_COUNT) {
            listState.animateScrollToItem(currentIndex, offset)
        } else {
            listState.scrollToItem(currentIndex, offset)
        }
    }
}
