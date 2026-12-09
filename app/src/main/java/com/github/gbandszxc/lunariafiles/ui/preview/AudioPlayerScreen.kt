package com.github.gbandszxc.lunariafiles.ui.preview

import com.github.gbandszxc.lunariafiles.plugins.PluginActions
import com.github.gbandszxc.lunariafiles.plugins.PluginSurface
import com.github.gbandszxc.lunariafiles.plugins.enabledPlugins

import android.graphics.Bitmap
import android.graphics.Color as BitmapColor
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.maxBitmapSize
import coil3.request.transformations
import coil3.size.Scale
import coil3.size.Size
import coil3.transform.Transformation
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutAction
import com.github.gbandszxc.lunariafiles.domain.FileInfoBuilder
import com.github.gbandszxc.lunariafiles.domain.FileProperty
import com.github.gbandszxc.lunariafiles.ui.components.FileInfoDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.onShortcutKey
import com.github.gbandszxc.lunariafiles.ui.components.TvActionTone
import com.github.gbandszxc.lunariafiles.ui.components.TvChip
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvSeekBar
import com.github.gbandszxc.lunariafiles.ui.components.TvSpinner
import com.github.gbandszxc.lunariafiles.ui.components.tvClickable
import com.github.gbandszxc.lunariafiles.ui.theme.LocalAppShortcuts
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvFileKindColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvFocusStyle
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvPanelShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvPillShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvSizes
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvBackdrop
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass
import com.github.gbandszxc.lunariafiles.ui.theme.tvLuminousFocus
import com.github.gbandszxc.lunariafiles.viewmodel.PreviewState
import java.io.File
import java.util.concurrent.TimeUnit

private enum class AudioOverlay { None, Cover, Lyrics }

private const val AudioAmbientEdgePx = 160
private const val AudioAmbientRadiusPx = 12

