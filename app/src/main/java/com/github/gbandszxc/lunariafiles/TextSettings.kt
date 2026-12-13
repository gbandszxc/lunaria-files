package com.github.gbandszxc.lunariafiles

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.github.gbandszxc.lunariafiles.data.CodeReadingSettings
import com.github.gbandszxc.lunariafiles.data.NovelPaper
import com.github.gbandszxc.lunariafiles.data.NovelReadingSettings
import com.github.gbandszxc.lunariafiles.data.PlainReadingSettings
import com.github.gbandszxc.lunariafiles.data.TextReadingSettings
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvActionTone
import com.github.gbandszxc.lunariafiles.ui.components.TvDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvSegmentedOption
import com.github.gbandszxc.lunariafiles.ui.components.TvSegmentedPill
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun TextSettingsHeaderAction(
    hasCustomizations: Boolean,
    menuFocus: FocusRequester,
    resetAllFocus: FocusRequester,
    firstActionFocus: FocusRequester,
    onRequestResetAll: () -> Unit,
) {
    TvActionButton(
        icon = TvIcons.RotateCcw,
        label = "全部恢复默认",
        onClick = onRequestResetAll,
        enabled = hasCustomizations,
        labelMode = TvLabelMode.Always,
        modifier = Modifier
            .focusRequester(resetAllFocus)
            .focusProperties {
                left = menuFocus
                right = FocusRequester.Cancel
                down = firstActionFocus
            },
    )
}

