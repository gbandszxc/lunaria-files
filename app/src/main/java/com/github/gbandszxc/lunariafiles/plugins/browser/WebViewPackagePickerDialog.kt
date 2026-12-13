package com.github.gbandszxc.lunariafiles.plugins.browser

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.github.gbandszxc.lunariafiles.R
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.FileSource
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.data.SmbConnectionInfo
import com.github.gbandszxc.lunariafiles.data.SmbFileSource
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.data.UnsupportedPackageContents
import com.github.gbandszxc.lunariafiles.data.cleanInterruptedPackageDownload
import com.github.gbandszxc.lunariafiles.data.installAndroidPackage
import com.github.gbandszxc.lunariafiles.data.isAndroidPackage
import com.github.gbandszxc.lunariafiles.data.persistence.canManageLocalFiles
import com.github.gbandszxc.lunariafiles.domain.Formatters
import com.github.gbandszxc.lunariafiles.ui.browser.PackageDownloadDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvActionTone
import com.github.gbandszxc.lunariafiles.ui.components.TvChip
import com.github.gbandszxc.lunariafiles.ui.components.TvDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvMenuItem
import com.github.gbandszxc.lunariafiles.ui.components.TvSpinner
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvPanelShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvSizes
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private data class PickerLocation(val sourceKey: String, val path: String)

private enum class PickerZone { Source, Content }

private sealed interface PendingPickerFocus {
    data object None : PendingPickerFocus
    data object Initial : PendingPickerFocus
    data object RightPane : PendingPickerFocus
    data class RestoreChild(val path: String) : PendingPickerFocus
}

private data class PickerPackageProgress(
    val name: String,
    val isSmb: Boolean,
    val percent: Int? = null,
    val cancelling: Boolean = false,
)

private fun FocusRequester.tryRequestFocus(): Boolean =
    runCatching { requestFocus() }.getOrDefault(false)

/**
 * 双栏安装包选择器（支持本机存储与 SMB 共享中的 `.apk / .apks / .apkm / .xapk`），
 * 选中后自动校验包名、版本、架构与签名一致性并引导安全安装。
 */
