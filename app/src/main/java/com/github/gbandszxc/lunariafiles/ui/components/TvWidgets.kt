package com.github.gbandszxc.lunariafiles.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.gbandszxc.lunariafiles.ui.theme.LocalTvMotionEnabled
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvControlShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvFocusStyle
import com.github.gbandszxc.lunariafiles.ui.theme.TvInputShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvMotion
import com.github.gbandszxc.lunariafiles.ui.theme.TvPillShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvRadius
import com.github.gbandszxc.lunariafiles.ui.theme.TvSizes
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass
import com.github.gbandszxc.lunariafiles.ui.theme.tvLuminousFocus
import kotlinx.coroutines.delay

private val TvMetaIconSize = 16.dp
private val TvHintVerticalPadding = 8.dp
private val TvMenuItemHeight = 42.dp

private val ToggleTrackWidth = 44.dp
private val ToggleTrackHeight = 26.dp
private val ToggleThumbSize = 18.dp
private val ToggleEdgePadding = 4.dp

private val SpinnerStroke = 3.dp
private const val TvSkeletonMs = 1100

/**
 * 光学自绘开关：胶囊轨道 + 弹簧滑动圆点，聚焦时轨道外缘亮起冰白高光环。
 */
@Composable
fun TvToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val focusRequester = remember { FocusRequester() }

    Row(
        modifier = modifier
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .onFocusChanged { focused = it.isFocused }
            .focusRequester(focusRequester)
            .focusProperties { canFocus = enabled }
            .toggleable(
                value = checked,
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Checkbox,
                onValueChange = onCheckedChange,
            )
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    focusRequester.requestFocus()
                }
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
    ) {
        TvToggleTrack(checked, focused = focused)
        Text(
            text = label,
            color = if (focused) TvColors.FocusRing else TvColors.TextPrimary,
            style = TvType.label,
            maxLines = 1,
        )
    }
}

@Composable
internal fun TvToggleTrack(
    checked: Boolean,
    modifier: Modifier = Modifier,
    focused: Boolean = false,
    onLightSurface: Boolean = false,
) {
    val motionEnabled = LocalTvMotionEnabled.current
    val thumbColor by animateColorAsState(
        targetValue = when {
            checked -> Color.White
            onLightSurface -> TvColors.OnFocusMuted
            else -> TvColors.TextSecondary
        },
        animationSpec = TvMotion.colorSpec(motionEnabled),
        label = "tv-toggle-thumb",
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) ToggleTrackWidth - ToggleThumbSize - ToggleEdgePadding else ToggleEdgePadding,
        animationSpec = TvMotion.slideSpring(motionEnabled),
        label = "tv-toggle-thumb-offset",
    )
    val trackTint by animateColorAsState(
        targetValue = when {
            onLightSurface && checked -> TvColors.OnFocusMuted
            onLightSurface -> Color.Transparent
            checked -> TvColors.Accent
            else -> TvColors.GlassPill
        },
        animationSpec = TvMotion.colorSpec(motionEnabled),
        label = "tv-toggle-track",
    )
    Box(
        modifier = modifier
            .width(ToggleTrackWidth)
            .height(ToggleTrackHeight)
            .tvLuminousFocus(
                shape = TvPillShape,
                focused = focused,
                style = TvFocusStyle.OpticalFrame,
                idleTint = trackTint,
                idleRimColor = if (onLightSurface) TvColors.OnFocusMuted else TvColors.OutlineVariant,
                idleRimWidth = if (checked) 0.dp else 0.75.dp,
                scaleOnFocus = 1.05f,
            ),
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .offset(x = thumbOffset)
                .size(ToggleThumbSize)
                .background(thumbColor, TvPillShape),
        )
    }
}

/** 遥控器移焦只选中输入框，确认后才建立输入法会话。触屏点击由文本控件处理。 */
@Stable
internal class TvTextEditor(initial: String) {
    val field = TextFieldState(initial)
    var focused by mutableStateOf(false)
        private set
    var keyboardRequested by mutableStateOf(false)
        private set

    fun onFocusChanged(focused: Boolean) {
        this.focused = focused
        if (!focused) keyboardRequested = false
    }

    fun requestKeyboard(keyboard: SoftwareKeyboardController?) {
        // 未创建会话前直接 show() 无效。首次由 KeyboardOptions 启动，之后可再次唤起。
        if (keyboardRequested) keyboard?.show() else keyboardRequested = true
    }

