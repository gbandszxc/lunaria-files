package com.github.gbandszxc.lunariafiles.ui.music

import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.github.gbandszxc.lunariafiles.data.persistence.AudioLibraryRepository
import com.github.gbandszxc.lunariafiles.data.persistence.AudioPlaylist
import com.github.gbandszxc.lunariafiles.data.persistence.AudioTrack
import com.github.gbandszxc.lunariafiles.data.persistence.PlaylistSummary
import com.github.gbandszxc.lunariafiles.domain.HistoryThumbnails
import com.github.gbandszxc.lunariafiles.playback.track
import com.github.gbandszxc.lunariafiles.ui.browser.FileConfirmation
import com.github.gbandszxc.lunariafiles.ui.browser.FileConfirmationDialog
import com.github.gbandszxc.lunariafiles.ui.browser.FileDialogText
import com.github.gbandszxc.lunariafiles.ui.browser.FileInputDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvActionTone
import com.github.gbandszxc.lunariafiles.ui.components.TvDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvMenuItem
import com.github.gbandszxc.lunariafiles.ui.components.tvClickable
import com.github.gbandszxc.lunariafiles.ui.preview.AudioPlaybackState
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvControlShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvFocusStyle
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvLuminousFocus
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/** 长按收藏时冻结发起操作的曲目，即使后台切歌也不会将下一首误加到歌单。 */
internal data class LibraryRequest(val add: AudioTrack? = null)

@Composable
internal fun MusicLibraryDialog(
    request: LibraryRequest,
    library: AudioLibraryRepository,
    playback: StateFlow<AudioPlaybackState>,
    hasDirectoryTracks: Boolean,
    onDismiss: () -> Unit,
    onResume: () -> Unit,
    onToggle: () -> Unit,
    onStop: () -> Unit,
    onDirectory: (Boolean) -> Unit,
    onPlay: (AudioTrack, List<AudioTrack>) -> Unit,
    onHistory: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val thumbnails = remember(context) { HistoryThumbnails(context) }
    LaunchedEffect(thumbnails) {
        try {
            awaitCancellation()
        } finally {
            thumbnails.close()
        }
    }
    val scope = rememberCoroutineScope()
    val summaries by library.summaries.collectAsState(initial = emptyList())
    val recent by library.lastTrack.collectAsState(initial = null)
    val player by playback.collectAsStateWithLifecycle()
    val current by remember(playback) {
        derivedStateOf { player.track() to player.playing }
    }
    var adding by remember(request) { mutableStateOf(request.add) }
    var selected by remember { mutableStateOf<AudioPlaylist?>(null) }
    var confirmation by remember { mutableStateOf<FileConfirmation?>(null) }
    var creating by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val backFocus = remember { FocusRequester() }
    val target = adding
    val list = selected
    val memberships by remember(target) {
        if (target == null) flowOf(emptyList()) else library.memberships(target.asFileItem())
    }.collectAsState(initial = emptyList())

    fun back() {
        when {
            busy -> Unit
            list != null -> selected = null
            target != null && request.add == null -> adding = null
            else -> onDismiss()
        }
        error = null
    }

    fun save(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = "无法更新歌单，请检查文件源"
            } finally {
                busy = false
            }
        }
    }

    fun added(name: String) {
        onDismiss()
        onMessage("已加入「$name」")
    }

    TvDialog(
        visible = true, onDismissRequest = ::back, dismissible = !busy,
        title = list?.name ?: if (target == null) "音乐" else "加入歌单",
        titleMaxLines = 1, icon = TvIcons.AudioLibrary, width = 610.dp,
        content = {
            if (error != null && !creating) FileDialogText(error.orEmpty())
            if (list != null) {
                PlaylistContents(
                    library, list, thumbnails, backFocus,
                    onPlay = { track, queue ->
                        onDismiss()
                        onPlay(track, queue)
                    },
                    remove = { track ->
                        confirmation = FileConfirmation(
                            "移除曲目", "从「${list.name}」移除「${track.title}」？原文件会保留。", "移除",
                        ) { save { library.remove(list.id, track) } }
                    },
                )
            } else key(target) {
                LibraryOverview(
                    summaries, thumbnails, target, memberships,
                    current = current.first, recent = recent, playing = current.second,
                    hasDirectoryTracks = hasDirectoryTracks,
                    onResume = { onDismiss(); onResume() },
                    onToggle = onToggle,
                    onStop = { onDismiss(); onStop() },
                    onDirectory = { onDismiss(); onDirectory(it) },
                    onHistory = { onDismiss(); onHistory() },
                    onChoose = { adding = it },
                    onSelect = { playlist ->
                        if (target == null) selected = playlist
                        else if (playlist.id in memberships) error = "已在「${playlist.name}」中"
                        else save {
                            if (library.add(playlist.id, target)) added(playlist.name)
                            else error = "已在「${playlist.name}」中"
                        }
                    },
                    onDelete = { playlist ->
                        confirmation = FileConfirmation(
                            "删除歌单", "删除「${playlist.name}」和其中的收藏记录？原文件会保留。", "删除",
                        ) { save { library.deletePlaylist(playlist.id) } }
                    },
                )
            }
        },
        actions = {
            if (list == null) {
                TvActionButton(
                    TvIcons.Plus, if (target == null) "新建歌单" else "新建并加入",
                    onClick = { creating = true; error = null },
                    labelMode = TvLabelMode.Always,
                )
            }
            TvActionButton(TvIcons.ArrowLeft, "返回", ::back, modifier = Modifier.focusRequester(backFocus), labelMode = TvLabelMode.Always)
        },
    )
    confirmation?.let { FileConfirmationDialog(it) { confirmation = null } }
    if (creating) {
        FileInputDialog(
            title = "新建歌单", label = "歌单名称", action = if (target == null) "创建" else "创建并加入",
            icon = TvIcons.AudioLibrary, focusInput = true, submitting = busy,
            placeholder = "输入歌单名称", error = error, valid = { it.trim().length in 1..80 },
            onValueChanged = { error = null },
            onDismiss = { creating = false; error = null },
            onSubmit = { name ->
                save {
                    if (library.createPlaylist(name, target) < 0) error = "同名歌单已存在"
                    else {
                        creating = false
                        if (target != null) added(name.trim())
                    }
                }
            },
        )
    }
}