@Composable
fun AudioPreview(
    name: String,
    selectedPath: String,
    state: PreviewState,
    audio: AudioPlaybackState,
    tracks: List<FileItem>,
    onSelectTrack: (FileItem) -> Unit,
    actions: AudioPlayerActions,
) {
    val title = audio.title.ifBlank { name }
    val subtitle = listOf(audio.artist, audio.album)
        .filter { it.isNotBlank() }
        .joinToString(" · ")
    val context = LocalContext.current
    val ambientRequest = remember(context, state.cover) {
        state.cover?.let { cover ->
            ImageRequest.Builder(context)
                .data(cover)
                .size(AudioAmbientEdgePx, AudioAmbientEdgePx)
                .maxBitmapSize(Size(AudioAmbientEdgePx, AudioAmbientEdgePx))
                .scale(Scale.FIT)
                .allowHardware(false)
                .transformations(AudioAmbientBlur)
                .build()
        }
    }
    val ambientArtwork = ambientRequest?.let { request ->
        key(request) { rememberAsyncImagePainter(model = request) }
    }

    var overlay by remember { mutableStateOf(AudioOverlay.None) }
    var showSleepTimer by remember { mutableStateOf(false) }
    var showInfoDialog by remember { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }
    var pendingFocus by remember { mutableStateOf<FocusRequester?>(null) }

    val playFocus = remember { FocusRequester() }
    val coverFocus = remember { FocusRequester() }
    val lyricsButtonFocus = remember { FocusRequester() }
    val sleepTimerFocus = remember { FocusRequester() }
    val queueFocus = remember { FocusRequester() }

    val hasMedia = state.media != null && !state.loading && state.error == null
    val canOpenQueue = hasMedia && tracks.isNotEmpty()
    LaunchedEffect(hasMedia) { if (hasMedia) playFocus.requestFocus() }
    LaunchedEffect(overlay, showSleepTimer, showInfoDialog, pendingFocus) {
        if (overlay == AudioOverlay.None && !showSleepTimer && !showInfoDialog) {
            runCatching { pendingFocus?.requestFocus() }
            pendingFocus = null
        }
    }

    fun closeOverlay(restore: FocusRequester) {
        pendingFocus = restore
        overlay = AudioOverlay.None
    }

    fun closeSleepTimer() {
        pendingFocus = sleepTimerFocus
        showSleepTimer = false
    }

    BackHandler(enabled = showInfoDialog) { showInfoDialog = false }
    BackHandler(enabled = overlay == AudioOverlay.Cover) { closeOverlay(coverFocus) }
    BackHandler(enabled = overlay == AudioOverlay.Lyrics) { closeOverlay(lyricsButtonFocus) }
    val shortcuts = LocalAppShortcuts.current

    Box(Modifier.fillMaxSize().onShortcutKey(shortcuts.keyCode(ShortcutAction.AudioQueue)) {
        if (canOpenQueue && overlay == AudioOverlay.None) showQueue = true
    }.tvBackdrop()) {
        if (overlay == AudioOverlay.None) AudioAmbient(ambientArtwork)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = TvSpacing.xxl, vertical = TvSpacing.lg),
        ) {
            AudioTopBar(
                media = state.media,
                fileName = name,
                path = selectedPath,
                title = title,
                subtitle = subtitle,
                queueFocus = queueFocus,
                coverFocus = if (hasMedia) coverFocus else FocusRequester.Cancel,
                canOpenQueue = canOpenQueue,
                onBack = actions.onBack,
                onOpenQueue = { showQueue = true },
                onInfo = { showInfoDialog = true },
            )
            when {
                state.loading -> Box(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    TvSpinner(size = 36.dp)
                }
                state.error != null -> AudioMessage(
                    icon = TvIcons.AlertTriangle,
                    iconTint = TvColors.Error,
                    title = state.error,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    titleColor = TvColors.Error,
                )
                state.media == null -> AudioMessage(
                    icon = TvIcons.Disc,
                    iconTint = TvColors.TextMuted,
                    title = "没有可用的音频",
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
                else -> AudioBody(
                    state = state,
                    audio = audio,
                    actions = actions,
                    playFocus = playFocus,
                    coverFocus = coverFocus,
                    queueFocus = queueFocus,
                    lyricsButtonFocus = lyricsButtonFocus,
                    sleepTimerFocus = sleepTimerFocus,
                    onOpenCover = { overlay = AudioOverlay.Cover },
                    onOpenLyrics = { overlay = AudioOverlay.Lyrics },
                    onOpenSleepTimer = { showSleepTimer = true },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (overlay == AudioOverlay.Cover) {
            CoverOverlay(
                cover = state.cover,
                ambientArtwork = ambientArtwork,
                title = title,
                subtitle = subtitle,
                onClose = { closeOverlay(coverFocus) },
            )
        }
        if (overlay == AudioOverlay.Lyrics) {
            LyricsOverlay(
                title = title,
                state = state,
                ambientArtwork = ambientArtwork,
                audio = audio,
                actions = actions,
                onClose = { closeOverlay(lyricsButtonFocus) },
            )
        }
    }

    if (showQueue && canOpenQueue) {
        MediaQueueMenu(
            title = "选曲",
            entries = tracks,
            selectedPath = selectedPath,
            itemIcon = TvIcons.Music,
            onDismiss = { showQueue = false },
            toggleKeyCode = shortcuts.keyCode(ShortcutAction.AudioQueue),
        ) { item ->
            showQueue = false
            if (item.handle.path != selectedPath) onSelectTrack(item)
        }
    }
    if (showSleepTimer) {
        SleepTimerDialog(
            remainingMs = audio.sleepTimerRemainingMs,
            onSelectMinutes = {
                actions.onStartSleepTimer(it)
                closeSleepTimer()
            },
            onCancelTimer = {
                actions.onCancelSleepTimer()
                closeSleepTimer()
            },
            onDismiss = { closeSleepTimer() },
        )
    }
    if (showInfoDialog && state.media != null) {
        val extraProps = buildList {
            if (audio.durationMs > 0) {
                add(FileProperty("时长", formatAudioTime(audio.durationMs)))
            }
            if (audio.title.isNotBlank()) {
                add(FileProperty("歌曲", audio.title))
            }
            if (audio.artist.isNotBlank()) {
                add(FileProperty("艺术家", audio.artist))
            }
            if (audio.album.isNotBlank()) {
                add(FileProperty("专辑", audio.album))
            }
            add(FileProperty("播放模式", audio.playMode.label))
        }
        FileInfoDialog(
            visible = true,
            info = FileInfoBuilder.build(
                item = state.media.item,
                extraMediaProperties = extraProps,
            ),
            onDismissRequest = { showInfoDialog = false },
        )
    }
}

@Composable
private fun AudioTopBar(
    media: com.github.gbandszxc.lunariafiles.domain.StreamingMedia?,
    fileName: String,
    path: String,
    title: String,
    subtitle: String,
    queueFocus: FocusRequester,
    coverFocus: FocusRequester,
    canOpenQueue: Boolean,
    onBack: () -> Unit,
    onOpenQueue: () -> Unit,
    onInfo: () -> Unit,
) {
    val backFocus = remember { FocusRequester() }
    val infoFocus = remember { FocusRequester() }
    val plugins = enabledPlugins(PluginSurface.Audio)
    val pluginFocus = remember { FocusRequester() }
    Row(
        modifier = Modifier.fillMaxWidth().height(TvSizes.toolbar),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TvActionButton(
            icon = TvIcons.ArrowLeft,
            label = "返回",
            onClick = onBack,
            modifier = Modifier.focusRequester(backFocus).focusProperties {
                right = queueFocus
            },
        )
        Spacer(Modifier.width(TvSpacing.lg))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = TvColors.TextPrimary,
                style = TvType.sectionTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    color = TvColors.TextSecondary,
                    style = TvType.meta,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(TvSpacing.md))
        TvActionButton(
            icon = TvIcons.List,
            label = "选曲",
            onClick = onOpenQueue,
            enabled = canOpenQueue,
            modifier = Modifier.focusRequester(queueFocus).focusProperties {
                left = backFocus
                right = infoFocus
                down = coverFocus
            },
        )
        Spacer(Modifier.width(TvSpacing.sm))
        TvActionButton(
            icon = TvIcons.Info,
            label = "信息",
            onClick = onInfo,
            modifier = Modifier.focusRequester(infoFocus).focusProperties {
                left = queueFocus
                right = if (plugins.isEmpty()) FocusRequester.Cancel else pluginFocus
            },
        )
        PluginActions(plugins, PluginSurface.Audio, fileName, path,
            Modifier.padding(start = TvSpacing.sm).focusRequester(pluginFocus).focusProperties { left = infoFocus; down = coverFocus }, media = media)
    }
}

@Composable
private fun AudioMessage(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    modifier: Modifier = Modifier,
    titleColor: Color = TvColors.TextSecondary,
) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier
                .tvLiquidGlass(TvPanelShape, TvColors.GlassPanel, elevationShadow = true)
                .padding(horizontal = TvSpacing.xxxl, vertical = TvSpacing.xxl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(TvSpacing.md),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(TvSizes.action),
            )
            Text(
                text = title,
                color = titleColor,
                style = TvType.body,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AudioBody(
    state: PreviewState,
    audio: AudioPlaybackState,
    actions: AudioPlayerActions,
    playFocus: FocusRequester,
    coverFocus: FocusRequester,
    queueFocus: FocusRequester,
    lyricsButtonFocus: FocusRequester,
    sleepTimerFocus: FocusRequester,
    onOpenCover: () -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val seekFocus = remember { FocusRequester() }
    val timerMinutes = sleepTimerMinutes(audio.sleepTimerRemainingMs)

    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .padding(top = TvSpacing.lg)
                .weight(1f)
                .fillMaxWidth()
                .horizontalSwipe(actions.onPrevious, actions.onNext),
            horizontalArrangement = Arrangement.spacedBy(TvSpacing.xxl),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.weight(0.38f).fillMaxHeight(),
                contentAlignment = Alignment.Center,
            ) {
                CoverPane(
                    cover = state.cover,
                    onOpen = onOpenCover,
                    focusRequester = coverFocus,
                    playFocusRequester = playFocus,
                    queueFocusRequester = queueFocus,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f, matchHeightConstraintsFirst = true),
                )
            }
            AudioLyricsPanel(
                cues = state.timedText,
                positionMs = audio.positionMs,
                loading = state.lyricsLoading,
                modifier = Modifier.weight(0.62f).fillMaxHeight(),
            )
        }
        audio.error?.let {
            Text(
                text = it,
                color = TvColors.Error,
                style = TvType.meta,
                modifier = Modifier
                    .padding(top = TvSpacing.sm)
                    .tvLiquidGlass(TvPillShape, TvColors.GlassOverlay)
                    .padding(horizontal = TvSpacing.md, vertical = TvSpacing.xs),
            )
        }
        // 底部播放控制区彻底去除了巨大外壳框，保留无框进度轨与居中悬浮胶囊组。
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = TvSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(TvSpacing.sm),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = formatAudioTime(audio.positionMs),
                    color = TvColors.TextSecondary,
                    style = TvType.meta,
                    maxLines = 1,
                )
                Spacer(Modifier.width(TvSpacing.sm))
                TvSeekBar(
                    positionMs = audio.positionMs,
                    durationMs = audio.durationMs,
                    onSeek = actions.onSeek,
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(seekFocus)
                        .focusProperties {
                            up = coverFocus
                            down = playFocus
                        },
                )
                Spacer(Modifier.width(TvSpacing.sm))
                Text(
                    text = formatAudioTime(audio.durationMs),
                    color = TvColors.TextSecondary,
                    style = TvType.meta,
                    maxLines = 1,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
                ) {
                    if (timerMinutes > 0) {
                        TvChip(text = "定时 $timerMinutes 分", accent = true)
                    }
                    state.lyricsSource?.let {
                        Text(
                            text = it,
                            color = TvColors.TextMuted,
                            style = TvType.caption,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                FlowRow(
                    modifier = Modifier.focusGroup(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(TvSpacing.sm),
                ) {
                    TvActionButton(
                        icon = TvIcons.SkipBack,
                        label = "上一首",
                        onClick = actions.onPrevious,
                        modifier = Modifier.focusProperties { up = seekFocus },
                    )
                    TvActionButton(
                        icon = if (audio.playing) TvIcons.Pause else TvIcons.Play,
                        label = if (audio.playing) "暂停" else "播放",
                        onClick = actions.onTogglePlayPause,
                        tone = TvActionTone.Primary,
                        modifier = Modifier.focusRequester(playFocus).focusProperties { up = seekFocus },
                    )
                    TvActionButton(
                        icon = TvIcons.SkipForward,
                        label = "下一首",
                        onClick = actions.onNext,
                        modifier = Modifier.focusProperties { up = seekFocus },
                    )
                    TvActionButton(
                        icon = playModeIcon(audio.playMode),
                        label = audio.playMode.label,
                        onClick = actions.onCyclePlayMode,
                        labelMode = TvLabelMode.Always,
                        modifier = Modifier.focusProperties { up = seekFocus },
                    )
                    TvActionButton(
                        icon = TvIcons.Timer,
                        label = sleepTimerLabel(audio.sleepTimerRemainingMs),
                        onClick = onOpenSleepTimer,
                        selected = timerMinutes > 0,
                        modifier = Modifier.focusRequester(sleepTimerFocus).focusProperties { up = seekFocus },
                    )
                    TvActionButton(
                        icon = TvIcons.Expand,
                        label = "全屏歌词",
                        onClick = onOpenLyrics,
                        modifier = Modifier
                            .focusRequester(lyricsButtonFocus)
                            .focusProperties { up = seekFocus },
                    )
                }
                Spacer(Modifier.weight(1f))
            }
        }
    }
}

