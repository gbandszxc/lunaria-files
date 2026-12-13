package com.github.gbandszxc.lunariafiles

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.FileOperations
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.data.SmbConnectionInfo
import com.github.gbandszxc.lunariafiles.data.SmbFileSource
import com.github.gbandszxc.lunariafiles.data.isValidDirectoryName
import com.github.gbandszxc.lunariafiles.data.persistence.ScreenshotDirectory
import com.github.gbandszxc.lunariafiles.data.persistence.canManageLocalFiles
import com.github.gbandszxc.lunariafiles.ui.browser.FileInputDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvActionTone
import com.github.gbandszxc.lunariafiles.ui.components.TvDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvMenuItem
import com.github.gbandszxc.lunariafiles.ui.components.TvSpinner
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvPanelShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class DialogZone { Source, Folder }

private sealed interface PendingDirectoryFocus {
    data object None : PendingDirectoryFocus
    data object Initial : PendingDirectoryFocus
    data object RightPane : PendingDirectoryFocus
    data class RestoreChild(val path: String) : PendingDirectoryFocus
}

private fun FocusRequester.tryRequestFocus(): Boolean =
    runCatching { requestFocus() }.getOrDefault(false)

@Composable
internal fun ScreenshotDirectoryDialog(
    current: ScreenshotDirectory?,
    connections: List<SmbConnectionInfo>,
    onSave: suspend (ScreenshotDirectory?) -> Unit,
    onClose: () -> Unit,
    connectionsLoaded: Boolean = true,
    hasLocalAccess: Boolean? = null,
    listDirectories: (suspend (ScreenshotDirectory, SmbConnectionInfo?) -> List<FileItem>)? = null,
    createDirectory: (suspend (ScreenshotDirectory, SmbConnectionInfo?, String) -> String)? = null,
    title: String = "选择截图保存位置",
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val sourcesGroupFocus = remember { FocusRequester() }
    val localSourceFocus = remember { FocusRequester() }
    val smbSourceFocus = remember(connections) { connections.associate { "smb:${it.id}" to FocusRequester() } }
    val sourceListState = rememberLazyListState()

    val foldersGroupFocus = remember { FocusRequester() }
    val lastFocusedFolderFocus = remember { FocusRequester() }
    val parentFocus = remember { FocusRequester() }
    val accessFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }
    val firstFolderFocus = remember { FocusRequester() }
    val restoredChildFocus = remember { FocusRequester() }
    val createDirFocus = remember { FocusRequester() }
    val cancelFocus = remember { FocusRequester() }
    val defaultFocus = remember { FocusRequester() }
    val saveFocus = remember { FocusRequester() }
    val operations = remember { FileOperations() }

    var selected by remember { mutableStateOf(current ?: ScreenshotDirectory("local", "")) }
    var pendingFocus by remember {
        mutableStateOf<PendingDirectoryFocus>(
            if (current == null) PendingDirectoryFocus.Initial else PendingDirectoryFocus.RightPane,
        )
    }
    var lastFocusedZone by remember {
        mutableStateOf(if (current == null) DialogZone.Source else DialogZone.Folder)
    }
    var focusedSourceKey by remember { mutableStateOf<String?>(null) }
    var reloadToken by remember { mutableIntStateOf(0) }
    var restoreTarget by remember { mutableStateOf<Pair<ScreenshotDirectory, String>?>(null) }
    var focusedFolderIndex by remember(selected, reloadToken) { mutableIntStateOf(-1) }

    val isLocal = selected.sourceKey == "local"
    val connection = connections.firstOrNull { "smb:${it.id}" == selected.sourceKey }
    val activeSmbSource = remember(connection, listDirectories) {
        if (listDirectories == null) connection?.let(::SmbFileSource) else null
    }
    DisposableEffect(activeSmbSource) {
        onDispose {
            activeSmbSource?.let { source ->
                CoroutineScope(Dispatchers.IO).launch { runCatching { source.close() } }
            }
        }
    }

    var localAccess by remember(hasLocalAccess) { mutableStateOf(hasLocalAccess ?: canManageLocalFiles(context)) }
    val access = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        localAccess = hasLocalAccess ?: canManageLocalFiles(context)
    }
    val legacyAccess = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        localAccess = hasLocalAccess ?: granted
    }

    var folders by remember(selected, connection, connectionsLoaded, localAccess, reloadToken) {
        mutableStateOf<List<FileItem>?>(null)
    }
    var loadFailed by remember(selected, connection, connectionsLoaded, localAccess, reloadToken) {
        mutableStateOf(false)
    }
    var saveFailed by remember(selected) { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var creatingDirectory by remember { mutableStateOf(false) }
    var createDirectoryError by remember(selected) { mutableStateOf<String?>(null) }
    var restoreCreateButtonFocus by remember { mutableStateOf(false) }

    val hasSmbShareSelected = selected.path.isNotEmpty() || connection?.share?.isNotBlank() == true
    val canSave = !saving && !loadFailed && folders != null &&
        ((isLocal && localAccess) || (!isLocal && connectionsLoaded && connection != null && hasSmbShareSelected))
    val canCreateDirectory = canSave && !creatingDirectory
    val primaryActionFocus = if (canSave) saveFocus else defaultFocus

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
                val files = when {
                    listDirectories != null -> listDirectories(selected, connection)
                    isLocal -> LocalFileSource().list(selected.path)
                    else -> checkNotNull(activeSmbSource).list(selected.path)
                }
                files.filter { it.kind == FileKind.Directory }
            }
            folders = loaded
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            loadFailed = true
        }
    }

    fun activeSourceFocus(): FocusRequester =
        if (isLocal) localSourceFocus else smbSourceFocus[selected.sourceKey] ?: localSourceFocus

    fun focusRightPane(): Boolean {
        val visible = folders
        if (!visible.isNullOrEmpty()) {
            if (focusedFolderIndex in visible.indices && lastFocusedFolderFocus.tryRequestFocus()) return true
            if (foldersGroupFocus.tryRequestFocus()) return true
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
        val visible = folders
        if (!visible.isNullOrEmpty()) {
            if (focusedFolderIndex in visible.indices && lastFocusedFolderFocus.tryRequestFocus()) return true
            if (foldersGroupFocus.tryRequestFocus()) return true
        }
        if (selected.path.isNotEmpty() && parentFocus.tryRequestFocus()) return true
        if (isLocal && !localAccess && accessFocus.tryRequestFocus()) return true
        if (loadFailed && retryFocus.tryRequestFocus()) return true
        return focusLeftPane()
    }

    fun selectSource(sourceKey: String) {
        saveFailed = false
        restoreTarget = null
        if (selected.sourceKey != sourceKey || selected.path.isNotEmpty()) {
            selected = ScreenshotDirectory(sourceKey, "")
            pendingFocus = PendingDirectoryFocus.RightPane
        } else if (!focusRightPane()) {
            primaryActionFocus.tryRequestFocus()
        }
    }

    fun goUp() {
        val currentPath = selected.path
        if (currentPath.isEmpty()) return
        saveFailed = false
        val parent = selected.copy(path = currentPath.substringBeforeLast('/', ""))
        selected = parent
        restoreTarget = parent to currentPath
        pendingFocus = PendingDirectoryFocus.RestoreChild(currentPath)
    }

    fun save(target: ScreenshotDirectory?) {
        if (saving) return
        saving = true
        saveFailed = false
        scope.launch {
            try {
                onSave(target)
                onClose()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                saveFailed = true
            } finally {
                saving = false
            }
        }
    }

    val folderListState = remember(selected, reloadToken) { LazyListState() }

    LaunchedEffect(pendingFocus, folders, loadFailed, localAccess, connectionsLoaded) {
        when (val target = pendingFocus) {
            PendingDirectoryFocus.None -> Unit
            PendingDirectoryFocus.Initial -> {
                repeat(5) {
                    withFrameNanos {}
                    if (localSourceFocus.tryRequestFocus()) {
                        pendingFocus = PendingDirectoryFocus.None
                        return@LaunchedEffect
                    }
                }
                pendingFocus = PendingDirectoryFocus.None
            }
            PendingDirectoryFocus.RightPane -> {
                val waiting = (isLocal && localAccess && folders == null && !loadFailed) ||
                    (!isLocal && (!connectionsLoaded || (folders == null && !loadFailed)))
                if (waiting) {
                    if (selected.path.isNotEmpty()) {
                        repeat(3) {
                            withFrameNanos {}
                            if (parentFocus.tryRequestFocus()) return@LaunchedEffect
                        }
                    }
                    return@LaunchedEffect
                }
                val visible = folders
                when {
                    isLocal && !localAccess -> repeat(5) {
                        withFrameNanos {}
                        if (accessFocus.tryRequestFocus()) {
                            pendingFocus = PendingDirectoryFocus.None
                            return@LaunchedEffect
                        }
                    }
                    loadFailed -> repeat(5) {
                        withFrameNanos {}
                        if (retryFocus.tryRequestFocus()) {
                            pendingFocus = PendingDirectoryFocus.None
                            return@LaunchedEffect
                        }
                    }
                    !visible.isNullOrEmpty() -> {
                        folderListState.scrollToItem(0)
                        repeat(5) {
                            withFrameNanos {}
                            if (firstFolderFocus.tryRequestFocus() || foldersGroupFocus.tryRequestFocus()) {
                                pendingFocus = PendingDirectoryFocus.None
                                return@LaunchedEffect
                            }
                        }
                    }
                    canSave -> repeat(5) {
                        withFrameNanos {}
                        if (saveFocus.tryRequestFocus()) {
                            pendingFocus = PendingDirectoryFocus.None
                            return@LaunchedEffect
                        }
                    }
                    selected.path.isNotEmpty() -> repeat(5) {
                        withFrameNanos {}
                        if (parentFocus.tryRequestFocus()) {
                            pendingFocus = PendingDirectoryFocus.None
                            return@LaunchedEffect
                        }
                    }
                    else -> repeat(5) {
                        withFrameNanos {}
                        if (focusLeftPane()) {
                            pendingFocus = PendingDirectoryFocus.None
                            return@LaunchedEffect
                        }
                    }
                }
                pendingFocus = PendingDirectoryFocus.None
            }
            is PendingDirectoryFocus.RestoreChild -> {
                val waiting = (isLocal && localAccess && folders == null && !loadFailed) ||
                    (!isLocal && (!connectionsLoaded || (folders == null && !loadFailed)))
                if (waiting) {
                    if (selected.path.isNotEmpty()) {
                        repeat(3) {
                            withFrameNanos {}
                            if (parentFocus.tryRequestFocus()) return@LaunchedEffect
                        }
                    }
                    return@LaunchedEffect
                }
                val visible = folders
                val restoreIndex = visible?.indexOfFirst { it.handle.path == target.path } ?: -1
                if (restoreIndex >= 0) {
                    folderListState.scrollToItem(restoreIndex)
                    repeat(5) {
                        withFrameNanos {}
                        if (restoredChildFocus.tryRequestFocus()) {
                            pendingFocus = PendingDirectoryFocus.None
                            return@LaunchedEffect
                        }
                    }
                }
                if (!focusRightPane()) {
                    focusLeftPane()
                }
                pendingFocus = PendingDirectoryFocus.None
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

    val visibleFolders = folders
    val folderCountLabel = when {
        visibleFolders == null -> null
        focusedFolderIndex in visibleFolders.indices -> "${focusedFolderIndex + 1} / ${visibleFolders.size}"
        else -> "${visibleFolders.size} 个目录"
    }

    TvDialog(
        visible = true,
        title = title,
        icon = TvIcons.Folder,
        width = 660.dp,
        onDismissRequest = {
            if (!saving && !creatingDirectory) {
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
                                .testTag("screenshot-source-list")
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
                                                lastFocusedZone = DialogZone.Source
                                                focusedSourceKey = "local"
                                            }
                                        }
                                        .onPreviewKeyEvent { event ->
                                            if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionRight) {
                                                if (!focusRightPane()) primaryActionFocus.tryRequestFocus()
                                                true
                                            } else false
                                        }
                                        .focusProperties {
                                            up = FocusRequester.Cancel
                                            left = FocusRequester.Cancel
                                            if (connections.isEmpty()) down = createDirFocus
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
                                    val key = "smb:${item.id}"
                                    TvMenuItem(
                                        icon = TvIcons.Server,
                                        label = item.name,
                                        selected = selected.sourceKey == key,
                                        onClick = { selectSource(key) },
                                        focusRequester = smbSourceFocus[key],
                                        labelOverflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .onFocusChanged {
                                                if (it.isFocused) {
                                                    lastFocusedZone = DialogZone.Source
                                                    focusedSourceKey = key
                                                }
                                            }
                                            .onPreviewKeyEvent { event ->
                                                if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionRight) {
                                                    if (!focusRightPane()) primaryActionFocus.tryRequestFocus()
                                                    true
                                                } else false
                                            }
                                            .focusProperties {
                                                left = FocusRequester.Cancel
                                                if (index == connections.lastIndex) down = createDirFocus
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

                    // 右侧目录栏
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
                            if (folderCountLabel != null) {
                                Text(
                                    text = folderCountLabel,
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
                                                lastFocusedZone = DialogZone.Folder
                                                focusedFolderIndex = -1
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
                                                    primaryActionFocus.tryRequestFocus()
                                                    true
                                                }
                                                Key.DirectionDown -> {
                                                    when {
                                                        !visibleFolders.isNullOrEmpty() ->
                                                            firstFolderFocus.tryRequestFocus() || foldersGroupFocus.tryRequestFocus()
                                                        isLocal && !localAccess -> accessFocus.tryRequestFocus()
                                                        loadFailed -> retryFocus.tryRequestFocus()
                                                        else -> primaryActionFocus.tryRequestFocus()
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
                                    text = "需要授权访问本机文件后才能浏览本机目录。",
                                    color = TvColors.TextSecondary,
                                    style = TvType.meta,
                                )
                                TvMenuItem(
                                    icon = TvIcons.Folder,
                                    label = "授权访问本机文件",
                                    focusRequester = accessFocus,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onFocusChanged { if (it.isFocused) lastFocusedZone = DialogZone.Folder }
                                        .onPreviewKeyEvent { event ->
                                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                            when (event.key) {
                                                Key.DirectionLeft -> {
                                                    focusLeftPane()
                                                    true
                                                }
                                                Key.DirectionRight -> {
                                                    primaryActionFocus.tryRequestFocus()
                                                    true
                                                }
                                                Key.DirectionUp -> {
                                                    if (selected.path.isNotEmpty()) parentFocus.tryRequestFocus()
                                                    true
                                                }
                                                Key.DirectionDown -> {
                                                    defaultFocus.tryRequestFocus()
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
                                            runCatching { access.launch(intent) }.recoverCatching {
                                                access.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                                            }.onFailure { loadFailed = true }
                                        } else {
                                            legacyAccess.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                                        }
                                    },
                                )
                            }
                            !loadFailed && ((!isLocal && !connectionsLoaded) || visibleFolders == null) -> Box(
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
                                        .onFocusChanged { if (it.isFocused) lastFocusedZone = DialogZone.Folder }
                                        .onPreviewKeyEvent { event ->
                                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                            when (event.key) {
                                                Key.DirectionLeft -> {
                                                    focusLeftPane()
                                                    true
                                                }
                                                Key.DirectionRight -> {
                                                    primaryActionFocus.tryRequestFocus()
                                                    true
                                                }
                                                Key.DirectionUp -> {
                                                    if (selected.path.isNotEmpty()) parentFocus.tryRequestFocus()
                                                    true
                                                }
                                                Key.DirectionDown -> {
                                                    defaultFocus.tryRequestFocus()
                                                    true
                                                }
                                                else -> false
                                            }
                                        },
                                    onClick = {
                                        restoreTarget = null
                                        pendingFocus = PendingDirectoryFocus.RightPane
                                        reloadToken += 1
                                    },
                                )
                            }
                            !visibleFolders.isNullOrEmpty() -> key(selected, reloadToken) {
                                val restoreTargetPath = restoreTarget?.takeIf { it.first == selected }?.second
                                LazyColumn(
                                    state = folderListState,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f)
                                        .testTag("screenshot-folder-list")
                                        .focusRequester(foldersGroupFocus)
                                        .focusRestorer()
                                        .focusGroup(),
                                    contentPadding = PaddingValues(TvSpacing.xs),
                                    verticalArrangement = Arrangement.spacedBy(TvSpacing.xs),
                                ) {
                                    itemsIndexed(visibleFolders, key = { _, folder -> folder.handle.path }) { index, folder ->
                                        val isRestoreTarget = folder.handle.path == restoreTargetPath
                                        TvMenuItem(
                                            icon = TvIcons.Folder,
                                            label = folder.name,
                                            onClick = {
                                                saveFailed = false
                                                restoreTarget = null
                                                selected = selected.copy(path = folder.handle.path)
                                                pendingFocus = PendingDirectoryFocus.RightPane
                                            },
                                            labelOverflow = TextOverflow.MiddleEllipsis,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .then(if (index == 0) Modifier.focusRequester(firstFolderFocus) else Modifier)
                                                .then(if (index == focusedFolderIndex) Modifier.focusRequester(lastFocusedFolderFocus) else Modifier)
                                                .then(if (isRestoreTarget) Modifier.focusRequester(restoredChildFocus) else Modifier)
                                                .onFocusChanged {
                                                    if (it.isFocused) {
                                                        lastFocusedZone = DialogZone.Folder
                                                        focusedFolderIndex = index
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
                                                            primaryActionFocus.tryRequestFocus()
                                                            true
                                                        }
                                                        else -> false
                                                    }
                                                }
                                                .focusProperties {
                                                    if (index == 0) {
                                                        up = if (selected.path.isNotEmpty()) parentFocus else FocusRequester.Cancel
                                                    }
                                                    if (index == visibleFolders.lastIndex) {
                                                        down = primaryActionFocus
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
                                    text = if (canSave) "此目录没有子目录，可直接保存或新建目录" else "此服务器没有可用的共享目录",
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
                text = "方向键浏览 · 确认进入 · 返回上一级 · 右键快速定位操作栏",
                color = TvColors.TextMuted,
                style = TvType.caption,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (saveFailed) {
                Spacer(Modifier.height(TvSpacing.xs))
                Text("无法保存位置，请重试", color = TvColors.Error, style = TvType.body)
            }
        },
        actions = {
            TvActionButton(
                icon = TvIcons.FolderPlus,
                label = "新建目录",
                onClick = {
                    createDirectoryError = null
                    showCreateDialog = true
                },
                enabled = canCreateDirectory,
                labelMode = TvLabelMode.Always,
                modifier = Modifier
                    .focusRequester(createDirFocus)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp) {
                            focusUpFromActions(preferSource = lastFocusedZone == DialogZone.Source)
                            true
                        } else false
                    }
                    .focusProperties {
                        left = FocusRequester.Cancel
                        right = cancelFocus
                        down = FocusRequester.Cancel
                    },
            )
            Spacer(Modifier.weight(1f))
            TvActionButton(
                icon = null,
                label = "取消",
                onClick = onClose,
                enabled = !saving && !creatingDirectory,
                labelMode = TvLabelMode.Always,
                modifier = Modifier
                    .focusRequester(cancelFocus)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp) {
                            focusUpFromActions(preferSource = lastFocusedZone == DialogZone.Source)
                            true
                        } else false
                    }
                    .focusProperties {
                        left = createDirFocus
                        right = defaultFocus
                        down = FocusRequester.Cancel
                    },
            )
            TvActionButton(
                icon = null,
                label = "使用默认位置",
                onClick = { save(null) },
                enabled = !saving && !creatingDirectory,
                labelMode = TvLabelMode.Always,
                modifier = Modifier
                    .focusRequester(defaultFocus)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp) {
                            focusUpFromActions(preferSource = false)
                            true
                        } else false
                    }
                    .focusProperties {
                        left = cancelFocus
                        right = saveFocus
                        down = FocusRequester.Cancel
                    },
            )
            TvActionButton(
                icon = TvIcons.Check,
                label = "保存到当前目录",
                onClick = { save(selected) },
                labelMode = TvLabelMode.Always,
                enabled = canSave && !creatingDirectory,
                tone = if (canSave && !creatingDirectory) TvActionTone.Primary else TvActionTone.Neutral,
                modifier = Modifier
                    .focusRequester(saveFocus)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp) {
                            focusUpFromActions(preferSource = false)
                            true
                        } else false
                    }
                    .focusProperties {
                        left = defaultFocus
                        right = FocusRequester.Cancel
                        down = FocusRequester.Cancel
                    },
            )
        },
    )

    LaunchedEffect(showCreateDialog, restoreCreateButtonFocus) {
        if (!showCreateDialog && restoreCreateButtonFocus) {
            repeat(3) {
                withFrameNanos {}
                if (createDirFocus.tryRequestFocus()) {
                    restoreCreateButtonFocus = false
                    return@LaunchedEffect
                }
            }
            restoreCreateButtonFocus = false
        }
    }

    if (showCreateDialog) {
        FileInputDialog(
            title = "新建目录",
            label = "目录名称",
            placeholder = "输入目录名称",
            action = "创建",
            icon = TvIcons.FolderPlus,
            focusInput = true,
            message = "位置：$breadcrumb",
            error = createDirectoryError,
            submitting = creatingDirectory,
            valid = ::isValidDirectoryName,
            onValueChanged = { createDirectoryError = null },
            onDismiss = {
                if (!creatingDirectory) {
                    showCreateDialog = false
                    createDirectoryError = null
                    restoreCreateButtonFocus = true
                }
            },
            onSubmit = { rawName ->
                if (creatingDirectory) return@FileInputDialog
                creatingDirectory = true
                createDirectoryError = null
                scope.launch {
                    try {
                        val createdPath = withContext(Dispatchers.IO) {
                            if (createDirectory != null) {
                                createDirectory(selected, connection, rawName.trim())
                            } else {
                                val targetSource = if (isLocal) LocalFileSource() else checkNotNull(activeSmbSource)
                                operations.createDirectory(targetSource, selected.path, rawName)
                            }
                        }
                        showCreateDialog = false
                        saveFailed = false
                        restoreTarget = null
                        selected = selected.copy(path = createdPath)
                        pendingFocus = PendingDirectoryFocus.RightPane
                        reloadToken += 1
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        createDirectoryError = error.message?.takeIf(String::isNotBlank) ?: "无法创建目录，请重试"
                    } finally {
                        creatingDirectory = false
                    }
                }
            },
        )
    }
}
