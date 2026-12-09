package com.github.gbandszxc.lunariafiles.ui.components

import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.view.KeyEvent as AndroidKeyEvent
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.github.gbandszxc.lunariafiles.ui.theme.LocalTvModalBlurController
import com.github.gbandszxc.lunariafiles.ui.theme.LocalTvMotionEnabled
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvDialogShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvMotion
import com.github.gbandszxc.lunariafiles.ui.theme.TvSizes
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.supportsNativeBackdropBlur
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass

/** 菜单面板距屏幕顶部的距离，为 40dp 顶栏留出呼吸间距。 */
private val TvMenuTopPadding = 64.dp

/**
 * 统一 TV 光学玻璃弹窗：
 * - API 31+ 触发底层 Activity 实时高斯模糊，使用通透深色玻璃面板 + 暗幕；
 * - API 26~30 自动切换高不透明度磨砂面板与深暗幕，确保文字不透底；
 * - 非线性弹簧入场（`scale 0.94 → 1.0` + fade）。
 */
@Composable
fun TvDialog(
    visible: Boolean,
    onDismissRequest: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    width: Dp = 460.dp,
    dismissible: Boolean = true,
    titleTrailing: (@Composable () -> Unit)? = null,
    titleMaxLines: Int = Int.MAX_VALUE,
    onPreviewKeyEvent: ((KeyEvent) -> Boolean)? = null,
    content: @Composable ColumnScope.() -> Unit,
    actions: @Composable RowScope.() -> Unit,
) {
    if (!visible) return
    RegisterModalBlur()
    val density = LocalDensity.current
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            dismissOnBackPress = dismissible,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        CompositionLocalProvider(LocalDensity provides density) {
            TransparentDialogWindow()
            BackHandler(enabled = dismissible) { onDismissRequest() }
            DialogPanel(
                title = title,
                modifier = modifier,
                icon = icon,
                width = width,
                titleTrailing = titleTrailing,
                titleMaxLines = titleMaxLines,
                previewKeyHandler = onPreviewKeyEvent,
                content = content,
                actions = actions,
            )
        }
    }
}

/**
 * 统一 TV 悬浮玻璃菜单：右上角定位，搭配原生底层真模糊与弹簧入场。
 */
@Composable
fun TvMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 268.dp,
    slideFromStart: Boolean = false,
    toggleKeyCode: Int? = AndroidKeyEvent.KEYCODE_MENU,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!expanded) return
    RegisterModalBlur()
    val density = LocalDensity.current
    val blurController = LocalTvModalBlurController.current
    val useNativeBlur = supportsNativeBackdropBlur() && blurController?.suspendBlur != true
    val scrimColor = if (useNativeBlur) TvColors.Scrim else TvColors.ScrimFallback
    val panelTint = if (useNativeBlur) TvColors.GlassStrong else TvColors.GlassFallbackOpaque

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        CompositionLocalProvider(LocalDensity provides density) {
            TransparentDialogWindow()
            BackHandler { onDismissRequest() }
            val motionEnabled = LocalTvMotionEnabled.current
            var entered by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { entered = true }
            val scrimAlpha by animateFloatAsState(
                targetValue = if (entered) 1f else 0f,
                animationSpec = tween(
                    durationMillis = if (motionEnabled) TvMotion.scrimMs else 0,
                    easing = LinearEasing,
                ),
                label = "tv-menu-scrim",
            )
            val panelProgress by animateFloatAsState(
                targetValue = if (entered) 1f else 0f,
                animationSpec = TvMotion.panelSpring(motionEnabled),
                label = "tv-menu-panel",
            )
            Box(Modifier.fillMaxSize().onShortcutKey(toggleKeyCode, onDismissRequest)) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .drawBehind { drawRect(scrimColor, alpha = scrimAlpha) }
                        .pointerInput(Unit) {
                            detectTapGestures { onDismissRequest() }
                        },
                )
                Column(
                    modifier = Modifier
                        .align(if (slideFromStart) Alignment.CenterStart else Alignment.TopEnd)
                        .then(
                            if (slideFromStart) Modifier.fillMaxHeight()
                                .padding(horizontal = TvSpacing.xl, vertical = TvSpacing.md)
                            else Modifier.padding(top = TvMenuTopPadding, end = TvSpacing.xl),
                        )
                        .width(width)
                        .then(modifier)
                        .graphicsLayer {
                            alpha = panelProgress.coerceIn(0f, 1f)
                            if (slideFromStart) {
                                translationX = -(size.width + with(density) { TvSpacing.xl.toPx() }) * (1f - panelProgress)
                            } else {
                                scaleX = 0.94f + 0.06f * panelProgress
                                scaleY = 0.94f + 0.06f * panelProgress
                            }
                        }
                        .tvLiquidGlass(TvDialogShape, tint = panelTint, elevationShadow = true)
                        .clip(TvDialogShape)
                        .padding(TvSpacing.sm),
                ) {
                    content()
                }
            }
        }
    }
}