@Composable
internal fun WebViewPackagePickerDialog(
    connections: List<SmbConnectionInfo>,
    connectionsLoaded: Boolean,
    currentDiagnostics: WebViewDiagnostics?,
    onNotify: (String) -> Unit,
    onInstalled: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val sourcesGroupFocus = remember { FocusRequester() }
    val localSourceFocus = remember { FocusRequester() }
    val smbSourceFocus = remember(connections) { connections.associate { "smb:${it.id}" to FocusRequester() } }
    val sourceListState = rememberLazyListState()

    val itemsGroupFocus = remember { FocusRequester() }
    val lastFocusedItemFocus = remember { FocusRequester() }
    val parentFocus = remember { FocusRequester() }
    val accessFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }
    val firstItemFocus = remember { FocusRequester() }
    val restoredChildFocus = remember { FocusRequester() }
    val closeFocus = remember { FocusRequester() }

    var selected by remember { mutableStateOf(PickerLocation("local", "")) }
    var pendingFocus by remember { mutableStateOf<PendingPickerFocus>(PendingPickerFocus.Initial) }
    var lastFocusedZone by remember { mutableStateOf(PickerZone.Source) }
    var focusedSourceKey by remember { mutableStateOf<String?>(null) }
    var reloadToken by remember { mutableIntStateOf(0) }
    var restoreTarget by remember { mutableStateOf<Pair<PickerLocation, String>?>(null) }
    var focusedItemIndex by remember(selected, reloadToken) { mutableIntStateOf(-1) }

    val isLocal = selected.sourceKey == "local"
    val connection = connections.firstOrNull { "smb:${it.id}" == selected.sourceKey }
    val activeSmbSource = remember(connection) { connection?.let(::SmbFileSource) }
    DisposableEffect(activeSmbSource) {
        onDispose {
            activeSmbSource?.let { source ->
                CoroutineScope(Dispatchers.IO).launch { runCatching { source.close() } }
            }
        }
    }

    var localAccess by remember { mutableStateOf(canManageLocalFiles(context)) }
    val accessLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        localAccess = canManageLocalFiles(context)
    }
    val legacyAccessLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        localAccess = granted
    }

    var entries by remember(selected, connection, connectionsLoaded, localAccess, reloadToken) {
        mutableStateOf<List<FileItem>?>(null)
    }
    var loadFailed by remember(selected, connection, connectionsLoaded, localAccess, reloadToken) {
        mutableStateOf(false)
    }

    var inspectingItem by remember { mutableStateOf<FileItem?>(null) }
    var inspectionJob by remember { mutableStateOf<Job?>(null) }
    var inspectedResult by remember { mutableStateOf<Pair<FileItem, WebViewCandidateInspection>?>(null) }

    var pendingPermissionItem by remember { mutableStateOf<FileItem?>(null) }
    var installJob by remember { mutableStateOf<Job?>(null) }
    var installProgress by remember { mutableStateOf<PickerPackageProgress?>(null) }

    val isBusy = inspectingItem != null || installJob?.isActive == true

    fun startInstall(item: FileItem) {
        if (installJob?.isActive == true) return
        val source: FileSource = if (item.handle.sourceKind == SourceKind.Local) {
            LocalFileSource()
        } else {
            activeSmbSource ?: run {
                onNotify("SMB 连接已断开，请重试")
                return
            }
        }
        inspectedResult = null
        val isSmb = item.handle.sourceKind == SourceKind.Smb
        installProgress = PickerPackageProgress(name = item.name, isSmb = isSmb)
        installJob = scope.launch {
            var success = false
            val message = try {
                val status = installAndroidPackage(
                    context = context,
                    source = source,
                    item = item,
                    onDownloadProgress = { percent ->
                        installProgress = installProgress?.copy(percent = percent)
                    },
                    confirm = { confirmIntent ->
                        installProgress = null
                        if (context !is Activity) confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(confirmIntent)
                    },
                )
                success = status == PackageInstaller.STATUS_SUCCESS
                packageInstallerMessage(status)
            } catch (cancelled: CancellationException) {
                if (installProgress?.cancelling == true) {
                    onNotify(if (isSmb) "已取消下载" else "已取消安装")
                }
                withContext(NonCancellable) { cleanInterruptedPackageDownload(context) }
                throw cancelled
            } catch (error: UnsupportedPackageContents) {
                error.message.orEmpty().ifBlank { "安装包内容不受支持" }
            } catch (_: Exception) {
                val progress = installProgress
                if (progress != null && isSmb && progress.percent != 100) {
                    "下载安装包失败，请检查网络连接和可用空间后重试"
                } else {
                    "无法读取安装包或启动系统安装器"
                }
            } finally {
                installProgress = null
                installJob = null
            }
            onNotify(message)
            if (success) {
                onInstalled()
                onClose()
            } else {
                pendingFocus = PendingPickerFocus.RightPane
            }
        }
    }

    val installPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        val item = pendingPermissionItem ?: return@rememberLauncherForActivityResult
        pendingPermissionItem = null
        if (context.packageManager.canRequestPackageInstalls()) {
            startInstall(item)
        } else {
            onNotify("请允许 ${context.getString(R.string.app_name)} 安装未知应用后重试")
        }
    }

    fun requestInstall(item: FileItem) {
        if (installJob?.isActive == true || pendingPermissionItem != null) return
        if (context.packageManager.canRequestPackageInstalls()) {
            startInstall(item)
        } else {
            pendingPermissionItem = item
            try {
                installPermissionLauncher.launch(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri()),
                )
            } catch (_: ActivityNotFoundException) {
                pendingPermissionItem = null
                onNotify("此设备无法打开安装权限设置")
            } catch (_: SecurityException) {
                pendingPermissionItem = null
                onNotify("此设备限制了安装权限设置页访问")
            }
        }
    }

    fun inspectPackage(item: FileItem) {
        if (isBusy) return
        val source: FileSource = if (isLocal) {
            LocalFileSource()
        } else {
            activeSmbSource ?: run {
                onNotify("SMB 连接尚未就绪，请重试")
                return
            }
        }
        inspectingItem = item
        inspectionJob = scope.launch {
            try {
                val result = inspectWebViewPackageItem(context, source, item)
                inspectedResult = item to result
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                onNotify("无法检查该安装包，请重试")
            } finally {
                inspectingItem = null
                inspectionJob = null
            }
        }
    }

    LaunchedEffect(selected, connection, connectionsLoaded, localAccess, reloadToken) {
        if (isLocal && !localAccess) return@LaunchedEffect
        if (!isLocal) {
            if (!connectionsLoaded) return@LaunchedEffect
            if (connection == null) {
                loadFailed = true
                return@LaunchedEffect
            }
        }
        try {
            val loaded = withContext(Dispatchers.IO) {
                val files = if (isLocal) {
                    LocalFileSource().list(selected.path)
                } else {
                    checkNotNull(activeSmbSource).list(selected.path)
                }
                files
                    .filter { it.kind == FileKind.Directory || it.isAndroidPackage() }
                    .sortedWith(
                        Comparator { left, right ->
                            val leftDir = left.kind == FileKind.Directory
                            val rightDir = right.kind == FileKind.Directory
                            if (leftDir != rightDir) {
                                if (leftDir) -1 else 1
                            } else {
                                left.name.compareTo(right.name, ignoreCase = true)
                            }
                        },
                    )
            }
            entries = loaded
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            loadFailed = true
        }
    }

    fun activeSourceFocus(): FocusRequester =
        if (isLocal) localSourceFocus else smbSourceFocus[selected.sourceKey] ?: localSourceFocus

    fun focusRightPane(): Boolean {
        val visible = entries
        if (!visible.isNullOrEmpty()) {
            if (focusedItemIndex in visible.indices && lastFocusedItemFocus.tryRequestFocus()) return true
            if (itemsGroupFocus.tryRequestFocus()) return true
        }
        if (selected.path.isNotEmpty() && parentFocus.tryRequestFocus()) return true
        if (isLocal && !localAccess && accessFocus.tryRequestFocus()) return true
        if (loadFailed && retryFocus.tryRequestFocus()) return true
        return false
    }

    fun focusLeftPane(): Boolean =
        activeSourceFocus().tryRequestFocus() || sourcesGroupFocus.tryRequestFocus()

    fun focusUpFromActions(preferSource: Boolean): Boolean {
        if (preferSource) {
            val lastSource = focusedSourceKey?.let { if (it == "local") localSourceFocus else smbSourceFocus[it] }
            if (lastSource?.tryRequestFocus() == true || sourcesGroupFocus.tryRequestFocus() || activeSourceFocus().tryRequestFocus()) {
                return true
            }
        }
        val visible = entries
        if (!visible.isNullOrEmpty()) {
            if (focusedItemIndex in visible.indices && lastFocusedItemFocus.tryRequestFocus()) return true
            if (itemsGroupFocus.tryRequestFocus()) return true
        }
        if (selected.path.isNotEmpty() && parentFocus.tryRequestFocus()) return true
        if (isLocal && !localAccess && accessFocus.tryRequestFocus()) return true
        if (loadFailed && retryFocus.tryRequestFocus()) return true
        return focusLeftPane()
    }

    fun selectSource(sourceKey: String) {
        restoreTarget = null
        if (selected.sourceKey != sourceKey || selected.path.isNotEmpty()) {
            selected = PickerLocation(sourceKey, "")
            pendingFocus = PendingPickerFocus.RightPane
        } else if (!focusRightPane()) {
            closeFocus.tryRequestFocus()
        }
    }

    fun goUp() {
        val currentPath = selected.path
        if (currentPath.isEmpty()) return
        val parent = selected.copy(path = currentPath.substringBeforeLast('/', ""))
        selected = parent
        restoreTarget = parent to currentPath
        pendingFocus = PendingPickerFocus.RestoreChild(currentPath)
    }

    val itemListState = remember(selected, reloadToken) { LazyListState() }

    LaunchedEffect(pendingFocus, entries, loadFailed, localAccess, connectionsLoaded) {
        when (val target = pendingFocus) {
            PendingPickerFocus.None -> Unit
            PendingPickerFocus.Initial -> {
                repeat(5) {
                    withFrameNanos {}
                    if (localSourceFocus.tryRequestFocus()) {
                        pendingFocus = PendingPickerFocus.None
                        return@LaunchedEffect
                    }
                }
                pendingFocus = PendingPickerFocus.None
            }
            PendingPickerFocus.RightPane -> {
                val waiting = (isLocal && localAccess && entries == null && !loadFailed) ||
                    (!isLocal && (!connectionsLoaded || (entries == null && !loadFailed)))
                if (waiting) {
                    if (selected.path.isNotEmpty()) {
                        repeat(3) {
                            withFrameNanos {}
                            if (parentFocus.tryRequestFocus()) return@LaunchedEffect
                        }
                    }
                    return@LaunchedEffect
                }
                val visible = entries
                when {
                    isLocal && !localAccess -> repeat(5) {
                        withFrameNanos {}
                        if (accessFocus.tryRequestFocus()) {
                            pendingFocus = PendingPickerFocus.None
                            return@LaunchedEffect
                        }
                    }
                    loadFailed -> repeat(5) {
                        withFrameNanos {}
                        if (retryFocus.tryRequestFocus()) {
                            pendingFocus = PendingPickerFocus.None
                            return@LaunchedEffect
                        }
                    }
                    !visible.isNullOrEmpty() -> {
                        val restoreIdx = focusedItemIndex.takeIf { it in visible.indices } ?: 0
                        itemListState.scrollToItem(restoreIdx)
                        repeat(5) {
                            withFrameNanos {}
                            val focused = if (focusedItemIndex in visible.indices) {
                                lastFocusedItemFocus.tryRequestFocus()
                            } else {
                                firstItemFocus.tryRequestFocus() || itemsGroupFocus.tryRequestFocus()
                            }
                            if (focused) {
                                pendingFocus = PendingPickerFocus.None
                                return@LaunchedEffect
                            }
                        }
                    }
                    selected.path.isNotEmpty() -> repeat(5) {
                        withFrameNanos {}
                        if (parentFocus.tryRequestFocus()) {
                            pendingFocus = PendingPickerFocus.None
                            return@LaunchedEffect
                        }
                    }
                    else -> repeat(5) {
                        withFrameNanos {}
                        if (focusLeftPane()) {
                            pendingFocus = PendingPickerFocus.None
                            return@LaunchedEffect
                        }
                    }
                }
                pendingFocus = PendingPickerFocus.None
            }
            is PendingPickerFocus.RestoreChild -> {
                val waiting = (isLocal && localAccess && entries == null && !loadFailed) ||
                    (!isLocal && (!connectionsLoaded || (entries == null && !loadFailed)))
                if (waiting) {
                    if (selected.path.isNotEmpty()) {
                        repeat(3) {
                            withFrameNanos {}
                            if (parentFocus.tryRequestFocus()) return@LaunchedEffect
                        }
                    }
                    return@LaunchedEffect
                }
                val visible = entries
                val restoreIndex = visible?.indexOfFirst { it.handle.path == target.path } ?: -1
                if (restoreIndex >= 0) {
                    itemListState.scrollToItem(restoreIndex)
                    repeat(5) {
                        withFrameNanos {}
                        if (restoredChildFocus.tryRequestFocus()) {
                            pendingFocus = PendingPickerFocus.None
                            return@LaunchedEffect
                        }
                    }
                }
                if (!focusRightPane()) {
                    focusLeftPane()
                }
                pendingFocus = PendingPickerFocus.None
            }
        }
    }

    val breadcrumb = if (isLocal) {
        if (selected.path.isEmpty()) "本机 › 根目录" else "本机 › ${selected.path.replace("/", " › ")}"
    } else {
        val name = connection?.name ?: "网络"
        when {
            selected.path.isNotEmpty() -> "$name › ${selected.path.replace("/", " › ")}"
            connection?.share?.isBlank() == true -> "$name › 请选择共享目录"
            else -> "$name › 根目录"
        }
    }

    val visibleEntries = entries
    val itemCountLabel = when {
        visibleEntries == null -> null
        focusedItemIndex in visibleEntries.indices -> "${focusedItemIndex + 1} / ${visibleEntries.size}"
        else -> "${visibleEntries.size} 项"
    }

    TvDialog(
        visible = true,
        title = "选择 WebView 安装包",
        icon = TvIcons.Archive,
        width = 660.dp,
        dismissible = !isBusy && inspectedResult == null,
        onDismissRequest = {
            if (!isBusy && inspectedResult == null) {
                if (selected.path.isNotEmpty()) goUp() else onClose()
            }
        },
        content = {
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                val paneHeight = if (constraints.hasBoundedHeight) minOf(maxHeight, 296.dp) else 296.dp
                Row(
                    modifier = Modifier.fillMaxWidth().height(paneHeight),
                    horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
                ) {
                    // 左侧来源栏
                    Column(
                        modifier = Modifier
                            .width(196.dp)
                            .fillMaxHeight()
                            .tvLiquidGlass(TvPanelShape, TvColors.GlassSunken, rimColor = TvColors.OutlineVariant)
                            .clip(TvPanelShape)
                            .padding(TvSpacing.xs),
                    ) {
                        Text(
                            text = "来源",
                            modifier = Modifier.padding(horizontal = TvSpacing.md, vertical = TvSpacing.xs),
                            color = TvColors.TextMuted,
                            style = TvType.caption,
                            maxLines = 1,
                        )
                        LazyColumn(
                            state = sourceListState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .focusRequester(sourcesGroupFocus)
                                .focusRestorer()
                                .focusGroup(),
                            contentPadding = PaddingValues(TvSpacing.xs),
                            verticalArrangement = Arrangement.spacedBy(TvSpacing.xs),
                        ) {
                            item(key = "source:local") {
                                TvMenuItem(
                                    icon = TvIcons.HardDrive,
                                    label = "本机",
                                    selected = selected.sourceKey == "local",
                                    onClick = { selectSource("local") },
                                    focusRequester = localSourceFocus,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onFocusChanged {
                                            if (it.isFocused) {
                                                lastFocusedZone = PickerZone.Source
                                                focusedSourceKey = "local"
                                            }
                                        }
                                        .onPreviewKeyEvent { event ->
                                            if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionRight) {
                                                if (!focusRightPane()) closeFocus.tryRequestFocus()
                                                true
                                            } else {
                                                false
                                            }
                                        }
                                        .focusProperties {
                                            up = FocusRequester.Cancel
                                            left = FocusRequester.Cancel
                                            if (connections.isEmpty()) down = closeFocus
                                        },
                                )
                            }
                            if (connections.isNotEmpty()) {
                                item(key = "header:smb") {
                                    Text(
                                        text = "网络地址",
                                        modifier = Modifier.padding(
                                            start = TvSpacing.md,
                                            top = TvSpacing.sm,
                                            bottom = TvSpacing.xs,
                                        ),
                                        color = TvColors.TextMuted,
                                        style = TvType.caption,
                                        maxLines = 1,
                                    )
                                }
                                itemsIndexed(connections, key = { _, item -> "smb:${item.id}" }) { index, item ->
                                    val sourceKey = "smb:${item.id}"
                                    TvMenuItem(
                                        icon = TvIcons.Server,
                                        label = item.name,
                                        selected = selected.sourceKey == sourceKey,
                                        onClick = { selectSource(sourceKey) },
                                        focusRequester = smbSourceFocus[sourceKey],
                                        labelOverflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .onFocusChanged {
                                                if (it.isFocused) {
                                                    lastFocusedZone = PickerZone.Source
                                                    focusedSourceKey = sourceKey
                                                }
                                            }
                                            .onPreviewKeyEvent { event ->
                                                if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionRight) {
                                                    if (!focusRightPane()) closeFocus.tryRequestFocus()
                                                    true
                                                } else {
                                                    false
                                                }
                                            }
                                            .focusProperties {
                                                left = FocusRequester.Cancel
                                                if (index == connections.lastIndex) down = closeFocus
                                            },
                                    )
                                }
                            }
                        }
                        if (connectionsLoaded && connections.isEmpty()) {
                            Text(
                                text = "可在连接管理添加网络地址",
                                modifier = Modifier.padding(horizontal = TvSpacing.md, vertical = TvSpacing.xs),
                                color = TvColors.TextMuted,
                                style = TvType.caption,
                            )
                        }
                    }

                    // 右侧目录与安装包列表
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .tvLiquidGlass(TvPanelShape, TvColors.GlassSunken, rimColor = TvColors.OutlineVariant)
                            .clip(TvPanelShape)
                            .padding(TvSpacing.xs),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = TvSpacing.md, vertical = TvSpacing.xs),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
                        ) {
                            Text(
                                text = breadcrumb,
                                modifier = Modifier.weight(1f),
                                color = TvColors.TextSecondary,
                                style = TvType.meta,
                                maxLines = 1,
                                overflow = TextOverflow.MiddleEllipsis,
                            )
                            if (itemCountLabel != null) {
                                Text(
                                    text = itemCountLabel,
                                    color = TvColors.TextMuted,
                                    style = TvType.caption,
                                    maxLines = 1,
                                )
                            }
                        }
                        if (selected.path.isNotEmpty()) {
                            Box(Modifier.padding(horizontal = TvSpacing.xs)) {
                                TvMenuItem(
                                    icon = TvIcons.FolderUp,
                                    label = "上一级",
                                    onClick = ::goUp,
                                    focusRequester = parentFocus,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onFocusChanged {
                                            if (it.isFocused) {
                                                lastFocusedZone = PickerZone.Content
                                                focusedItemIndex = -1
                                            }
                                        }
                                        .onPreviewKeyEvent { event ->
                                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                            when (event.key) {
                                                Key.DirectionLeft -> {
                                                    focusLeftPane()
                                                    true
                                                }
                                                Key.DirectionRight -> {
                                                    closeFocus.tryRequestFocus()
                                                    true
                                                }
                                                Key.DirectionDown -> {
                                                    when {
                                                        !visibleEntries.isNullOrEmpty() ->
                                                            firstItemFocus.tryRequestFocus() || itemsGroupFocus.tryRequestFocus()
                                                        isLocal && !localAccess -> accessFocus.tryRequestFocus()
                                                        loadFailed -> retryFocus.tryRequestFocus()
                                                        else -> closeFocus.tryRequestFocus()
                                                    }
                                                    true
                                                }
                                                else -> false
                                            }
                                        }
                                        .focusProperties {
                                            up = FocusRequester.Cancel
                                            left = FocusRequester.Cancel
                                            right = FocusRequester.Cancel
                                        },
                                )
                            }
                        }
                        when {
                            isLocal && !localAccess -> Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                                    .padding(TvSpacing.md),
                                verticalArrangement = Arrangement.spacedBy(TvSpacing.sm),
                            ) {
                                Text(
                                    text = "需要授权访问本机文件后才能浏览本机目录与安装包。",
                                    color = TvColors.TextSecondary,
                                    style = TvType.meta,
                                )
                                TvMenuItem(
                                    icon = TvIcons.Folder,
                                    label = "授权访问本机文件",
                                    focusRequester = accessFocus,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onFocusChanged { if (it.isFocused) lastFocusedZone = PickerZone.Content }
                                        .onPreviewKeyEvent { event ->
                                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                            when (event.key) {
                                                Key.DirectionLeft -> {
                                                    focusLeftPane()
                                                    true
                                                }
                                                Key.DirectionRight, Key.DirectionDown -> {
                                                    closeFocus.tryRequestFocus()
                                                    true
                                                }
                                                Key.DirectionUp -> {
                                                    if (selected.path.isNotEmpty()) parentFocus.tryRequestFocus()
                                                    true
                                                }
                                                else -> false
                                            }
                                        },
                                    onClick = {
                                        if (Build.VERSION.SDK_INT >= 30) {
                                            val intent = Intent(
                                                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                                Uri.fromParts("package", context.packageName, null),
                                            )
                                            runCatching { accessLauncher.launch(intent) }.recoverCatching {
                                                accessLauncher.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                                            }.onFailure { loadFailed = true }
                                        } else {
                                            legacyAccessLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                                        }
                                    },
                                )
                            }
                            !loadFailed && ((!isLocal && !connectionsLoaded) || visibleEntries == null) -> Box(
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(TvSpacing.sm),
                                ) {
                                    TvSpinner(size = 24.dp)
                                    Text("正在读取目录…", color = TvColors.TextSecondary, style = TvType.meta)
                                }
                            }
                            loadFailed -> Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                                    .padding(TvSpacing.md),
                                verticalArrangement = Arrangement.spacedBy(TvSpacing.sm),
                            ) {
                                Text("无法读取此目录", color = TvColors.Error, style = TvType.body)
                                TvMenuItem(
                                    icon = TvIcons.RefreshCw,
                                    label = "重试",
                                    focusRequester = retryFocus,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onFocusChanged { if (it.isFocused) lastFocusedZone = PickerZone.Content }
                                        .onPreviewKeyEvent { event ->
                                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                            when (event.key) {
                                                Key.DirectionLeft -> {
                                                    focusLeftPane()
                                                    true
                                                }
                                                Key.DirectionRight, Key.DirectionDown -> {
                                                    closeFocus.tryRequestFocus()
                                                    true
                                                }
                                                Key.DirectionUp -> {
                                                    if (selected.path.isNotEmpty()) parentFocus.tryRequestFocus()
                                                    true
                                                }
                                                else -> false
                                            }
                                        },
                                    onClick = {
                                        restoreTarget = null
                                        pendingFocus = PendingPickerFocus.RightPane
                                        reloadToken += 1
                                    },
                                )
                            }
                            !visibleEntries.isNullOrEmpty() -> key(selected, reloadToken) {
                                val restoreTargetPath = restoreTarget?.takeIf { it.first == selected }?.second
                                LazyColumn(
                                    state = itemListState,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f)
                                        .focusRequester(itemsGroupFocus)
                                        .focusRestorer()
                                        .focusGroup(),
                                    contentPadding = PaddingValues(TvSpacing.xs),
                                    verticalArrangement = Arrangement.spacedBy(TvSpacing.xs),
                                ) {
                                    itemsIndexed(visibleEntries, key = { _, item -> item.handle.path }) { index, item ->
                                        val isDirectory = item.kind == FileKind.Directory
                                        val isRestoreTarget = item.handle.path == restoreTargetPath
                                        TvMenuItem(
                                            icon = if (isDirectory) TvIcons.Folder else TvIcons.Archive,
                                            label = item.name,
                                            trailing = if (isDirectory) null else item.size?.let(Formatters::size),
                                            onClick = {
                                                if (isDirectory) {
                                                    restoreTarget = null
                                                    selected = selected.copy(path = item.handle.path)
                                                    pendingFocus = PendingPickerFocus.RightPane
                                                } else {
                                                    inspectPackage(item)
                                                }
                                            },
                                            labelOverflow = TextOverflow.MiddleEllipsis,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .then(if (index == 0) Modifier.focusRequester(firstItemFocus) else Modifier)
                                                .then(if (index == focusedItemIndex) Modifier.focusRequester(lastFocusedItemFocus) else Modifier)
                                                .then(if (isRestoreTarget) Modifier.focusRequester(restoredChildFocus) else Modifier)
                                                .onFocusChanged {
                                                    if (it.isFocused) {
                                                        lastFocusedZone = PickerZone.Content
                                                        focusedItemIndex = index
                                                    }
                                                }
                                                .onPreviewKeyEvent { event ->
                                                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                                    when (event.key) {
                                                        Key.DirectionLeft -> {
                                                            focusLeftPane()
                                                            true
                                                        }
                                                        Key.DirectionRight -> {
                                                            closeFocus.tryRequestFocus()
                                                            true
                                                        }
                                                        else -> false
                                                    }
                                                }
                                                .focusProperties {
                                                    if (index == 0) {
                                                        up = if (selected.path.isNotEmpty()) parentFocus else FocusRequester.Cancel
                                                    }
                                                    if (index == visibleEntries.lastIndex) {
                                                        down = closeFocus
                                                    }
                                                    left = FocusRequester.Cancel
                                                    right = FocusRequester.Cancel
                                                },
                                        )
                                    }
                                }
                            }
                            else -> Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                                    .padding(TvSpacing.md),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "此目录没有子目录或 .apk/.apks/.apkm/.xapk 安装包",
                                    color = TvColors.TextSecondary,
                                    style = TvType.meta,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(TvSpacing.sm))
            Text(
                text = "方向键浏览 · 确认进入目录或检查安装包 · 返回上一级 · 右键定位关闭",
                color = TvColors.TextMuted,
                style = TvType.caption,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        actions = {
            TvActionButton(
                icon = TvIcons.X,
                label = "关闭",
                onClick = onClose,
                enabled = !isBusy,
                labelMode = TvLabelMode.Always,
                modifier = Modifier
                    .focusRequester(closeFocus)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp) {
                            focusUpFromActions(preferSource = lastFocusedZone == PickerZone.Source)
                            true
                        } else {
                            false
                        }
                    }
                    .focusProperties {
                        left = FocusRequester.Cancel
                        right = FocusRequester.Cancel
                        down = FocusRequester.Cancel
                    },
            )
        },
    )

    inspectingItem?.let { item ->
        val cancelInspectFocus = remember { FocusRequester() }
        TvDialog(
            visible = true,
            onDismissRequest = { inspectionJob?.cancel() },
            title = "正在检查安装包",
            icon = TvIcons.Archive,
            content = {
                Text(
                    text = item.name,
                    color = TvColors.TextPrimary,
                    style = TvType.body,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(TvSpacing.md))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
                ) {
                    TvSpinner(size = 20.dp)
                    Text(
                        text = if (item.handle.sourceKind == SourceKind.Smb) {
                            "正在从 SMB 读取并解析签名、架构与版本信息…"
                        } else {
                            "正在解析签名、架构与版本信息…"
                        },
                        color = TvColors.TextSecondary,
                        style = TvType.meta,
                    )
                }
                LaunchedEffect(Unit) { cancelInspectFocus.requestFocus() }
            },
            actions = {
                TvActionButton(
                    icon = TvIcons.X,
                    label = "取消",
                    onClick = { inspectionJob?.cancel() },
                    modifier = Modifier.focusRequester(cancelInspectFocus),
                    labelMode = TvLabelMode.Always,
                )
            },
        )
    }

    inspectedResult?.let { (item, inspection) ->
        WebViewCandidateInspectionDialog(
            inspection = inspection,
            currentDiagnostics = currentDiagnostics,
            onDismiss = {
                inspectedResult = null
                pendingFocus = PendingPickerFocus.RightPane
            },
            onConfirmInstall = { requestInstall(item) },
        )
    }

    installProgress?.let { progress ->
        if (progress.isSmb) {
            PackageDownloadDialog(
                name = progress.name,
                percent = progress.percent,
                cancelling = progress.cancelling,
                onCancel = {
                    installProgress = progress.copy(cancelling = true)
                    installJob?.cancel()
                },
            )
        } else {
            val cancelLocalFocus = remember { FocusRequester() }
            TvDialog(
                visible = true,
                onDismissRequest = {
                    installProgress = progress.copy(cancelling = true)
                    installJob?.cancel()
                },
                title = "正在准备安装",
                icon = TvIcons.Archive,
                dismissible = !progress.cancelling,
                content = {
                    Text(
                        text = progress.name,
                        color = TvColors.TextPrimary,
                        style = TvType.body,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(TvSpacing.md))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
                    ) {
                        TvSpinner(size = 20.dp)
                        Text(
                            text = if (progress.cancelling) "正在取消…" else "正在写入系统安装会话…",
                            color = TvColors.TextSecondary,
                            style = TvType.meta,
                        )
                    }
                    LaunchedEffect(Unit) { cancelLocalFocus.requestFocus() }
                },
                actions = {
                    TvActionButton(
                        icon = TvIcons.X,
                        label = "取消",
                        onClick = {
                            installProgress = progress.copy(cancelling = true)
                            installJob?.cancel()
                        },
                        enabled = !progress.cancelling,
                        modifier = Modifier.focusRequester(cancelLocalFocus),
                        labelMode = TvLabelMode.Always,
                    )
                },
            )
        }
    }
}

