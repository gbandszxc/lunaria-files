package com.github.gbandszxc.goodtvplorer.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * TV 端统一光学液态玻璃色彩 token。所有页面必须从这里取色，禁止硬编码颜色值。
 */
object TvColors {
    val Background = Color(0xFF080A0F)
    val Panel = Color(0xFF131720)
    val Surface = Color(0xFF1C212E)
    val SurfaceRaised = Color(0xFF283042)
    val SurfaceSunken = Color(0xFF0D1017)

    val GlassPill = Color(0x66171C28)
    val GlassPanel = Color(0x8C141822)
    val GlassStrong = Color(0xCC131722)
    val GlassFallbackOpaque = Color(0xEB121620)
    val GlassOverlay = Color(0xC40E121B)
    val GlassItem = Color(0x291E2534)
    val GlassSunken = Color(0x7A0B0E15)
    val GlassSelected = Color(0x2EFFFFFF)
    val GlassSelectedRim = Color(0x33FFFFFF)

    val GlassRed = Color(0x2EE5484D)
    val GlassRedRim = Color(0x4DFF7B80)

    internal val RimTopLeft = Color(0x42FFFFFF)
    internal val RimMid = Color(0x0CFFFFFF)
    internal val RimBottomRight = Color(0x1EFFFFFF)
    internal val VolumetricTop = Color(0x0DFFFFFF)
    internal val VolumetricBottom = Color(0x0A000000)
    internal val BackdropLight = Color(0x1A4E6E9E)
    internal val BackdropLightSecondary = Color(0x10334155)
    internal val ShadowColor = Color(0x66000000)

    val Focus = Color(0xFFF4F7FC)
    val FocusBottom = Color(0xFFDCE6F5)
    val FocusRing = Color(0xFFFFFFFF)
    val FocusGlow = Color(0x38E6F0FF)
    val OnFocus = Color(0xFF0B0E14)
    val OnFocusMuted = Color(0xFF3B4659)

    val TextPrimary = Color(0xFFF2F5FA)
    val TextSecondary = Color(0xFFB4C0D2)
    val TextMuted = Color(0xFF7A879C)
    val Accent = Color(0xFF64B5FF)
    val AccentSoft = Color(0x2464B5FF)

    val Error = Color(0xFFFF8A8E)
    val OnError = Color(0xFFFFFFFF)
    val DangerFocus = Color(0xFFDC3E42)
    val DangerFocusBottom = Color(0xFFB92B30)

    val Outline = Color(0x3DFFFFFF)
    val OutlineVariant = Color(0x1AFFFFFF)
    val Divider = Color(0x14FFFFFF)

    val Scrim = Color(0x9904060A)
    val ScrimFallback = Color(0xD905070B)
}

/** 间距 token，单位 dp。 */
object TvSpacing {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 20.dp
    val xxl = 24.dp
    val xxxl = 32.dp
    val huge = 40.dp
}

/** 同心圆角 token，单位 dp（严格遵循内圆角 = 外圆角 - 内边距）。 */
object TvRadius {
    val xs = 10.dp
    val sm = 14.dp
    val md = 16.dp
    val lg = 22.dp
    val dialog = 26.dp
    val pill = 100.dp
}

/** 共享形状，避免各页面重复构造。 */
val TvThumbShape = RoundedCornerShape(TvRadius.xs)
val TvInputShape = RoundedCornerShape(TvRadius.sm)
val TvControlShape = RoundedCornerShape(TvRadius.md)
val TvPanelShape = RoundedCornerShape(TvRadius.lg)
val TvDialogShape = RoundedCornerShape(TvRadius.dialog)
val TvPillShape = RoundedCornerShape(percent = 50)

/** 字体角色 token。颜色由调用处决定，便于随焦点态继承。 */
object TvType {
    val pageTitle = TextStyle(
        fontSize = 30.sp,
        lineHeight = 36.sp,
        fontWeight = FontWeight.Bold,
    )
    val sectionTitle = TextStyle(
        fontSize = 22.sp,
        lineHeight = 28.sp,
        fontWeight = FontWeight.SemiBold,
    )
    val rowTitle = TextStyle(
        fontSize = 22.sp,
        lineHeight = 28.sp,
        fontWeight = FontWeight.SemiBold,
    )
    val gridTitle = TextStyle(
        fontSize = 18.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.SemiBold,
    )
    val body = TextStyle(
        fontSize = 20.sp,
        lineHeight = 30.sp,
        fontWeight = FontWeight.Normal,
    )
    val label = TextStyle(
        fontSize = 18.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.SemiBold,
    )
    val meta = TextStyle(
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.Normal,
    )
    val caption = TextStyle(
        fontSize = 15.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Normal,
    )
}

/** 关键尺寸 token，单位 dp。 */
object TvSizes {
    val action = 48.dp
    val actionCompact = 40.dp
    val toolbar = 52.dp
    val pathBar = 40.dp
    val controlBar = 64.dp
    val rowMin = 60.dp
    val previewPanel = 300.dp
    val icon = 22.dp
    val iconLarge = 24.dp
}

/**
 * 统一非线性物理动效规格：表达焦点抬升、微压回弹、液态滑动与弹窗景深。
 * 所有动画均受 [LocalTvMotionEnabled] 门控。
 */
object TvMotion {
    val expandEasing: Easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
    val collapseEasing: Easing = CubicBezierEasing(0.4f, 0f, 1f, 1f)
    val colorEasing: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    const val expandMs = 220
    const val collapseMs = 150
    const val colorMs = 140
    const val scrimMs = 200
    const val crossfadeMs = 140

    fun <T> focusSpring(enabled: Boolean = true): FiniteAnimationSpec<T> =
        if (enabled) spring(dampingRatio = 0.82f, stiffness = 420f) else snap()

    fun <T> pressSpring(enabled: Boolean = true): FiniteAnimationSpec<T> =
        if (enabled) spring(dampingRatio = 0.72f, stiffness = 620f) else snap()

    fun <T> slideSpring(enabled: Boolean = true): FiniteAnimationSpec<T> =
        if (enabled) spring(dampingRatio = 0.86f, stiffness = 380f) else snap()

    fun <T> panelSpring(enabled: Boolean = true): FiniteAnimationSpec<T> =
        if (enabled) spring(dampingRatio = 0.88f, stiffness = 340f) else snap()

    fun <T> colorSpec(enabled: Boolean = true, durationMs: Int = colorMs): TweenSpec<T> =
        if (enabled) tween(durationMillis = durationMs, easing = colorEasing) else tween(durationMillis = 0)

    fun <T> expand(durationMs: Int = expandMs): TweenSpec<T> =
        tween(durationMillis = durationMs, easing = expandEasing)

    fun <T> collapse(durationMs: Int = collapseMs): TweenSpec<T> =
        tween(durationMillis = durationMs, easing = collapseEasing)

    fun <T> color(durationMs: Int = colorMs): TweenSpec<T> =
        tween(durationMillis = durationMs, easing = colorEasing)
}