private fun playModeIcon(mode: AudioPlayMode): ImageVector = when (mode) {
    AudioPlayMode.Sequential -> TvIcons.List
    AudioPlayMode.RepeatOne -> TvIcons.RepeatOne
    AudioPlayMode.RepeatAll -> TvIcons.Repeat
    AudioPlayMode.Shuffle -> TvIcons.Shuffle
}

private fun sleepTimerMinutes(remainingMs: Long): Long =
    if (remainingMs > 0) (remainingMs + 59_999L) / 60_000L else 0L

private fun sleepTimerLabel(remainingMs: Long): String {
    val minutes = sleepTimerMinutes(remainingMs)
    return if (minutes > 0) "定时 $minutes 分" else "定时退出"
}

@Composable
private fun CoverPane(
    cover: File?,
    onOpen: () -> Unit,
    focusRequester: FocusRequester,
    playFocusRequester: FocusRequester,
    queueFocusRequester: FocusRequester,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val touchPressed by interactionSource.collectIsPressedAsState()
    var keyPressed by remember { mutableStateOf(false) }

    Box(
        modifier
            .tvLuminousFocus(
                shape = TvPanelShape,
                focused = focused,
                pressed = touchPressed || keyPressed,
                style = TvFocusStyle.OpticalFrame,
                idleTint = TvColors.Surface,
                idleRimColor = TvColors.OutlineVariant,
                idleRimWidth = 0.75.dp,
                scaleOnFocus = 1.04f,
                focusFrameWidth = 2.dp,
                elevationShadow = true,
            )
            .clip(TvPanelShape)
            .onFocusChanged { focused = it.isFocused }
            .focusRequester(focusRequester)
            .focusProperties {
                up = queueFocusRequester
                down = playFocusRequester
            }
            .focusable()
            .tvClickable(
                onClick = onOpen,
                interactionSource = interactionSource,
                onKeyPressChange = { keyPressed = it },
            )
            .semantics { contentDescription = "音频封面，按确认键查看全屏封面" },
        contentAlignment = Alignment.Center,
    ) {
        if (cover != null) {
            AsyncImage(
                model = cover,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.linearGradient(
                            listOf(
                                TvFileKindColors.AudioGradient.first,
                                TvFileKindColors.AudioGradient.second,
                            ),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = TvIcons.Disc,
                    contentDescription = "暂无音频封面",
                    tint = TvFileKindColors.AudioIcon,
                    modifier = Modifier.size(80.dp),
                )
            }
        }
        if (focused) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(TvSpacing.md)
                    .tvLiquidGlass(TvPillShape, TvColors.GlassOverlay)
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Text("确认键查看全屏封面", color = TvColors.TextPrimary, style = TvType.caption)
            }
        }
    }
}