@Composable
private fun LibraryOverview(
    summaries: List<PlaylistSummary>,
    thumbnails: HistoryThumbnails,
    target: AudioTrack?,
    memberships: List<Long>,
    current: AudioTrack?,
    recent: AudioTrack?,
    playing: Boolean,
    hasDirectoryTracks: Boolean,
    onResume: () -> Unit,
    onToggle: () -> Unit,
    onStop: () -> Unit,
    onDirectory: (Boolean) -> Unit,
    onHistory: () -> Unit,
    onChoose: (AudioTrack) -> Unit,
    onSelect: (AudioPlaylist) -> Unit,
    onDelete: (AudioPlaylist) -> Unit,
) {
    val first = remember { FocusRequester() }
    val track = current ?: recent
    val showPlayback = target == null && track != null
    val showDirectory = target == null && hasDirectoryTracks
    val showHistory = target == null
    if (target != null) {
        Text(
            target.title, style = TvType.rowTitle, color = TvColors.TextPrimary,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = TvSpacing.md, bottom = TvSpacing.sm),
        )
    }
    LazyColumn(
        modifier = Modifier.fillMaxWidth().heightIn(max = 350.dp),
        verticalArrangement = Arrangement.spacedBy(TvSpacing.xs),
    ) {
        if (showPlayback) {
            item("player") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm)) {
                    MusicRow(
                        track.title, if (current == null) "继续上次播放" else "回到正在播放",
                        track, thumbnails, TvIcons.Music, onResume,
                        Modifier.weight(1f).focusRequester(first),
                    )
                    if (current != null) {
                        TvActionButton(
                            if (playing) TvIcons.Pause else TvIcons.Play,
                            if (playing) "暂停" else "播放", onToggle,
                        )
                        TvActionButton(TvIcons.Stop, "停止", onStop)
                    }
                }
            }
        }
        if (showDirectory) item("folder") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm)) {
                TvMenuItem(
                    TvIcons.ListPlay, "顺序播放本目录", onClick = { onDirectory(false) },
                    modifier = Modifier.weight(1f), focusRequester = first.takeUnless { showPlayback },
                )
                TvMenuItem(TvIcons.Shuffle, "随机播放本目录", onClick = { onDirectory(true) }, modifier = Modifier.weight(1f))
            }
        }
        if (showHistory) {
            item("history") {
                TvMenuItem(
                    TvIcons.History, "音乐历史", onClick = onHistory, modifier = Modifier.fillMaxWidth(),
                    focusRequester = first.takeUnless { showPlayback || showDirectory },
                )
            }
            if (current != null) item("add") {
                TvMenuItem(
                    TvIcons.Plus, "将当前曲目加入歌单", onClick = { onChoose(current) }, modifier = Modifier.fillMaxWidth(),
                )
            }
            item("divider") { Box(Modifier.fillMaxWidth().height(1.dp).background(TvColors.Divider)) }
        }
        items(summaries, key = { it.playlist.id }) { summary ->
            val playlist = summary.playlist
            val favorite = playlist.id == AudioPlaylist.favorites.id
            val included = playlist.id in memberships
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm)) {
                MusicRow(
                    playlist.name, if (included) "已加入 · ${summary.trackCount} 首" else "${summary.trackCount} 首",
                    summary.cover, thumbnails, if (favorite) TvIcons.Heart else TvIcons.AudioLibrary,
                    onClick = { onSelect(playlist) },
                    modifier = Modifier.weight(1f).then(
                        if (target != null && favorite) Modifier.focusRequester(first) else Modifier,
                    ),
                    selected = included,
                )
                if (!favorite && target == null) {
                    TvActionButton(
                        TvIcons.Trash2, "删除", { onDelete(playlist) },
                        tone = TvActionTone.Destructive, contentDescription = "删除歌单 ${playlist.name}",
                    )
                }
            }
        }
    }
    val ready = showHistory || summaries.isNotEmpty()
    // 冷启动时续播快照可能在历史入口之后到达，首个可用操作仍应是「继续上次播放」。
    LaunchedEffect(ready, showPlayback) { if (ready) first.requestFocus() }
}

