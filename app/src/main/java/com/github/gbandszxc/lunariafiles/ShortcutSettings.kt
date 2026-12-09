package com.github.gbandszxc.lunariafiles

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutAction
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutBindResult
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutBindings
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutConflictResolution
import com.github.gbandszxc.lunariafiles.data.persistence.shortcutKeyLabel
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvActionTone
import com.github.gbandszxc.lunariafiles.ui.components.TvDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvMenuItem
import com.github.gbandszxc.lunariafiles.ui.components.tvClickable
import com.github.gbandszxc.lunariafiles.ui.theme.LocalTvMotionEnabled
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvControlShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvFocusStyle
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvInputShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvMotion
import com.github.gbandszxc.lunariafiles.ui.theme.TvSizes
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvThumbShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvLuminousFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private data class ShortcutGroupSpec(
    val title: String,
    val actions: List<ShortcutAction>,
)

private val ShortcutGroups = listOf(
    ShortcutGroupSpec(
        title = "文件浏览",
        actions = listOf(
            ShortcutAction.BrowserMenu,
            ShortcutAction.BrowserHome,
            ShortcutAction.BrowserPageUp,
            ShortcutAction.BrowserPageDown,
        ),
    ),
    ShortcutGroupSpec(
        title = "视频播放",
        actions = listOf(
            ShortcutAction.VideoPlayPause,
            ShortcutAction.VideoScreenshot,
            ShortcutAction.VideoRewind,
            ShortcutAction.VideoFastForward,
            ShortcutAction.VideoEpisodes,
        ),
    ),
    ShortcutGroupSpec(
        title = "图片、文本与音频",
        actions = listOf(
            ShortcutAction.ImagePrevious,
            ShortcutAction.ImageNext,
            ShortcutAction.ImageInfo,
            ShortcutAction.TextPageUp,
            ShortcutAction.TextPageDown,
            ShortcutAction.TextInfo,
            ShortcutAction.AudioQueue,
        ),
    ),
)

private sealed interface ShortcutDialogStep {
    data object Actions : ShortcutDialogStep
    data object Listening : ShortcutDialogStep
    data class Conflict(
        val targetKeyCode: Int,
        val conflictingAction: ShortcutAction,
        val canSwap: Boolean,
        val fromReset: Boolean,
    ) : ShortcutDialogStep
}

