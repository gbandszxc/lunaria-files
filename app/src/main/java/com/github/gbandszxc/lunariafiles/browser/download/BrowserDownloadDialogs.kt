package com.github.gbandszxc.lunariafiles.browser.download

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.gbandszxc.lunariafiles.data.SmbConnectionInfo
import com.github.gbandszxc.lunariafiles.data.persistence.ScreenshotDirectory
import com.github.gbandszxc.lunariafiles.domain.Formatters
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvActionTone
import com.github.gbandszxc.lunariafiles.ui.components.TvChip
import com.github.gbandszxc.lunariafiles.ui.components.TvDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvProgressBar
import com.github.gbandszxc.lunariafiles.ui.components.TvSpinner
import com.github.gbandszxc.lunariafiles.ui.components.TvTextField
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvControlShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvPanelShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvPillShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvSizes
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass

private const val DEFAULT_DOWNLOAD_DESTINATION_LABEL = "本机 / Download/LunariaBrowser"
private val DownloadsListMaxHeight = 330.dp

/**
 * 浏览器待确认下载请求参数，由 WebView / 光标菜单收集并在确认弹窗中交由用户确认文件名后入队。
 */
internal data class PendingBrowserDownloadPrompt(
    val url: String,
    val suggestedFileName: String,
    val mimeType: String,
    val contentLength: Long,
    val userAgent: String,
    val referer: String,
    val cookie: String,
)

/**
 * 格式化浏览器下载目标位置的人类可读标签（与主进程下载服务默认路径保持一致）。
 */
internal fun formatDownloadDestinationLabel(
    directory: ScreenshotDirectory?,
    connections: List<SmbConnectionInfo> = emptyList(),
): String {
    if (directory == null) return DEFAULT_DOWNLOAD_DESTINATION_LABEL
    val normalizedPath = directory.path.trim().trim('/')
    if (directory.sourceKey.isBlank() || directory.sourceKey == "local") {
        return if (normalizedPath.isEmpty()) DEFAULT_DOWNLOAD_DESTINATION_LABEL else "本机 / $normalizedPath"
    }
    val connectionId = directory.sourceKey.removePrefix("smb:")
    val connectionName = connections.firstOrNull { it.id == connectionId }?.name?.takeIf { it.isNotBlank() } ?: "网络共享"
    return if (normalizedPath.isEmpty()) connectionName else "$connectionName / $normalizedPath"
}

/**
 * TV 下载确认光学液态玻璃弹窗：
 * 支持修改文件名、查看文件大小/MIME 与保存位置，并默认聚焦「开始下载」。
 */
