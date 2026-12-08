package com.github.gbandszxc.lunariafiles

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.data.SmbConnectionInfo
import com.github.gbandszxc.lunariafiles.data.SmbFileSource
import com.github.gbandszxc.lunariafiles.data.persistence.ScreenshotDirectory
import com.github.gbandszxc.lunariafiles.data.persistence.canManageLocalFiles
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvMenuItem
import com.github.gbandszxc.lunariafiles.ui.components.TvSpinner
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ScreenshotDirectoryDialog(
    current: ScreenshotDirectory?,
    connections: List<SmbConnectionInfo>,
    onSave: suspend (ScreenshotDirectory?) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val firstFocus = remember { FocusRequester() }
    val cancelFocus = remember { FocusRequester() }
    val defaultFocus = remember { FocusRequester() }
    val saveFocus = remember { FocusRequester() }
    var directory by remember { mutableStateOf(current) }
    val selected = directory
    val connection = connections.firstOrNull { "smb:${it.id}" == selected?.sourceKey }
    val isLocal = selected?.sourceKey == "local"
    var localAccess by remember { mutableStateOf(canManageLocalFiles(context)) }
    val access = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        localAccess = canManageLocalFiles(context)
    }
    val legacyAccess = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        localAccess = granted
    }
    var folders by remember(selected, connection, localAccess) { mutableStateOf<List<FileItem>?>(null) }
    var loadFailed by remember(selected, connection, localAccess) { mutableStateOf(false) }
    var saveFailed by remember(selected) { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val canSave = !saving && folders != null && selected != null &&
        (isLocal || selected.path.isNotEmpty() || connection?.share?.isNotBlank() == true)
    LaunchedEffect(selected, connection, localAccess) {
        if (selected == null || isLocal && !localAccess) return@LaunchedEffect
        try {
            folders = withContext(Dispatchers.IO) {
                val files = if (isLocal) LocalFileSource().list(selected.path)
                    else SmbFileSource(checkNotNull(connection)).use { it.list(selected.path) }
                files.filter { it.kind == FileKind.Directory }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            loadFailed = true
        }
    }

    fun goUp() {
        directory = selected?.takeIf { it.path.isNotEmpty() }?.let {
            it.copy(path = it.path.substringBeforeLast('/', ""))
        }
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

    TvDialog(
        visible = true,
        title = "选择截图保存位置",
        icon = TvIcons.Folder,
        width = 520.dp,
        onDismissRequest = {
            if (!saving) {
                if (selected == null) onClose() else goUp()
            }
        },
        content = {
            val visibleFolders = folders
            if (selected != null) {
                Text(
                    "${if (isLocal) "本机" else connection?.name ?: "网络"} / ${selected.path}",
                    modifier = Modifier.padding(bottom = TvSpacing.xs),
                    color = TvColors.TextSecondary,
                    style = TvType.meta,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                )
                TvMenuItem(
                    TvIcons.FolderUp, if (selected.path.isEmpty()) "切换来源" else "上一级",
                    onClick = ::goUp, focusRequester = firstFocus,
                    modifier = Modifier.fillMaxWidth().focusProperties {
                        up = FocusRequester.Cancel
                        if ((!isLocal || localAccess) && visibleFolders.isNullOrEmpty()) {
                            down = if (canSave) saveFocus else defaultFocus
                        }
                    },
                )
            }
            when {
                selected == null -> LazyColumn(
                    Modifier.fillMaxWidth().weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(TvSpacing.xs),
                ) {
                    item {
                        TvMenuItem(
                            TvIcons.Folder, "本机", onClick = { directory = ScreenshotDirectory("local", "") },
                            focusRequester = firstFocus,
                            modifier = Modifier.fillMaxWidth().focusProperties {
                                up = FocusRequester.Cancel
                                if (connections.isEmpty()) down = defaultFocus
                            },
                        )
                    }
                    itemsIndexed(connections, key = { _, item -> item.id }) { index, item ->
                        TvMenuItem(
                            TvIcons.Folder, item.name, onClick = { directory = ScreenshotDirectory("smb:${item.id}", "") },
                            trailing = "SMB", modifier = Modifier.fillMaxWidth().focusProperties {
                                if (index == connections.lastIndex) down = defaultFocus
                            },
                        )
                    }
                }
                isLocal && !localAccess -> TvMenuItem(
                    TvIcons.Folder, "授权访问本机文件",
                    modifier = Modifier.fillMaxWidth().focusProperties { down = defaultFocus },
                    onClick = {
                        if (Build.VERSION.SDK_INT >= 30) {
                            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                Uri.fromParts("package", context.packageName, null))
                            runCatching { access.launch(intent) }.recoverCatching {
                                access.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                            }.onFailure { loadFailed = true }
                        } else legacyAccess.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    },
                )
                !loadFailed && visibleFolders == null -> Box(
                    Modifier.fillMaxWidth().padding(TvSpacing.md), contentAlignment = Alignment.Center,
                ) { TvSpinner(size = 24.dp) }
                !visibleFolders.isNullOrEmpty() -> key(selected) {
                    LazyColumn(
                        Modifier.fillMaxWidth().weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(TvSpacing.xs),
                    ) {
                        itemsIndexed(visibleFolders, key = { _, folder -> folder.handle.path }) { index, folder ->
                            TvMenuItem(
                                TvIcons.Folder, folder.name, onClick = { directory = selected.copy(path = folder.handle.path) },
                                modifier = Modifier.fillMaxWidth().focusProperties {
                                    if (index == visibleFolders.lastIndex) down = if (canSave) saveFocus else defaultFocus
                                },
                                labelOverflow = TextOverflow.MiddleEllipsis,
                            )
                        }
                    }
                }
                !loadFailed -> Text("此目录没有子目录", color = TvColors.TextSecondary, style = TvType.meta)
            }
            if (loadFailed || saveFailed) {
                Text(if (saveFailed) "无法保存位置，请重试" else "无法读取此目录", color = TvColors.Error, style = TvType.body)
            }
            LaunchedEffect(selected) { firstFocus.requestFocus() }
        },
        actions = {
            TvActionButton(null, "取消", onClose, enabled = !saving, labelMode = TvLabelMode.Always,
                modifier = Modifier.focusRequester(cancelFocus).focusProperties {
                    up = firstFocus
                    left = FocusRequester.Cancel
                    right = defaultFocus
                })
            TvActionButton(null, "使用默认位置", { save(null) }, enabled = !saving, labelMode = TvLabelMode.Always,
                modifier = Modifier.focusRequester(defaultFocus).focusProperties {
                    up = firstFocus
                    left = cancelFocus
                    right = if (canSave) saveFocus else FocusRequester.Cancel
                })
            TvActionButton(
                TvIcons.Check, "保存到当前目录", { save(selected) }, labelMode = TvLabelMode.Always,
                enabled = canSave,
                modifier = Modifier.focusRequester(saveFocus).focusProperties {
                    up = firstFocus
                    left = defaultFocus
                    right = FocusRequester.Cancel
                },
            )
        },
    )
}
