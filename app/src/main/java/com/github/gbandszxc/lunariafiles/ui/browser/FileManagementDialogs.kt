package com.github.gbandszxc.lunariafiles.ui.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.persistence.RecycledFile
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutAction
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvActionTone
import com.github.gbandszxc.lunariafiles.ui.components.TvDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvMenuItem
import com.github.gbandszxc.lunariafiles.ui.components.TvProgressBar
import com.github.gbandszxc.lunariafiles.ui.components.TvSpinner
import com.github.gbandszxc.lunariafiles.ui.components.TvTextField
import com.github.gbandszxc.lunariafiles.ui.components.onShortcutKey
import com.github.gbandszxc.lunariafiles.ui.main.MainFocusNavigation
import com.github.gbandszxc.lunariafiles.ui.theme.LocalAppShortcuts
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.viewmodel.ClipboardFile
import java.text.DateFormat
import java.util.Date

internal data class FileMenuAction(val label: String, val icon: ImageVector, val run: () -> Unit)
internal data class FileConfirmation(val title: String, val body: String, val action: String, val run: () -> Unit)

@Composable
internal fun FileActionsDialog(
    title: String,
    options: List<FileMenuAction>,
    description: String? = null,
    icon: ImageVector = TvIcons.Folder,
    selectionCount: Int = 0,
    width: Dp = 460.dp,
    onDismiss: () -> Unit,
) {
    val first = remember { FocusRequester() }
    TvDialog(
        visible = true,
        onDismissRequest = onDismiss,
        title = title,
        icon = icon,
        titleMaxLines = 2,
        width = width,
        titleTrailing = if (selectionCount > 0) {
            { Text("已选 $selectionCount 项", color = TvColors.TextSecondary, style = TvType.meta, maxLines = 1) }
        } else null,
        content = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(vertical = TvSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(TvSpacing.md),
            ) {
                if (description != null) {
                    Text(
                        text = description,
                        color = TvColors.TextSecondary,
                        style = TvType.body,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                options.chunked(2).forEachIndexed { row, pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(TvSpacing.md)) {
                        pair.forEachIndexed { column, action ->
                            TvMenuItem(
                                icon = action.icon,
                                label = action.label,
                                focusRequester = first.takeIf { row == 0 && column == 0 },
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    onDismiss()
                                    action.run()
                                },
                            )
                        }
                    }
                }
            }
            LaunchedEffect(Unit) { first.requestFocus() }
        },
        actions = { FileCancelButton(onDismiss) },
    )
}

@Composable
internal fun FileConfirmationDialog(request: FileConfirmation, onDismiss: () -> Unit) {
    val cancel = remember { FocusRequester() }
    TvDialog(true, onDismiss, request.title, icon = TvIcons.Trash2, content = {
        FileDialogText(request.body)
        LaunchedEffect(Unit) { cancel.requestFocus() }
    }, actions = {
        FileCancelButton(onDismiss, cancel)
        TvActionButton(
            icon = TvIcons.Trash2,
            label = request.action,
            onClick = {
                onDismiss()
                request.run()
            },
            labelMode = TvLabelMode.Always,
            tone = TvActionTone.Destructive,
        )
    })
}