@Composable
private fun FullscreenLayer(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    contentFocus: FocusRequester? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { (contentFocus ?: focusRequester).requestFocus() }
    Box(
        modifier
            .fillMaxSize()
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                val isOk = event.key == Key.DirectionCenter ||
                    event.key == Key.Enter ||
                    event.key == Key.NumPadEnter
                if (event.type == KeyEventType.KeyUp && isOk && contentFocus == null) {
                    onClose()
                    true
                } else {
                    false
                }
            },
        content = content,
    )
}

@Composable
private fun CoverOverlay(
    cover: File?,
    ambientArtwork: Painter?,
    title: String,
    subtitle: String,
    onClose: () -> Unit,
) {
    FullscreenLayer(
        onClose = onClose,
        modifier = Modifier
            .background(TvColors.Background)
            .pointerInput(Unit) { detectTapGestures { onClose() } }
            .semantics { contentDescription = "全屏封面，按返回键关闭" },
    ) {
        AudioAmbient(ambientArtwork, alpha = 0.28f)
        if (cover != null) {
            AsyncImage(
                model = cover,
                contentDescription = "音频封面",
                modifier = Modifier.fillMaxSize().padding(56.dp),
                contentScale = ContentScale.Fit,
            )
        } else {
            Column(
                Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(TvSpacing.md),
            ) {
                Icon(
                    imageVector = TvIcons.Disc,
                    contentDescription = "暂无封面",
                    tint = TvColors.TextMuted,
                    modifier = Modifier.size(160.dp),
                )
                Text("暂无封面", color = TvColors.TextSecondary, style = TvType.body)
            }
        }
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = TvSpacing.xxxl, vertical = TvSpacing.xl)
                .tvLiquidGlass(TvPanelShape, TvColors.GlassOverlay, elevationShadow = true)
                .padding(horizontal = TvSpacing.xl, vertical = TvSpacing.md),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(TvSpacing.xs),
        ) {
            Text(
                text = title,
                color = TvColors.TextPrimary,
                style = TvType.rowTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    color = TvColors.TextSecondary,
                    style = TvType.meta,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = "按返回键关闭",
                modifier = Modifier.padding(top = TvSpacing.xs),
                color = TvColors.TextMuted,
                style = TvType.caption,
            )
        }
    }
}

