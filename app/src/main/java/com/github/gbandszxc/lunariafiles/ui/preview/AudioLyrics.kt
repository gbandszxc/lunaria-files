package com.github.gbandszxc.lunariafiles.ui.preview

import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.gbandszxc.lunariafiles.data.persistence.LyricStyle
import com.github.gbandszxc.lunariafiles.domain.TimedTextCue
import com.github.gbandszxc.lunariafiles.domain.currentCueIndex
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvSpinner
import com.github.gbandszxc.lunariafiles.ui.theme.LocalTvMotionEnabled
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvControlShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvFocusStyle
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvMotion
import com.github.gbandszxc.lunariafiles.ui.theme.TvPanelShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass
import com.github.gbandszxc.lunariafiles.ui.theme.tvLuminousFocus
import com.github.gbandszxc.lunariafiles.viewmodel.PreviewState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val FOLLOW_RESUME_DELAY_MS = 4_000L
private const val FOLLOW_SCROLL_MS = 340

@Composable
internal fun AudioLyricsFullscreen(
    track: String,
    title: String,
    painter: Painter?,
    state: PreviewState,
    style: LyricStyle,
    audio: AudioPlaybackState,
    actions: AudioPlayerActions,
    onBack: () -> Unit,
) {
    val play = remember { FocusRequester() }
    val back = remember { FocusRequester() }
    val lyrics = remember { FocusRequester() }
    val next = if (state.timedText.isEmpty()) FocusRequester.Cancel else lyrics

    Row(
        Modifier.fillMaxSize().padding(horizontal = TvSpacing.xxxl),
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.xxxl),
    ) {
        BoxWithConstraints(Modifier.weight(0.34f).fillMaxHeight().padding(vertical = TvSpacing.xxl)) {
            LaunchedEffect(Unit) { play.requestFocus() }
            val compact = maxHeight < 400.dp || maxWidth < 220.dp
            val labels = if (maxWidth < 200.dp) TvLabelMode.Never else TvLabelMode.Always
            Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(if (compact) TvSpacing.sm else TvSpacing.md),
            ) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    AudioArtFrame(painter, track, square = true)
                }
                AudioTrackInfo(title, audio.artist, audio.album, state.media, compact)
                AudioFineProgress(audio)
                AudioTime(audio.positionMs, audio.durationMs)
                Row(horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm)) {
                    TvActionButton(
                        icon = if (audio.playing) TvIcons.Pause else TvIcons.Play,
                        label = if (audio.playing) "暂停" else "播放",
                        onClick = actions.onTogglePlayPause,
                        labelMode = labels,
                        modifier = Modifier.audioFocus(play, right = back, up = next),
                    )
                    TvActionButton(
                        icon = TvIcons.ArrowLeft,
                        label = "返回",
                        onClick = onBack,
                        labelMode = labels,
                        modifier = Modifier.audioFocus(back, left = play, right = next, up = next),
                    )
                }
            }
        }
        AudioLyrics(
            track = track,
            cues = state.timedText,
            positionMs = audio.positionMs,
            loading = state.lyricsLoading,
            style = style,
            fullscreen = true,
            onSeek = actions.onSeek,
            modifier = Modifier.weight(0.66f).fillMaxHeight()
                .padding(vertical = TvSpacing.md)
                .audioFocus(lyrics, left = back),
        )
    }
}

