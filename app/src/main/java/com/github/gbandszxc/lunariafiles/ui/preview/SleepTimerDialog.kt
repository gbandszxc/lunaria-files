package com.github.gbandszxc.lunariafiles.ui.preview

import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.github.gbandszxc.lunariafiles.data.persistence.AudioPreferences
import com.github.gbandszxc.lunariafiles.data.persistence.AudioSleepAction
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvActionTone
import com.github.gbandszxc.lunariafiles.ui.components.TvDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvSegmentedOption
import com.github.gbandszxc.lunariafiles.ui.components.TvSegmentedPill
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvControlShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvFocusStyle
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvThumbShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass
import com.github.gbandszxc.lunariafiles.ui.theme.tvLuminousFocus

private val presetMinutes = listOf(15, 30, 60, 120)

internal fun sleepTimerMinutes(remainingMs: Long): Int =
    if (remainingMs > 0) ((remainingMs - 1) / 60_000L + 1).toInt() else 0

@Composable
internal fun SleepTimerDialog(
    remainingMs: Long,
    settings: AudioPreferences,
    onStart: (minutes: Int, custom: Boolean, action: AudioSleepAction) -> Unit,
    onCancelTimer: () -> Unit,
    onDismiss: () -> Unit,
) {
    val remaining = sleepTimerMinutes(remainingMs)
    val active = remaining > 0
    val initial = remember { remaining.takeIf { it > 0 } ?: settings.customMinutes }
    var action by remember { mutableStateOf(settings.sleepAction) }
    var hours by remember { mutableIntStateOf(initial / 60) }
    var minutes by remember { mutableIntStateOf(initial % 60) }
    var custom by remember { mutableStateOf(false) }
    var presetIndex by remember { mutableIntStateOf(0) }
    val presets = remember { List(presetMinutes.size + 1) { FocusRequester() } }
    val actions = remember { AudioSleepAction.entries.map { FocusRequester() } }
    val hourFocus = remember { FocusRequester() }
    val minuteFocus = remember { FocusRequester() }
    val start = remember { FocusRequester() }
    val stop = remember { FocusRequester() }
    val cancel = remember { FocusRequester() }
    val selectedAction = actions[action.ordinal]
    val duration = hours * 60 + minutes

    fun back() {
        if (custom) custom = false else onDismiss()
    }

    TvDialog(
        visible = true,
        onDismissRequest = ::back,
        title = "睡眠定时",
        icon = TvIcons.Sleep,
        width = 512.dp,
        titleTrailing = {
            Text(
                text = if (active) "剩余约 $remaining 分钟" else "未开启",
                color = if (active) TvColors.Accent else TvColors.TextSecondary,
                style = TvType.meta,
            )
        },
        content = {
            LaunchedEffect(custom) {
                (if (custom) hourFocus else presets[presetIndex]).requestFocus()
            }
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(TvSpacing.md),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
                ) {
                    Text("到点后", color = TvColors.TextSecondary, style = TvType.label)
                    TvSegmentedPill(
                        options = AudioSleepAction.entries.mapIndexed { index, option ->
                            TvSegmentedOption(
                                label = option.label,
                                selected = action == option,
                                onClick = { action = option },
                                modifier = Modifier.audioFocus(
                                    actions[index],
                                    left = actions.getOrNull(index - 1) ?: FocusRequester.Cancel,
                                    right = actions.getOrNull(index + 1) ?: FocusRequester.Cancel,
                                    down = if (custom) start else presets[presetIndex],
                                ),
                            )
                        },
                    )
                }
                if (custom) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(TvSpacing.lg, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TimerWheel(
                            "小时", hours, 24, Modifier.audioFocus(hourFocus, right = minuteFocus),
                            onPrevious = ::back,
                            onNext = { minuteFocus.requestFocus() },
                            onStep = { hours = (hours + it).mod(24) },
                        )
                        TimerWheel(
                            "分钟", minutes, 60, Modifier.audioFocus(minuteFocus, left = hourFocus, right = start),
                            onNext = { start.requestFocus() },
                            onStep = { minutes = (minutes + it).mod(60) },
                        )
                        TvActionButton(
                            icon = TvIcons.Check,
                            label = if (active) "更新定时" else "开启定时",
                            labelMode = TvLabelMode.Always,
                            tone = TvActionTone.Primary,
                            enabled = duration > 0,
                            onClick = { onStart(duration, true, action) },
                            modifier = Modifier.audioFocus(start, left = minuteFocus, up = selectedAction, down = cancel),
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm, Alignment.CenterHorizontally),
                    ) {
                        presets.forEachIndexed { index, requester ->
                            val preset = presetMinutes.getOrNull(index)
                            TvActionButton(
                                icon = null,
                                label = if (preset != null) "$preset 分钟" else "自定义",
                                labelMode = TvLabelMode.Always,
                                onClick = {
                                    presetIndex = index
                                    if (preset != null) onStart(preset, false, action) else custom = true
                                },
                                modifier = Modifier
                                    .onFocusChanged { if (it.isFocused) presetIndex = index }
                                    .audioFocus(
                                        requester,
                                        left = presets.getOrNull(index - 1) ?: FocusRequester.Cancel,
                                        right = presets.getOrNull(index + 1) ?: FocusRequester.Cancel,
                                        up = selectedAction,
                                        down = if (active) stop else cancel,
                                    ),
                            )
                        }
                    }
                }
                Text(
                    text = when {
                        custom && duration == 0 -> "定时至少为 1 分钟"
                        action == AudioSleepAction.ScreenOff -> "息屏需要设备授权，未授权时仍会停止播放并退出。"
                        custom -> "上下调节时间，向右开启或更新定时"
                        else -> "选择时长立即计时，可在播放中修改或关闭"
                    },
                    color = if (custom && duration == 0) TvColors.Error else TvColors.TextSecondary,
                    style = TvType.meta,
                )
            }
        },
        actions = {
            TvActionButton(
                icon = TvIcons.Trash2,
                label = "关闭定时",
                onClick = onCancelTimer,
                enabled = active,
                tone = TvActionTone.Destructive,
                labelMode = TvLabelMode.Always,
                modifier = Modifier.audioFocus(stop, right = cancel, up = if (custom) start else presets[presetIndex]),
            )
            TvActionButton(
                icon = if (custom) TvIcons.ArrowLeft else TvIcons.X,
                label = if (custom) "返回预设" else "取消",
                onClick = ::back,
                labelMode = TvLabelMode.Always,
                modifier = Modifier.audioFocus(cancel, left = stop, up = if (custom) start else presets[presetIndex]),
            )
        },
    )
}

