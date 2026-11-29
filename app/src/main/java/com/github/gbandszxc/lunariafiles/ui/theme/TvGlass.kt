package com.github.gbandszxc.lunariafiles.ui.theme

import android.graphics.BlurMaskFilter
import android.graphics.Paint as AndroidPaint
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 焦点光学表现风格。 */
enum class TvFocusStyle {
    /** 离散控制/列表行：月白银辉液态玻璃胶囊 + 深紫墨内容。 */
    LuminousPill,

    /** 媒体/缩略图主体：画面保持纯净，弹簧放大 + 月白高光棱环与柔和投影。 */
    OpticalFrame,

    /** 危险动作：绯红玫瑰液态胶囊 + 白色内容。 */
    DangerPill,
}

/**
 * 光学液态玻璃材质：
 * - 无 28% 硬切顶部塑料反光带，代之以全高连续微弱体积光；
 * - 极细 0.75dp 45° 菲涅尔微棱边；
 * - 可选外侧柔和环境投影（只在轮廓外绘制，绝不污染半透明内部）。
 */
internal fun Modifier.tvLiquidGlass(
    shape: Shape,
    tint: Color = TvColors.GlassPanel,
    drawRim: Boolean = true,
    rimWidth: Dp = 0.75.dp,
    rimColor: Color? = null,
    elevationShadow: Boolean = false,
): Modifier = drawWithCache {
    if (size.width <= 0f || size.height <= 0f) return@drawWithCache onDrawBehind {}

    val outlinePath = shape.createOutline(size, layoutDirection, this).toPath()
    val volumetricBrush = Brush.verticalGradient(
        0f to TvColors.VolumetricTop,
        0.45f to Color.Transparent,
        1f to TvColors.VolumetricBottom,
    )
    val effectiveRimWidth = if (drawRim && rimWidth > 0.dp) rimWidth else 0.dp
    val rimStroke = if (effectiveRimWidth > 0.dp) Stroke(width = 2f * effectiveRimWidth.toPx()) else null
    val fresnelRim = if (rimStroke != null && rimColor == null) {
        Brush.linearGradient(
            0f to TvColors.RimTopLeft,
            0.45f to TvColors.RimMid,
            1f to TvColors.RimBottomRight,
            start = Offset.Zero,
            end = Offset(size.width, size.height),
        )
    } else {
        null
    }
    val shadowPaint = if (elevationShadow) {
        createOuterBlurPaint(TvColors.ShadowColor, blurRadiusPx = 18.dp.toPx())
    } else {
        null
    }
    val shadowOffsetY = 6.dp.toPx()

    onDrawWithContent {
        if (shadowPaint != null) {
            drawOuterShadow(outlinePath, shadowPaint, offsetY = shadowOffsetY)
        }
        if (tint.alpha > 0f) {
            drawPath(outlinePath, color = tint)
            drawPath(outlinePath, brush = volumetricBrush, alpha = (tint.alpha * 1.4f).coerceAtMost(1f))
        }
        drawContent()
        if (rimStroke != null) {
            clipPath(outlinePath) {
                if (fresnelRim != null) {
                    drawPath(outlinePath, brush = fresnelRim, style = rimStroke)
                } else if (rimColor != null && rimColor.alpha > 0f) {
                    drawPath(outlinePath, color = rimColor, style = rimStroke)
                }
            }
        }
    }
}

/**
 * 统一光学焦点修饰符：非线性弹簧过渡 + 冰白高光 / 镜面棱环 / 柔和辉光 + 可选微压回弹。
 */
@Composable
internal fun Modifier.tvLuminousFocus(
    shape: Shape,
    focused: Boolean,
    pressed: Boolean = false,
    style: TvFocusStyle = TvFocusStyle.LuminousPill,
    idleTint: Color = Color.Transparent,
    idleRimColor: Color? = null,
    idleRimWidth: Dp = 0.dp,
    scaleOnFocus: Float = if (style == TvFocusStyle.OpticalFrame) 1.06f else 1.025f,
    focusFrameWidth: Dp = 2.dp,
    focusRingAlpha: Float = 1f,
    glowAlphaMultiplier: Float = 1f,
    elevationShadow: Boolean = false,
): Modifier {
    val motionEnabled = LocalTvMotionEnabled.current
    val focusProgress by animateFloatAsState(
        targetValue = if (focused) 1f else 0f,
        animationSpec = TvMotion.focusSpring(motionEnabled),
        label = "tv-luminous-focus",
    )
    val scale by animateFloatAsState(
        targetValue = when {
            pressed -> 0.97f
            focused -> scaleOnFocus
            else -> 1f
        },
        animationSpec = if (pressed) TvMotion.pressSpring(motionEnabled) else TvMotion.focusSpring(motionEnabled),
        label = "tv-luminous-scale",
    )
    val progressState = rememberUpdatedProgress(focusProgress)
    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .then(
            remember(
                shape,
                style,
                idleTint,
                idleRimColor,
                idleRimWidth,
                focusFrameWidth,
                focusRingAlpha,
                glowAlphaMultiplier,
                elevationShadow,
                progressState,
            ) {
                Modifier.cachedLuminousFocus(
                    shape = shape,
                    style = style,
                    idleTint = idleTint,
                    idleRimColor = idleRimColor,
                    idleRimWidth = idleRimWidth,
                    focusFrameWidth = focusFrameWidth,
                    focusRingAlpha = focusRingAlpha,
                    glowAlphaMultiplier = glowAlphaMultiplier,
                    elevationShadow = elevationShadow,
                    focusProgress = progressState,
                )
            },
        )
}

