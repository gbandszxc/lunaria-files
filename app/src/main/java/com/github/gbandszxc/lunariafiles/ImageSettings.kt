package com.github.gbandszxc.lunariafiles

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.github.gbandszxc.lunariafiles.data.persistence.ImageSettingsRepository
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun ImageSettingsContent(
    preloadCount: Int,
    menuFocus: FocusRequester,
    firstActionFocus: FocusRequester,
    onSavePreloadCount: suspend (Int) -> Unit,
    onResetPreloadCount: suspend () -> Unit,
    onMessage: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val plusFocus = remember { FocusRequester() }
    val resetFocus = remember { FocusRequester() }
    val range = ImageSettingsRepository.PRELOAD_COUNT_RANGE

    fun commit(successMessage: String? = null, block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
                if (successMessage != null) onMessage(successMessage)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                onMessage("无法更新图片设置，请重试")
            }
        }
    }

    SettingsGroup {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 62.dp)
                .padding(horizontal = TvSpacing.lg, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("预加载张数", color = TvColors.TextPrimary, style = TvType.rowTitle, maxLines = 1)
                Text(
                    "提前解码当前画面前后的图片，减少大图和漫画双页翻页时的重新加载。设为 0 可关闭，实际缓存量会按设备可用内存自动限制。",
                    color = TvColors.TextSecondary,
                    style = TvType.meta,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TvActionButton(
                    icon = TvIcons.Minus,
                    label = "减少预加载张数",
                    onClick = { commit { onSavePreloadCount((preloadCount - 1).coerceIn(range)) } },
                    enabled = preloadCount > range.first,
                    labelMode = TvLabelMode.Never,
                    compact = true,
                    modifier = Modifier
                        .focusRequester(firstActionFocus)
                        .focusProperties {
                            left = menuFocus
                            right = plusFocus
                            up = FocusRequester.Cancel
                            down = resetFocus
                        },
                )
                Text(
                    text = if (preloadCount <= 0) "关闭" else "$preloadCount 张",
                    modifier = Modifier.width(84.dp),
                    textAlign = TextAlign.Center,
                    color = TvColors.TextPrimary,
                    style = TvType.label,
                    maxLines = 1,
                )
                TvActionButton(
                    icon = TvIcons.Plus,
                    label = "增加预加载张数",
                    onClick = { commit { onSavePreloadCount((preloadCount + 1).coerceIn(range)) } },
                    enabled = preloadCount < range.last,
                    labelMode = TvLabelMode.Never,
                    compact = true,
                    modifier = Modifier
                        .focusRequester(plusFocus)
                        .focusProperties {
                            left = firstActionFocus
                            right = FocusRequester.Cancel
                            up = FocusRequester.Cancel
                            down = resetFocus
                        },
                )
            }
        }
        SettingsGroupDivider()
        SettingsRow(
            icon = TvIcons.RotateCcw,
            title = "恢复默认",
            description = "将图片预加载张数恢复为默认 ${ImageSettingsRepository.DEFAULT_PRELOAD_COUNT} 张。",
            detail = "恢复",
            enabled = preloadCount != ImageSettingsRepository.DEFAULT_PRELOAD_COUNT,
            modifier = Modifier
                .focusRequester(resetFocus)
                .focusProperties {
                    left = menuFocus
                    right = FocusRequester.Cancel
                    up = firstActionFocus
                    down = FocusRequester.Cancel
                },
            onClick = { commit("已恢复默认图片设置", onResetPreloadCount) },
        )
    }
}
