package com.github.gbandszxc.lunariafiles.ui.preview

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.domain.LoadedVideoSubtitle
import com.github.gbandszxc.lunariafiles.domain.VideoSubtitleFormat
import com.github.gbandszxc.lunariafiles.domain.VideoSubtitleMatch
import com.github.gbandszxc.lunariafiles.domain.readVideoSubtitle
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

@Composable
internal fun SubtitlePickerDialog(
    media: StreamingMedia,
    onSelect: (LoadedVideoSubtitle) -> Unit,
    onDismiss: () -> Unit,
    matches: List<VideoSubtitleMatch> = emptyList(),
    active: FileHandle? = null,
    embeddedTracks: List<EmbeddedVideoSubtitle> = emptyList(),
    activeEmbeddedId: String? = null,
    onSelectEmbedded: (String) -> Unit = {},
) {
    val source = media.source
    val context = LocalContext.current
    var browsing by remember { mutableStateOf(false) }
    val hasChoices = matches.isNotEmpty() || embeddedTracks.isNotEmpty()
    val showChoices = hasChoices && !browsing
    val matchedFiles = remember(matches) { matches.map(VideoSubtitleMatch::file) }
    val languages = remember(matches) { matches.associate { it.file.handle to it.language } }
    var path by remember { mutableStateOf(media.item.handle.path.substringBeforeLast('/', "")) }
    var selected by remember(path, showChoices) { mutableStateOf<FileItem?>(null) }
    var selectionError by remember(path, showChoices) { mutableStateOf<String?>(null) }
    var needsLocalAccess by remember {
        mutableStateOf(source.kind == SourceKind.Local && Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager())
    }
    val localAccess = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (Build.VERSION.SDK_INT >= 30) needsLocalAccess = !Environment.isExternalStorageManager()
    }
    var entries by remember(path, needsLocalAccess, showChoices) { mutableStateOf<List<FileItem>?>(null) }
    var directoryError by remember(path, needsLocalAccess, showChoices) { mutableStateOf(false) }
    LaunchedEffect(path, needsLocalAccess, showChoices) {
        if (showChoices) return@LaunchedEffect
        try {
            entries = source.list(path).filter {
                it.kind == FileKind.Directory || VideoSubtitleFormat.fromName(it.name) != null
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            directoryError = true
        }
    }
    LaunchedEffect(selected) {
        val item = selected ?: return@LaunchedEffect
        val cues = try {
            readVideoSubtitle(source, item.handle.path)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (invalid: IllegalArgumentException) {
            selectionError = invalid.message ?: "字幕格式无效"
            null
        } catch (_: Exception) {
            selectionError = "无法读取字幕文件"
            null
        }
        selected = null
        if (cues != null) onSelect(LoadedVideoSubtitle(item, cues))
    }

    val firstEntryFocus = remember { FocusRequester() }
    val parentFocus = remember { FocusRequester() }
    val accessFocus = remember { FocusRequester() }
    val cancelFocus = remember { FocusRequester() }
    TvDialog(
        visible = true,
        onDismissRequest = {
            if (browsing && hasChoices) browsing = false else onDismiss()
        },
        title = "选择字幕",
        icon = TvIcons.FileText,
        width = 520.dp,
        content = {
            if (!showChoices) {
                Text(
                    text = "${source.title} / $path",
                    modifier = Modifier.padding(bottom = TvSpacing.xs),
                    style = TvType.meta,
                    color = TvColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                )
            }
            if (!showChoices && path.isNotEmpty()) {
                TvMenuItem(
                    icon = TvIcons.FolderUp,
                    label = "上一级",
                    modifier = Modifier.fillMaxWidth(),
                    focusRequester = parentFocus,
                    onClick = { path = path.substringBeforeLast('/', "") },
                )
            }
            val files = if (showChoices) matchedFiles else entries
            val tracks = if (showChoices) embeddedTracks else emptyList()
            val initialIndex = tracks.indexOfFirst { it.id == activeEmbeddedId }.takeIf { it >= 0 }
                ?: files?.indexOfFirst { it.handle == active }?.takeIf { showChoices && it >= 0 }?.let { tracks.size + it }
                ?: 0
            when {
                directoryError -> PickerMessage("无法读取此目录", error = true)
                files == null -> Box(Modifier.fillMaxWidth().padding(TvSpacing.sm), contentAlignment = Alignment.Center) {
                    TvSpinner(size = 24.dp)
                }
                files.isEmpty() && tracks.isEmpty() -> PickerMessage("此目录没有子目录或 ASS、SSA、SRT 字幕")
                else -> key(path, needsLocalAccess, showChoices) {
                    LazyColumn(
                        Modifier.fillMaxWidth().weight(1f, fill = false),
                        state = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex),
                    ) {
                        itemsIndexed(tracks, key = { _, track -> "track:${track.id}" }) { index, track ->
                            val isActive = track.id == activeEmbeddedId
                            val description = track.language?.let { "内嵌 / $it" } ?: "内嵌"
                            TvMenuItem(
                                icon = if (isActive) TvIcons.Check else TvIcons.FileText,
                                label = track.title,
                                selected = isActive,
                                trailing = description,
                                modifier = Modifier.fillMaxWidth().semantics {
                                    this.selected = isActive
                                    stateDescription = description
                                },
                                labelOverflow = TextOverflow.MiddleEllipsis,
                                focusRequester = if (index == initialIndex) firstEntryFocus else null,
                                onClick = { if (isActive) onDismiss() else onSelectEmbedded(track.id) },
                            )
                        }
                        itemsIndexed(files, key = { _, item -> "file:${item.handle.path}" }) { index, item ->
                            val isDirectory = item.kind == FileKind.Directory
                            val isActive = !isDirectory && item.handle == active
                            val language = languages[item.handle] ?: "未标注语言".takeIf { showChoices }
                            TvMenuItem(
                                icon = when {
                                    isDirectory -> TvIcons.Folder
                                    isActive -> TvIcons.Check
                                    else -> TvIcons.FileText
                                },
                                label = item.name,
                                selected = isActive,
                                trailing = language,
                                modifier = Modifier.fillMaxWidth().semantics {
                                    if (!isDirectory) {
                                        this.selected = isActive
                                        if (language != null) stateDescription = language
                                    }
                                },
                                labelOverflow = TextOverflow.MiddleEllipsis,
                                focusRequester = if (tracks.size + index == initialIndex) firstEntryFocus else null,
                                onClick = {
                                    if (isDirectory) {
                                        path = item.handle.path
                                    } else if (isActive) {
                                        onDismiss()
                                    } else if (selected == null) {
                                        selectionError = null
                                        selected = item
                                    }
                                },
                            )
                        }
                    }
                }
            }
            selectionError?.let { PickerMessage(it, error = true) }
            if (selected != null) PickerMessage("正在加载字幕…")
            LaunchedEffect(path, files, tracks, directoryError, needsLocalAccess, showChoices) {
                val target = when {
                    tracks.isNotEmpty() || !files.isNullOrEmpty() -> firstEntryFocus
                    files == null && !directoryError && path.isNotEmpty() -> parentFocus
                    needsLocalAccess -> accessFocus
                    path.isNotEmpty() -> parentFocus
                    else -> cancelFocus
                }
                withFrameNanos { }
                if (!runCatching { target.requestFocus() }.getOrDefault(false)) cancelFocus.requestFocus()
            }
        },
        actions = {
            if (!showChoices && needsLocalAccess) {
                TvActionButton(
                    icon = null,
                    label = "授权访问所有文件",
                    labelMode = TvLabelMode.Always,
                    modifier = Modifier.focusRequester(accessFocus),
                    onClick = {
                        try {
                            localAccess.launch(Intent(
                                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                "package:${context.packageName}".toUri(),
                            ))
                        } catch (_: ActivityNotFoundException) {
                            selectionError = "此设备无法打开文件访问授权设置"
                        }
                    },
                )
            }
            if (hasChoices) {
                TvActionButton(
                    icon = null,
                    label = if (showChoices) "浏览文件" else "字幕列表",
                    labelMode = TvLabelMode.Always,
                    onClick = { browsing = showChoices },
                )
            }
            TvActionButton(
                icon = null,
                label = "取消",
                onClick = onDismiss,
                labelMode = TvLabelMode.Always,
                modifier = Modifier.focusRequester(cancelFocus),
            )
        },
    )
}

@Composable
private fun PickerMessage(message: String, error: Boolean = false) {
    Text(
        text = message,
        modifier = Modifier.padding(vertical = TvSpacing.sm),
        color = if (error) TvColors.Error else TvColors.TextSecondary,
        style = TvType.body,
    )
}