/** 遥控器只进入一个歌词焦点，选句不让 LazyColumn 自己调度焦点和滚动。 */
@Composable
internal fun AudioLyrics(
    track: String,
    cues: List<TimedTextCue>,
    positionMs: Long,
    loading: Boolean,
    style: LyricStyle,
    fullscreen: Boolean,
    onSeek: (Long) -> Unit,
    modifier: Modifier,
) {
    val timed = cues.size > 1 || (cues.firstOrNull()?.startMs ?: 0L) > 0
    val current = if (timed) currentCueIndex(cues, positionMs) else -1
    val scope = rememberCoroutineScope()
    val seek by rememberUpdatedState(onSeek)
    var focused by remember { mutableStateOf(false) }
    var selected by remember(track, cues) { mutableStateOf<Int?>(null) }
    var paused by remember(track, cues) { mutableStateOf(false) }
    val list = key(track, cues) { rememberLazyListState() }
    val motion = LocalTvMotionEnabled.current

    fun jump(index: Int) {
        if (!timed || index !in cues.indices) return
        seek(cues[index].startMs)
        selected = null
        paused = false
    }
    fun move(direction: Int) {
        if (timed) {
            selected = ((selected ?: current) + direction).coerceIn(cues.indices)
            paused = false
        } else {
            // 纯文本歌词没有可跳转的时间轴，只滚动视口，保留一段上下文。
            scope.launch {
                val step = list.layoutInfo.viewportSize.height * 0.55f * direction
                if (motion) list.animateScrollBy(step, TvMotion.expand()) else list.scrollBy(step)
            }
        }
    }

    LaunchedEffect(selected) {
        if (selected != null) {
            delay(FOLLOW_RESUME_DELAY_MS)
            selected = null
        }
    }
    LaunchedEffect(list, timed) {
        if (!timed) return@LaunchedEffect
        list.interactionSource.interactions.collectLatest {
            when (it) {
                is DragInteraction.Start -> {
                    paused = true
                    selected = null
                }
                is DragInteraction.Stop, is DragInteraction.Cancel -> {
                    snapshotFlow { list.isScrollInProgress }.first { moving -> !moving }
                    delay(FOLLOW_RESUME_DELAY_MS)
                    paused = false
                }
            }
        }
    }

    BoxWithConstraints(
        modifier
            .tvLuminousFocus(
                TvPanelShape, focused,
                style = TvFocusStyle.OpticalFrame,
                scaleOnFocus = 1f,
                focusFrameWidth = 1.dp,
                focusRingAlpha = 0.64f,
            )
            .onFocusChanged {
                focused = it.isFocused
                if (!focused) selected = null
            }
            .onPreviewKeyEvent { event ->
                if (cues.isEmpty()) return@onPreviewKeyEvent false
                when {
                    event.key == Key.DirectionUp || event.key == Key.DirectionDown -> {
                        if (event.type == KeyEventType.KeyDown) move(if (event.key == Key.DirectionUp) -1 else 1)
                        true
                    }
                    event.isAudioConfirm && timed -> {
                        if (event.type == KeyEventType.KeyUp && !event.nativeKeyEvent.isCanceled) {
                            jump(selected ?: current.coerceAtLeast(0))
                        }
                        true
                    }
                    else -> false
                }
            }
            .focusable()
            .semantics {
                contentDescription = if (timed) "歌词，上下选择，确认跳转" else "歌词"
            },
        contentAlignment = Alignment.Center,
    ) {
        if (cues.isEmpty()) {
            if (loading) TvSpinner(size = 28.dp)
            else Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(TvSpacing.xs),
            ) {
                if (this@BoxWithConstraints.maxHeight >= 96.dp) {
                    Icon(TvIcons.Music, contentDescription = null, tint = TvColors.TextMuted, modifier = Modifier.size(32.dp))
                }
                Text("未找到歌词", color = TvColors.TextPrimary, style = TvType.body)
                if (this@BoxWithConstraints.maxHeight >= 52.dp) {
                    Text("支持同名 .lrc 或内嵌歌词", color = TvColors.TextSecondary, style = TvType.meta)
                }
            }
            return@BoxWithConstraints
        }
        val target = selected ?: current
        val top = if (timed) maxHeight * 0.34f else minOf(72.dp, maxHeight * 0.16f)
        val bottom = if (timed) maxHeight * 0.60f else top
        val normal = remember(style) {
            TvType.body.copy(
                fontSize = style.fontSp.sp,
                lineHeight = (style.fontSp * style.lineHeightPercent / 100f).sp,
                textAlign = TextAlign.Center,
            )
        }
        val active = remember(normal) {
            normal.copy(
                fontSize = normal.fontSize * 1.08f,
                lineHeight = normal.lineHeight * 1.08f,
                fontWeight = FontWeight.Bold,
            )
        }
        LaunchedEffect(list, target, paused, timed, style, maxHeight, maxWidth, motion) {
            if (!timed || paused) return@LaunchedEffect
            // 等换行、字号和当前句加粗后的实际行高落地，再按视口中心偏上定位。
            withFrameNanos { }
            if (target < 0) list.scrollToItem(0)
            else list.followCue(target, motion)
        }
        val lines = remember(cues) { if (timed) emptyList() else cues.first().text.lines() }
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize().lyricsVerticalFadeMask(fullscreen),
            contentPadding = PaddingValues(start = TvSpacing.sm, end = TvSpacing.sm, top = top, bottom = bottom),
        ) {
            if (timed) {
                itemsIndexed(cues) { index, cue ->
                    val selectedRow = focused && selected == index
                    val emphasis = if (selectedRow) {
                        Modifier.tvLiquidGlass(TvControlShape, TvColors.GlassSelected)
                    } else Modifier
                    Text(
                        text = cue.text,
                        color = when {
                            selectedRow || current == index -> TvColors.Focus
                            current < 0 -> TvColors.TextSecondary
                            abs(current - index) == 1 -> TvColors.TextPrimary.copy(alpha = 0.84f)
                            abs(current - index) <= 3 -> TvColors.TextSecondary
                            else -> TvColors.TextMuted
                        },
                        style = if (current == index) active else normal,
                        modifier = Modifier.fillMaxWidth()
                            .then(emphasis)
                            .pointerInput(list, index) { detectTapGestures { jump(index) } }
                            .semantics {
                                onClick("跳转到这句") {
                                    jump(index)
                                    true
                                }
                            }
                            .padding(horizontal = TvSpacing.sm, vertical = TvSpacing.xs),
                    )
                }
            } else {
                items(lines.size) { index ->
                    Text(
                        text = lines[index],
                        color = TvColors.TextPrimary,
                        style = normal,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

private suspend fun LazyListState.followCue(index: Int, motion: Boolean) {
    var item = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
    if (item == null) {
        scrollToItem(index)
        item = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index } ?: return
    }
    val anchor = layoutInfo.viewportStartOffset + layoutInfo.viewportSize.height * 0.40f
    val delta = item.offset + item.size / 2f - anchor
    if (abs(delta) < 1f) return
    if (motion) animateScrollBy(delta, TvMotion.expand(FOLLOW_SCROLL_MS)) else scrollBy(delta)
}

private fun Modifier.lyricsVerticalFadeMask(fullscreen: Boolean): Modifier =
    graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithCache {
        val edge = if (fullscreen) 72.dp.toPx() else 30.dp.toPx()
        val fraction = (edge / size.height.coerceAtLeast(1f)).coerceAtMost(0.18f)
        val mask = Brush.verticalGradient(
            0f to Color.Transparent,
            fraction to TvColors.Focus,
            (1f - fraction) to TvColors.Focus,
            1f to Color.Transparent,
        )
        onDrawWithContent {
            drawContent()
            drawRect(brush = mask, blendMode = BlendMode.DstIn)
        }
    }
