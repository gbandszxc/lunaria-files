package com.github.gbandszxc.lunariafiles.ui.theme

import android.content.ContentResolver
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutBindings

/** 全局快捷键绑定，由首页持久层状态同步提供，预览与浏览页通过此 CompositionLocal 即时生效。 */
val LocalAppShortcuts = compositionLocalOf { ShortcutBindings.Default }

/** 全局动效开关：系统关闭动画（或测试强制）时为 false，所有时长应归零。 */
val LocalTvMotionEnabled = staticCompositionLocalOf { true }

/**
 * 弹窗/菜单背景真模糊协调器：
 * API 31+ 上为 Activity 根内容施加原生 RenderEffect 高斯模糊与轻微景深缩放；
 * 当页面内包含视频 SurfaceView 等硬件独立图层时可通过 [suspendBlur] 临时抑制以防合成闪黑。
 */
@Stable
class TvModalBlurController {
    private var overlayCount by mutableIntStateOf(0)
    var suspendBlur by mutableStateOf(false)

    val isBlurActive: Boolean
        get() = overlayCount > 0 && !suspendBlur && supportsNativeBackdropBlur()

    fun enter() {
        overlayCount += 1
    }

    fun exit() {
        overlayCount = (overlayCount - 1).coerceAtLeast(0)
    }
}

val LocalTvModalBlurController = staticCompositionLocalOf<TvModalBlurController?> { null }

/** 是否支持 API 31+ 原生 RenderEffect 模糊。 */
fun supportsNativeBackdropBlur(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

private val TvColorScheme = darkColorScheme(
    primary = TvColors.Accent,
    onPrimary = TvColors.OnFocus,
    secondary = TvColors.Accent,
    background = TvColors.Background,
    onBackground = TvColors.TextPrimary,
    surface = TvColors.Surface,
    onSurface = TvColors.TextPrimary,
    surfaceVariant = TvColors.Panel,
    onSurfaceVariant = TvColors.TextSecondary,
    error = TvColors.Error,
    onError = TvColors.OnError,
    outline = TvColors.Outline,
    outlineVariant = TvColors.OutlineVariant,
)

private val TvTextSelectionColors = TextSelectionColors(
    handleColor = TvColors.Accent,
    backgroundColor = TvColors.Accent.copy(alpha = 0.35f),
)

/**
 * 读取系统 `ANIMATOR_DURATION_SCALE`，为 0 时视为全局关闭动画，并用
 * [ContentObserver] 跟随系统设置实时变化。开发者选项切换后无需重启页面。
 */
@Composable
fun rememberTvMotionEnabled(): Boolean {
    val resolver = LocalContext.current.contentResolver
    var enabled by remember(resolver) {
        mutableStateOf(resolver.animatorDurationScaleEnabled())
    }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                enabled = resolver.animatorDurationScaleEnabled()
            }
        }
        resolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
            false,
            observer,
        )
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return enabled
}

private fun ContentResolver.animatorDurationScaleEnabled(): Boolean =
    runCatching {
        Settings.Global.getFloat(this, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }.getOrDefault(1f) > 0f

@Composable
fun TvTheme(content: @Composable () -> Unit) {
    val motionEnabled = rememberTvMotionEnabled()
    val blurController = remember { TvModalBlurController() }
    val blurRadius by animateDpAsState(
        targetValue = if (blurController.isBlurActive) 18.dp else 0.dp,
        animationSpec = TvMotion.panelSpring(motionEnabled),
        label = "tv-backdrop-blur",
    )
    val depthScale by animateFloatAsState(
        targetValue = if (blurController.isBlurActive) 0.985f else 1f,
        animationSpec = TvMotion.panelSpring(motionEnabled),
        label = "tv-backdrop-depth-scale",
    )
    val blurModifier = if (supportsNativeBackdropBlur() && blurRadius > 0.5.dp) {
        Modifier
            .graphicsLayer {
                scaleX = depthScale
                scaleY = depthScale
            }
            .blur(blurRadius, BlurredEdgeTreatment.Rectangle)
    } else {
        Modifier
    }

    CompositionLocalProvider(
        LocalTvMotionEnabled provides motionEnabled,
        LocalTvModalBlurController provides blurController,
    ) {
        MaterialTheme(colorScheme = TvColorScheme) {
            CompositionLocalProvider(LocalTextSelectionColors provides TvTextSelectionColors) {
                ProvideTextStyle(TvType.base) {
                    Box(Modifier.fillMaxSize().then(blurModifier)) {
                        content()
                    }
                }
            }
        }
    }
}