@Composable
internal fun ShortcutSettingsHeaderAction(
    hasCustomizations: Boolean,
    menuFocus: FocusRequester,
    resetAllFocus: FocusRequester,
    firstActionFocus: FocusRequester,
    onRequestResetAll: () -> Unit,
) {
    TvActionButton(
        icon = TvIcons.RefreshCw,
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
internal fun ShortcutSettingsContent(
    shortcuts: ShortcutBindings,
    menuFocus: FocusRequester,
    firstActionFocus: FocusRequester,
    resetAllFocus: FocusRequester,
    confirmResetAll: Boolean,
    onDismissResetAll: () -> Unit,
    onBind: suspend (ShortcutAction, Int, ShortcutConflictResolution) -> ShortcutBindResult,
    onClear: suspend (ShortcutAction) -> Unit,
    onReset: suspend (ShortcutAction, ShortcutConflictResolution) -> ShortcutBindResult,
    onResetAll: suspend () -> Unit,
    onMessage: (String) -> Unit,
) {
    var editingAction by remember { mutableStateOf<ShortcutAction?>(null) }
    val cancelResetFocus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()

    Column(verticalArrangement = Arrangement.spacedBy(TvSpacing.md)) {
        // 固定置顶的只读键位说明卡，防止放到滚动区底部时遥控器焦点无法完整滚动到卡片底部。
        ShortcutSectionHeader("遥控器基础键位")
        SettingsGroup {
            BasicKeyRow(
                icon = TvIcons.ArrowLeft,
                title = "返回 / 取消",
                description = "退出当前页面、关闭菜单弹窗或停止录制快捷键",
                keyLabel = "返回键 / Esc",
            )
            SettingsGroupDivider()
            BasicKeyRow(
                icon = TvIcons.Check,
                title = "确认 / 激活",
                description = "触发当前焦点项；播放时可呼出控制栏",
                keyLabel = "确认键 / Enter",
            )
            SettingsGroupDivider()
            BasicKeyRow(
                icon = TvIcons.ArrowUpDown,
                title = "方向键导航",
                description = "移动页面焦点；仅全屏视频播放与图片预览支持自定义绑定",
                keyLabel = "方向键 上/下/左/右",
            )
        }

        val hasCustomizations = shortcuts.hasCustomizations()
        ShortcutGroups.forEachIndexed { groupIndex, group ->
            ShortcutSectionHeader(group.title)
            SettingsGroup {
                group.actions.forEachIndexed { actionIndex, action ->
                    if (actionIndex > 0) SettingsGroupDivider()
                    val isFirst = groupIndex == 0 && actionIndex == 0
                    val isLast = groupIndex == ShortcutGroups.lastIndex && actionIndex == group.actions.lastIndex
                    ShortcutRow(
                        action = action,
                        keyLabel = shortcuts.badgeText(action),
                        customized = !shortcuts.isDefault(action),
                        bound = shortcuts.isBound(action),
                        modifier = Modifier
                            .then(if (isFirst) Modifier.focusRequester(firstActionFocus) else Modifier)
                            .focusProperties {
                                left = menuFocus
                                right = FocusRequester.Cancel
                                if (isFirst) {
                                    up = if (hasCustomizations) resetAllFocus else FocusRequester.Cancel
                                }
                                if (isLast) down = FocusRequester.Cancel
                            },
                        onClick = { editingAction = action },
                    )
                }
            }
        }
    }

    editingAction?.let { action ->
        ShortcutEditDialog(
            action = action,
            shortcuts = shortcuts,
            onDismiss = { editingAction = null },
            onBind = onBind,
            onClear = onClear,
            onReset = onReset,
            onMessage = onMessage,
        )
    }

    TvDialog(
        visible = confirmResetAll,
        onDismissRequest = onDismissResetAll,
        title = "恢复全部默认快捷键？",
        icon = TvIcons.RefreshCw,
        content = {
            Text(
                text = "所有自定义的快捷键与已清空的绑定都将恢复为初始默认键位。",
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
                icon = TvIcons.RefreshCw,
                label = "恢复默认",
                onClick = {
                    onDismissResetAll()
                    scope.launch {
                        try {
                            onResetAll()
                            onMessage("已恢复全部默认快捷键")
                            firstActionFocus.requestFocus()
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            onMessage("恢复默认快捷键失败，请重试")
                        }
                    }
                },
                tone = TvActionTone.Destructive,
                labelMode = TvLabelMode.Always,
            )
        },
    )
}

@Composable
private fun ShortcutSectionHeader(title: String) {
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
private fun BasicKeyRow(
    icon: ImageVector,
    title: String,
    description: String,
    keyLabel: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
            .padding(horizontal = TvSpacing.lg, vertical = TvSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = TvColors.TextSecondary,
            modifier = Modifier.size(TvSizes.icon),
        )
        Spacer(Modifier.width(TvSpacing.md))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                color = TvColors.TextPrimary,
                style = TvType.rowTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = description,
                color = TvColors.TextSecondary,
                style = TvType.meta,
            )
        }
        Spacer(Modifier.width(TvSpacing.md))
        ShortcutKeyBadge(
            text = keyLabel,
            customized = false,
            bound = true,
            onLightSurface = false,
        )
    }
}

