package com.github.gbandszxc.lunariafiles.ui.theme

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
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.gbandszxc.lunariafiles.R

/**
 * TV 端统一光学液态玻璃色彩 token（月夜紫曜深色方案）。所有页面必须从这里取色，禁止硬编码颜色值。
 */
object TvColors {
    val Background = Color(0xFF0A0812)
    val Panel = Color(0xFF151221)
    val Surface = Color(0xFF1E1A2E)
    val SurfaceRaised = Color(0xFF2B2540)
    val SurfaceSunken = Color(0xFF0F0C1A)

    val PaperGreen = Color(0xFFD8E2C8)
    val PaperCream = Color(0xFFF2EBD9)
    val InkGreen = Color(0xFF273121)
    val InkBrown = Color(0xFF393125)

    val GlassPill = Color(0x661B172C)
    val GlassPanel = Color(0x8C171326)
    val GlassStrong = Color(0xCC151224)
    val GlassFallbackOpaque = Color(0xEB141122)
    val GlassOverlay = Color(0xC4100D1C)
    val GlassItem = Color(0x29231E38)
    val GlassSunken = Color(0x7A0D0A18)
    val GlassSelected = Color(0x2EECE6FF)
    val GlassSelectedRim = Color(0x38E8DEFF)

    val GlassRed = Color(0x2ED43D63)
    val GlassRedRim = Color(0x4DFF85A2)

    internal val RimTopLeft = Color(0x45F2ECFF)
    internal val RimMid = Color(0x0EF0E8FF)
    internal val RimBottomRight = Color(0x22DDD2FF)
    internal val VolumetricTop = Color(0x0FF4EEFF)
    internal val VolumetricBottom = Color(0x0C04020A)
    internal val BackdropLight = Color(0x225A4499)
    internal val BackdropLightSecondary = Color(0x164A2956)
    internal val ShadowColor = Color(0x6B030208)

    val Focus = Color(0xFFF6F3FD)
    val FocusBottom = Color(0xFFE2DAF7)
    val FocusRing = Color(0xFFFFFFFF)
    val FocusGlow = Color(0x3CE0D4FF)
    val OnFocus = Color(0xFF0D0A18)
    val OnFocusMuted = Color(0xFF433C5C)

    val TextPrimary = Color(0xFFF4F1FA)
    val TextSecondary = Color(0xFFBCB4D0)
    val TextMuted = Color(0xFF847B9E)
    val Accent = Color(0xFFA689FA)
    val AccentSoft = Color(0x26A689FA)

    val Error = Color(0xFFFF8CA6)
    val OnError = Color(0xFFFFFFFF)
    val DangerFocus = Color(0xFFC83254)
    val DangerFocusBottom = Color(0xFFA32242)

    val Outline = Color(0x3DF0E8FF)
    val OutlineVariant = Color(0x1CF0E8FF)
    val Divider = Color(0x14F0E8FF)

    val Scrim = Color(0x9905030C)
    val ScrimFallback = Color(0xD906040D)
}

/** 文件类型默认封面与图标着色 token，避免业务页面分散硬编码。 */
object TvFileKindColors {
    val DirectoryGradient = Color(0xFF231B3A) to Color(0xFF141024)
    val DirectoryIcon = Color(0xFFB096FF)

    val AudioGradient = Color(0xFF2A1936) to Color(0xFF170E21)
    val AudioIcon = Color(0xFFD69BFF)

    val VideoGradient = Color(0xFF2F1925) to Color(0xFF1A0E15)
    val VideoIcon = Color(0xFFF28BA4)

    val TextGradient = Color(0xFF26201C) to Color(0xFF151212)
    val TextIcon = Color(0xFFE0C38C)

    val ImageGradient = Color(0xFF1B1F36) to Color(0xFF101222)
    val ImageIcon = Color(0xFF9EB5FF)

    val OtherGradient = Color(0xFF1F1C2C) to Color(0xFF13111C)
    val OtherIcon = TvColors.TextSecondary
}

/** 代码阅读器在同一月夜紫曜色板上区分语法角色。 */
object TvSyntaxColors {
    val Keyword = TvFileKindColors.AudioIcon
    val Type = TvFileKindColors.ImageIcon
    val Function = TvFileKindColors.TextIcon
    val StringLiteral = Color(0xFF9BDFC4)
    val Number = TvFileKindColors.VideoIcon
    val Property = TvColors.FocusBottom
    val Comment = TvColors.TextSecondary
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
    val xs = 8.dp
    val sm = 12.dp
    val md = 14.dp
    val lg = 18.dp
    val dialog = 22.dp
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
    internal val base = TextStyle(
        fontFamily = FontFamily(
            Font(R.font.misans_regular, FontWeight.Normal),
            Font(R.font.misans_semibold, FontWeight.SemiBold),
            Font(R.font.misans_bold, FontWeight.Bold),
        ),
    )

    val pageTitle = base.copy(
        fontSize = 25.sp,
        lineHeight = 30.sp,
        fontWeight = FontWeight.Bold,
    )
    val sectionTitle = base.copy(
        fontSize = 19.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.SemiBold,
    )
    val rowTitle = base.copy(
        fontSize = 18.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.SemiBold,
    )
    val gridTitle = base.copy(
        fontSize = 16.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold,
    )
    val body = base.copy(
        fontSize = 17.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Normal,
    )
    val label = base.copy(
        fontSize = 16.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold,
    )
    val meta = base.copy(
        fontSize = 15.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Normal,
    )
    val caption = base.copy(
        fontSize = 14.sp,
        lineHeight = 17.sp,
        fontWeight = FontWeight.Normal,
    )
}

/** 关键尺寸 token，单位 dp。 */
object TvSizes {
    val action = 40.dp
    val actionCompact = 32.dp
    val toolbar = 40.dp
    val pathBar = 32.dp
    val controlBar = 52.dp
    val rowMin = 48.dp
    val previewPanel = 268.dp
    val icon = 18.dp
    val iconLarge = 20.dp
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