@Composable
private fun RegisterModalBlur() {
    val controller = LocalTvModalBlurController.current
    DisposableEffect(controller) {
        controller?.enter()
        onDispose { controller?.exit() }
    }
}

@Composable
private fun DialogPanel(
    title: String,
    modifier: Modifier,
    icon: ImageVector?,
    width: Dp,
    titleTrailing: (@Composable () -> Unit)?,
    titleMaxLines: Int,
    previewKeyHandler: ((KeyEvent) -> Boolean)?,
    content: @Composable ColumnScope.() -> Unit,
    actions: @Composable RowScope.() -> Unit,
) {
    val motionEnabled = LocalTvMotionEnabled.current
    val blurController = LocalTvModalBlurController.current
    val useNativeBlur = supportsNativeBackdropBlur() && blurController?.suspendBlur != true
    val scrimColor = if (useNativeBlur) TvColors.Scrim else TvColors.ScrimFallback
    val panelTint = if (useNativeBlur) TvColors.GlassStrong else TvColors.GlassFallbackOpaque

    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val scrimAlpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (motionEnabled) TvMotion.scrimMs else 0,
            easing = LinearEasing,
        ),
        label = "tv-dialog-scrim",
    )
    val panelProgress by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = TvMotion.panelSpring(motionEnabled),
        label = "tv-dialog-panel",
    )
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .then(
                if (previewKeyHandler != null) {
                    Modifier.onPreviewKeyEvent(previewKeyHandler)
                } else {
                    Modifier
                },
            ),
    ) {
        val panelMaxHeight = (maxHeight - TvSpacing.lg).coerceAtLeast(0.dp)
        Box(
            Modifier
                .matchParentSize()
                .drawBehind { drawRect(scrimColor, alpha = scrimAlpha) },
        )
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .width(width)
                .heightIn(max = panelMaxHeight)
                .then(modifier)
                .graphicsLayer {
                    alpha = panelProgress.coerceIn(0f, 1f)
                    scaleX = 0.94f + 0.06f * panelProgress
                    scaleY = 0.94f + 0.06f * panelProgress
                }
                .tvLiquidGlass(TvDialogShape, tint = panelTint, elevationShadow = true)
                .clip(TvDialogShape)
                .padding(18.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
            ) {
                if (icon != null) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = TvColors.Accent,
                        modifier = Modifier.size(TvSizes.iconLarge),
                    )
                }
                Text(
                    text = title,
                    modifier = if (titleTrailing == null) Modifier else Modifier.weight(1f),
                    color = TvColors.TextPrimary,
                    style = TvType.sectionTitle,
                    maxLines = titleMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
                titleTrailing?.invoke()
            }
            Spacer(Modifier.height(14.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
                content = content,
            )
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                actions()
            }
        }
    }
}

@Composable
private fun TransparentDialogWindow() {
    val view = LocalView.current
    LaunchedEffect(view) {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@LaunchedEffect
        window.setDimAmount(0f)
        window.setWindowAnimations(0)
        window.setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
        window.setLayout(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
        )
    }
}