    fun handleConfirm(event: KeyEvent, keyboard: SoftwareKeyboardController?): Boolean {
        if (event.key != Key.DirectionCenter && event.key != Key.Enter && event.key != Key.NumPadEnter) return false
        if (event.type == KeyEventType.KeyUp && !event.nativeKeyEvent.isCanceled) requestKeyboard(keyboard)
        return true
    }
}

@Composable
internal fun rememberTvTextEditor(value: String, onValueChange: (String) -> Unit): TvTextEditor {
    // 未提交的表单可能包含密码，不能写入 savedInstanceState。
    val editor = remember { TvTextEditor(value) }
    val externalValue by rememberUpdatedState(value)
    val change by rememberUpdatedState(onValueChange)
    LaunchedEffect(value) {
        // 连续按键时上层回传值可能落后一帧，编辑中的正文和光标由输入框持有。
        if (!editor.focused && editor.field.text.toString() != value) {
            editor.field.setTextAndPlaceCursorAtEnd(value)
        }
    }
    LaunchedEffect(editor) {
        snapshotFlow { editor.field.text.toString() }.collect { text ->
            if (text != externalValue) change(text)
        }
    }
    return editor
}

/** 光学玻璃输入框，聚焦态亮起柔和冰白高光棱线。 */
@Composable
fun TvTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    containerModifier: Modifier = Modifier,
    placeholder: String = "",
    enabled: Boolean = true,
    maxLength: Int = Int.MAX_VALUE,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Next,
    inlineLabel: Boolean = false,
) {
    val editor = rememberTvTextEditor(value, onValueChange)
    val field = editor.field
    val keyboard = LocalSoftwareKeyboardController.current
    val motionEnabled = LocalTvMotionEnabled.current
    val focused = editor.focused
    val tint by animateColorAsState(
        targetValue = if (focused) TvColors.Surface else TvColors.GlassSunken,
        animationSpec = TvMotion.colorSpec(motionEnabled),
        label = "tv-field-tint",
    )

    Column(containerModifier.graphicsLayer { alpha = if (enabled) 1f else 0.45f }) {
        if (!inlineLabel && label.isNotBlank()) {
            Text(
                text = label,
                color = TvColors.TextSecondary,
                style = TvType.caption,
                maxLines = 1,
            )
            Spacer(Modifier.height(TvSpacing.xs))
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (inlineLabel) 46.dp else 44.dp)
                .tvLuminousFocus(
                    shape = TvInputShape,
                    focused = focused,
                    style = TvFocusStyle.OpticalFrame,
                    idleTint = tint,
                    idleRimColor = TvColors.OutlineVariant,
                    idleRimWidth = 0.75.dp,
                    scaleOnFocus = 1f,
                    focusFrameWidth = 1.75.dp,
                )
                .clip(TvInputShape),
            contentAlignment = Alignment.CenterStart,
        ) {
            val input = modifier
                .fillMaxWidth()
                .onFocusChanged { editor.onFocusChanged(it.isFocused) }
                .onPreviewKeyEvent { editor.handleConfirm(it, keyboard) }
            val style = TvType.body.copy(color = TvColors.TextPrimary)
            val cursor = SolidColor(TvColors.Accent)
            val options = KeyboardOptions(
                keyboardType = keyboardType,
                imeAction = imeAction,
                autoCorrectEnabled = if (keyboardType == KeyboardType.Password) false else null,
                showKeyboardOnFocus = editor.keyboardRequested,
            )
            val decoration = TextFieldDecorator { innerTextField ->
                if (inlineLabel) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = TvSpacing.md, vertical = 4.dp),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = label,
                            color = if (focused) TvColors.Accent else TvColors.TextMuted,
                            fontSize = 12.sp,
                            maxLines = 1,
                        )
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (value.isEmpty() && placeholder.isNotEmpty()) {
                                Text(
                                    text = placeholder,
                                    color = TvColors.TextMuted,
                                    style = TvType.body,
                                    maxLines = 1,
                                )
                            }
                            innerTextField()
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = TvSpacing.md),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (value.isEmpty() && placeholder.isNotEmpty()) {
                            Text(
                                text = placeholder,
                                color = TvColors.TextMuted,
                                style = TvType.body,
                                maxLines = 1,
                            )
                        }
                        innerTextField()
                    }
                }
            }
            if (keyboardType == KeyboardType.Password) {
                BasicSecureTextField(
                    state = field,
                    modifier = input,
                    enabled = enabled,
                    textStyle = style,
                    cursorBrush = cursor,
                    keyboardOptions = options,
                    textObfuscationMode = TextObfuscationMode.Hidden,
                    decorator = decoration,
                )
            } else {
                BasicTextField(
                    state = field,
                    modifier = input,
                    enabled = enabled,
                    textStyle = style,
                    cursorBrush = cursor,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    keyboardOptions = options,
                    inputTransformation = if (maxLength == Int.MAX_VALUE) null else InputTransformation {
                        if (length > maxLength) replace(maxLength, length, "")
                    },
                    decorator = decoration,
                )
            }
        }
    }
}