@Composable
internal fun FileInputDialog(
    title: String,
    label: String,
    action: String,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
    initial: String = "",
    placeholder: String = "",
    message: String? = null,
    icon: ImageVector = TvIcons.Archive,
    error: String? = null,
    submitting: Boolean = false,
    focusInput: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text,
    onValueChanged: (() -> Unit)? = null,
    valid: (String) -> Boolean = String::isNotBlank,
) {
    var value by remember { mutableStateOf(initial) }
    val inputFocus = remember { FocusRequester() }
    val cancelFocus = remember { FocusRequester() }
    val submitFocus = remember { FocusRequester() }
    val canSubmit = !submitting && valid(value)
    TvDialog(
        visible = true,
        onDismissRequest = { if (!submitting) onDismiss() },
        title = title,
        icon = icon,
        dismissible = !submitting,
        content = {
            message?.let {
                FileDialogText(it)
                Spacer(Modifier.height(TvSpacing.sm))
            }
            TvTextField(
                value = value,
                onValueChange = {
                    value = it
                    onValueChanged?.invoke()
                },
                label = label,
                placeholder = placeholder,
                enabled = !submitting,
                keyboardType = keyboard,
                imeAction = ImeAction.Done,
                visualTransformation = if (keyboard == KeyboardType.Password) PasswordVisualTransformation() else VisualTransformation.None,
                containerModifier = Modifier.onPreviewKeyEvent { event ->
                    when (event.key) {
                        Key.DirectionDown -> {
                            if (event.type == KeyEventType.KeyUp) {
                                runCatching { (if (canSubmit) submitFocus else cancelFocus).requestFocus() }
                            }
                            true
                        }
                        Key.DirectionUp -> true
                        else -> false
                    }
                },
                modifier = Modifier
                    .focusRequester(inputFocus)
                    .focusProperties { down = if (canSubmit) submitFocus else cancelFocus },
            )
            error?.let {
                Spacer(Modifier.height(TvSpacing.sm))
                Text(it, color = TvColors.Error, style = TvType.meta)
            }
            LaunchedEffect(Unit) {
                (if (focusInput) inputFocus else cancelFocus).requestFocus()
            }
        },
        actions = {
            if (submitting) {
                TvSpinner(modifier = Modifier.progressSemantics(), size = 18.dp)
            }
            TvActionButton(
                icon = TvIcons.X,
                label = "取消",
                onClick = onDismiss,
                enabled = !submitting,
                modifier = Modifier
                    .focusRequester(cancelFocus)
                    .focusProperties {
                        up = inputFocus
                        left = FocusRequester.Cancel
                        right = submitFocus
                        down = FocusRequester.Cancel
                    },
                labelMode = TvLabelMode.Always,
            )
            TvActionButton(
                icon = TvIcons.Check,
                label = action,
                enabled = canSubmit,
                tone = TvActionTone.Primary,
                labelMode = TvLabelMode.Always,
                modifier = Modifier
                    .focusRequester(submitFocus)
                    .focusProperties {
                        up = inputFocus
                        left = cancelFocus
                        right = FocusRequester.Cancel
                        down = FocusRequester.Cancel
                    },
                onClick = { onSubmit(value) },
            )
        },
    )
}

@Composable
internal fun FileClipboardDialog(
    entries: List<ClipboardFile>,
    destination: String?,
    onDismiss: () -> Unit,
    onPaste: (Set<FileHandle>) -> Unit,
) {
    var selected by remember(entries) { mutableStateOf(entries.mapTo(linkedSetOf()) { it.item.handle }.toSet()) }
    val first = remember { FocusRequester() }
    val paste = remember { FocusRequester() }
    TvDialog(true, onDismiss, "剪切板", icon = TvIcons.Clipboard, width = 500.dp, content = {
        FileDialogText(
            if (destination == null) "先进入目标目录，再打开剪切板粘贴。"
            else "粘贴到 $destination · 已选 ${selected.size} 项",
        )
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp),
            verticalArrangement = Arrangement.spacedBy(TvSpacing.xs),
        ) {
            itemsIndexed(entries, key = { _, entry -> entry.item.handle.sourceKey + "/" + entry.item.handle.path }) { index, entry ->
                val handle = entry.item.handle
                val checked = handle in selected
                TvMenuItem(
                    icon = if (checked) TvIcons.Check else if (entry.cut) TvIcons.Scissors else TvIcons.Copy,
                    label = entry.item.name,
                    trailing = if (entry.cut) "剪切" else "复制",
                    selected = checked,
                    modifier = Modifier.focusProperties {
                        if (index == 0) up = FocusRequester.Cancel
                        if (destination != null) {
                            right = paste
                            if (index == entries.lastIndex) down = paste
                        }
                    },
                    focusRequester = first.takeIf { index == 0 },
                    labelOverflow = TextOverflow.Ellipsis,
                    onClick = { selected = if (checked) selected - handle else selected + handle },
                )
            }
        }
        LaunchedEffect(Unit) {
            if (entries.isNotEmpty()) first.requestFocus()
        }
    }, actions = {
        FileCancelButton(onDismiss)
        if (destination != null) TvActionButton(
            icon = TvIcons.Clipboard,
            label = "确认粘贴",
            modifier = Modifier.focusRequester(paste),
            enabled = selected.isNotEmpty(),
            tone = TvActionTone.Primary,
            labelMode = TvLabelMode.Always,
            onClick = {
                onDismiss()
                onPaste(selected)
            },
        )
    })
}