@Composable
internal fun WebViewCandidateInspectionDialog(
    inspection: WebViewCandidateInspection,
    currentDiagnostics: WebViewDiagnostics?,
    onDismiss: () -> Unit,
    onConfirmInstall: () -> Unit,
) {
    val isInvalid = inspection.verdict == WebViewCandidateVerdict.InvalidArchive
    val isCompatible = !isInvalid &&
        (inspection.verdict == WebViewCandidateVerdict.CanOverwrite ||
            inspection.verdict == WebViewCandidateVerdict.CanSwitchProvider) &&
        inspection.abiCompatible
    val cancelFocus = remember { FocusRequester() }
    val installFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        if (isCompatible) {
            installFocus.tryRequestFocus()
        } else {
            cancelFocus.tryRequestFocus()
        }
    }

    val statusIcon = when {
        isInvalid || inspection.verdict == WebViewCandidateVerdict.SignatureMismatch || !inspection.abiCompatible ->
            TvIcons.AlertTriangle
        isCompatible -> TvIcons.Check
        else -> TvIcons.Info
    }
    val statusColor = when {
        isInvalid || inspection.verdict == WebViewCandidateVerdict.SignatureMismatch || !inspection.abiCompatible ->
            TvColors.Error
        isCompatible -> TvColors.Accent
        else -> TvColors.TextSecondary
    }

    TvDialog(
        visible = true,
        onDismissRequest = onDismiss,
        title = "安装包兼容性检查",
        icon = TvIcons.Archive,
        width = 520.dp,
        content = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(TvSpacing.md),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
                ) {
                    Icon(
                        imageVector = statusIcon,
                        contentDescription = null,
                        tint = statusColor,
                        modifier = Modifier.size(TvSizes.icon),
                    )
                    Text(
                        text = inspection.title,
                        modifier = Modifier.weight(1f),
                        color = statusColor,
                        style = TvType.rowTitle,
                    )
                    TvChip(text = inspection.verdict.label, accent = isCompatible)
                }

                Text(
                    text = inspection.detail,
                    color = TvColors.TextSecondary,
                    style = TvType.body,
                )

                Box(Modifier.fillMaxWidth().height(1.dp).background(TvColors.Divider))

                val curPkg = currentDiagnostics?.packageName ?: "无"
                val candVer = inspection.versionName?.let { "$it (${inspection.versionCode ?: "-"})" } ?: "未知"
                val curVer = currentDiagnostics?.versionName?.let { "$it (${currentDiagnostics.versionCode})" } ?: "无"
                val deviceAbi = currentDiagnostics?.primaryAbi?.takeIf(String::isNotBlank)
                    ?: Build.SUPPORTED_ABIS.firstOrNull().orEmpty().ifBlank { "未知" }
                val abisText = if (inspection.supportedAbis.isEmpty()) {
                    "通用 / 未声明"
                } else {
                    inspection.supportedAbis.joinToString(" / ")
                }
                val abiMatchText = if (inspection.abiCompatible) "兼容本机 ($deviceAbi)" else "不兼容本机 ($deviceAbi)"
                val sigText = inspection.signatureSha256?.let {
                    "${shortFingerprint(it)} · ${signatureComparisonLabel(currentDiagnostics, inspection)}"
                } ?: "未读取到"

                Column(verticalArrangement = Arrangement.spacedBy(TvSpacing.xs)) {
                    InspectionInfoRow("文件名称", inspection.fileName)
                    if (!inspection.appLabel.isNullOrBlank()) {
                        InspectionInfoRow("应用名称", inspection.appLabel)
                    }
                    InspectionInfoRow("目标包名", "${inspection.packageName ?: "无法解析"}（当前：$curPkg）")
                    InspectionInfoRow("版本对比", "$candVer（当前：$curVer）")
                    InspectionInfoRow("架构校验", "$abisText · $abiMatchText")
                    InspectionInfoRow("签名摘要", sigText)
                }
            }
        },
        actions = {
            TvActionButton(
                icon = TvIcons.X,
                label = "取消",
                onClick = onDismiss,
                modifier = Modifier.focusRequester(cancelFocus),
                labelMode = TvLabelMode.Always,
            )
            TvActionButton(
                icon = if (isCompatible) TvIcons.Check else TvIcons.AlertTriangle,
                label = if (isCompatible) "立即安装 / 升级" else "仍尝试安装",
                onClick = onConfirmInstall,
                enabled = !isInvalid,
                tone = if (isCompatible) TvActionTone.Primary else TvActionTone.Destructive,
                modifier = Modifier.focusRequester(installFocus),
                labelMode = TvLabelMode.Always,
            )
        },
    )
}

