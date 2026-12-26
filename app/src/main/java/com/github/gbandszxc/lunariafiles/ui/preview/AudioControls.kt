package com.github.gbandszxc.lunariafiles.ui.preview

import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.persistence.LyricStyle
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.plugins.PluginActions
import com.github.gbandszxc.lunariafiles.plugins.PluginSurface
import com.github.gbandszxc.lunariafiles.plugins.externalEnabledPlugins
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvActionTone
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvSeekBar
import com.github.gbandszxc.lunariafiles.ui.components.TvSpinner
import com.github.gbandszxc.lunariafiles.ui.theme.LocalTvMotionEnabled
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvMotion
import com.github.gbandszxc.lunariafiles.ui.theme.TvPillShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvSizes
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass
import com.github.gbandszxc.lunariafiles.viewmodel.PreviewState
import kotlinx.coroutines.delay

@Composable
internal fun AudioTopBar(
    media: StreamingMedia?,
    fileName: String,
    path: String,
    tracks: List<FileItem>,
    hasMedia: Boolean,
    focus: AudioFocusTargets,
    actions: AudioPlayerActions,
    onQueue: () -> Unit,
    onSettings: () -> Unit,
    onInfo: () -> Unit,
) {
    val plugins = externalEnabledPlugins(PluginSurface.Audio)
    val selected = remember(tracks, path) { tracks.indexOfFirst { it.handle.path == path } }
    val down = if (hasMedia) focus.cover else FocusRequester.Cancel
    val first = if (tracks.isNotEmpty()) focus.queue else focus.library
    val afterSettings = when {
        plugins.isNotEmpty() -> focus.plugin
        hasMedia -> focus.info
        else -> FocusRequester.Cancel
    }
    val beforeInfo = if (plugins.isNotEmpty()) focus.plugin else focus.settings
    fun item(current: FocusRequester, left: FocusRequester, right: FocusRequester): Modifier =
        (if (hasMedia) Modifier.trackAudioFocus(focus, current) else Modifier).audioFocus(current, left, right, down = down)
    Row(
        Modifier.fillMaxWidth().height(TvSizes.toolbar),
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TvActionButton(
            icon = TvIcons.Stop,
            label = "停止并退出",
            labelMode = TvLabelMode.OnFocus,
            tone = TvActionTone.Destructive,
            onClick = actions.onStopAndExit,
            modifier = item(focus.stop, FocusRequester.Cancel, first),
        )
        Text(
            text = if (selected >= 0) "正在播放   ${selected + 1} / ${tracks.size}" else "音频播放",
            color = TvColors.TextSecondary,
            style = TvType.label,
            modifier = Modifier.weight(1f).padding(start = TvSpacing.xs),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (tracks.isNotEmpty()) {
            TvActionButton(TvIcons.List, "选曲", onQueue, item(focus.queue, focus.stop, focus.library),
                labelMode = TvLabelMode.OnFocus)
        }
        TvActionButton(
            TvIcons.AudioLibrary, "歌单", actions.onOpenLibrary,
            item(focus.library, if (tracks.isEmpty()) focus.stop else focus.queue, focus.settings),
            labelMode = TvLabelMode.OnFocus,
        )
        TvActionButton(
            TvIcons.Settings, "音频显示", onSettings,
            item(focus.settings, focus.library, afterSettings),
            labelMode = TvLabelMode.OnFocus,
        )
        PluginActions(
            plugins, PluginSurface.Audio, fileName, path,
            item(focus.plugin, focus.settings, if (hasMedia) focus.info else FocusRequester.Cancel),
            media = media,
        )
        if (hasMedia) {
            TvActionButton(TvIcons.Info, "信息", onInfo, item(focus.info, beforeInfo, FocusRequester.Cancel))
        }
    }
}

@Composable
internal fun AudioBody(
    track: String,
    title: String,
    painter: Painter?,
    state: PreviewState,
    style: LyricStyle,
    audio: AudioPlaybackState,
    actions: AudioPlayerActions,
    focus: AudioFocusTargets,
    queueAvailable: Boolean,
    onOpenCover: () -> Unit,
    modifier: Modifier,
) {
    val current by rememberUpdatedState(actions)
    Row(
        modifier.fillMaxWidth()
            .horizontalSwipe({ current.onPrevious() }, { current.onNext() }),
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.xxxl),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(0.3f).fillMaxHeight(), contentAlignment = Alignment.Center) {
            AudioCoverButton(
                painter = painter,
                onOpen = onOpenCover,
                modifier = Modifier.trackAudioFocus(focus, focus.cover).audioFocus(
                    requester = focus.cover,
                    right = if (state.timedText.isNotEmpty()) focus.lyrics else focus.seek,
                    up = if (queueAvailable) focus.queue else focus.library,
                    down = focus.seek,
                ),
            )
        }
        BoxWithConstraints(Modifier.weight(0.7f).fillMaxHeight()) {
            val compact = maxHeight < 320.dp || maxWidth < 420.dp
            val singleLine = maxHeight < 190.dp
            Column(Modifier.fillMaxWidth()) {
                AudioTrackInfo(title, audio.artist, audio.album, state.media, compact, singleLine)
                AudioTimeline(track, audio, actions, state.lyricsSource, focus, compact)
                AudioLyrics(
                    track = track,
                    cues = state.timedText,
                    positionMs = audio.positionMs,
                    loading = state.lyricsLoading,
                    style = style,
                    fullscreen = false,
                    onSeek = actions.onSeek,
                    modifier = Modifier.weight(1f).fillMaxWidth()
                        .trackAudioFocus(focus, focus.lyrics)
                        .audioFocus(focus.lyrics, left = focus.cover),
                )
            }
        }
    }
}

