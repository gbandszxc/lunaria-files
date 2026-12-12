package com.github.gbandszxc.lunariafiles.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutAction
import com.github.gbandszxc.lunariafiles.ui.theme.LocalAppShortcuts
import com.github.gbandszxc.lunariafiles.ui.theme.LocalTvMotionEnabled
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvFocusStyle
import com.github.gbandszxc.lunariafiles.ui.theme.TvMotion
import com.github.gbandszxc.lunariafiles.ui.theme.TvPillShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvSizes
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass
import com.github.gbandszxc.lunariafiles.ui.theme.tvLuminousFocus

/** 动作按钮的视觉语气。 */
enum class TvActionTone { Neutral, Primary, Destructive, Ghost }

/** 标签显示策略：仅聚焦时展开，或始终显示。 */
enum class TvLabelMode { OnFocus, Always, Never }

/** 分段液态胶囊选项描述。 */
@Immutable
data class TvSegmentedOption(
    val label: String,
    val icon: ImageVector? = null,
    val selected: Boolean,
    val onClick: () -> Unit,
    val modifier: Modifier = Modifier,
    val contentDescription: String? = null,
)

/**
 * 分段液态玻璃胶囊（用于顶部来源切换 `[本机 | 网络]` 等互斥选项）。
 *
 * 外层仅有一层 [TvPillShape] 液态玻璃壳，内部子项不各自绘制边框与底部短杠；
 * 选中态与聚焦态通过底部共享滑块在选项之间做非线性弹簧滑动。
 */
