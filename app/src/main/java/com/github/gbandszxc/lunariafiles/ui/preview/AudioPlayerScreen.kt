package com.github.gbandszxc.lunariafiles.ui.preview

import android.database.sqlite.SQLiteException
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.persistence.AudioPreferences
import com.github.gbandszxc.lunariafiles.data.persistence.AudioPreferencesRepository
import com.github.gbandszxc.lunariafiles.data.persistence.AudioSleepAction
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutAction
import com.github.gbandszxc.lunariafiles.domain.FileInfoBuilder
import com.github.gbandszxc.lunariafiles.domain.FileProperty
import com.github.gbandszxc.lunariafiles.ui.components.FileInfoDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvHintHost
import com.github.gbandszxc.lunariafiles.ui.components.TvHintState
import com.github.gbandszxc.lunariafiles.ui.components.TvSpinner
import com.github.gbandszxc.lunariafiles.ui.components.onShortcutKey
import com.github.gbandszxc.lunariafiles.ui.components.rememberTvHintState
import com.github.gbandszxc.lunariafiles.ui.theme.LocalAppShortcuts
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvBackdrop
import com.github.gbandszxc.lunariafiles.viewmodel.PreviewState
import kotlinx.coroutines.launch

private enum class AudioSurface { Player, Cover, Lyrics }
private enum class AudioDialog { Queue, Info, Display, Timer }
internal enum class AudioControl { Previous, Play, Next, Mode, Favorite, Timer, Lyrics, Files, Locate }

internal class AudioFocusTargets {
    val stop = FocusRequester()
    val queue = FocusRequester()
    val library = FocusRequester()
    val settings = FocusRequester()
    val info = FocusRequester()
    val plugin = FocusRequester()
    val cover = FocusRequester()
    val seek = FocusRequester()
    val lyrics = FocusRequester()
    val controls = AudioControl.entries.associateWith { FocusRequester() }
    var lastControl by mutableStateOf(AudioControl.Play)
    var last = seek
}

internal fun Modifier.trackAudioFocus(focus: AudioFocusTargets, target: FocusRequester) =
    onFocusChanged { if (it.isFocused) focus.last = target }

internal val KeyEvent.isAudioConfirm: Boolean
    get() = key == Key.DirectionCenter || key == Key.Enter || key == Key.NumPadEnter

internal fun Modifier.audioFocus(
    requester: FocusRequester,
    left: FocusRequester = FocusRequester.Cancel,
    right: FocusRequester = FocusRequester.Cancel,
    up: FocusRequester = FocusRequester.Cancel,
    down: FocusRequester = FocusRequester.Cancel,
) = focusRequester(requester).focusProperties {
    this.left = left
    this.right = right
    this.up = up
    this.down = down
}