@Composable
private fun InspectionInfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            color = TvColors.TextSecondary,
            style = TvType.meta,
            modifier = Modifier.width(84.dp),
            maxLines = 1,
        )
        Text(
            text = value,
            color = TvColors.TextPrimary,
            style = TvType.meta,
            modifier = Modifier.weight(1f),
        )
    }
}

private fun shortFingerprint(fingerprint: String): String =
    if (fingerprint.length <= 23) fingerprint else "${fingerprint.take(23)}…"

private fun signatureComparisonLabel(
    current: WebViewDiagnostics?,
    candidate: WebViewCandidateInspection,
): String {
    val curPkg = current?.packageName
    val candPkg = candidate.packageName
    if (curPkg == null || candPkg == null) return "无对比基线"
    if (curPkg != candPkg) return "包名不同"
    val curSig = current.signatureSha256
    val candSig = candidate.signatureSha256
    if (curSig == null || candSig == null) return "当前签名未取得"
    return if (curSig == candSig) "与当前一致" else "与当前不一致"
}

private fun packageInstallerMessage(status: Int): String = when (status) {
    PackageInstaller.STATUS_SUCCESS -> "安装成功"
    PackageInstaller.STATUS_FAILURE_ABORTED -> "已取消安装"
    PackageInstaller.STATUS_FAILURE_INVALID -> "安装包无效，请检查 APK 或分包是否完整"
    PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "安装包与当前设备不兼容"
    PackageInstaller.STATUS_FAILURE_CONFLICT -> "安装包与已安装的应用冲突"
    PackageInstaller.STATUS_FAILURE_STORAGE -> "存储空间不足，无法安装"
    PackageInstaller.STATUS_FAILURE_BLOCKED -> "系统阻止了安装，请检查安装权限"
    else -> "安装失败，请检查安装包后重试"
}