@Composable
private fun ShortcutRow(
    action: ShortcutAction,
    keyLabel: String,
    customized: Boolean,
    bound: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val motionEnabled = LocalTvMotionEnabled.current
    var focused by remember { mutableStateOf(false) }
    val titleColor by animateColorAsState(
        targetValue = if (focused) TvColors.OnFocus else TvColors.TextPrimary,
        animationSpec = TvMotion.colorSpec(motionEnabled),
        label = "${action.storageId}-title",
    )
    val supportingColor by animateColorAsState(
        targetValue = if (focused) TvColors.OnFocusMuted else TvColors.TextSecondary,
        animationSpec = TvMotion.colorSpec(motionEnabled),
        label = "${action.storageId}-desc",
    )
    val iconColor by animateColorAsState(
        targetValue = if (focused) TvColors.OnFocus else TvColors.Accent,
        animationSpec = TvMotion.colorSpec(motionEnabled),
        label = "${action.storageId}-icon",
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 62.dp)
            .tvLuminousFocus(
                shape = TvControlShape,
                focused = focused,
                style = TvFocusStyle.LuminousPill,
                idleTint = Color.Transparent,
                scaleOnFocus = 1f,
            )
            .clip(TvControlShape)
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .tvClickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = TvSpacing.lg, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = shortcutActionIcon(action),
            contentDescription = null,
            tint = iconColor,
            modifier = Modifier.size(TvSizes.icon),
        )
        Spacer(Modifier.width(TvSpacing.md))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm)) {
                Text(
                    text = action.title,
                    color = titleColor,
                    style = TvType.rowTitle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (customized) {
                    Text(
                        text = "自定义",
                        color = if (focused) TvColors.OnFocusMuted else TvColors.Accent,
                        style = TvType.caption,
                        maxLines = 1,
                    )
                }
            }
            Text(
                text = action.description,
                color = supportingColor,
                style = TvType.meta,
            )
        }
        Spacer(Modifier.width(TvSpacing.md))
        ShortcutKeyBadge(
            text = keyLabel,
            customized = customized,
            bound = bound,
            onLightSurface = focused,
        )
    }
}

@Composable
private fun ShortcutKeyBadge(
    text: String,
    customized: Boolean,
    bound: Boolean,
    onLightSurface: Boolean,
) {
    val backgroundColor = when {
        onLightSurface && customized -> TvColors.OnFocus.copy(alpha = 0.14f)
        onLightSurface -> TvColors.OnFocus.copy(alpha = 0.08f)
        !bound -> TvColors.GlassSunken
        customized -> TvColors.AccentSoft
        else -> TvColors.GlassItem
    }
    val borderColor = when {
        onLightSurface -> TvColors.OnFocus.copy(alpha = 0.24f)
        customized && bound -> TvColors.Accent.copy(alpha = 0.50f)
        bound -> TvColors.OutlineVariant
        else -> TvColors.Divider
    }
    val textColor = when {
        onLightSurface && !bound -> TvColors.OnFocusMuted
        onLightSurface -> TvColors.OnFocus
        !bound -> TvColors.TextMuted
        else -> TvColors.TextPrimary
    }
    Box(
        modifier = Modifier
            .background(backgroundColor, TvThumbShape)
            .border(BorderStroke(1.dp, borderColor), TvThumbShape)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = textColor,
            style = TvType.meta,
            maxLines = 1,
        )
    }
}

