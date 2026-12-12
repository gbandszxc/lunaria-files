package com.github.gbandszxc.lunariafiles.ui.preview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.github.gbandszxc.lunariafiles.data.persistence.AudioPreferences
import com.github.gbandszxc.lunariafiles.data.persistence.LyricStyle
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvActionTone
import com.github.gbandszxc.lunariafiles.ui.components.TvDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvSegmentedOption
import com.github.gbandszxc.lunariafiles.ui.components.TvSegmentedPill
import com.github.gbandszxc.lunariafiles.ui.components.TvToggle
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvSizes
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType

@Composable
internal fun AudioDisplayDialog(
    settings: AudioPreferences,
    onDismiss: () -> Unit,
    onSave: (AudioPreferences) -> Unit,
) {
    var draft by remember { mutableStateOf(settings) }
    var fullscreen by remember { mutableStateOf(false) }
    val style = if (fullscreen) draft.fullscreen else draft.panel
    fun update(style: LyricStyle) {
        draft = if (fullscreen) draft.copy(fullscreen = style) else draft.copy(panel = style)
    }
    val panel = remember { FocusRequester() }
    val full = remember { FocusRequester() }
    val font = remember { List(2) { FocusRequester() } }
    val spacing = remember { List(2) { FocusRequester() } }
    val keepOn = remember { FocusRequester() }
    val reset = remember { FocusRequester() }
    val cancel = remember { FocusRequester() }
    val save = remember { FocusRequester() }
    val selected = if (fullscreen) full else panel

    TvDialog(
        visible = true,
        onDismissRequest = onDismiss,
        title = "音频显示",
        icon = TvIcons.Settings,
        content = {
            LaunchedEffect(Unit) { panel.requestFocus() }
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(TvSpacing.sm),
            ) {
                TvSegmentedPill(
                    options = listOf(
                        TvSegmentedOption(
                            label = "播放页歌词",
                            selected = !fullscreen,
                            onClick = { fullscreen = false },
                            modifier = Modifier.audioFocus(panel, right = full, down = font.first()),
                        ),
                        TvSegmentedOption(
                            label = "全屏歌词",
                            selected = fullscreen,
                            onClick = { fullscreen = true },
                            modifier = Modifier.audioFocus(full, left = panel, down = font.first()),
                        ),
                    ),
                )
                LyricAdjustment(
                    label = "字号",
                    value = style.fontSp,
                    suffix = " sp",
                    range = LyricStyle.fontRange,
                    step = 1,
                    buttons = font,
                    up = { selected },
                    down = { spacing[it] },
                ) { update(style.copy(fontSp = it)) }
                LyricAdjustment(
                    label = "行距",
                    value = style.lineHeightPercent,
                    suffix = "%",
                    range = LyricStyle.lineHeightRange,
                    step = 10,
                    buttons = spacing,
                    up = { font[it] },
                    down = { keepOn },
                ) { update(style.copy(lineHeightPercent = it)) }
                TvToggle(
                    checked = draft.keepScreenOn,
                    onCheckedChange = { draft = draft.copy(keepScreenOn = it) },
                    label = "播放时保持屏幕常亮",
                    modifier = Modifier.fillMaxWidth().height(TvSizes.action)
                        .audioFocus(keepOn, up = spacing.first(), down = save),
                )
            }
        },
        actions = {
            TvActionButton(
                icon = TvIcons.RotateCcw,
                label = "恢复默认",
                labelMode = TvLabelMode.Always,
                onClick = {
                    val defaults = AudioPreferences()
                    draft = draft.copy(
                        panel = defaults.panel,
                        fullscreen = defaults.fullscreen,
                        keepScreenOn = defaults.keepScreenOn,
                    )
                },
                modifier = Modifier.audioFocus(reset, right = cancel, up = keepOn),
            )
            Spacer(Modifier.weight(1f))
            TvActionButton(
                icon = TvIcons.X, label = "取消", labelMode = TvLabelMode.Always, onClick = onDismiss,
                modifier = Modifier.audioFocus(cancel, left = reset, right = save, up = keepOn),
            )
            TvActionButton(
                icon = TvIcons.Check, label = "保存", labelMode = TvLabelMode.Always, tone = TvActionTone.Primary,
                onClick = { onSave(draft) },
                modifier = Modifier.audioFocus(save, left = cancel, up = keepOn),
            )
        },
    )
}

@Composable
private fun LyricAdjustment(
    label: String,
    value: Int,
    suffix: String,
    range: IntRange,
    step: Int,
    buttons: List<FocusRequester>,
    up: (Int) -> FocusRequester,
    down: (Int) -> FocusRequester,
    onChange: (Int) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = TvColors.TextPrimary, style = TvType.body, modifier = Modifier.weight(1f))
        TvActionButton(
            icon = TvIcons.Minus, label = "减小$label", labelMode = TvLabelMode.Never,
            enabled = value > range.first,
            onClick = { onChange((value - step).coerceIn(range)) },
            modifier = Modifier.audioFocus(buttons[0], right = buttons[1], up = up(0), down = down(0)),
        )
        Text(
            text = "$value$suffix",
            color = TvColors.TextPrimary,
            style = TvType.rowTitle,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(80.dp),
        )
        TvActionButton(
            icon = TvIcons.Plus, label = "增大$label", labelMode = TvLabelMode.Never,
            enabled = value < range.last,
            onClick = { onChange((value + step).coerceIn(range)) },
            modifier = Modifier.audioFocus(buttons[1], left = buttons[0], up = up(1), down = down(1)),
        )
    }
}