@Composable
internal fun BrowserDownloadConfirmDialog(
    prompt: PendingBrowserDownloadPrompt?,
    destinationLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (fileName: String) -> Unit,
) {
    if (prompt == null) return

    var fileName by remember(prompt) { mutableStateOf(prompt.suggestedFileName) }
    val trimmedName = fileName.trim()
    val canConfirm = trimmedName.isNotEmpty()

    val inputFocus = remember { FocusRequester() }
    val cancelFocus = remember { FocusRequester() }
    val confirmFocus = remember { FocusRequester() }

    LaunchedEffect(prompt) {
        runCatching { confirmFocus.requestFocus() }
    }

    val sizeSummary = remember(prompt.contentLength) {
        if (prompt.contentLength > 0L) Formatters.size(prompt.contentLength) else "大小未知"
    }
    val mimeSummary = remember(prompt.mimeType) {
        prompt.mimeType.ifBlank { "未知类型" }
    }
    val resolvedDestination = destinationLabel.ifBlank { DEFAULT_DOWNLOAD_DESTINATION_LABEL }

    TvDialog(
        visible = true,
        onDismissRequest = onDismiss,
        title = "下载文件",
        icon = TvIcons.Download,
        width = 500.dp,
        content = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(TvSpacing.md),
            ) {
                TvTextField(
                    value = fileName,
                    onValueChange = { fileName = it },
                    label = "文件名",
                    placeholder = "输入保存文件名",
                    imeAction = ImeAction.Done,
                    containerModifier = Modifier.onPreviewKeyEvent { event ->
                        when (event.key) {
                            Key.DirectionDown -> {
                                if (event.type == KeyEventType.KeyUp) {
                                    runCatching { (if (canConfirm) confirmFocus else cancelFocus).requestFocus() }
                                }
                                true
                            }
                            Key.DirectionUp -> true
                            else -> false
                        }
                    },
                    modifier = Modifier
                        .focusRequester(inputFocus)
                        .focusProperties {
                            up = FocusRequester.Cancel
                            down = if (canConfirm) confirmFocus else cancelFocus
                        },
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .tvLiquidGlass(TvControlShape, tint = TvColors.GlassItem, drawRim = false)
                        .padding(horizontal = TvSpacing.md, vertical = TvSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(TvSpacing.xs),
                ) {
                    DownloadMetaLine(
                        icon = TvIcons.File,
                        text = "$sizeSummary · $mimeSummary",
                    )
                    DownloadMetaLine(
                        icon = TvIcons.Folder,
                        text = "保存位置：$resolvedDestination",
                    )
                    Text(
                        text = prompt.url,
                        color = TvColors.TextMuted,
                        style = TvType.caption,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        actions = {
            TvActionButton(
                icon = TvIcons.X,
                label = "取消",
                onClick = onDismiss,
                labelMode = TvLabelMode.Always,
                modifier = Modifier
                    .focusRequester(cancelFocus)
                    .focusProperties {
                        up = inputFocus
                        left = FocusRequester.Cancel
                        right = confirmFocus
                        down = FocusRequester.Cancel
                    },
            )
            TvActionButton(
                icon = TvIcons.Download,
                label = "开始下载",
                onClick = { onConfirm(trimmedName) },
                enabled = canConfirm,
                tone = TvActionTone.Primary,
                labelMode = TvLabelMode.Always,
                modifier = Modifier
                    .focusRequester(confirmFocus)
                    .focusProperties {
                        up = inputFocus
                        left = cancelFocus
                        right = FocusRequester.Cancel
                        down = FocusRequester.Cancel
                    },
            )
        },
    )
}

/**
 * TV 下载管理光学液态玻璃弹窗：
 * 展示进行中与历史会话任务卡片、进度条、目标位置徽章、失败原因与遥控器可聚焦操作。
 */
@Composable
internal fun BrowserDownloadsDialog(
    visible: Boolean,
    tasks: List<BrowserDownloadTask>,
    onDismissRequest: () -> Unit,
    onCancelTask: (id: String) -> Unit,
    onRetryTask: (BrowserDownloadTask) -> Unit,
    onInstallTask: (BrowserDownloadTask) -> Unit,
    onLocateTask: (BrowserDownloadTask) -> Unit,
) {
    if (!visible) return

    val firstTaskFocus = remember { FocusRequester() }
    val closeFocus = remember { FocusRequester() }
    var focusedTaskId by remember { mutableStateOf<String?>(null) }

    val activeCount = remember(tasks) {
        tasks.count { it.status == BrowserDownloadStatus.Queued || it.status == BrowserDownloadStatus.Downloading }
    }

    LaunchedEffect(visible) {
        runCatching {
            if (tasks.isNotEmpty()) firstTaskFocus.requestFocus() else closeFocus.requestFocus()
        }
    }

    TvDialog(
        visible = true,
        onDismissRequest = onDismissRequest,
        title = "下载管理",
        icon = TvIcons.Download,
        width = 640.dp,
        titleTrailing = {
            val summary = when {
                tasks.isEmpty() -> null
                activeCount > 0 -> "进行中 $activeCount · 共 ${tasks.size} 项"
                else -> "${tasks.size} 项"
            }
            if (summary != null) {
                Text(
                    text = summary,
                    color = TvColors.TextSecondary,
                    style = TvType.meta,
                    maxLines = 1,
                )
            }
        },
        content = {
            if (tasks.isEmpty()) {
                DownloadsEmptyState()
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = DownloadsListMaxHeight),
                    verticalArrangement = Arrangement.spacedBy(TvSpacing.sm),
                ) {
                    itemsIndexed(tasks, key = { _, task -> task.id }) { index, task ->
                        DownloadTaskCard(
                            task = task,
                            isFirst = index == 0,
                            isLast = index == tasks.lastIndex,
                            firstTaskFocus = firstTaskFocus,
                            closeFocus = closeFocus,
                            isFocusedTask = focusedTaskId == task.id,
                            onTaskFocused = { focusedTaskId = task.id },
                            onCancelTask = { onCancelTask(task.id) },
                            onRetryTask = { onRetryTask(task) },
                            onInstallTask = { onInstallTask(task) },
                            onLocateTask = { onLocateTask(task) },
                        )
                    }
                }
            }
        },
        actions = {
            TvActionButton(
                icon = TvIcons.X,
                label = "关闭",
                onClick = onDismissRequest,
                labelMode = TvLabelMode.Always,
                modifier = Modifier
                    .focusRequester(closeFocus)
                    .onFocusChanged { if (it.isFocused) focusedTaskId = null }
                    .focusProperties {
                        left = FocusRequester.Cancel
                        right = FocusRequester.Cancel
                        down = FocusRequester.Cancel
                        if (tasks.isEmpty()) up = FocusRequester.Cancel
                    },
            )
        },
    )
}

@Composable
private fun DownloadTaskCard(
    task: BrowserDownloadTask,
    isFirst: Boolean,
    isLast: Boolean,
    firstTaskFocus: FocusRequester,
    closeFocus: FocusRequester,
    isFocusedTask: Boolean,
    onTaskFocused: () -> Unit,
    onCancelTask: () -> Unit,
    onRetryTask: () -> Unit,
    onInstallTask: () -> Unit,
    onLocateTask: () -> Unit,
) {
    val primaryFocus = remember(task.id) { FocusRequester() }
    val secondaryFocus = remember(task.id) { FocusRequester() }

    LaunchedEffect(task.status, task.isInstallablePackage) {
        if (isFocusedTask) {
            runCatching { primaryFocus.requestFocus() }
        }
    }

    val destinationText = task.targetLabel.ifBlank {
        if (task.targetSourceKey == "local") DEFAULT_DOWNLOAD_DESTINATION_LABEL else "网络共享"
    }
    val progressPercent = task.progressFraction?.let { (it * 100f).toInt().coerceIn(0, 100) }
    val isActive = task.status == BrowserDownloadStatus.Queued || task.status == BrowserDownloadStatus.Downloading
    val statusBadgeText = if (task.status == BrowserDownloadStatus.Downloading && progressPercent != null) {
        "${task.status.label} $progressPercent%"
    } else {
        task.status.label
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .tvLiquidGlass(
                shape = TvPanelShape,
                tint = TvColors.GlassItem,
                rimColor = TvColors.OutlineVariant,
            )
            .padding(TvSpacing.md),
        verticalArrangement = Arrangement.spacedBy(TvSpacing.sm),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
        ) {
            Icon(
                imageVector = TvIcons.File,
                contentDescription = null,
                tint = TvColors.Accent,
                modifier = Modifier.size(TvSizes.icon),
            )
            Text(
                text = task.fileName,
                modifier = Modifier.weight(1f),
                color = TvColors.TextPrimary,
                style = TvType.rowTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            TvChip(text = destinationText)
            DownloadStatusBadge(
                status = task.status,
                text = statusBadgeText,
            )
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(TvSpacing.xs),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
            ) {
                if (task.status == BrowserDownloadStatus.Queued ||
                    (task.status == BrowserDownloadStatus.Downloading && task.progressFraction == null)
                ) {
                    TvSpinner(size = 16.dp)
                }
                Text(
                    text = formatTaskProgressSummary(task, progressPercent),
                    modifier = Modifier.weight(1f),
                    color = TvColors.TextSecondary,
                    style = TvType.meta,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val barProgress = when (task.status) {
                BrowserDownloadStatus.Completed -> 1f
                BrowserDownloadStatus.Queued,
                BrowserDownloadStatus.Downloading,
                BrowserDownloadStatus.Failed,
                BrowserDownloadStatus.Cancelled,
                -> task.progressFraction ?: 0f
            }
            TvProgressBar(
                progress = barProgress,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (task.status == BrowserDownloadStatus.Failed) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
            ) {
                Icon(
                    imageVector = TvIcons.AlertTriangle,
                    contentDescription = null,
                    tint = TvColors.Error,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = task.errorMessage?.takeIf { it.isNotBlank() } ?: "下载失败",
                    color = TvColors.Error,
                    style = TvType.caption,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val basePrimaryModifier = Modifier
                .then(if (isFirst) Modifier.focusRequester(firstTaskFocus) else Modifier)
                .focusRequester(primaryFocus)
                .onFocusChanged { if (it.isFocused) onTaskFocused() }

            when {
                isActive -> {
                    TvActionButton(
                        icon = TvIcons.X,
                        label = "取消",
                        onClick = onCancelTask,
                        compact = true,
                        tone = TvActionTone.Destructive,
                        labelMode = TvLabelMode.Always,
                        modifier = basePrimaryModifier.focusProperties {
                            left = FocusRequester.Cancel
                            right = FocusRequester.Cancel
                            if (isFirst) up = FocusRequester.Cancel
                            if (isLast) down = closeFocus
                        },
                    )
                }
                task.status == BrowserDownloadStatus.Failed || task.status == BrowserDownloadStatus.Cancelled -> {
                    TvActionButton(
                        icon = TvIcons.RefreshCw,
                        label = "重试",
                        onClick = onRetryTask,
                        compact = true,
                        tone = TvActionTone.Primary,
                        labelMode = TvLabelMode.Always,
                        modifier = basePrimaryModifier.focusProperties {
                            left = FocusRequester.Cancel
                            right = FocusRequester.Cancel
                            if (isFirst) up = FocusRequester.Cancel
                            if (isLast) down = closeFocus
                        },
                    )
                }
                task.status == BrowserDownloadStatus.Completed -> {
                    val canLocate = !task.savedFilePath.isNullOrBlank()
                    if (task.isInstallablePackage) {
                        TvActionButton(
                            icon = TvIcons.Archive,
                            label = "安装",
                            onClick = onInstallTask,
                            compact = true,
                            tone = TvActionTone.Primary,
                            labelMode = TvLabelMode.Always,
                            modifier = basePrimaryModifier.focusProperties {
                                left = FocusRequester.Cancel
                                right = secondaryFocus
                                if (isFirst) up = FocusRequester.Cancel
                                if (isLast) down = closeFocus
                            },
                        )
                        TvActionButton(
                            icon = TvIcons.Locate,
                            label = "定位文件",
                            onClick = onLocateTask,
                            enabled = canLocate,
                            compact = true,
                            labelMode = TvLabelMode.Always,
                            modifier = Modifier
                                .focusRequester(secondaryFocus)
                                .onFocusChanged { if (it.isFocused) onTaskFocused() }
                                .focusProperties {
                                    left = primaryFocus
                                    right = FocusRequester.Cancel
                                    if (isFirst) up = FocusRequester.Cancel
                                    if (isLast) down = closeFocus
                                },
                        )
                    } else {
                        TvActionButton(
                            icon = TvIcons.Locate,
                            label = "定位文件",
                            onClick = onLocateTask,
                            enabled = canLocate,
                            compact = true,
                            labelMode = TvLabelMode.Always,
                            modifier = basePrimaryModifier.focusProperties {
                                left = FocusRequester.Cancel
                                right = FocusRequester.Cancel
                                if (isFirst) up = FocusRequester.Cancel
                                if (isLast) down = closeFocus
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadStatusBadge(
    status: BrowserDownloadStatus,
    text: String,
) {
    if (status == BrowserDownloadStatus.Failed) {
        Box(
            modifier = Modifier
                .background(TvColors.GlassRed, TvPillShape)
                .border(0.75.dp, TvColors.GlassRedRim, TvPillShape)
                .padding(horizontal = 8.dp, vertical = 3.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                color = TvColors.Error,
                style = TvType.caption,
                maxLines = 1,
            )
        }
    } else {
        TvChip(
            text = text,
            accent = status == BrowserDownloadStatus.Completed || status == BrowserDownloadStatus.Downloading,
        )
    }
}

@Composable
private fun DownloadsEmptyState() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .tvLiquidGlass(TvPanelShape, tint = TvColors.GlassItem)
            .padding(horizontal = TvSpacing.xl, vertical = TvSpacing.xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(TvSpacing.sm),
    ) {
        Icon(
            imageVector = TvIcons.Download,
            contentDescription = null,
            tint = TvColors.Accent,
            modifier = Modifier.size(28.dp),
        )
        Text(
            text = "暂无下载任务",
            color = TvColors.TextPrimary,
            style = TvType.rowTitle,
        )
        Text(
            text = "网页中的下载任务将在此处实时显示进度，支持保存到本机或网络共享。",
            color = TvColors.TextSecondary,
            style = TvType.meta,
        )
    }
}

@Composable
private fun DownloadMetaLine(
    icon: ImageVector,
    text: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = TvColors.TextSecondary,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = text,
            color = TvColors.TextSecondary,
            style = TvType.meta,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun formatTaskProgressSummary(task: BrowserDownloadTask, progressPercent: Int?): String {
    val downloadedText = Formatters.size(task.downloadedBytes.coerceAtLeast(0L))
    return when (task.status) {
        BrowserDownloadStatus.Queued -> "等待开始下载…"
        BrowserDownloadStatus.Downloading -> when {
            task.totalBytes > 0L && progressPercent != null ->
                "$downloadedText / ${Formatters.size(task.totalBytes)} ($progressPercent%)"
            task.downloadedBytes > 0L -> "$downloadedText / 大小未知"
            else -> "正在连接服务器…"
        }
        BrowserDownloadStatus.Completed -> {
            val totalSize = task.totalBytes.takeIf { it > 0L } ?: task.downloadedBytes
            if (totalSize > 0L) "已保存 · ${Formatters.size(totalSize)}" else "已保存"
        }
        BrowserDownloadStatus.Failed -> when {
            task.totalBytes > 0L -> "$downloadedText / ${Formatters.size(task.totalBytes)}"
            task.downloadedBytes > 0L -> "已接收 $downloadedText"
            else -> "尚未接收数据"
        }
        BrowserDownloadStatus.Cancelled -> if (task.downloadedBytes > 0L) {
            "已取消 · 已下载 $downloadedText"
        } else {
            "任务已取消"
        }
    }
}