@Composable
private fun rememberUpdatedProgress(value: Float): State<Float> {
    val state = remember { androidx.compose.runtime.mutableFloatStateOf(value) }
    state.floatValue = value
    return state
}

private fun Modifier.cachedLuminousFocus(
    shape: Shape,
    style: TvFocusStyle,
    idleTint: Color,
    idleRimColor: Color?,
    idleRimWidth: Dp,
    focusFrameWidth: Dp,
    focusRingAlpha: Float,
    glowAlphaMultiplier: Float,
    elevationShadow: Boolean,
    focusProgress: State<Float>,
): Modifier = drawWithCache {
    if (size.width <= 0f || size.height <= 0f) return@drawWithCache onDrawBehind {}

    val outlinePath = shape.createOutline(size, layoutDirection, this).toPath()
    val volumetricBrush = Brush.verticalGradient(
        0f to TvColors.VolumetricTop,
        0.45f to Color.Transparent,
        1f to TvColors.VolumetricBottom,
    )
    val pillFocusBrush = Brush.verticalGradient(
        0f to TvColors.Focus,
        1f to TvColors.FocusBottom,
    )
    val dangerFocusBrush = Brush.verticalGradient(
        0f to TvColors.DangerFocus,
        1f to TvColors.DangerFocusBottom,
    )
    val frameRingBrush = Brush.linearGradient(
        0f to TvColors.FocusRing,
        0.55f to TvColors.FocusBottom,
        1f to TvColors.FocusRing.copy(alpha = 0.85f),
        start = Offset.Zero,
        end = Offset(size.width, size.height),
    )
    val idleRimStroke = if (idleRimWidth > 0.dp && idleRimColor != Color.Transparent) {
        Stroke(width = 2f * idleRimWidth.toPx())
    } else {
        null
    }
    val fresnelIdleRim = if (idleRimStroke != null && idleRimColor == null) {
        Brush.linearGradient(
            0f to TvColors.RimTopLeft,
            0.45f to TvColors.RimMid,
            1f to TvColors.RimBottomRight,
            start = Offset.Zero,
            end = Offset(size.width, size.height),
        )
    } else {
        null
    }
    val focusRimStroke = Stroke(width = 2f * focusFrameWidth.toPx())
    val subtleInnerRim = Stroke(width = 2f * 0.75.dp.toPx())
    val baseShadowPaint = if (elevationShadow) {
        createOuterBlurPaint(TvColors.ShadowColor, blurRadiusPx = 16.dp.toPx())
    } else {
        null
    }
    val glowColor = when (style) {
        TvFocusStyle.DangerPill -> TvColors.DangerFocus.copy(alpha = 0.45f)
        TvFocusStyle.OpticalFrame -> TvColors.FocusGlow.copy(alpha = 0.40f)
        TvFocusStyle.LuminousPill -> TvColors.FocusGlow
    }
    val glowPaint = createOuterBlurPaint(glowColor, blurRadiusPx = 10.dp.toPx())
    val focusShadowPaint = if (style == TvFocusStyle.OpticalFrame) {
        createOuterBlurPaint(TvColors.ShadowColor.copy(alpha = 0.55f), blurRadiusPx = 22.dp.toPx())
    } else {
        null
    }
    val baseShadowOffsetY = 5.dp.toPx()
    val focusShadowOffsetY = 10.dp.toPx()

    onDrawWithContent {
        val progress = focusProgress.value.coerceIn(0f, 1f)
        if (baseShadowPaint != null && progress < 1f) {
            baseShadowPaint.alpha = ((1f - progress) * TvColors.ShadowColor.alpha * 255f).toInt()
            drawOuterShadow(outlinePath, baseShadowPaint, offsetY = baseShadowOffsetY)
        }
        if (focusShadowPaint != null && progress > 0f) {
            focusShadowPaint.alpha = (progress * 0.55f * 255f).toInt()
            drawOuterShadow(outlinePath, focusShadowPaint, offsetY = focusShadowOffsetY)
        }
        if (progress > 0.01f && glowAlphaMultiplier > 0f) {
            glowPaint.alpha = (progress * glowColor.alpha * glowAlphaMultiplier * 255f).toInt().coerceIn(0, 255)
            drawOuterShadow(outlinePath, glowPaint, offsetY = 0f)
        }

        if (idleTint.alpha > 0f && (style == TvFocusStyle.OpticalFrame || progress < 1f)) {
            val idleAlpha = if (style == TvFocusStyle.OpticalFrame) 1f else 1f - progress
            if (idleAlpha > 0f) {
                drawPath(outlinePath, color = idleTint, alpha = idleAlpha)
                drawPath(
                    outlinePath,
                    brush = volumetricBrush,
                    alpha = (idleTint.alpha * 1.4f * idleAlpha).coerceAtMost(1f),
                )
            }
        }

        if (progress > 0f && style != TvFocusStyle.OpticalFrame) {
            val brush = if (style == TvFocusStyle.DangerPill) dangerFocusBrush else pillFocusBrush
            drawPath(outlinePath, brush = brush, alpha = progress)
        }

        drawContent()

        clipPath(outlinePath) {
            if (idleRimStroke != null && progress < 1f) {
                val idleAlpha = 1f - progress
                if (fresnelIdleRim != null) {
                    drawPath(outlinePath, brush = fresnelIdleRim, alpha = idleAlpha, style = idleRimStroke)
                } else if (idleRimColor != null) {
                    drawPath(outlinePath, color = idleRimColor, alpha = idleAlpha, style = idleRimStroke)
                }
            }
            if (progress > 0f) {
                when (style) {
                    TvFocusStyle.OpticalFrame -> {
                        drawPath(outlinePath, brush = frameRingBrush, alpha = progress * focusRingAlpha, style = focusRimStroke)
                    }
                    TvFocusStyle.LuminousPill -> {
                        drawPath(
                            outlinePath,
                            color = TvColors.FocusRing,
                            alpha = progress * 0.85f,
                            style = subtleInnerRim,
                        )
                    }
                    TvFocusStyle.DangerPill -> {
                        drawPath(
                            outlinePath,
                            color = Color.White,
                            alpha = progress * 0.45f,
                            style = subtleInnerRim,
                        )
                    }
                }
            }
        }
    }
}