@Composable
internal fun RecycleBinScreen(
    navigation: MainFocusNavigation,
    loading: Boolean,
    entries: List<RecycledFile>,
    days: Int,
    onBack: () -> Unit,
    onRestore: (RecycledFile) -> Unit,
    onDelete: (RecycledFile) -> Unit,
) {
    var menu by remember { mutableStateOf<RecycledFile?>(null) }
    var confirmation by remember { mutableStateOf<FileConfirmation?>(null) }
    val dateFormat = remember { DateFormat.getDateInstance(DateFormat.MEDIUM) }
    val shortcuts = LocalAppShortcuts.current
    SideEffect {
        navigation.contentAvailable = entries.isNotEmpty() && !loading
        navigation.canNavigateUp = false
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(TvSpacing.sm)) {
        BrowserToolbar(
            navigation = navigation,
            countText = if (loading) null else "${entries.size} 项",
            backLabel = "返回本机",
            onBack = onBack,
        ) { modifier ->
            Row(
                modifier.padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
            ) {
                Icon(TvIcons.Trash2, null, tint = TvColors.Accent, modifier = Modifier.size(16.dp))
                Text("回收站", color = TvColors.TextPrimary, style = TvType.label)
            }
        }
        if (loading) {
            LoadingPanel("正在读取回收站…")
        } else if (entries.isEmpty()) {
            EmptyState(
                icon = TvIcons.Trash2,
                title = "回收站为空",
                body = if (days == 0) "本机删除后立即清理。" else "本机删除的文件保留 $days 天。",
                modifier = Modifier.fillMaxWidth().height(240.dp),
            )
        } else {
            LazyColumn(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TvSpacing.xs)) {
                itemsIndexed(entries, key = { _, entry -> entry.id }) { index, entry ->
                    TvMenuItem(
                        icon = if (entry.directory) TvIcons.Folder else TvIcons.FileText,
                        label = entry.originalPath,
                        trailing = dateFormat.format(Date(entry.deletedAtMillis)),
                        focusRequester = navigation.content.takeIf { index == 0 },
                        labelOverflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .focusProperties { if (index == 0) up = navigation.back }
                            .onFocusChanged { if (it.isFocused) navigation.focusContent() }
                            .onShortcutKey(shortcuts.keyCode(ShortcutAction.BrowserMenu)) { menu = entry },
                        onClick = { menu = entry },
                    )
                }
            }
        }
    }
    menu?.let { entry ->
        FileActionsDialog(entry.name, listOf(
            FileMenuAction("还原", TvIcons.ArrowLeft) { onRestore(entry) },
            FileMenuAction("永久删除", TvIcons.Trash2) {
                confirmation = FileConfirmation("永久删除", "「${entry.name}」将永久删除，无法还原。", "永久删除") {
                    onDelete(entry)
                }
            },
        ), description = "原位置 本机 / ${entry.originalPath}") { menu = null }
    }
    confirmation?.let { FileConfirmationDialog(it) { confirmation = null } }
}

@Composable
internal fun FileBusyDialog(label: String) {
    TvDialog(true, {}, label, dismissible = false, content = { TvSpinner() }, actions = {})
}

@Composable
internal fun PackageDownloadDialog(name: String, percent: Int?, cancelling: Boolean, onCancel: () -> Unit) {
    val cancelFocus = remember { FocusRequester() }
    TvDialog(
        visible = true,
        onDismissRequest = onCancel,
        title = "下载安装包",
        icon = TvIcons.Archive,
        dismissible = !cancelling,
        content = {
            Text(name, color = TvColors.TextPrimary, style = TvType.body, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = TvSpacing.md),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
            ) {
                Text(
                    text = when {
                        cancelling -> "正在取消…"
                        percent == null -> "正在连接 SMB…"
                        percent == 100 -> "正在准备安装…"
                        else -> "正在下载…"
                    },
                    modifier = Modifier.weight(1f),
                    color = TvColors.TextSecondary,
                    style = TvType.meta,
                )
                if (cancelling || percent == null || percent == 100) {
                    TvSpinner(modifier = Modifier.progressSemantics(), size = 16.dp)
                } else {
                    Text("$percent%", color = TvColors.TextSecondary, style = TvType.meta)
                }
            }
            if (percent != null) {
                val fraction = percent / 100f
                TvProgressBar(fraction, Modifier.padding(top = TvSpacing.sm).progressSemantics(fraction))
            }
        },
        actions = {
            LaunchedEffect(Unit) { cancelFocus.requestFocus() }
            TvActionButton(
                icon = TvIcons.X,
                label = "取消",
                onClick = onCancel,
                enabled = !cancelling,
                modifier = Modifier.focusRequester(cancelFocus),
                labelMode = TvLabelMode.Always,
            )
        },
    )
}

@Composable
internal fun FileDialogText(text: String) {
    Text(text, color = TvColors.TextSecondary, style = TvType.body)
}

@Composable
internal fun FileCancelButton(onDismiss: () -> Unit, focus: FocusRequester? = null) {
    TvActionButton(
        icon = TvIcons.X,
        label = "取消",
        onClick = onDismiss,
        modifier = if (focus != null) Modifier.focusRequester(focus) else Modifier,
        labelMode = TvLabelMode.Always,
    )
}

internal fun selectedRange(items: List<FileItem>, start: FileHandle, end: FileHandle): List<FileItem> {
    val from = items.indexOfFirst { it.handle == start }
    val to = items.indexOfFirst { it.handle == end }
    if (from < 0 || to < 0) return emptyList()
    return items.subList(minOf(from, to), maxOf(from, to) + 1)
}
