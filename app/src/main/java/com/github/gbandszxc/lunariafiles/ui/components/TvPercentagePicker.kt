package com.github.gbandszxc.lunariafiles.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType

@Composable
internal fun TvPercentagePicker(
    value: Int,
    range: IntRange,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    decreaseModifier: Modifier = Modifier,
    increaseModifier: Modifier = Modifier,
    decreaseLabel: String = "减小数值",
    increaseLabel: String = "增大数值",
    trailingAction: @Composable () -> Unit = {},
) {
    var step by remember { mutableIntStateOf(5) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(TvSpacing.sm)) {
        Row(horizontalArrangement = Arrangement.spacedBy(TvSpacing.md), verticalAlignment = Alignment.CenterVertically) {
            TvActionButton(
                icon = TvIcons.Minus,
                label = decreaseLabel,
                onClick = { onValueChange((value - step).coerceIn(range)) },
                modifier = decreaseModifier,
                labelMode = TvLabelMode.Never,
                enabled = value > range.first,
            )
            Box(Modifier.width(84.dp), contentAlignment = Alignment.Center) {
                Text("$value%", color = TvColors.TextPrimary, style = TvType.sectionTitle, maxLines = 1)
            }
            TvActionButton(
                icon = TvIcons.Plus,
                label = increaseLabel,
                onClick = { onValueChange((value + step).coerceIn(range)) },
                modifier = increaseModifier,
                labelMode = TvLabelMode.Never,
                enabled = value < range.last,
            )
            trailingAction()
        }
        Row(horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm), verticalAlignment = Alignment.CenterVertically) {
            Text("步进", color = TvColors.TextSecondary, style = TvType.label)
            TvSegmentedPill(
                options = listOf(1, 5, 10).map { points ->
                    TvSegmentedOption(
                        label = "$points",
                        selected = step == points,
                        onClick = { step = points },
                        contentDescription = "步进 $points 个百分点",
                    )
                },
            )
        }
    }
}