@Composable
internal fun TextSettingsContent(
    settings: TextReadingSettings,
    menuFocus: FocusRequester,
    firstActionFocus: FocusRequester,
    resetAllFocus: FocusRequester,
    confirmResetAll: Boolean,
    onDismissResetAll: () -> Unit,
    onSaveNovel: suspend (NovelReadingSettings) -> Unit,
    onSaveCode: suspend (CodeReadingSettings) -> Unit,
    onSavePlain: suspend (PlainReadingSettings) -> Unit,
    onResetNovel: suspend () -> Unit,
    onResetCode: suspend () -> Unit,
    onResetPlain: suspend () -> Unit,
    onResetAll: suspend () -> Unit,
    onMessage: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val hasCustomizations = !settings.isDefault

    val novelFontPlus = remember { FocusRequester() }
    val lineHeightMinus = remember { FocusRequester() }
    val lineHeightPlus = remember { FocusRequester() }
    val gapMinus = remember { FocusRequester() }
    val gapPlus = remember { FocusRequester() }
    val widthMinus = remember { FocusRequester() }
    val widthPlus = remember { FocusRequester() }
    val paperFocus = remember { List(NovelPaper.entries.size) { FocusRequester() } }
    val doublePageFocus = remember { FocusRequester() }
    val resetNovelFocus = remember { FocusRequester() }

    val codeFontMinus = remember { FocusRequester() }
    val codeFontPlus = remember { FocusRequester() }
    val codeWrapFocus = remember { FocusRequester() }
    val resetCodeFocus = remember { FocusRequester() }

    val plainFontMinus = remember { FocusRequester() }
    val plainFontPlus = remember { FocusRequester() }
    val plainLineNumbersFocus = remember { FocusRequester() }
    val resetPlainFocus = remember { FocusRequester() }

    val cancelResetFocus = remember { FocusRequester() }
    val selectedPaperFocus = paperFocus[settings.novel.paper.ordinal]
    val topFocus = if (hasCustomizations) resetAllFocus else FocusRequester.Cancel

    fun commit(successMessage: String? = null, block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
                if (successMessage != null) onMessage(successMessage)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                onMessage("无法更新文本设置，请重试")
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(TvSpacing.md)) {
        TextSectionHeader("小说")
        SettingsGroup {
            TextStepperRow(
                title = "字号",
                description = "调整小说正文字号，全局应用于所有小说文件。",
                value = settings.novel.fontSp,
                suffix = " sp",
                range = NovelReadingSettings.FONT_RANGE,
                step = 1,
                decreaseDescription = "减小小说字号",
                increaseDescription = "增大小说字号",
                minusFocus = firstActionFocus,
                plusFocus = novelFontPlus,
                menuFocus = menuFocus,
                upMinus = topFocus,
                upPlus = topFocus,
                downMinus = lineHeightMinus,
                downPlus = lineHeightPlus,
                onChange = { next -> commit { onSaveNovel(settings.novel.copy(fontSp = next)) } },
            )
            SettingsGroupDivider()
            TextStepperRow(
                title = "行距",
                description = "按正文字号百分比调整行高。",
                value = settings.novel.lineHeightPercent,
                suffix = "%",
                range = NovelReadingSettings.LINE_HEIGHT_RANGE,
                step = 5,
                decreaseDescription = "减小小说行距",
                increaseDescription = "增大小说行距",
                minusFocus = lineHeightMinus,
                plusFocus = lineHeightPlus,
                menuFocus = menuFocus,
                upMinus = firstActionFocus,
                upPlus = novelFontPlus,
                downMinus = gapMinus,
                downPlus = gapPlus,
                onChange = { next -> commit { onSaveNovel(settings.novel.copy(lineHeightPercent = next)) } },
            )
            SettingsGroupDivider()
            TextStepperRow(
                title = "段距",
                description = "控制段落之间的纵向留白。",
                value = settings.novel.paragraphGapDp,
                suffix = " dp",
                range = NovelReadingSettings.PARAGRAPH_GAP_RANGE,
                step = 2,
                decreaseDescription = "减小小说段距",
                increaseDescription = "增大小说段距",
                minusFocus = gapMinus,
                plusFocus = gapPlus,
                menuFocus = menuFocus,
                upMinus = lineHeightMinus,
                upPlus = lineHeightPlus,
                downMinus = widthMinus,
                downPlus = widthPlus,
                onChange = { next -> commit { onSaveNovel(settings.novel.copy(paragraphGapDp = next)) } },
            )
            SettingsGroupDivider()
            TextStepperRow(
                title = "阅读宽度",
                description = "调整每栏正文在可用页面宽度中的占比。",
                value = settings.novel.widthPercent,
                suffix = "%",
                range = NovelReadingSettings.WIDTH_PERCENT_RANGE,
                step = 5,
                decreaseDescription = "减小小说阅读宽度",
                increaseDescription = "增大小说阅读宽度",
                minusFocus = widthMinus,
                plusFocus = widthPlus,
                menuFocus = menuFocus,
                upMinus = gapMinus,
                upPlus = gapPlus,
                downMinus = selectedPaperFocus,
                downPlus = selectedPaperFocus,
                onChange = { next -> commit { onSaveNovel(settings.novel.copy(widthPercent = next)) } },
            )
            SettingsGroupDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 62.dp)
                    .padding(horizontal = TvSpacing.lg, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("纸色", color = TvColors.TextPrimary, style = TvType.rowTitle, maxLines = 1)
                    Text("选择小说阅读背景与文字配色。", color = TvColors.TextSecondary, style = TvType.meta)
                }
                TvSegmentedPill(
                    options = NovelPaper.entries.mapIndexed { index, paper ->
                        TvSegmentedOption(
                            label = paper.label,
                            selected = settings.novel.paper == paper,
                            onClick = { commit { onSaveNovel(settings.novel.copy(paper = paper)) } },
                            modifier = Modifier
                                .focusRequester(paperFocus[index])
                                .focusProperties {
                                    left = if (index == 0) menuFocus else paperFocus[index - 1]
                                    right = if (index == NovelPaper.entries.lastIndex) {
                                        FocusRequester.Cancel
                                    } else {
                                        paperFocus[index + 1]
                                    }
                                    up = widthMinus
                                    down = doublePageFocus
                                },
                        )
                    },
                )
            }
            SettingsGroupDivider()
            SettingsRow(
                icon = TvIcons.DoublePage,
                title = "横屏双页",
                description = "横屏且宽度足够时优先左右双页排版。",
                checked = settings.novel.doublePage,
                modifier = Modifier
                    .focusRequester(doublePageFocus)
                    .focusProperties {
                        left = menuFocus
                        right = FocusRequester.Cancel
                        up = selectedPaperFocus
                        down = resetNovelFocus
                    },
                onClick = { commit { onSaveNovel(settings.novel.copy(doublePage = !settings.novel.doublePage)) } },
            )
            SettingsGroupDivider()
            SettingsRow(
                icon = TvIcons.RotateCcw,
                title = "恢复小说默认",
                description = "将小说字号、间距、纸色与双页设置恢复为默认值。",
                detail = "恢复",
                enabled = !settings.isNovelDefault,
                modifier = Modifier
                    .focusRequester(resetNovelFocus)
                    .focusProperties {
                        left = menuFocus
                        right = FocusRequester.Cancel
                        up = doublePageFocus
                        down = codeFontMinus
                    },
                onClick = { commit("已恢复小说默认设置", onResetNovel) },
            )
        }

        TextSectionHeader("代码")
        SettingsGroup {
            TextStepperRow(
                title = "字号",
                description = "调整代码模式等宽字号与行号尺寸。",
                value = settings.code.fontSp,
                suffix = " sp",
                range = CodeReadingSettings.FONT_RANGE,
                step = 1,
                decreaseDescription = "减小代码字号",
                increaseDescription = "增大代码字号",
                minusFocus = codeFontMinus,
                plusFocus = codeFontPlus,
                menuFocus = menuFocus,
                upMinus = resetNovelFocus,
                upPlus = resetNovelFocus,
                downMinus = codeWrapFocus,
                downPlus = codeWrapFocus,
                onChange = { next -> commit { onSaveCode(settings.code.copy(fontSp = next)) } },
            )
            SettingsGroupDivider()
            SettingsRow(
                icon = TvIcons.WrapText,
                title = "自动换行",
                description = "关闭后可按原行阅读，并在工具栏启用横向移动。",
                checked = settings.code.wrapLines,
                modifier = Modifier
                    .focusRequester(codeWrapFocus)
                    .focusProperties {
                        left = menuFocus
                        right = FocusRequester.Cancel
                        up = codeFontMinus
                        down = resetCodeFocus
                    },
                onClick = { commit { onSaveCode(settings.code.copy(wrapLines = !settings.code.wrapLines)) } },
            )
            SettingsGroupDivider()
            SettingsRow(
                icon = TvIcons.RotateCcw,
                title = "恢复代码默认",
                description = "将代码字号与自动换行恢复为默认值。",
                detail = "恢复",
                enabled = !settings.isCodeDefault,
                modifier = Modifier
                    .focusRequester(resetCodeFocus)
                    .focusProperties {
                        left = menuFocus
                        right = FocusRequester.Cancel
                        up = codeWrapFocus
                        down = plainFontMinus
                    },
                onClick = { commit("已恢复代码默认设置", onResetCode) },
            )
        }

        TextSectionHeader("纯文本")
        SettingsGroup {
            TextStepperRow(
                title = "字号",
                description = "调整纯文本模式正文字号。",
                value = settings.plain.fontSp,
                suffix = " sp",
                range = PlainReadingSettings.FONT_RANGE,
                step = 1,
                decreaseDescription = "减小纯文本字号",
                increaseDescription = "增大纯文本字号",
                minusFocus = plainFontMinus,
                plusFocus = plainFontPlus,
                menuFocus = menuFocus,
                upMinus = resetCodeFocus,
                upPlus = resetCodeFocus,
                downMinus = plainLineNumbersFocus,
                downPlus = plainLineNumbersFocus,
                onChange = { next -> commit { onSavePlain(settings.plain.copy(fontSp = next)) } },
            )
            SettingsGroupDivider()
            SettingsRow(
                icon = TvIcons.List,
                title = "显示行号",
                description = "在纯文本正文左侧显示源文件行号。",
                checked = settings.plain.showLineNumbers,
                modifier = Modifier
                    .focusRequester(plainLineNumbersFocus)
                    .focusProperties {
                        left = menuFocus
                        right = FocusRequester.Cancel
                        up = plainFontMinus
                        down = resetPlainFocus
                    },
                onClick = {
                    commit { onSavePlain(settings.plain.copy(showLineNumbers = !settings.plain.showLineNumbers)) }
                },
            )
            SettingsGroupDivider()
            SettingsRow(
                icon = TvIcons.RotateCcw,
                title = "恢复纯文本默认",
                description = "将纯文本字号与行号显示恢复为默认值。",
                detail = "恢复",
                enabled = !settings.isPlainDefault,
                modifier = Modifier
                    .focusRequester(resetPlainFocus)
                    .focusProperties {
                        left = menuFocus
                        right = FocusRequester.Cancel
                        up = plainLineNumbersFocus
                        down = FocusRequester.Cancel
                    },
                onClick = { commit("已恢复纯文本默认设置", onResetPlain) },
            )
        }
    }

    TvDialog(
        visible = confirmResetAll,
        onDismissRequest = onDismissResetAll,
        title = "恢复全部默认文本设置？",
        icon = TvIcons.RotateCcw,
        content = {
            Text(
                text = "小说、代码与纯文本的所有全局显示设置都将恢复为初始默认值。",
                color = TvColors.TextSecondary,
                style = TvType.body,
            )
        },
        actions = {
            LaunchedEffect(confirmResetAll) {
                if (confirmResetAll) cancelResetFocus.requestFocus()
            }
            TvActionButton(
                icon = null,
                label = "取消",
                onClick = onDismissResetAll,
                labelMode = TvLabelMode.Always,
                modifier = Modifier.focusRequester(cancelResetFocus),
            )
            TvActionButton(
                icon = TvIcons.RotateCcw,
                label = "恢复默认",
                onClick = {
                    onDismissResetAll()
                    commit("已恢复全部默认文本设置") {
                        onResetAll()
                        firstActionFocus.requestFocus()
                    }
                },
                tone = TvActionTone.Destructive,
                labelMode = TvLabelMode.Always,
            )
        },
    )
}