@Composable
private fun LyricsOverlay(
    title: String,
    state: PreviewState,
    ambientArtwork: Painter?,
    audio: AudioPlaybackState,
    actions: AudioPlayerActions,
    onClose: () -> Unit,
) {
    val lyricsBackFocus = remember { FocusRequester() }
    FullscreenLayer(onClose = onClose, modifier = Modifier.tvBackdrop(), contentFocus = lyricsBackFocus) {
        AudioAmbient(ambientArtwork)
        AudioLyricsFullscreen(
            title = title,
            cues = state.timedText,
            positionMs = audio.positionMs,
            loading = state.lyricsLoading,
            onSeek = actions.onSeek,
            onBack = onClose,
            backButtonFocus = lyricsBackFocus,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun BoxScope.AudioAmbient(artwork: Painter?, alpha: Float = 0.34f) {
    if (artwork != null) {
        Image(
            painter = artwork,
            contentDescription = null,
            modifier = Modifier.matchParentSize(),
            contentScale = ContentScale.Crop,
            alpha = alpha,
        )
    }
    Box(
        Modifier
            .matchParentSize()
            .background(
                Brush.verticalGradient(
                    0f to TvColors.Background.copy(alpha = 0.45f),
                    0.5f to TvColors.Background.copy(alpha = 0.58f),
                    1f to TvColors.Background.copy(alpha = 0.84f),
                ),
            ),
    )
}

private object AudioAmbientBlur : Transformation() {
    override val cacheKey = "AudioAmbientBlur:$AudioAmbientRadiusPx"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val width = input.width
        val height = input.height
        val pixels = IntArray(width * height)
        val scratch = IntArray(pixels.size)
        input.getPixels(pixels, 0, width, 0, 0, width, height)
        repeat(3) {
            blurAxis(pixels, scratch, lineLength = width, lineCount = height, stride = 1, lineStep = width)
            blurAxis(scratch, pixels, lineLength = height, lineCount = width, stride = width, lineStep = 1)
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun blurAxis(
        source: IntArray,
        output: IntArray,
        lineLength: Int,
        lineCount: Int,
        stride: Int,
        lineStep: Int,
    ) {
        val radius = AudioAmbientRadiusPx
        val windowSize = radius * 2 + 1
        val last = lineLength - 1
        for (line in 0 until lineCount) {
            val start = line * lineStep
            var alpha = 0
            var red = 0
            var green = 0
            var blue = 0
            for (offset in -radius..radius) {
                val sample = source[start + offset.coerceIn(0, last) * stride]
                alpha += BitmapColor.alpha(sample)
                red += BitmapColor.red(sample)
                green += BitmapColor.green(sample)
                blue += BitmapColor.blue(sample)
            }
            for (position in 0 until lineLength) {
                output[start + position * stride] = BitmapColor.argb(
                    alpha / windowSize, red / windowSize, green / windowSize, blue / windowSize,
                )
                val entering = source[start + (position + radius + 1).coerceAtMost(last) * stride]
                val leaving = source[start + (position - radius).coerceAtLeast(0) * stride]
                alpha += BitmapColor.alpha(entering) - BitmapColor.alpha(leaving)
                red += BitmapColor.red(entering) - BitmapColor.red(leaving)
                green += BitmapColor.green(entering) - BitmapColor.green(leaving)
                blue += BitmapColor.blue(entering) - BitmapColor.blue(leaving)
            }
        }
    }
}

private fun formatAudioTime(ms: Long): String {
    val total = TimeUnit.MILLISECONDS.toSeconds(ms.coerceAtLeast(0L))
    return "%02d:%02d".format(total / 60, total % 60)
}