/**
 * 安装本地临时目录中的 WebView 安装包（`.apk` / `.apks` / `.apkm` / `.xapk`），
 * 返回 `(是否安装成功, 提示文案)` 供局域网传包升级等入口复用。
 */
internal suspend fun installLocalWebViewArchiveFile(
    context: Context,
    archiveFile: File,
): Pair<Boolean, String> {
    if (!archiveFile.isFile) {
        return false to "未找到已上传的安装包文件"
    }
    val parentDir = archiveFile.parentFile ?: context.cacheDir
    val localSource = LocalFileSource(parentDir)
    val item = FileItem(
        name = archiveFile.name,
        handle = FileHandle(
            sourceKey = localSource.key,
            sourceKind = SourceKind.Local,
            path = archiveFile.name,
        ),
        kind = FileKind.Other,
        size = archiveFile.length(),
        modifiedAtMillis = archiveFile.lastModified(),
    )
    return try {
        val status = installAndroidPackage(
            context = context,
            source = localSource,
            item = item,
            onDownloadProgress = {},
            confirm = { confirmIntent ->
                if (context !is Activity) confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(confirmIntent)
            },
        )
        (status == PackageInstaller.STATUS_SUCCESS) to packageInstallerMessage(status)
    } catch (cancelled: CancellationException) {
        withContext(NonCancellable) { cleanInterruptedPackageDownload(context) }
        throw cancelled
    } catch (error: UnsupportedPackageContents) {
        false to error.message.orEmpty().ifBlank { "安装包内容不受支持" }
    } catch (_: Exception) {
        false to "无法读取安装包或启动系统安装器"
    }
}

