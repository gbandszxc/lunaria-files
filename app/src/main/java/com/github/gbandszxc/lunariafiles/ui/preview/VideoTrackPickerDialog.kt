package com.github.gbandszxc.lunariafiles.ui.preview

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.ui.semantics.heading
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
import com.github.gbandszxc.lunariafiles.domain.VideoSidecarMatch
import com.github.gbandszxc.lunariafiles.domain.isVideoAudioSidecar
import com.github.gbandszxc.lunariafiles.plugins.danmaku.isDanmakuFile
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
    matches: List<VideoSidecarMatch> = emptyList(),
    active: FileHandle? = null,
    embeddedTracks: List<EmbeddedVideoTrack> = emptyList(),
    activeEmbeddedId: String? = null,
    onSelectEmbedded: (String) -> Unit = {},
) {
    VideoTrackPickerDialog(
        media = media,
        kind = VideoTrackKind.Subtitle,
        matches = matches,
        active = active,
        embeddedTracks = embeddedTracks,
        activeEmbeddedId = activeEmbeddedId,
        onSelectEmbedded = onSelectEmbedded,
        onSelectFile = { onSelect(LoadedVideoSubtitle(it, readVideoSubtitle(media.source, it.handle.path))) },
        onDismiss = onDismiss,
    )
}

internal enum class VideoTrackKind(val label: String) { Audio("音轨"), Subtitle("字幕"), Danmaku("弹幕") }

@Composable
internal fun VideoTrackPickerDialog(
    media: StreamingMedia,
    kind: VideoTrackKind,
    matches: List<VideoSidecarMatch>,
    active: FileHandle?,
    embeddedTracks: List<EmbeddedVideoTrack>,
    activeEmbeddedId: String?,
    onSelectEmbedded: (String) -> Unit,
    onSelectFile: suspend (FileItem) -> Unit,
    onDismiss: () -> Unit,
) {
    val source = media.source
    val context = LocalContext.current
    var browsing by remember { mutableStateOf(false) }
    val hasChoices = matches.isNotEmpty() || embeddedTracks.isNotEmpty()
    val showChoices = hasChoices && !browsing
    val matchedFiles = remember(matches) { matches.map(VideoSidecarMatch::file) }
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
            val files = source.list(path).filter {
                it.kind == FileKind.Directory || when (kind) {
                    VideoTrackKind.Audio -> it.isVideoAudioSidecar()
                    VideoTrackKind.Subtitle -> VideoSubtitleFormat.fromName(it.name) != null
                    VideoTrackKind.Danmaku -> isDanmakuFile(it)
                }
            }
            entries = if (kind == VideoTrackKind.Danmaku) {
                val stem = media.item.name.substringBeforeLast('.')
                files.sortedByDescending { it.kind != FileKind.Directory && it.name.startsWith("$stem.", true) }
            } else files
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            directoryError = true
        }
    }
    LaunchedEffect(selected) {
        val item = selected ?: return@LaunchedEffect
        try {
            onSelectFile(item)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (invalid: IllegalArgumentException) {
            selectionError = invalid.message ?: "${kind.label}格式无效"
        } catch (_: Exception) {
            selectionError = "无法读取${kind.label}文件"
        }
        selected = null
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
        title = "选择${kind.label}",
        icon = if (kind == VideoTrackKind.Audio) TvIcons.Music else TvIcons.FileText,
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
            val trackStart = if (tracks.isEmpty()) 0 else 1
            val fileStart = trackStart + tracks.size + if (showChoices && matchedFiles.isNotEmpty()) 1 else 0
            val initialIndex = tracks.indexOfFirst { it.id == activeEmbeddedId }.takeIf { it >= 0 }?.let { trackStart + it }
                ?: files?.indexOfFirst { it.handle == active }?.takeIf { showChoices && it >= 0 }?.let { fileStart + it }
                ?: if (tracks.isEmpty()) fileStart else trackStart
            when {
                directoryError -> PickerMessage("无法读取此目录", error = true)
                files == null -> Box(Modifier.fillMaxWidth().padding(TvSpacing.sm), contentAlignment = Alignment.Center) {
                    TvSpinner(size = 24.dp)
                }
                files.isEmpty() && tracks.isEmpty() -> PickerMessage(when (kind) {
                    VideoTrackKind.Audio -> "此目录没有子目录或音轨文件"
                    VideoTrackKind.Subtitle -> "此目录没有子目录或 ASS、SSA、SRT 字幕"
                    VideoTrackKind.Danmaku -> "此目录没有子目录或 XML、JSON 弹幕文件"
                })
                else -> key(path, needsLocalAccess, showChoices) {
                    LazyColumn(
                        Modifier.fillMaxWidth().weight(1f, fill = false),
                        state = rememberLazyListState(initialFirstVisibleItemIndex = (initialIndex - 1).coerceAtLeast(0)),
                        contentPadding = PaddingValues(horizontal = TvSpacing.xs),
                        verticalArrangement = Arrangement.spacedBy(TvSpacing.xs),
                    ) {
                        if (tracks.isNotEmpty()) item(key = "embedded-group") { TrackGroupLabel("内嵌${kind.label}") }
                        itemsIndexed(tracks, key = { _, track -> "track:${track.id}" }) { index, track ->
                            val isActive = track.id == activeEmbeddedId
                            TvMenuItem(
                                icon = TvIcons.Check.takeIf { isActive },
                                label = track.title,
                                trailing = track.language,
                                modifier = Modifier.fillMaxWidth().semantics {
                                    this.selected = isActive
                                    stateDescription = track.language?.let { "内嵌 / $it" } ?: "内嵌"
                                },
                                labelOverflow = TextOverflow.MiddleEllipsis,
                                focusRequester = if (trackStart + index == initialIndex) firstEntryFocus else null,
                                onClick = { if (isActive) onDismiss() else onSelectEmbedded(track.id) },
                            )
                        }
                        if (showChoices && files.isNotEmpty()) item(key = "sidecar-group") { TrackGroupLabel("外挂${kind.label}") }
                        itemsIndexed(files, key = { _, item -> "file:${item.handle.path}" }) { index, item ->
                            val isDirectory = item.kind == FileKind.Directory
                            val isActive = !isDirectory && item.handle == active
                            val language = languages[item.handle] ?: "未标注语言".takeIf { showChoices }
                            TvMenuItem(
                                icon = when {
                                    isDirectory -> TvIcons.Folder
                                    isActive -> TvIcons.Check
                                    showChoices -> null
                                    kind == VideoTrackKind.Audio -> TvIcons.Music
                                    else -> TvIcons.FileText
                                },
                                label = item.name,
                                selected = isActive && !showChoices,
                                trailing = language,
                                modifier = Modifier.fillMaxWidth().semantics {
                                    if (!isDirectory) {
                                        this.selected = isActive
                                        if (language != null) stateDescription = language
                                    }
                                },
                                labelOverflow = TextOverflow.MiddleEllipsis,
                                focusRequester = if (fileStart + index == initialIndex) firstEntryFocus else null,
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
            if (selected != null) PickerMessage("正在加载${kind.label}…")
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
                    label = if (showChoices) "浏览文件" else "${kind.label}列表",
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
private fun TrackGroupLabel(label: String) {
    Text(
        text = label,
        modifier = Modifier.padding(start = TvSpacing.md, top = TvSpacing.xs).semantics { heading() },
        color = TvColors.TextSecondary,
        style = TvType.meta,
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