/** 轻量胶囊标签 chip，无厚白框。 */
@Composable
fun TvChip(
    text: String,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
) {
    Box(
        modifier = modifier
            .tvLiquidGlass(
                shape = TvPillShape,
                tint = if (accent) TvColors.AccentSoft else TvColors.GlassItem,
                drawRim = accent,
                rimWidth = 0.75.dp,
                rimColor = if (accent) TvColors.Accent.copy(alpha = 0.30f) else null,
            )
            .padding(horizontal = 8.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (accent) TvColors.Accent else TvColors.TextSecondary,
            style = TvType.caption,
            maxLines = 1,
        )
    }
}

/** 自绘旋转弧线加载指示；系统关闭动画时静止。 */
@Composable
fun TvSpinner(
    modifier: Modifier = Modifier,
    size: Dp = 28.dp,
) {
    val motionEnabled = LocalTvMotionEnabled.current
    val angle = if (motionEnabled) {
        val transition = rememberInfiniteTransition(label = "tv-spinner")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "tv-spinner-angle",
        )
    } else {
        null
    }
    Box(modifier.size(size).drawWithCache {
        val strokeWidth = SpinnerStroke.toPx()
        val diameter = minOf(this.size.width, this.size.height) - strokeWidth
        if (diameter <= 0f) return@drawWithCache onDrawBehind {}
        val topLeft = Offset(strokeWidth / 2f, strokeWidth / 2f)
        val arcSize = Size(diameter, diameter)
        val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Round)
        onDrawBehind {
            drawArc(
                color = TvColors.Accent,
                startAngle = angle?.value ?: 0f,
                sweepAngle = 270f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = stroke,
            )
        }
    })
}

/** 自绘进度条。 */
@Composable
fun TvProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    focused: Boolean = false,
    fill: Brush? = null,
) {
    val glassTrack = remember { Modifier.tvLiquidGlass(TvPillShape, TvColors.GlassPill, drawRim = false) }
    val brush = fill ?: remember(focused) { SolidColor(if (focused) TvColors.FocusRing else TvColors.Accent) }
    Canvas(modifier.fillMaxWidth().height(8.dp).then(glassTrack)) {
        val fraction = progress.coerceIn(0f, 1f)
        val cornerRadius = CornerRadius(size.height / 2f)
        if (fraction > 0f) {
            drawRoundRect(
                brush = brush,
                size = Size(size.width * fraction, size.height),
                cornerRadius = cornerRadius,
            )
        }
    }
}

/** 圆角骨架块 + 横向微光；系统关闭动画时退化为静态块。 */
@Composable
fun TvSkeleton(modifier: Modifier = Modifier) {
    val motionEnabled = LocalTvMotionEnabled.current
    val phase = if (motionEnabled) {
        val transition = rememberInfiniteTransition(label = "tv-skeleton")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = TvSkeletonMs, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "tv-skeleton-phase",
        )
    } else {
        null
    }
    Box(modifier.drawWithCache {
        val cornerRadius = CornerRadius(TvRadius.xs.toPx())
        val shimmer = if (phase != null && size.width > 0f) {
            Brush.linearGradient(
                colors = listOf(TvColors.Surface, TvColors.SurfaceRaised, TvColors.Surface),
                start = Offset.Zero,
                end = Offset(size.width, size.height),
            )
        } else {
            null
        }
        onDrawBehind {
            if (shimmer == null || phase == null) {
                drawRoundRect(color = TvColors.SurfaceRaised, cornerRadius = cornerRadius)
            } else {
                val sweepStart = (phase.value * 2f - 1f) * size.width
                translate(left = sweepStart) {
                    drawRoundRect(
                        brush = shimmer,
                        topLeft = Offset(-sweepStart, 0f),
                        size = size,
                        cornerRadius = cornerRadius,
                    )
                }
            }
        }
    })
}