@Composable
internal fun AudioTrackInfo(
    title: String,
    artist: String,
    album: String,
    media: StreamingMedia?,
    compact: Boolean,
    singleLine: Boolean = false,
) {
    val artistText = artist.ifBlank { media?.source?.title.orEmpty() }
    val albumText = album.ifBlank {
        media?.item?.handle?.path?.substringBeforeLast('/', "")?.substringAfterLast('/').orEmpty()
    }
    val marquee = if (LocalTvMotionEnabled.current) Modifier.basicMarquee(iterations = Int.MAX_VALUE) else Modifier
    val primary = if (compact) {
        listOf(artistText, albumText).filter(String::isNotBlank).distinct().joinToString(" · ")
    } else artistText
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TvSpacing.xs)) {
        Text(
            text = if (singleLine && primary.isNotBlank()) "$title · $primary" else title,
            modifier = marquee,
            color = TvColors.TextPrimary,
            style = if (compact) TvType.sectionTitle else TvType.pageTitle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!singleLine && primary.isNotBlank()) {
            Text(
                text = primary, color = TvColors.TextSecondary, style = if (compact) TvType.meta else TvType.body,
                modifier = marquee, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (!compact && albumText.isNotBlank() && artistText != albumText) {
            Text(
                text = albumText, color = TvColors.TextSecondary, style = TvType.meta,
                modifier = marquee, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AudioTimeline(
    track: String,
    audio: AudioPlaybackState,
    actions: AudioPlayerActions,
    source: String?,
    focus: AudioFocusTargets,
    compact: Boolean,
) {
    val controller = remember(track) { AudioSeekController() }
    var touchPreview by remember(track) { mutableStateOf<Long?>(null) }
    var lastEvent by remember(track) { mutableLongStateOf(0) }
    val current by rememberUpdatedState(actions)
    fun finish() {
        controller.finish()?.let(current.onSeek)
        lastEvent = 0L
    }
    LaunchedEffect(controller, lastEvent) {
        if (lastEvent != 0L) {
            delay(AudioSeekController.IDLE_COMMIT_MS)
            finish()
        }
    }
    val position = touchPreview ?: controller.previewMs ?: audio.positionMs
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = if (compact) TvSpacing.xs else TvSpacing.md),
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AudioTime(position, audio.durationMs)
        if (audio.buffering || audio.reconnecting) TvSpinner(size = TvSizes.icon)
        Text(
            text = audio.error ?: if (audio.reconnecting) "正在重连 SMB…" else source.orEmpty(),
            style = TvType.caption,
            color = if (audio.error != null) TvColors.Error else TvColors.TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    TvSeekBar(
        positionProvider = { position },
        bufferedProvider = { 0L },
        durationMs = audio.durationMs,
        onSeek = { current.onSeek(it) },
        onScrubPreview = { touchPreview = it },
        onScrubStateChanged = { if (!it) touchPreview = null },
        modifier = Modifier.fillMaxWidth()
            .trackAudioFocus(focus, focus.seek)
            .audioFocus(focus.seek, up = focus.cover, down = focus.controls.getValue(focus.lastControl))
            .onFocusChanged { if (!it.isFocused) finish() }
            .onPreviewKeyEvent { event ->
                when {
                    event.isAudioConfirm -> {
                        if (event.type == KeyEventType.KeyUp && !event.nativeKeyEvent.isCanceled) {
                            actions.onTogglePlayPause()
                        }
                        true
                    }
                    event.key == Key.DirectionLeft || event.key == Key.DirectionRight -> {
                        if (event.type == KeyEventType.KeyDown) {
                            lastEvent = event.nativeKeyEvent.eventTime
                            controller.step(
                                forward = event.key == Key.DirectionRight,
                                repeatCount = event.nativeKeyEvent.repeatCount,
                                positionMs = audio.positionMs,
                                durationMs = audio.durationMs,
                                eventTimeMs = lastEvent,
                            )?.let(actions.onSeek)
                        } else finish()
                        true
                    }
                    else -> false
                }
            },
    )
}

@Composable
internal fun AudioTime(positionMs: Long, durationMs: Long) {
    Text(
        text = "${formatAudioTime(positionMs)} / ${formatAudioTime(durationMs)}",
        style = TvType.meta,
        color = TvColors.TextSecondary,
        maxLines = 1,
    )
}

internal fun formatAudioTime(ms: Long): String {
    val total = ms.coerceAtLeast(0L) / 1000
    fun pad(value: Long) = value.toString().padStart(2, '0')
    val hours = if (total >= 3600) "${total / 3600}:" else ""
    return "$hours${pad(total / 60 % 60)}:${pad(total % 60)}"
}

@Composable
internal fun AudioControlBar(
    audio: AudioPlaybackState,
    actions: AudioPlayerActions,
    focus: AudioFocusTargets,
    onTimer: () -> Unit,
    onLyrics: () -> Unit,
    onModeChange: () -> Unit,
) {
    val remaining = sleepTimerMinutes(audio.sleepTimerRemainingMs)
    val timer = remaining > 0
    Row(
        Modifier.tvLiquidGlass(TvPillShape, TvColors.GlassPanel, elevationShadow = true)
            .horizontalScroll(rememberScrollState())
            .padding(TvSpacing.sm),
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AudioButton(focus, AudioControl.Previous, TvIcons.SkipBack, "上一首", actions.onPrevious)
        AudioButton(
            focus, AudioControl.Play,
            if (audio.playWhenReady) TvIcons.Pause else TvIcons.Play,
            if (audio.playWhenReady) "暂停" else "播放",
            actions.onTogglePlayPause,
            selected = true,
        )
        AudioButton(focus, AudioControl.Next, TvIcons.SkipForward, "下一首", actions.onNext)
        AudioButton(
            focus, AudioControl.Mode,
            when (audio.playMode) {
                AudioPlayMode.Sequential -> TvIcons.ListPlay
                AudioPlayMode.RepeatOne -> TvIcons.RepeatOne
                AudioPlayMode.RepeatAll -> TvIcons.Repeat
                AudioPlayMode.Shuffle -> TvIcons.Shuffle
            },
            audio.playMode.label,
            onModeChange,
        )
        AudioButton(
            focus, AudioControl.Favorite,
            if (audio.favorite) TvIcons.HeartFilled else TvIcons.Heart,
            if (audio.favorite) "取消收藏" else "收藏",
            actions.onToggleFavorite,
            selected = audio.favorite,
            onLongClick = actions.onChoosePlaylist,
        )
        AudioButton(
            focus, AudioControl.Timer,
            if (timer) TvIcons.SleepActive else TvIcons.Sleep,
            if (timer) "$remaining 分钟" else "睡眠定时",
            onTimer,
            selected = timer,
        )
        AudioButton(focus, AudioControl.Lyrics, TvIcons.Lyrics, "全屏歌词", onLyrics)
        AudioButton(focus, AudioControl.Files, TvIcons.ReturnToFiles, "返回文件页", actions.onBack)
        AudioButton(focus, AudioControl.Locate, TvIcons.Locate, "定位当前曲目", actions.onLocate)
    }
}

@Composable
private fun AudioButton(
    focus: AudioFocusTargets,
    control: AudioControl,
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
) {
    val target = focus.controls.getValue(control)
    val labelMode = when (control) {
        AudioControl.Previous, AudioControl.Play, AudioControl.Next, AudioControl.Favorite -> TvLabelMode.Never
        AudioControl.Timer -> if (selected) TvLabelMode.Always else TvLabelMode.OnFocus
        else -> TvLabelMode.OnFocus
    }
    val bringIntoView = remember { BringIntoViewRequester() }
    val motion = LocalTvMotionEnabled.current
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(focused, label, motion) {
        if (focused) {
            bringIntoView.bringIntoView()
            if (labelMode != TvLabelMode.OnFocus) return@LaunchedEffect
            if (motion) {
                // 交给公共按钮完成展开，方向键连续移焦会取消上一次补偿。
                delay(TvMotion.expandMs.toLong())
            } else {
                withFrameNanos { }
            }
            bringIntoView.bringIntoView()
        }
    }
    fun adjacent(offset: Int): FocusRequester = AudioControl.entries.getOrNull(control.ordinal + offset)
        ?.let(focus.controls::getValue) ?: FocusRequester.Cancel
    TvActionButton(
        icon = icon,
        label = label,
        labelMode = labelMode,
        tone = if (control == AudioControl.Mode) TvActionTone.Primary else TvActionTone.Ghost,
        selected = selected,
        onClick = onClick,
        onLongClick = onLongClick,
        contentDescription = when {
            onLongClick != null -> "$label，长按加入歌单"
            control == AudioControl.Timer && selected -> "睡眠定时，剩余$label"
            else -> label
        },
        modifier = Modifier.trackAudioFocus(focus, target)
            .bringIntoViewRequester(bringIntoView)
            .onFocusChanged {
                focused = it.isFocused
                if (focused) focus.lastControl = control
            }
            .audioFocus(target, left = adjacent(-1), right = adjacent(1), up = focus.seek),
    )
}
