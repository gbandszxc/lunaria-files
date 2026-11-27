package com.github.gbandszxc.goodtvplorer.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * TV 端统一色彩 token。所有页面必须从这里取色，禁止硬编码颜色值。
 *
 * 实色 token 承载页面基底、媒体井、轨道等结构，半透明玻璃 token 承载面板和交互控件。
 */
object TvColors {
    val Background = Color(0xFF0D0E12)
    val Panel = Color(0xFF1A1C22)
    val Surface = Color(0xFF26282E)
    val SurfaceRaised = Color(0xFF353A46)
    val SurfaceSunken = Color(0xFF121317)

    val GlassPanel = Color(0x73181B22)
    val GlassStrong = Color(0xA6161920)
    val GlassItem = Color(0x381E222B)
    val GlassDock = Color(0x8014171F)
    val GlassOverlay = Color(0xD9161920)
    val GlassBlue = Color(0x3D2563EB)
    val GlassBlueRim = Color(0x5560A5FA)
    val GlassRed = Color(0x40DC2626)
    val GlassRedRim = Color(0x55F87171)

    internal val GlassGlossTop = Color(0x1CFFFFFF)
    internal val GlassGlossBottom = Color(0x00FFFFFF)
    internal val GlassRimLight = Color(0x52FFFFFF)
    internal val GlassRimMid = Color(0x14FFFFFF)
    internal val GlassRimSoft = Color(0x26FFFFFF)
    internal val BackdropLight = Color(0x2294A3B8)
    internal val BackdropLightSecondary = Color(0x1264748B)

    val Focus = Color(0xFF1D4ED8)
    val FocusRing = Color(0xFF93C5FD)
    val OnFocus = Color(0xFFFFFFFF)
    val OnFocusMuted = Color(0xFFDCEBFF)

    val TextPrimary = Color(0xFFEAF2FF)
    val TextSecondary = Color(0xFFCBD5E1)
    val TextMuted = Color(0xFF94A3B8)
    val Accent = Color(0xFF60A5FA)

    val Error = Color(0xFFFCA5A5)
    val OnError = Color(0xFF351012)
    val DangerFocus = Color(0xFF8F2B39)

    val Outline = Color(0xFF4C5564)
    val OutlineVariant = Color(0xFF2C2F36)
    val Scrim = Color(0xD9080A0E)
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

/** 圆角 token，单位 dp。 */
object TvRadius {
    val sm = 12.dp
    val md = 16.dp
    val lg = 20.dp
    val dialog = 24.dp
    val dock = 28.dp
}

/** 共享形状，避免各页面重复构造。 */
val TvPanelShape = RoundedCornerShape(TvRadius.lg)
val TvControlShape = RoundedCornerShape(TvRadius.md)
val TvChipShape = RoundedCornerShape(TvRadius.sm)
val TvPillShape = RoundedCornerShape(percent = 50)
val TvDialogShape = RoundedCornerShape(TvRadius.dialog)
val TvDockShape = RoundedCornerShape(TvRadius.dock)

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
    val toolbar = 56.dp
    val controlBar = 64.dp
    val rowMin = 60.dp
    val dock = 72.dp
    val previewPanel = 280.dp
    val icon = 22.dp
    val iconLarge = 24.dp
}

/** 统一动效规格：只表达状态变化，禁止 bounce/elastic。 */
object TvMotion {
    /** 展开曲线（easeOutExpo 风格）。 */
    val expandEasing: Easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

    /** 收起曲线。 */
    val collapseEasing: Easing = CubicBezierEasing(0.4f, 0f, 1f, 1f)

    /** 焦点颜色/描边过渡曲线。 */
    val colorEasing: Easing = LinearOutSlowInEasing

    const val expandMs = 220
    const val collapseMs = 140
    const val colorMs = 120
    const val scrimMs = 180
    const val crossfadeMs = 140

    fun <T> expand(durationMs: Int = expandMs): TweenSpec<T> =
        tween(durationMillis = durationMs, easing = expandEasing)

    fun <T> collapse(durationMs: Int = collapseMs): TweenSpec<T> =
        tween(durationMillis = durationMs, easing = collapseEasing)

    fun <T> color(durationMs: Int = colorMs): TweenSpec<T> =
        tween(durationMillis = durationMs, easing = colorEasing)
}