@Composable
fun TvSegmentedPill(
    options: List<TvSegmentedOption>,
    modifier: Modifier = Modifier,
    itemHeight: Dp = 34.dp,
) {
    if (options.isEmpty()) return
    val motionEnabled = LocalTvMotionEnabled.current
    val density = LocalDensity.current
    val itemLayouts = remember(options.size) { mutableStateMapOf<Int, Pair<Int, Int>>() }
    var focusedIndex by remember(options.size) { mutableIntStateOf(-1) }
    val selectedIndex = options.indexOfFirst { it.selected }.coerceAtLeast(0)
    val activeIndex = if (focusedIndex in options.indices) focusedIndex else selectedIndex

    val targetLayout = itemLayouts[activeIndex]
    val hasLayout = targetLayout != null
    val targetX = with(density) { (targetLayout?.first ?: 0).toDp() }
    val targetWidth = with(density) { (targetLayout?.second ?: 0).toDp() }

    val sliderX by animateDpAsState(
        targetValue = targetX,
        animationSpec = TvMotion.slideSpring(motionEnabled),
        label = "segmented-slider-x",
    )
    val sliderWidth by animateDpAsState(
        targetValue = targetWidth,
        animationSpec = TvMotion.slideSpring(motionEnabled),
        label = "segmented-slider-width",
    )
    val focusProgress by animateFloatAsState(
        targetValue = if (focusedIndex in options.indices) 1f else 0f,
        animationSpec = TvMotion.focusSpring(motionEnabled),
        label = "segmented-focus-progress",
    )

    Box(
        modifier = modifier
            .tvLiquidGlass(TvPillShape, tint = TvColors.GlassPill, elevationShadow = true)
            .padding(3.dp),
    ) {
        if (hasLayout && sliderWidth > 0.dp) {
            // 静止选中态滑块与冰白聚焦态滑块合一：无内圈套外圈，严格同心圆角。
            val focusAlpha = focusProgress.coerceIn(0f, 1f)
            val selectedAlpha = 1f - focusAlpha
            Box(
                Modifier
                    .offset(x = sliderX)
                    .width(sliderWidth)
                    .height(itemHeight)
                    .clip(TvPillShape)
                    .then(
                        if (selectedAlpha > 0.01f) {
                            Modifier
                                .background(TvColors.GlassSelected.copy(alpha = TvColors.GlassSelected.alpha * selectedAlpha))
                                .border(0.75.dp, TvColors.GlassSelectedRim.copy(alpha = TvColors.GlassSelectedRim.alpha * selectedAlpha), TvPillShape)
                        } else {
                            Modifier
                        },
                    )
                    .then(
                        if (focusAlpha > 0.01f) {
                            Modifier.background(
                                brush = Brush.verticalGradient(
                                    0f to TvColors.Focus.copy(alpha = focusAlpha),
                                    1f to TvColors.FocusBottom.copy(alpha = focusAlpha),
                                ),
                            )
                        } else {
                            Modifier
                        },
                    ),
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            options.forEachIndexed { index, option ->
                val isFocused = focusedIndex == index
                val contentColor by animateColorAsState(
                    targetValue = when {
                        isFocused -> TvColors.OnFocus
                        option.selected -> TvColors.TextPrimary
                        else -> TvColors.TextSecondary
                    },
                    animationSpec = TvMotion.colorSpec(motionEnabled),
                    label = "segmented-item-content-$index",
                )
                val interactionSource = remember { MutableInteractionSource() }
                val touchPressed by interactionSource.collectIsPressedAsState()
                var keyPressed by remember { mutableStateOf(false) }
                val pressScale by animateFloatAsState(
                    targetValue = if (touchPressed || keyPressed) 0.96f else 1f,
                    animationSpec = TvMotion.pressSpring(motionEnabled),
                    label = "segmented-item-press-$index",
                )

                Row(
                    modifier = Modifier
                        .onPlaced { coords ->
                            itemLayouts[index] = coords.positionInParent().x.toInt() to coords.size.width
                        }
                        .height(itemHeight)
                        .graphicsLayer {
                            scaleX = pressScale
                            scaleY = pressScale
                        }
                        .clip(TvPillShape)
                        .then(option.modifier)
                        .onFocusChanged { state ->
                            if (state.isFocused) {
                                focusedIndex = index
                            } else if (focusedIndex == index) {
                                focusedIndex = -1
                            }
                        }
                        .focusable()
                        .tvClickable(
                            role = Role.Tab,
                            onClick = option.onClick,
                            interactionSource = interactionSource,
                            onKeyPressChange = { keyPressed = it },
                        )
                        .semantics(mergeDescendants = true) {
                            this.contentDescription = option.contentDescription ?: option.label
                            this.text = AnnotatedString(option.label)
                            selected = option.selected
                        }
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    option.icon?.let { icon ->
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = contentColor,
                            modifier = Modifier.size(TvSizes.icon),
                        )
                    }
                    Text(
                        text = option.label,
                        modifier = Modifier.clearAndSetSemantics {},
                        color = contentColor,
                        style = TvType.label,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

/**
 * TV 光学液态玻璃动作按钮。
 *
 * - 未聚焦且 `labelMode == OnFocus` 时呈现圆形/紧凑玻璃按钮；
 * - 聚焦时平滑过渡为冰白光学胶囊（[TvFocusStyle.LuminousPill]）或珊瑚红危险胶囊（[TvFocusStyle.DangerPill]），
 *   `OnFocus` 模式同时按非线性弹簧展开文字标签；
 * - 按下时提供微缩回弹触感，禁用时保持可聚焦但降低透明度且确认无效。
 */
@Composable
fun TvActionButton(
    icon: ImageVector?,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tone: TvActionTone = TvActionTone.Neutral,
    labelMode: TvLabelMode = TvLabelMode.OnFocus,
    compact: Boolean = false,
    selected: Boolean = false,
    elevated: Boolean = false,
    shape: Shape = TvPillShape,
    contentDescription: String? = null,
    onLongClick: (() -> Unit)? = null,
) {
    TvActionButtonImpl(
        icon = icon,
        label = label,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        tone = tone,
        labelMode = labelMode,
        compact = compact,
        selected = selected,
        elevated = elevated,
        shape = shape,
        contentDescription = contentDescription,
        contentAlignment = Alignment.Center,
        labelStyle = TvType.label,
        onLongClick = onLongClick,
    )
}

@Composable
private fun TvActionButtonImpl(
    icon: ImageVector?,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    tone: TvActionTone,
    labelMode: TvLabelMode,
    compact: Boolean,
    selected: Boolean,
    elevated: Boolean,
    shape: Shape,
    contentDescription: String?,
    contentAlignment: Alignment,
    labelStyle: TextStyle,
    onLongClick: (() -> Unit)?,
) {
    val motionEnabled = LocalTvMotionEnabled.current
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val touchPressed by interactionSource.collectIsPressedAsState()
    var keyPressed by remember { mutableStateOf(false) }
    val pressed = enabled && (touchPressed || keyPressed)

    val height = if (compact) TvSizes.actionCompact else TvSizes.action
    val idleTint = when {
        selected -> TvColors.GlassSelected
        tone == TvActionTone.Primary -> TvColors.AccentSoft
        tone == TvActionTone.Destructive -> TvColors.GlassRed
        tone == TvActionTone.Ghost -> Color.Transparent
        elevated -> TvColors.GlassOverlay
        else -> TvColors.GlassPill
    }
    val idleContent = when {
        selected || tone == TvActionTone.Primary -> TvColors.Accent
        tone == TvActionTone.Destructive -> TvColors.Error
        tone == TvActionTone.Ghost -> TvColors.TextSecondary
        else -> TvColors.TextPrimary
    }
    val idleRimColor = when {
        selected -> TvColors.GlassSelectedRim
        tone == TvActionTone.Primary -> TvColors.Accent.copy(alpha = 0.35f)
        tone == TvActionTone.Destructive -> TvColors.GlassRedRim
        tone == TvActionTone.Ghost -> Color.Transparent
        else -> null
    }
    val idleRimWidth = if (tone == TvActionTone.Ghost && !selected) 0.dp else 0.75.dp
    val focusStyle = if (tone == TvActionTone.Destructive) TvFocusStyle.DangerPill else TvFocusStyle.LuminousPill
    val focusContent = if (tone == TvActionTone.Destructive) TvColors.OnError else TvColors.OnFocus

    val contentColor by animateColorAsState(
        targetValue = if (focused) focusContent else idleContent,
        animationSpec = TvMotion.colorSpec(motionEnabled),
        label = "tv-action-content",
    )

    val contentAlpha = if (enabled) 1f else 0.45f
    val labelExpanded = labelMode == TvLabelMode.Always || (labelMode == TvLabelMode.OnFocus && focused)
    val measuredLabelWidth = remember(textMeasurer, label, labelStyle, density) {
        val layout = textMeasurer.measure(
            text = AnnotatedString(label),
            style = labelStyle,
            maxLines = 1,
            softWrap = false,
        )
        with(density) { layout.size.width.toDp() }
    }
    val labelGap = if (icon == null) 0.dp else 8.dp
    val rawLabelWidth by animateDpAsState(
        targetValue = if (labelExpanded) measuredLabelWidth + labelGap else 0.dp,
        animationSpec = when {
            !motionEnabled -> tween(durationMillis = 0)
            labelExpanded -> TvMotion.expand()
            else -> TvMotion.collapse()
        },
        label = "tv-action-label-width",
    )
    val labelWidth = rawLabelWidth.coerceAtLeast(0.dp)
    val labelAlpha by animateFloatAsState(
        targetValue = if (labelExpanded) 1f else 0f,
        animationSpec = when {
            !motionEnabled -> tween(durationMillis = 0)
            labelExpanded -> TvMotion.expand()
            else -> TvMotion.collapse()
        },
        label = "tv-action-label-alpha",
    )
    // 仅显示图标时精确居中成为正圆；展开后提供更舒展的水平内边距。
    val horizontalPad = when {
        icon == null -> 16.dp
        labelExpanded -> 14.dp
        compact -> 7.dp
        else -> 11.dp
    }

    Box(
        modifier = modifier
            .height(height)
            .defaultMinSize(minWidth = height)
            .tvLuminousFocus(
                shape = shape,
                focused = focused,
                pressed = pressed,
                style = focusStyle,
                idleTint = idleTint,
                idleRimColor = idleRimColor,
                idleRimWidth = idleRimWidth,
                scaleOnFocus = 1.03f,
                elevationShadow = elevated,
            )
            .clip(shape)
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .tvClickable(
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick,
                menuOpensLongClick = false,
                interactionSource = interactionSource,
                onKeyPressChange = { keyPressed = it },
            )
            .semantics(mergeDescendants = true) {
                this.contentDescription = contentDescription ?: label
                this.text = AnnotatedString(label)
            },
        contentAlignment = contentAlignment,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = horizontalPad),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            icon?.let {
                Icon(
                    imageVector = it,
                    contentDescription = null,
                    tint = contentColor.copy(alpha = contentColor.alpha * contentAlpha),
                    modifier = Modifier.size(TvSizes.icon),
                )
            }
            Text(
                text = label,
                modifier = Modifier
                    .width(labelWidth)
                    .then(if (icon == null) Modifier else Modifier.padding(start = 8.dp))
                    .clipToBounds()
                    .graphicsLayer { alpha = labelAlpha }
                    .clearAndSetSemantics {},
                color = contentColor.copy(alpha = contentColor.alpha * contentAlpha),
                style = labelStyle,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
            )
        }
    }
}

fun Modifier.tvTabClick(
    selected: Boolean,
    onClick: () -> Unit,
): Modifier = onTvOk(onClick)
    .selectable(selected = selected, role = Role.Tab, onClick = onClick)

/**
 * 无 ripple 的 TV 点击容器：方向键确认走 preview 拦截，触屏走 clickable。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.tvClickable(
    enabled: Boolean = true,
    role: Role? = Role.Button,
    onClick: () -> Unit,
    onTouchClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    menuOpensLongClick: Boolean = true,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    onKeyPressChange: ((Boolean) -> Unit)? = null,
): Modifier {
    val currentOnClick = rememberUpdatedState(onClick)
    val currentOnLongClick = rememberUpdatedState(onLongClick)
    val currentOnTouchClick = rememberUpdatedState(onTouchClick ?: onClick)
    val currentOnKeyPressChange = rememberUpdatedState(onKeyPressChange)
    val longPressTimeoutMillis = LocalViewConfiguration.current.longPressTimeoutMillis
    val shortcuts = LocalAppShortcuts.current

    return this
        .then(
            if (enabled) {
                Modifier.onPreviewKeyEvent { event ->
                    val isOk = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter
                    val onLongPress = currentOnLongClick.value
                    when {
                        menuOpensLongClick && onLongPress != null &&
                            shortcuts.matches(ShortcutAction.BrowserMenu, event.nativeKeyEvent.keyCode) -> {
                            if (event.type == KeyEventType.KeyUp && !event.nativeKeyEvent.isCanceled) onLongPress()
                            true
                        }
                        isOk && event.type == KeyEventType.KeyDown -> {
                            currentOnKeyPressChange.value?.invoke(true)
                            // 消费按下事件，避免 Compose 把焦点移到内部点击节点。
                            true
                        }
                        isOk && event.type == KeyEventType.KeyUp -> {
                            currentOnKeyPressChange.value?.invoke(false)
                            val key = event.nativeKeyEvent
                            if (!key.isCanceled) {
                                // 抬起时再打开弹窗，避免同一次确认落到弹窗首项上。
                                if (onLongPress != null && key.eventTime - key.downTime >= longPressTimeoutMillis) {
                                    onLongPress()
                                } else {
                                    currentOnClick.value()
                                }
                            }
                            true
                        }
                        else -> false
                    }
                }
            } else {
                Modifier
            },
        )
        .combinedClickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            role = role,
            onClick = { currentOnTouchClick.value() },
            onLongClick = onLongClick?.let { { currentOnLongClick.value?.invoke() } },
        )
}

internal fun Modifier.onTvMenuKey(onMenu: () -> Unit): Modifier =
    onShortcutKey(android.view.KeyEvent.KEYCODE_MENU, onMenu)

internal fun Modifier.onShortcutKey(
    keyCode: Int?,
    onTrigger: () -> Unit,
): Modifier = onKeyEvent { event ->
    if (keyCode == null || event.nativeKeyEvent.keyCode != keyCode) return@onKeyEvent false
    if (event.type == KeyEventType.KeyUp && !event.nativeKeyEvent.isCanceled) onTrigger()
    true
}

private fun Modifier.onTvOk(onClick: () -> Unit): Modifier = onPreviewKeyEvent { event ->
    val isOk = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter
    if (event.type == KeyEventType.KeyUp && isOk) {
        onClick()
        true
    } else {
        false
    }
}
