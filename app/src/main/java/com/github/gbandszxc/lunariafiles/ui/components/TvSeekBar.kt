package com.github.gbandszxc.lunariafiles.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.gbandszxc.lunariafiles.ui.theme.LocalTvMotionEnabled
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvMotion
import com.github.gbandszxc.lunariafiles.ui.theme.TvSizes
import kotlin.math.roundToLong

private const val SEEK_STEP_MS = 10_000L
private val SeekBarHorizontalPadding = 12.dp
private val SeekBarTrackIdleHeight = 4.dp
private val SeekBarTrackFocusedHeight = 8.dp
private val SeekBarThumbIdle = 5.dp
private val SeekBarThumbFocused = 8.dp

/**
 * 音 / 视频共用的无框光学进度条：
 * - 保留 48dp 交互热区，移除多余外层带框盒子；
 * - 未聚焦 4dp 纤细玻璃轨；聚焦时轨道以弹簧平滑增粗至 8dp，发光滑块弹出并附柔和光晕。
 */
@Composable
fun TvSeekBar(
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    bufferedMs: Long = 0,
    showThumb: Boolean = true,
) {
    TvSeekBar(
        positionProvider = { positionMs },
        bufferedProvider = { bufferedMs },
        durationMs = durationMs,
        onSeek = onSeek,
        modifier = modifier,
        showThumb = showThumb,
    )
}

@Composable
fun TvSeekBar(
    positionProvider: () -> Long,
    bufferedProvider: () -> Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    showThumb: Boolean = true,
    onScrubStateChanged: ((Boolean) -> Unit)? = null,
    onScrubPreview: ((Long) -> Unit)? = null,
) {
    val motionEnabled = LocalTvMotionEnabled.current
    var focused by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var previewMs by remember { mutableLongStateOf(positionProvider()) }

    val trackHeight by animateDpAsState(
        targetValue = if (focused) SeekBarTrackFocusedHeight else SeekBarTrackIdleHeight,
        animationSpec = TvMotion.focusSpring(motionEnabled),
        label = "seek-track-height",
    )
    val progressColor by animateColorAsState(
        targetValue = if (focused) TvColors.FocusRing else TvColors.Accent,
        animationSpec = TvMotion.colorSpec(motionEnabled),
        label = "seek-progress-color",
    )
    val thumbRadius by animateDpAsState(
        targetValue = if (focused) SeekBarThumbFocused else SeekBarThumbIdle,
        animationSpec = TvMotion.focusSpring(motionEnabled),
        label = "seek-thumb-radius",
    )
    val thumbGlowAlpha by animateFloatAsState(
        targetValue = if (focused) 0.35f else 0f,
        animationSpec = TvMotion.focusSpring(motionEnabled),
        label = "seek-thumb-glow",
    )

    Box(
        modifier = modifier
            .height(TvSizes.action)
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .semantics { contentDescription = "播放进度，左右键或触屏拖动调整" }
            .pointerInput(durationMs) {
                if (durationMs <= 0) return@pointerInput
                val horizontalPadding = SeekBarHorizontalPadding.toPx()
                detectTapGestures { offset ->
                    onSeek(seekPosition(durationMs, offset.x, size.width, horizontalPadding))
                }
            }
            .pointerInput(durationMs) {
                if (durationMs <= 0) return@pointerInput
                val horizontalPadding = SeekBarHorizontalPadding.toPx()
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        dragging = true
                        onScrubStateChanged?.invoke(true)
                        val target = seekPosition(durationMs, offset.x, size.width, horizontalPadding)
                        previewMs = target
                        onScrubPreview?.invoke(target)
                    },
                    onDragEnd = {
                        onSeek(previewMs)
                        dragging = false
                        onScrubStateChanged?.invoke(false)
                    },
                    onDragCancel = {
                        dragging = false
                        onScrubStateChanged?.invoke(false)
                    },
                ) { change, _ ->
                    change.consume()
                    val target = seekPosition(durationMs, change.position.x, size.width, horizontalPadding)
                    previewMs = target
                    onScrubPreview?.invoke(target)
                }
            }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || durationMs <= 0) return@onPreviewKeyEvent false
                val current = positionProvider()
                when (event.key) {
                    Key.DirectionLeft -> {
                        onSeek((current - SEEK_STEP_MS).coerceAtLeast(0L))
                        true
                    }
                    Key.DirectionRight -> {
                        onSeek((current + SEEK_STEP_MS).coerceAtMost(durationMs))
                        true
                    }
                    else -> false
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val inset = SeekBarHorizontalPadding.toPx()
            val tHeight = trackHeight.toPx()
            val trackWidth = (size.width - inset * 2f).coerceAtLeast(0f)
            if (trackWidth <= 0f) return@Canvas
            val displayPosition = if (dragging) previewMs else positionProvider()
            val bufferedMs = bufferedProvider()
            val progressFraction = if (durationMs <= 0) 0f else (displayPosition.toFloat() / durationMs).coerceIn(0f, 1f)
            val bufferedFraction = if (durationMs <= 0) 0f else (bufferedMs.toFloat() / durationMs).coerceIn(0f, 1f)
            val trackTop = (size.height - tHeight) / 2f
            val cornerRadius = CornerRadius(tHeight / 2f, tHeight / 2f)

            // 玻璃底层底轨与缓冲轨
            drawRoundRect(
                color = Color.White.copy(alpha = if (focused) 0.24f else 0.16f),
                topLeft = Offset(inset, trackTop),
                size = Size(trackWidth, tHeight),
                cornerRadius = cornerRadius,
            )
            if (bufferedFraction > 0f) {
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.34f),
                    topLeft = Offset(inset, trackTop),
                    size = Size(trackWidth * bufferedFraction, tHeight),
                    cornerRadius = cornerRadius,
                )
            }
            if (progressFraction > 0f) {
                drawRoundRect(
                    color = progressColor,
                    topLeft = Offset(inset, trackTop),
                    size = Size(trackWidth * progressFraction, tHeight),
                    cornerRadius = cornerRadius,
                )
            }
            if (showThumb) {
                val radius = thumbRadius.toPx()
                val centerX = inset + trackWidth * progressFraction
                val center = Offset(centerX, size.height / 2f)
                if (thumbGlowAlpha > 0.01f) {
                    drawCircle(
                        color = TvColors.FocusRing.copy(alpha = thumbGlowAlpha),
                        radius = radius * 1.85f,
                        center = center,
                    )
                }
                drawCircle(
                    color = if (focused) TvColors.FocusRing else TvColors.TextPrimary,
                    radius = radius,
                    center = center,
                )
            }
        }
    }
}

private fun seekPosition(duration: Long, x: Float, width: Int, horizontalPadding: Float): Long {
    if (duration <= 0) return 0L
    val usableWidth = width.toFloat() - horizontalPadding * 2f
    if (usableWidth <= 0f) return 0L
    val fraction = ((x - horizontalPadding) / usableWidth).coerceIn(0f, 1f)
    return (duration.toDouble() * fraction).roundToLong().coerceIn(0L, duration)
}