/**
 * 对本地临时上传的 WebView 安装包（`.apk` / `.apks` / `.apkm` / `.xapk`）执行解析校验，
 * 并通过复用兼容性检查弹窗与未知应用安装权限流程完成安装及临时文件清理。
 */
@Composable
internal fun WebViewUploadedArchiveHost(
    uploadedFile: File?,
    currentDiagnostics: WebViewDiagnostics?,
    onNotify: (String) -> Unit,
    onInstalled: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (uploadedFile == null) return

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var inspecting by remember(uploadedFile) { mutableStateOf(true) }
    var inspectionResult by remember(uploadedFile) { mutableStateOf<WebViewCandidateInspection?>(null) }
    var resolvedDiagnostics by remember(uploadedFile) { mutableStateOf(currentDiagnostics) }
    var installing by remember(uploadedFile) { mutableStateOf(false) }

    fun dismissAndDelete() {
        runCatching { uploadedFile.delete() }
        onDismiss()
    }

    fun startInstall() {
        if (installing) return
        installing = true
        scope.launch {
            try {
                val (success, message) = installLocalWebViewArchiveFile(context, uploadedFile)
                onNotify(message)
                if (success) onInstalled()
            } finally {
                installing = false
                dismissAndDelete()
            }
        }
    }

    val installPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        if (context.packageManager.canRequestPackageInstalls()) {
            startInstall()
        } else {
            onNotify("请允许 ${context.getString(R.string.app_name)} 安装未知应用后重试")
        }
    }

    fun requestInstall() {
        if (installing) return
        if (context.packageManager.canRequestPackageInstalls()) {
            startInstall()
        } else {
            try {
                installPermissionLauncher.launch(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri()),
                )
            } catch (_: ActivityNotFoundException) {
                onNotify("此设备无法打开安装权限设置")
            } catch (_: SecurityException) {
                onNotify("此设备限制了安装权限设置页访问")
            }
        }
    }

    LaunchedEffect(uploadedFile) {
        inspecting = true
        val (inspected, diag) = try {
            withContext(Dispatchers.IO) {
                val result = inspectWebViewArchiveFile(context, uploadedFile)
                val latestDiag = currentDiagnostics ?: inspectWebView(context)
                result to latestDiag
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null to currentDiagnostics
        }
        if (inspected == null) {
            onNotify("无法解析上传的安装包文件")
            dismissAndDelete()
            return@LaunchedEffect
        }
        resolvedDiagnostics = diag
        inspectionResult = inspected
        inspecting = false
    }

    if (inspecting || installing) {
        TvDialog(
            visible = true,
            onDismissRequest = { if (!installing) dismissAndDelete() },
            title = if (installing) "正在准备系统安装器…" else "正在校验上传的安装包…",
            icon = TvIcons.Archive,
            dismissible = !installing,
            content = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
                ) {
                    TvSpinner()
                    Text(
                        text = uploadedFile.name,
                        color = TvColors.TextSecondary,
                        style = TvType.body,
                        modifier = Modifier.weight(1f),
                    )
                }
            },
            actions = {
                if (!installing) {
                    TvActionButton(
                        icon = TvIcons.X,
                        label = "取消",
                        onClick = ::dismissAndDelete,
                        labelMode = TvLabelMode.Always,
                    )
                }
            },
        )
        return
    }

    val inspected = inspectionResult ?: return
    WebViewCandidateInspectionDialog(
        inspection = inspected,
        currentDiagnostics = resolvedDiagnostics,
        onDismiss = ::dismissAndDelete,
        onConfirmInstall = ::requestInstall,
    )
}