@Composable
private fun TimerWheel(
    unit: String,
    value: Int,
    range: Int,
    modifier: Modifier,
    onPrevious: (() -> Unit)? = null,
    onNext: () -> Unit,
    onStep: (Int) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val adjust by rememberUpdatedState(onStep)
    val next by rememberUpdatedState(onNext)
    fun digits(offset: Int) = (value + offset).mod(range).toString().padStart(2, '0')
    Column(
        modifier = modifier.width(102.dp).height(104.dp)
            .tvLuminousFocus(
                TvControlShape, focused, style = TvFocusStyle.OpticalFrame, idleTint = TvColors.GlassItem,
                idleRimWidth = 0.75.dp, scaleOnFocus = 1.045f,
            )
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                when (event.key) {
                    Key.DirectionUp, Key.DirectionDown -> {
                        if (event.type == KeyEventType.KeyDown) {
                            val step = if (event.nativeKeyEvent.repeatCount > 3) 5 else 1
                            adjust(if (event.key == Key.DirectionUp) -step else step)
                        }
                        true
                    }
                    Key.DirectionLeft -> {
                        if (onPrevious == null) return@onPreviewKeyEvent false
                        if (event.type == KeyEventType.KeyUp && !event.nativeKeyEvent.isCanceled) onPrevious()
                        true
                    }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                        if (event.type == KeyEventType.KeyUp && !event.nativeKeyEvent.isCanceled) onNext()
                        true
                    }
                    else -> false
                }
            }
            .focusable()
            .pointerInput(Unit) {
                detectTapGestures {
                    when {
                        it.y < size.height / 3f -> adjust(-1)
                        it.y > size.height * 2f / 3f -> adjust(1)
                        else -> next()
                    }
                }
            }
            .pointerInput(Unit) {
                val stepPx = TvSpacing.xxl.toPx()
                var remainder = 0f
                detectVerticalDragGestures(
                    onDragStart = { remainder = 0f },
                    onDragEnd = {
                        if (remainder >= stepPx / 2f) adjust(1)
                        if (remainder <= -stepPx / 2f) adjust(-1)
                    },
                ) { change, distance ->
                    change.consume()
                    remainder -= distance
                    val delta = (remainder / stepPx).toInt()
                    if (delta != 0) {
                        adjust(delta)
                        remainder -= delta * stepPx
                    }
                }
            }
            .semantics {
                contentDescription = "$value$unit，上下调节"
                onClick {
                    adjust(1)
                    true
                }
            }
            .padding(TvSpacing.sm),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(digits(-1), color = TvColors.TextSecondary, style = TvType.meta)
        Text(
            text = "${digits(0)} $unit",
            color = TvColors.TextPrimary,
            style = TvType.sectionTitle,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
                .tvLiquidGlass(TvThumbShape, if (focused) TvColors.GlassSelected else TvColors.AccentSoft)
                .padding(vertical = TvSpacing.xs),
        )
        Text(digits(1), color = TvColors.TextSecondary, style = TvType.meta)
    }
}