/** 深邃月夜紫曜底色与极柔和双光斑氛围。 */
internal fun Modifier.tvBackdrop(): Modifier = drawWithCache {
    val span = maxOf(size.width, size.height)
    if (span <= 0f) return@drawWithCache onDrawBehind {}
    val upperLight = Brush.radialGradient(
        colors = listOf(TvColors.BackdropLight, Color.Transparent),
        center = Offset(size.width * 0.14f, -size.height * 0.10f),
        radius = span * 0.82f,
    )
    val lowerLight = Brush.radialGradient(
        colors = listOf(TvColors.BackdropLightSecondary, Color.Transparent),
        center = Offset(size.width * 0.92f, size.height * 1.08f),
        radius = span * 0.75f,
    )
    onDrawBehind {
        drawRect(TvColors.Background)
        drawRect(upperLight)
        drawRect(lowerLight)
    }
}

private fun Outline.toPath(): Path = when (this) {
    is Outline.Rectangle -> Path().apply { addRect(rect) }
    is Outline.Rounded -> Path().apply { addRoundRect(roundRect) }
    is Outline.Generic -> path
}

private fun createOuterBlurPaint(color: Color, blurRadiusPx: Float): AndroidPaint =
    AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        this.color = color.toArgb()
        if (blurRadiusPx > 0.5f) {
            maskFilter = BlurMaskFilter(blurRadiusPx, BlurMaskFilter.Blur.NORMAL)
        }
    }

private fun DrawScope.drawOuterShadow(
    outlinePath: Path,
    paint: AndroidPaint,
    offsetY: Float,
) {
    clipPath(outlinePath, clipOp = ClipOp.Difference) {
        drawIntoCanvas { canvas ->
            if (offsetY != 0f) {
                canvas.nativeCanvas.save()
                canvas.nativeCanvas.translate(0f, offsetY)
                canvas.nativeCanvas.drawPath(outlinePath.asAndroidPath(), paint)
                canvas.nativeCanvas.restore()
            } else {
                canvas.nativeCanvas.drawPath(outlinePath.asAndroidPath(), paint)
            }
        }
    }
}