@Composable
private fun ShortcutEditDialog(
    action: ShortcutAction,
    shortcuts: ShortcutBindings,
    onDismiss: () -> Unit,
    onBind: suspend (ShortcutAction, Int, ShortcutConflictResolution) -> ShortcutBindResult,
    onClear: suspend (ShortcutAction) -> Unit,
    onReset: suspend (ShortcutAction, ShortcutConflictResolution) -> ShortcutBindResult,
    onMessage: (String) -> Unit,
) {
    var step by remember(action) { mutableStateOf<ShortcutDialogStep>(ShortcutDialogStep.Actions) }
    var validationMessage by remember(action) { mutableStateOf<String?>(null) }
    var saving by remember(action) { mutableStateOf(false) }
    // 录制菜单键等快捷键会在 KeyDown 时立刻处理，需吞掉同一按键后续 KeyUp，避免透传触发父级 onTvMenuKey。
    var swallowedKeyCode by remember(action) { mutableStateOf<Int?>(null) }
    var pendingDismissOnKeyUp by remember(action) { mutableStateOf(false) }

    val primaryActionFocus = remember { FocusRequester() }
    val captureFocus = remember { FocusRequester() }
    val conflictPrimaryFocus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()

    val isDefault = shortcuts.isDefault(action)
    val isBound = shortcuts.isBound(action)

    LaunchedEffect(step) {
        when (step) {
            ShortcutDialogStep.Actions -> primaryActionFocus.requestFocus()
            ShortcutDialogStep.Listening -> {
                swallowedKeyCode = null
                captureFocus.requestFocus()
            }
            is ShortcutDialogStep.Conflict -> conflictPrimaryFocus.requestFocus()
        }
    }

    LaunchedEffect(pendingDismissOnKeyUp) {
        if (pendingDismissOnKeyUp) {
            delay(400)
            onDismiss()
        }
    }

    fun finishSavingAndDismiss(keyCode: Int? = null) {
        if (keyCode != null && swallowedKeyCode == keyCode) {
            pendingDismissOnKeyUp = true
        } else {
            onDismiss()
        }
    }

    fun handleCapturedKey(keyCode: Int) {
        if (saving) return
        saving = true
        validationMessage = null
        scope.launch {
            try {
                when (val result = onBind(action, keyCode, ShortcutConflictResolution.Reject)) {
                    ShortcutBindResult.Saved -> {
                        finishSavingAndDismiss(keyCode)
                    }
                    is ShortcutBindResult.InvalidKey -> {
                        validationMessage = result.reason
                    }
                    is ShortcutBindResult.Conflict -> {
                        step = ShortcutDialogStep.Conflict(
                            targetKeyCode = keyCode,
                            conflictingAction = result.conflictingAction,
                            canSwap = result.canSwap,
                            fromReset = false,
                        )
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                validationMessage = "保存快捷键失败，请重试"
            } finally {
                saving = false
            }
        }
    }

    fun resolveConflict(resolution: ShortcutConflictResolution) {
        val currentConflict = step as? ShortcutDialogStep.Conflict ?: return
        if (saving) return
        saving = true
        validationMessage = null
        scope.launch {
            try {
                val result = if (currentConflict.fromReset) {
                    onReset(action, resolution)
                } else {
                    onBind(action, currentConflict.targetKeyCode, resolution)
                }
                when (result) {
                    ShortcutBindResult.Saved -> onDismiss()
                    is ShortcutBindResult.InvalidKey -> {
                        validationMessage = result.reason
                        step = ShortcutDialogStep.Actions
                    }
                    is ShortcutBindResult.Conflict -> {
                        onMessage("目标按键冲突无法自动处理，请重选按键")
                        step = ShortcutDialogStep.Actions
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                onMessage("更新快捷键失败，请重试")
            } finally {
                saving = false
            }
        }
    }

    TvDialog(
        visible = true,
        onDismissRequest = {
            if (saving || pendingDismissOnKeyUp) return@TvDialog
            when (step) {
                ShortcutDialogStep.Listening,
                is ShortcutDialogStep.Conflict -> {
                    validationMessage = null
                    step = ShortcutDialogStep.Actions
                }
                ShortcutDialogStep.Actions -> onDismiss()
            }
        },
        title = when (step) {
            ShortcutDialogStep.Actions -> action.title
            ShortcutDialogStep.Listening -> "录制按键 · ${action.title}"
            is ShortcutDialogStep.Conflict -> "按键冲突"
        },
        icon = TvIcons.Keyboard,
        width = 500.dp,
        dismissible = !saving && !pendingDismissOnKeyUp,
        onPreviewKeyEvent = { event ->
            val keyCode = event.nativeKeyEvent.keyCode
            when {
                swallowedKeyCode != null && keyCode == swallowedKeyCode -> {
                    if (event.type == KeyEventType.KeyUp) {
                        swallowedKeyCode = null
                        if (pendingDismissOnKeyUp) onDismiss()
                    }
                    true
                }
                pendingDismissOnKeyUp -> true
                step == ShortcutDialogStep.Listening -> {
                    when {
                        event.key == Key.Back && !saving -> false
                        event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0 -> {
                            swallowedKeyCode = keyCode
                            handleCapturedKey(keyCode)
                            true
                        }
                        else -> true
                    }
                }
                else -> false
            }
        },
        content = {
            when (val current = step) {
                ShortcutDialogStep.Actions -> {
                    Text(
                        text = "${action.scope.title} · ${action.description}",
                        color = TvColors.TextSecondary,
                        style = TvType.body,
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(TvColors.GlassSunken, TvInputShape)
                            .padding(TvSpacing.md),
                        verticalArrangement = Arrangement.spacedBy(TvSpacing.sm),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("当前按键", color = TvColors.TextSecondary, style = TvType.meta)
                            ShortcutKeyBadge(
                                text = shortcuts.badgeText(action),
                                customized = !isDefault,
                                bound = isBound,
                                onLightSurface = false,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("默认按键", color = TvColors.TextSecondary, style = TvType.meta)
                            // 与「当前按键」共用键帽徽章，保证两行键值右缘对齐。
                            ShortcutKeyBadge(
                                text = shortcutKeyLabel(action.defaultKeyCode),
                                customized = false,
                                bound = true,
                                onLightSurface = false,
                            )
                        }
                        if (action.defaultAliasKeyCode != null) {
                            Text(
                                text = "保持默认时同时响应「${shortcutKeyLabel(action.defaultAliasKeyCode)}」。",
                                color = TvColors.TextMuted,
                                style = TvType.caption,
                            )
                        }
                    }
                    validationMessage?.let { message ->
                        Text(message, color = TvColors.Error, style = TvType.meta)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(TvSpacing.xs)) {
                        TvMenuItem(
                            icon = TvIcons.Keyboard,
                            label = "更换按键",
                            focusRequester = primaryActionFocus,
                            onClick = {
                                validationMessage = null
                                step = ShortcutDialogStep.Listening
                            },
                        )
                        if (isBound) {
                            TvMenuItem(
                                icon = TvIcons.X,
                                label = "清空绑定",
                                onClick = {
                                    if (saving) return@TvMenuItem
                                    saving = true
                                    scope.launch {
                                        try {
                                            onClear(action)
                                            onDismiss()
                                        } catch (error: CancellationException) {
                                            throw error
                                        } catch (_: Exception) {
                                            validationMessage = "清空绑定失败，请重试"
                                        } finally {
                                            saving = false
                                        }
                                    }
                                },
                            )
                        }
                        if (!isDefault) {
                            TvMenuItem(
                                icon = TvIcons.RefreshCw,
                                label = "恢复默认",
                                onClick = {
                                    if (saving) return@TvMenuItem
                                    saving = true
                                    validationMessage = null
                                    scope.launch {
                                        try {
                                            when (val result = onReset(action, ShortcutConflictResolution.Reject)) {
                                                ShortcutBindResult.Saved -> onDismiss()
                                                is ShortcutBindResult.InvalidKey -> validationMessage = result.reason
                                                is ShortcutBindResult.Conflict -> {
                                                    step = ShortcutDialogStep.Conflict(
                                                        targetKeyCode = action.defaultKeyCode,
                                                        conflictingAction = result.conflictingAction,
                                                        canSwap = result.canSwap,
                                                        fromReset = true,
                                                    )
                                                }
                                            }
                                        } catch (error: CancellationException) {
                                            throw error
                                        } catch (_: Exception) {
                                            validationMessage = "恢复默认失败，请重试"
                                        } finally {
                                            saving = false
                                        }
                                    }
                                },
                            )
                        }
                    }
                }

                ShortcutDialogStep.Listening -> {
                    val ruleHint = if (action.allowDpadDirection) {
                        "可绑定方向键、菜单键、媒体键或外接键盘按键；返回键与确认键保留给系统。"
                    } else {
                        "可绑定菜单键、功能键或外接键盘按键；方向键、返回键与确认键不可绑定。"
                    }
                    Text(ruleHint, color = TvColors.TextSecondary, style = TvType.meta)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("shortcut-capture-box")
                            .focusRequester(captureFocus)
                            .focusable()
                            .background(TvColors.AccentSoft, TvControlShape)
                            .border(BorderStroke(1.5.dp, TvColors.Accent), TvControlShape)
                            .padding(horizontal = TvSpacing.lg, vertical = TvSpacing.xl),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(TvSpacing.sm),
                        ) {
                            Icon(
                                imageVector = TvIcons.Keyboard,
                                contentDescription = null,
                                tint = TvColors.Accent,
                                modifier = Modifier.size(30.dp),
                            )
                            Text(
                                text = "请按下要绑定的按键",
                                color = TvColors.TextPrimary,
                                style = TvType.rowTitle,
                            )
                            Text(
                                text = "按返回键退出录制",
                                color = TvColors.TextSecondary,
                                style = TvType.meta,
                            )
                        }
                    }
                    validationMessage?.let { message ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(TvSpacing.xs),
                        ) {
                            Icon(
                                imageVector = TvIcons.AlertTriangle,
                                contentDescription = null,
                                tint = TvColors.Error,
                                modifier = Modifier.size(TvSizes.icon),
                            )
                            Text(message, color = TvColors.Error, style = TvType.meta)
                        }
                    }
                }

                is ShortcutDialogStep.Conflict -> {
                    val keyName = shortcutKeyLabel(current.targetKeyCode)
                    Text(
                        text = "「$keyName」已在「${action.scope.title}」中分配给「${current.conflictingAction.title}」。",
                        color = TvColors.TextPrimary,
                        style = TvType.body,
                    )
                    Text(
                        text = if (current.canSwap) {
                            "你可以互换两者的按键，或将该按键改绑至此操作并清空原有绑定。"
                        } else {
                            "原操作不支持接收当前操作的按键，无法互换；若继续将改绑至此操作并清空原有绑定。"
                        },
                        color = TvColors.TextSecondary,
                        style = TvType.meta,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(TvSpacing.xs)) {
                        if (current.canSwap) {
                            TvMenuItem(
                                icon = TvIcons.ArrowUpDown,
                                label = "互换按键",
                                focusRequester = conflictPrimaryFocus,
                                onClick = { resolveConflict(ShortcutConflictResolution.Swap) },
                            )
                        }
                        TvMenuItem(
                            icon = TvIcons.Check,
                            label = "覆盖并清空原绑定",
                            focusRequester = if (current.canSwap) null else conflictPrimaryFocus,
                            onClick = { resolveConflict(ShortcutConflictResolution.ReplaceAndClearConflict) },
                        )
                    }
                }
            }
        },
        actions = {
            when (step) {
                ShortcutDialogStep.Actions -> {
                    TvActionButton(
                        icon = null,
                        label = "关闭",
                        onClick = onDismiss,
                        labelMode = TvLabelMode.Always,
                    )
                }
                ShortcutDialogStep.Listening -> {
                    TvActionButton(
                        icon = TvIcons.ArrowLeft,
                        label = "取消录制",
                        onClick = {
                            validationMessage = null
                            step = ShortcutDialogStep.Actions
                        },
                        labelMode = TvLabelMode.Always,
                        modifier = Modifier.focusProperties { canFocus = false },
                    )
                }
                is ShortcutDialogStep.Conflict -> {
                    TvActionButton(
                        icon = null,
                        label = "返回重选",
                        onClick = {
                            validationMessage = null
                            step = ShortcutDialogStep.Actions
                        },
                        labelMode = TvLabelMode.Always,
                    )
                }
            }
        },
    )
}

private fun shortcutActionIcon(action: ShortcutAction): ImageVector = when (action) {
    ShortcutAction.BrowserMenu -> TvIcons.List
    ShortcutAction.BrowserHome -> TvIcons.ArrowUpToLine
    ShortcutAction.BrowserPageUp -> TvIcons.ChevronUp
    ShortcutAction.BrowserPageDown -> TvIcons.ChevronDown
    ShortcutAction.VideoPlayPause -> TvIcons.Play
    ShortcutAction.VideoScreenshot -> TvIcons.Camera
    ShortcutAction.VideoRewind -> TvIcons.Rewind
    ShortcutAction.VideoFastForward -> TvIcons.FastForward
    ShortcutAction.VideoEpisodes -> TvIcons.Film
    ShortcutAction.ImagePrevious -> TvIcons.ChevronLeft
    ShortcutAction.ImageNext -> TvIcons.ChevronRight
    ShortcutAction.ImageInfo -> TvIcons.Image
    ShortcutAction.TextPageUp -> TvIcons.ChevronUp
    ShortcutAction.TextPageDown -> TvIcons.ChevronDown
    ShortcutAction.TextInfo -> TvIcons.FileText
    ShortcutAction.AudioQueue -> TvIcons.Music
}