@Composable
private fun TextSectionHeader(title: String) {
    Text(
        text = title,
        color = TvColors.TextSecondary,
        style = TvType.label,
        modifier = Modifier
            .padding(horizontal = TvSpacing.sm)
            .semantics { heading() },
    )
}

@Composable
private fun TextStepperRow(
    title: String,
    description: String,
    value: Int,
    suffix: String,
    range: IntRange,
    step: Int,
    decreaseDescription: String,
    increaseDescription: String,
    minusFocus: FocusRequester,
    plusFocus: FocusRequester,
    menuFocus: FocusRequester,
    upMinus: FocusRequester,
    upPlus: FocusRequester,
    downMinus: FocusRequester,
    downPlus: FocusRequester,
    onChange: (Int) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 62.dp)
            .padding(horizontal = TvSpacing.lg, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = TvColors.TextPrimary, style = TvType.rowTitle, maxLines = 1)
            Text(description, color = TvColors.TextSecondary, style = TvType.meta)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TvActionButton(
                icon = TvIcons.Minus,
                label = decreaseDescription,
                onClick = { onChange((value - step).coerceIn(range)) },
                enabled = value > range.first,
                labelMode = TvLabelMode.Never,
                compact = true,
                modifier = Modifier
                    .focusRequester(minusFocus)
                    .focusProperties {
                        left = menuFocus
                        right = plusFocus
                        up = upMinus
                        down = downMinus
                    },
            )
            Text(
                text = "$value$suffix",
                modifier = Modifier.width(84.dp),
                textAlign = TextAlign.Center,
                color = TvColors.TextPrimary,
                style = TvType.label,
                maxLines = 1,
            )
            TvActionButton(
                icon = TvIcons.Plus,
                label = increaseDescription,
                onClick = { onChange((value + step).coerceIn(range)) },
                enabled = value < range.last,
                labelMode = TvLabelMode.Never,
                compact = true,
                modifier = Modifier
                    .focusRequester(plusFocus)
                    .focusProperties {
                        left = minusFocus
                        right = FocusRequester.Cancel
                        up = upPlus
                        down = downPlus
                    },
            )
        }
    }
}
