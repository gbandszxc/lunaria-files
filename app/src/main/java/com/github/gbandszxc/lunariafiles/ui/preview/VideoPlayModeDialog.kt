package com.github.gbandszxc.lunariafiles.ui.preview

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.dp
import com.github.gbandszxc.lunariafiles.data.VideoPlayMode
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvMenuItem
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvType

internal val VideoPlayMode.icon
    get() = when (this) {
        VideoPlayMode.Off -> TvIcons.RepeatOff
        VideoPlayMode.Sequential -> TvIcons.ListPlay
        VideoPlayMode.RepeatOne -> TvIcons.RepeatOne
    }

@Composable
internal fun VideoPlayModeDialog(
    mode: VideoPlayMode,
    onModeChange: (VideoPlayMode) -> Unit,
    onDismiss: () -> Unit,
) {
    TvDialog(
        visible = true,
        title = "连播方式",
        titleTrailing = { Text("所有视频", color = TvColors.TextSecondary, style = TvType.meta) },
        width = 320.dp,
        onDismissRequest = onDismiss,
        content = {
            val currentFocus = remember { FocusRequester() }
            VideoPlayMode.entries.forEach { option ->
                val selected = option == mode
                TvMenuItem(
                    icon = if (selected) TvIcons.Check else option.icon,
                    label = option.label,
                    selected = selected,
                    modifier = Modifier.fillMaxWidth(),
                    focusRequester = if (selected) currentFocus else null,
                    onClick = {
                        if (!selected) onModeChange(option)
                        onDismiss()
                    },
                )
            }
            LaunchedEffect(Unit) { currentFocus.requestFocus() }
        },
        actions = {
            TvActionButton(null, "取消", onDismiss, labelMode = TvLabelMode.Always)
        },
    )
}