@Composable
fun AudioPreview(
    name: String,
    selectedPath: String,
    state: PreviewState,
    audio: AudioPlaybackState,
    tracks: List<FileItem>,
    onSelectTrack: (FileItem) -> Unit,
    actions: AudioPlayerActions,
    hint: TvHintState = rememberTvHintState(),
) {
    val context = LocalContext.current
    val preferences = remember(context) { AudioPreferencesRepository(context) }
    val settings by preferences.settings.collectAsStateWithLifecycle(initialValue = null)
    val display = settings ?: AudioPreferences()
    val scope = rememberCoroutineScope()
    val focus = remember { AudioFocusTargets() }
    val cover = rememberAudioCover(state.cover)
    val title = audio.title.ifBlank { name }
    val hasMedia = state.media != null && !state.loading && state.error == null
    val queueKey = LocalAppShortcuts.current.keyCode(ShortcutAction.AudioQueue)
    val keepOn = display.keepScreenOn && (audio.playing || audio.buffering) && audio.error == null

    var surface by remember { mutableStateOf(AudioSurface.Player) }
    var dialog by remember { mutableStateOf<AudioDialog?>(null) }
    fun dismiss() { dialog = null }
    fun leaveFullscreen() { surface = AudioSurface.Player }

    // 弹层关闭和切歌分离，避免进度回调或换歌抢走用户最后一次操作的焦点。
    LaunchedEffect(surface, dialog, hasMedia) {
        if (surface == AudioSurface.Player && dialog == null) {
            // 进度条在 BoxWithConstraints 的测量阶段加入焦点树。
            val restore = if (hasMedia) focus.last else focus.stop
            withFrameNanos { }
            if (!runCatching { restore.requestFocus() }.getOrDefault(false)) {
                withFrameNanos { }
                if (hasMedia) focus.seek.requestFocus() else focus.stop.requestFocus()
            }
        }
    }
    LaunchedEffect(dialog, hasMedia, tracks.isEmpty()) {
        if ((dialog == AudioDialog.Info && !hasMedia) || (dialog == AudioDialog.Queue && tracks.isEmpty())) dismiss()
    }

    BackHandler(enabled = surface != AudioSurface.Player, onBack = ::leaveFullscreen)
    if (surface != AudioSurface.Player) AudioImmersiveMode()
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .then(if (keepOn) Modifier.keepScreenOn() else Modifier)
            .onShortcutKey(queueKey) {
                if (surface == AudioSurface.Player && dialog == null && tracks.isNotEmpty()) dialog = AudioDialog.Queue
            }
            .tvBackdrop(),
    ) {
        AudioAmbient(state.cover, audio.playing, deep = surface == AudioSurface.Lyrics)
        val short = maxHeight < 340.dp
        val verticalInset = if (short) TvSpacing.xs else TvSpacing.md
        when (surface) {
            AudioSurface.Player -> Column(
                Modifier.fillMaxSize().padding(horizontal = if (short) TvSpacing.md else TvSpacing.xxl, vertical = verticalInset),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                AudioTopBar(
                    media = state.media,
                    fileName = name,
                    path = selectedPath,
                    tracks = tracks,
                    hasMedia = hasMedia,
                    focus = focus,
                    actions = actions,
                    onQueue = { dialog = AudioDialog.Queue },
                    onSettings = { dialog = AudioDialog.Display },
                    onInfo = { dialog = AudioDialog.Info },
                )
                if (hasMedia) {
                    AudioBody(
                        track = selectedPath,
                        title = title,
                        painter = cover,
                        state = state,
                        style = display.panel,
                        audio = audio,
                        actions = actions,
                        focus = focus,
                        queueAvailable = tracks.isNotEmpty(),
                        onOpenCover = {
                            focus.last = focus.cover
                            surface = AudioSurface.Cover
                        },
                        modifier = Modifier.weight(1f).padding(vertical = verticalInset),
                    )
                    AudioControlBar(
                        audio = audio,
                        actions = actions,
                        focus = focus,
                        onTimer = {
                            focus.last = focus.controls.getValue(AudioControl.Timer)
                            dialog = AudioDialog.Timer
                        },
                        onLyrics = {
                            focus.last = focus.controls.getValue(AudioControl.Lyrics)
                            surface = AudioSurface.Lyrics
                        },
                        onModeChange = {
                            hint.show(audio.playMode.next().label)
                            actions.onCyclePlayMode()
                        },
                    )
                } else {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        if (state.loading) TvSpinner(size = 36.dp)
                        else Text(state.error ?: "没有可用的音频", color = TvColors.Error, style = TvType.body)
                    }
                }
            }
            AudioSurface.Cover -> AudioCoverFullscreen(cover, selectedPath, audio, actions, ::leaveFullscreen)
            AudioSurface.Lyrics -> AudioLyricsFullscreen(
                track = selectedPath,
                title = title,
                painter = cover,
                state = state,
                style = display.fullscreen,
                audio = audio,
                actions = actions,
                onBack = ::leaveFullscreen,
            )
        }
        TvHintHost(hint, Modifier.align(Alignment.TopEnd).padding(top = 60.dp, end = TvSpacing.xxl))
    }

    when (dialog) {
        AudioDialog.Queue -> if (tracks.isNotEmpty()) {
            MediaQueueMenu(
                title = "选曲",
                entries = tracks,
                selectedPath = selectedPath,
                itemIcon = TvIcons.Music,
                onDismiss = ::dismiss,
                toggleKeyCode = queueKey,
            ) { item ->
                dismiss()
                if (item.handle.path != selectedPath) onSelectTrack(item)
            }
        }
        AudioDialog.Info -> if (state.media != null) {
            val extra = buildList {
                if (audio.durationMs > 0) add(FileProperty("时长", formatAudioTime(audio.durationMs)))
                if (audio.title.isNotBlank()) add(FileProperty("歌曲", audio.title))
                if (audio.artist.isNotBlank()) add(FileProperty("艺术家", audio.artist))
                if (audio.album.isNotBlank()) add(FileProperty("专辑", audio.album))
                state.lyricsSource?.let { add(FileProperty("歌词", it)) }
                add(FileProperty("播放模式", audio.playMode.label))
            }
            FileInfoDialog(
                visible = true,
                info = FileInfoBuilder.build(item = state.media.item, extraMediaProperties = extra),
                onDismissRequest = ::dismiss,
            )
        }
        AudioDialog.Display -> settings?.let {
            AudioDisplayDialog(it, onDismiss = ::dismiss) { draft ->
                dismiss()
                scope.launch {
                    try {
                        preferences.saveDisplay(draft)
                    } catch (_: SQLiteException) {
                        hint.show("音频显示设置保存失败")
                    }
                }
            }
        }
        AudioDialog.Timer -> settings?.let {
            SleepTimerDialog(
                remainingMs = audio.sleepTimerRemainingMs,
                settings = it,
                onStart = { minutes, custom, action ->
                    dismiss()
                    scope.launch {
                        try {
                            preferences.saveTimer(action, minutes.takeIf { custom })
                        } catch (_: SQLiteException) {
                            hint.show("定时设置保存失败，请重试")
                            return@launch
                        }
                        actions.onStartSleepTimer(minutes)
                        if (action == AudioSleepAction.ScreenOff) actions.onRequestScreenOff()
                    }
                },
                onCancelTimer = {
                    actions.onCancelSleepTimer()
                    dismiss()
                },
                onDismiss = ::dismiss,
            )
        }
        null -> Unit
    }
}

@Composable
private fun AudioImmersiveMode() {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val previous = controller.systemBarsBehavior
        WindowCompat.setDecorFitsSystemWindows(window, false)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            WindowCompat.setDecorFitsSystemWindows(window, true)
            controller.systemBarsBehavior = previous
            controller.show(WindowInsetsCompat.Type.navigationBars())
        }
    }
}
