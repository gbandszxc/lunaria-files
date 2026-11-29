package com.github.gbandszxc.lunariafiles.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.github.gbandszxc.lunariafiles.data.effectiveFontScale

/**
 * 以持久化的界面缩放比例包裹页面内容。
 *
 * [fontScale] 为 null 表示尚未从 Room 读到持久化比例：此时只渲染与窗口背景同色的
 * [TvColors.Background] 空白，不组合任何业务 UI，也不触发焦点请求，避免首帧先按
 * 100% 布局、随后再缩放造成的跳变。非空时按既有公式重写 [LocalDensity]。
 * [modifier] 仅作用于比例未就绪时的占位底图。
 */
@Composable
fun TvDisplayScale(
    fontScale: Float?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    if (fontScale == null) {
        Box(modifier.fillMaxSize().background(TvColors.Background))
    } else {
        val displayScale = fontScale.coerceIn(0.8f, 1.2f)
        val baseDensity = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(
                density = baseDensity.density * displayScale,
                fontScale = effectiveFontScale(displayScale) / displayScale,
            ),
            content = content,
        )
    }
}
