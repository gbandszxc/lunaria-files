package com.github.gbandszxc.lunariafiles.plugins.danmaku

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import com.github.gbandszxc.lunariafiles.SettingsGroupDivider
import com.github.gbandszxc.lunariafiles.SettingsRow
import com.github.gbandszxc.lunariafiles.ui.components.*
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons

private enum class DisplayOption(val key: String, val title: String, val description: String, val steps: List<Int>) {
    Opacity("opacity", "不透明度", "调整弹幕文字的可见程度。", listOf(20, 40, 55, 70, 85, 100)),
    Size("size", "字号", "以当前画面高度为基准缩放文字。", listOf(50, 75, 100, 125, 150, 175, 200)),
    Speed("speed", "速度", "调整弹幕通过画面的速度。", listOf(50, 75, 100, 125, 150, 200)),
    Area("area", "显示区域", "设置弹幕可使用的屏幕高度。", listOf(25, 50, 75, 100)),
}

@Composable
internal fun DanmakuSettings(values: Map<String, String>, modifier: Modifier, save: (String, String) -> Unit) {
    DanmakuAccountSettings(modifier)
    val options = remember(values) { DanmakuOptions(values) }
    var choosing by remember { mutableStateOf<DisplayOption?>(null) }
    var editWords by remember { mutableStateOf(false) }
    val optionFocus = remember { DisplayOption.entries.associateWith { FocusRequester() } }
    val wordsFocus = remember { FocusRequester() }
    var returnTo by remember { mutableStateOf<FocusRequester?>(null) }
    LaunchedEffect(choosing, editWords) {
        if (choosing == null && !editWords) {
            returnTo?.requestFocus()
            returnTo = null
        }
    }
    fun current(option: DisplayOption) = when (option) {
        DisplayOption.Opacity -> options.opacity
        DisplayOption.Size -> options.size
        DisplayOption.Speed -> options.speed
        DisplayOption.Area -> options.area
    }
    DisplayOption.entries.forEach { option ->
        SettingsGroupDivider()
        val focus = optionFocus.getValue(option)
        SettingsRow(TvIcons.Settings, option.title, option.description, modifier.focusRequester(focus), detail = current(option).toString() + "%",
            onClick = { returnTo = focus; choosing = option })
    }
    @Composable fun toggle(key: String, title: String, description: String, enabled: Boolean) {
        SettingsGroupDivider()
        SettingsRow(TvIcons.Check, title, description, modifier, detail = if (enabled) "已开启" else "已关闭",
            onClick = { save(key, (!enabled).toString()) })
    }
    toggle("deduplicate", "合并重复弹幕", "十秒内相同文字只显示一次。", options.deduplicate)
    toggle("blockScroll", "屏蔽滚动弹幕", "隐藏从右向左移动的文字。", options.blockScroll)
    toggle("blockTop", "屏蔽顶部弹幕", "隐藏顶部固定文字。", options.blockTop)
    toggle("blockBottom", "屏蔽底部弹幕", "隐藏底部固定文字。", options.blockBottom)
    toggle("blockColor", "屏蔽彩色弹幕", "仅保留白色文字。", options.blockColor)
    SettingsGroupDivider()
    SettingsRow(TvIcons.FileText, "屏蔽词", options.keywords.ifBlank { "多个词用逗号分隔，包含任一词的弹幕将被隐藏。" },
        modifier.focusRequester(wordsFocus), detail = "编辑", onClick = { returnTo = wordsFocus; editWords = true })
    choosing?.let { option ->
        val selected = remember { FocusRequester() }
        TvDialog(true, { choosing = null }, option.title, content = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                option.steps.forEach { value ->
                    val active = value == current(option)
                    TvMenuItem(if (active) TvIcons.Check else null, "$value%", selected = active, modifier = Modifier.fillMaxWidth(),
                        focusRequester = selected.takeIf { active }, onClick = { save(option.key, value.toString()); choosing = null })
                }
            }
            LaunchedEffect(Unit) { selected.requestFocus() }
        }, actions = { TvActionButton(null, "取消", { choosing = null }, labelMode = TvLabelMode.Always) })
    }
    if (editWords) {
        var words by remember { mutableStateOf(options.keywords) }
        val first = remember { FocusRequester() }
        TvDialog(true, { editWords = false }, "屏蔽词", content = {
            TvTextField(words, { words = it.take(512) }, "多个词用逗号分隔", Modifier.focusRequester(first))
            LaunchedEffect(Unit) { first.requestFocus() }
        }, actions = {
            TvActionButton(null, "取消", { editWords = false }, labelMode = TvLabelMode.Always)
            TvActionButton(TvIcons.Check, "保存", { save("keywords", words.trim()); editWords = false }, labelMode = TvLabelMode.Always)
        })
    }
}