@Composable
private fun PlaylistContents(
    library: AudioLibraryRepository,
    playlist: AudioPlaylist,
    thumbnails: HistoryThumbnails,
    backFocus: FocusRequester,
    onPlay: (AudioTrack, List<AudioTrack>) -> Unit,
    remove: (AudioTrack) -> Unit,
) {
    val entries by remember(playlist.id) { library.playlist(playlist.id) }.collectAsState(initial = null)
    val tracks = remember(entries) { entries.orEmpty().map { it.track } }
    val first = remember { FocusRequester() }
    if (tracks.isEmpty()) {
        LaunchedEffect(entries) { if (entries != null) backFocus.requestFocus() }
        FileDialogText(if (entries == null) "正在读取歌单…" else "暂无曲目，在播放页长按收藏即可加入。")
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxWidth().heightIn(max = 350.dp),
        verticalArrangement = Arrangement.spacedBy(TvSpacing.xs),
    ) {
        items(tracks, key = { "${it.sourceKey}/${it.path}" }) { track ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm)) {
                MusicRow(
                    track.title,
                    listOf(track.artist, track.album, track.sourceTitle).filter(String::isNotBlank).joinToString(" · "),
                    track, thumbnails, TvIcons.Music,
                    onClick = { onPlay(track, tracks) },
                    modifier = Modifier.weight(1f).then(if (track == tracks.first()) Modifier.focusRequester(first) else Modifier),
                )
                TvActionButton(
                    TvIcons.Minus, "移除", { remove(track) }, contentDescription = "移除曲目 ${track.title}",
                    labelMode = TvLabelMode.OnFocus,
                )
            }
        }
    }
    LaunchedEffect(Unit) { first.requestFocus() }
}

@Composable
private fun MusicRow(
    title: String,
    subtitle: String,
    cover: AudioTrack?,
    thumbnails: HistoryThumbnails,
    fallback: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
) {
    var focused by remember { mutableStateOf(false) }
    val file by produceState<File?>(null, cover, thumbnails) {
        value = null
        if (cover != null) value = thumbnails.load(cover.asFileItem())
    }
    val foreground = if (focused) TvColors.OnFocus else TvColors.TextPrimary
    Row(
        modifier.height(58.dp)
            .tvLuminousFocus(
                shape = TvControlShape, focused = focused, style = TvFocusStyle.LuminousPill,
                idleTint = if (selected) TvColors.GlassSelected else Color.Transparent,
                scaleOnFocus = 1.01f,
            )
            .clip(TvControlShape)
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .tvClickable(onClick = onClick)
            .padding(horizontal = TvSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
    ) {
        Box(Modifier.size(42.dp).clip(TvControlShape), contentAlignment = Alignment.Center) {
            if (file == null) Icon(fallback, null, tint = if (focused) foreground else TvColors.Accent)
            else AsyncImage(file, contentDescription = null, modifier = Modifier.size(42.dp), contentScale = ContentScale.Crop)
        }
        Column(Modifier.weight(1f)) {
            Text(
                title, style = TvType.rowTitle, color = foreground, maxLines = 1,
                modifier = if (focused) Modifier.basicMarquee(iterations = Int.MAX_VALUE) else Modifier,
                overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
            )
            Text(
                subtitle, style = TvType.meta, color = if (focused) TvColors.OnFocusMuted else TvColors.TextSecondary,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (selected) Icon(TvIcons.Check, contentDescription = "已加入", tint = foreground)
    }
}
