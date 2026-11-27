package com.github.gbandszxc.goodtvplorer.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 烟灰填充、顶部内光及斜向镜面边。需要裁剪媒体时，由调用方加 clip。 */
internal fun Modifier.tvGlass(
    shape: Shape,
    tint: Color = TvColors.GlassPanel,
    edge: Color? = null,
    edgeWidth: Dp = 1.dp,
): Modifier = cachedGlass(shape, { tint }, edge, edgeWidth)

/** 焦点过渡只更新绘制阶段读取的颜色与不透明度，轮廓和渐变随尺寸缓存。 */
@Composable
internal fun Modifier.tvFocusGlass(
    shape: Shape,
    focused: Boolean,
    tint: Color = TvColors.GlassPanel,
    focusedTint: Color = tint,
    edge: Color? = null,
    edgeWidth: Dp = 1.dp,
): Modifier {
    val motionEnabled = LocalTvMotionEnabled.current
    val animatedTint = animateColorAsState(
        targetValue = if (focused) focusedTint else tint,
        animationSpec = if (motionEnabled) TvMotion.color() else tween(durationMillis = 0),
        label = "tv-glass-tint",
    )
    val animatedFocus = animateFloatAsState(
        targetValue = if (focused) 1f else 0f,
        animationSpec = if (motionEnabled) TvMotion.color<Float>() else tween(durationMillis = 0),
        label = "tv-glass-focus",
    )
    return then(remember(shape, animatedTint, edge, edgeWidth, animatedFocus) {
        Modifier.cachedGlass(shape, { animatedTint.value }, edge, edgeWidth, animatedFocus)
    })
}

private fun Modifier.cachedGlass(
    shape: Shape,
    tint: () -> Color,
    edge: Color?,
    edgeWidth: Dp,
    focus: State<Float>? = null,
): Modifier = drawWithCache {
    if (size.width <= 0f || size.height <= 0f) return@drawWithCache onDrawBehind {}

    val outline = when (val shapeOutline = shape.createOutline(size, layoutDirection, this)) {
        is Outline.Rectangle -> Path().apply { addRect(shapeOutline.rect) }
        is Outline.Rounded -> Path().apply { addRoundRect(shapeOutline.roundRect) }
        is Outline.Generic -> shapeOutline.path
    }
    val glossHeight = size.height * 0.28f
    val gloss = Brush.verticalGradient(
        colors = listOf(TvColors.GlassGlossTop, TvColors.GlassGlossBottom),
        endY = glossHeight,
    )
    // 描边沿轮廓居中绘制，裁掉外侧半幅以获得指定的向内宽度。
    val idleStroke = if (edgeWidth > 0.dp) Stroke(width = 2f * edgeWidth.toPx()) else null
    val mirroredRim = if (idleStroke != null && edge == null) {
        Brush.linearGradient(
            0f to TvColors.GlassRimLight,
            0.52f to TvColors.GlassRimMid,
            1f to TvColors.GlassRimSoft,
            start = Offset.Zero,
            end = Offset(size.width, size.height),
        )
    } else {
        null
    }
    val focusStroke = if (focus != null) Stroke(width = 4.dp.toPx()) else null

    onDrawWithContent {
        val fill = tint()
        if (fill.alpha > 0f) {
            drawPath(outline, color = fill)
            clipRect(bottom = glossHeight) {
                drawPath(outline, brush = gloss, alpha = (fill.alpha * 4f).coerceAtMost(1f))
            }
        }
        drawContent()

        val focusAlpha = focus?.value ?: 0f
        if (idleStroke != null || (focusStroke != null && focusAlpha > 0f)) {
            clipPath(outline) {
                val idleAlpha = 1f - focusAlpha
                if (idleStroke != null && idleAlpha > 0f) {
                    if (mirroredRim != null) {
                        drawPath(outline, brush = mirroredRim, alpha = idleAlpha, style = idleStroke)
                    } else if (edge != null) {
                        drawPath(outline, color = edge, alpha = idleAlpha, style = idleStroke)
                    }
                }
                if (focusStroke != null && focusAlpha > 0f) {
                    drawPath(outline, color = TvColors.FocusRing, alpha = focusAlpha, style = focusStroke)
                }
            }
        }
    }
}

/** 普通页面的静态石墨底色与冷灰氛围。 */
internal fun Modifier.tvBackdrop(): Modifier = drawWithCache {
    val span = maxOf(size.width, size.height)
    if (span <= 0f) return@drawWithCache onDrawBehind {}
    val upperLight = Brush.radialGradient(
        colors = listOf(TvColors.BackdropLight, TvColors.BackdropLight.copy(alpha = 0f)),
        center = Offset(size.width * 0.15f, -size.height * 0.12f),
        radius = span * 0.85f,
    )
    val lowerLight = Brush.radialGradient(
        colors = listOf(TvColors.BackdropLightSecondary, TvColors.BackdropLightSecondary.copy(alpha = 0f)),
        center = Offset(size.width * 0.95f, size.height * 1.1f),
        radius = span * 0.72f,
    )
    onDrawBehind {
        drawRect(TvColors.Background)
        drawRect(upperLight)
        drawRect(lowerLight)
    }
}