/** 图标 + 元信息文本行，间距 8dp。 */
@Composable
fun TvMetaRow(
    icon: ImageVector,
    text: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = TvColors.TextSecondary,
            modifier = Modifier.size(TvMetaIconSize),
        )
        Text(
            text = text,
            color = TvColors.TextSecondary,
            style = TvType.meta,
            maxLines = 1,
        )
    }
}

@Stable
class TvHintState internal constructor() {
    var message: String? by mutableStateOf(null)
        private set

    internal var revision by mutableIntStateOf(0)
        private set

    fun show(message: String) {
        this.message = message
        revision += 1
    }

    internal fun clear() {
        message = null
    }
}

@Composable
fun rememberTvHintState(): TvHintState = remember { TvHintState() }

/**
 * 底部居中悬浮提示药丸。
 */
@Composable
fun TvHintHost(
    state: TvHintState,
    modifier: Modifier = Modifier,
) {
    val motionEnabled = LocalTvMotionEnabled.current
    val density = LocalDensity.current
    var lastMessage by remember { mutableStateOf<String?>(null) }
    val message = state.message

    LaunchedEffect(message, state.revision) {
        if (message != null) {
            lastMessage = message
            delay(2200)
            state.clear()
        }
    }

    val slidePx = with(density) { 14.dp.roundToPx() }

    Box(modifier = modifier, contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(
            visible = message != null,
            enter = fadeIn(animationSpec = TvMotion.panelSpring(motionEnabled)) +
                slideInVertically(
                    animationSpec = TvMotion.panelSpring(motionEnabled),
                    initialOffsetY = { slidePx },
                ),
            exit = fadeOut(animationSpec = TvMotion.colorSpec(motionEnabled)) +
                slideOutVertically(
                    animationSpec = TvMotion.colorSpec(motionEnabled),
                    targetOffsetY = { slidePx },
                ),
        ) {
            Box(
                modifier = Modifier
                    .tvLiquidGlass(TvPillShape, TvColors.GlassOverlay, elevationShadow = true)
                    .padding(horizontal = TvSpacing.xl, vertical = TvHintVerticalPadding),
            ) {
                Text(
                    text = message ?: lastMessage.orEmpty(),
                    color = TvColors.TextPrimary,
                    style = TvType.body,
                )
            }
        }
    }
}

/**
 * 弹窗 / 菜单内的光学菜单项：42dp 高，静止无框，聚焦冰白光学胶囊 + 深墨文字。
 */
@Composable
fun TvMenuItem(
    icon: ImageVector?,
    label: String,
    selected: Boolean = false,
    trailing: String? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    labelOverflow: TextOverflow = TextOverflow.Clip,
) {
    val motionEnabled = LocalTvMotionEnabled.current
    var focused by remember { mutableStateOf(false) }
    val contentColor by animateColorAsState(
        targetValue = when {
            focused -> TvColors.OnFocus
            selected -> TvColors.Accent
            else -> TvColors.TextPrimary
        },
        animationSpec = TvMotion.colorSpec(motionEnabled),
        label = "tv-menu-item-content",
    )

    Row(
        modifier = modifier
            .height(TvMenuItemHeight)
            .tvLuminousFocus(
                shape = TvControlShape,
                focused = focused,
                style = TvFocusStyle.LuminousPill,
                idleTint = if (selected) TvColors.GlassSelected else Color.Transparent,
                scaleOnFocus = 1.015f,
            )
            .clip(TvControlShape)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .tvClickable(onClick = onClick)
            .semantics(mergeDescendants = true) {
                this.contentDescription = label
                this.text = AnnotatedString(label)
                if (selected) this.selected = true
            }
            .padding(horizontal = TvSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon == null) {
            Spacer(Modifier.size(TvSizes.icon))
        } else {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(TvSizes.icon),
            )
        }
        Spacer(Modifier.width(TvSpacing.md))
        Text(
            text = label,
            modifier = Modifier
                .weight(1f)
                .clearAndSetSemantics {},
            color = contentColor,
            style = TvType.label,
            maxLines = 1,
            overflow = labelOverflow,
        )
        if (!trailing.isNullOrEmpty()) {
            Spacer(Modifier.width(TvSpacing.sm))
            Text(
                text = trailing,
                modifier = Modifier.clearAndSetSemantics {},
                color = if (focused) TvColors.OnFocusMuted else TvColors.TextSecondary,
                style = TvType.meta,
                maxLines = 1,
            )
        }
    }
}
