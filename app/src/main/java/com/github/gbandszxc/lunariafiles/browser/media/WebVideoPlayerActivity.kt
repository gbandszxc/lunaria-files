package com.github.gbandszxc.lunariafiles.browser.media

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent as AndroidKeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.github.gbandszxc.lunariafiles.R
import com.github.gbandszxc.lunariafiles.browser.BrowserContracts
import com.github.gbandszxc.lunariafiles.data.persistence.DisplaySettingsRepository
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutAction
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutBindings
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutSettingsRepository
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvActionTone
import com.github.gbandszxc.lunariafiles.ui.components.TvChip
import com.github.gbandszxc.lunariafiles.ui.components.TvDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvMenuItem
import com.github.gbandszxc.lunariafiles.ui.components.TvProgressBar
import com.github.gbandszxc.lunariafiles.ui.components.TvSpinner
import com.github.gbandszxc.lunariafiles.ui.preview.formatVideoTime
import com.github.gbandszxc.lunariafiles.ui.theme.LocalAppShortcuts
import com.github.gbandszxc.lunariafiles.ui.theme.LocalTvModalBlurController
import com.github.gbandszxc.lunariafiles.ui.theme.LocalTvMotionEnabled
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvDisplayScale
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvMotion
import com.github.gbandszxc.lunariafiles.ui.theme.TvPanelShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvPillShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvSizes
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass
import java.util.Locale
import kotlin.math.roundToLong
import kotlinx.coroutines.delay

private const val SEEK_STEP_MS = 10_000L
private const val OVERLAY_AUTO_HIDE_MS = 4_000L
private const val SEEK_HUD_AUTO_HIDE_MS = 900L
private const val STATUS_HUD_AUTO_HIDE_MS = 1_200L
private const val OVERLAY_FADE_MS = 200
private val PLAYBACK_SPEED_STEPS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

private data class WebVideoLaunchPayload(
    val url: String,
    val title: String,
    val referer: String,
    val cookie: String,
    val userAgent: String,
    val candidates: List<SniffedVideoCandidate>,
    val initialIndex: Int,
)

private data class WebSeekHudState(
    val deltaMs: Long,
    val targetMs: Long,
    val durationMs: Long,
)

/**
 * 网页视频硬件加速原生播放器（运行于主进程）。
 *
 * 通过 Media3 [ExoPlayer] + [DefaultHttpDataSource.Factory] 携带 Referer/Cookie/User-Agent 请求头播放
 * 网页嗅探到的 HLS/DASH/MP4/流媒体，并提供光学液态玻璃 TV 控制浮层、倍速切换、多源切换弹窗及遥控器快进快退。
 */
class WebVideoPlayerActivity : ComponentActivity() {
    private val displaySettings by lazy { DisplaySettingsRepository(applicationContext) }
    private val shortcutSettings by lazy { ShortcutSettingsRepository(applicationContext) }

    private var launchPayload by mutableStateOf(WebVideoLaunchPayload("", "", "", "", "", emptyList(), 0))
    private var activePlayer: ExoPlayer? = null
    private var mediaPlayPauseHandler: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureTaskDescription()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideSystemBars()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        launchPayload = parseLaunchPayload(intent)

        setContent {
            TvThemeWrapper(
                displaySettings = displaySettings,
                shortcutSettings = shortcutSettings,
            ) {
                WebVideoPlayerScreen(
                    payload = launchPayload,
                    onKeepScreenOnChanged = { keepOn ->
                        if (keepOn) {
                            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        } else {
                            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        }
                    },
                    onPlayerAttached = { player -> activePlayer = player },
                    onMediaPlayPauseAttached = { handler -> mediaPlayPauseHandler = handler },
                    onExit = ::finish,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        launchPayload = parseLaunchPayload(intent)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onPause() {
        super.onPause()
        activePlayer?.pause()
    }

    override fun onDestroy() {
        mediaPlayPauseHandler = null
        activePlayer = null
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: AndroidKeyEvent): Boolean {
        val player = activePlayer
        when (event.keyCode) {
            AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                val handler = mediaPlayPauseHandler
                if (handler != null) {
                    if (event.action == AndroidKeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                        handler()
                    }
                    return true
                }
            }
            AndroidKeyEvent.KEYCODE_MEDIA_PLAY -> {
                if (player != null) {
                    if (event.action == AndroidKeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0L)
                        player.play()
                    }
                    return true
                }
            }
            AndroidKeyEvent.KEYCODE_MEDIA_PAUSE -> {
                if (player != null) {
                    if (event.action == AndroidKeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                        player.pause()
                    }
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun configureTaskDescription() {
        val appName = getString(R.string.app_name)
        @Suppress("DEPRECATION")
        val taskDescription = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ActivityManager.TaskDescription.Builder().setLabel(appName).build()
        } else {
            ActivityManager.TaskDescription(appName)
        }
        setTaskDescription(taskDescription)
    }

    private fun hideSystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }
}

@Composable
private fun TvThemeWrapper(
    displaySettings: DisplaySettingsRepository,
    shortcutSettings: ShortcutSettingsRepository,
    content: @Composable () -> Unit,
) {
    com.github.gbandszxc.lunariafiles.ui.theme.TvTheme {
        val blurController = LocalTvModalBlurController.current
        // 避免弹出换源弹窗时 SurfaceView 与根部 RenderEffect.blur 合成闪烁。
        DisposableEffect(blurController) {
            blurController?.suspendBlur = true
            onDispose { blurController?.suspendBlur = false }
        }
        val fontScale: Float? by displaySettings.fontScale.collectAsState(initial = null)
        val shortcuts by shortcutSettings.bindings.collectAsState(initial = ShortcutBindings.Default)
        TvDisplayScale(fontScale = fontScale) {
            CompositionLocalProvider(LocalAppShortcuts provides shortcuts, content = content)
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun WebVideoPlayerScreen(
    payload: WebVideoLaunchPayload,
    onKeepScreenOnChanged: (Boolean) -> Unit,
    onPlayerAttached: (ExoPlayer?) -> Unit,
    onMediaPlayPauseAttached: ((() -> Unit)?) -> Unit,
    onExit: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val shortcuts = LocalAppShortcuts.current
    val motionEnabled = LocalTvMotionEnabled.current

    if (payload.candidates.isEmpty()) {
        LaunchedEffect(Unit) { onKeepScreenOnChanged(false) }
        EmptyVideoFallback(onExit = onExit)
        return
    }

    var selectedIndex by remember(payload) { mutableIntStateOf(payload.initialIndex.coerceIn(payload.candidates.indices)) }
    val activeCandidate = payload.candidates[selectedIndex.coerceIn(payload.candidates.indices)]
    var retryAttempt by remember(payload, selectedIndex) { mutableIntStateOf(0) }
    var resumePositionMs by remember(payload, selectedIndex) { mutableLongStateOf(0L) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }

    val effectiveReferer = activeCandidate.referer.ifBlank { payload.referer }
    val effectiveUserAgent = activeCandidate.userAgent.ifBlank { payload.userAgent }
    val streamTitle = payload.title.ifBlank { activeCandidate.titleHint }.ifBlank { activeCandidate.url }

    val player = remember(
        context,
        activeCandidate.url,
        effectiveReferer,
        effectiveUserAgent,
        payload.cookie,
        retryAttempt,
    ) {
        buildWebVideoExoPlayer(
            context = context,
            referer = effectiveReferer,
            userAgent = effectiveUserAgent,
            cookie = payload.cookie,
        )
    }

    var playing by remember(player) { mutableStateOf(false) }
    var buffering by remember(player) { mutableStateOf(true) }
    var hasRenderedFirstFrame by remember(player) { mutableStateOf(false) }
    var isEnded by remember(player) { mutableStateOf(false) }
    var isSeekable by remember(player) { mutableStateOf(false) }
    var durationMs by remember(player) { mutableLongStateOf(0L) }
    var positionMs by remember(player) { mutableLongStateOf(0L) }
    var errorMessage by remember(player) { mutableStateOf<String?>(null) }

    var overlayVisible by remember(payload) { mutableStateOf(true) }
    var overlayInteractionTick by remember { mutableIntStateOf(0) }
    var candidateDialogOpen by remember(payload) { mutableStateOf(false) }
    var pendingOverlayFocus by remember { mutableStateOf<FocusRequester?>(null) }

    var seekHud by remember(player) { mutableStateOf<WebSeekHudState?>(null) }
    var seekHudOriginMs by remember(player) { mutableLongStateOf(0L) }
    var seekHudTick by remember { mutableIntStateOf(0) }
    var statusHudText by remember(player) { mutableStateOf<String?>(null) }
    var statusHudTick by remember { mutableIntStateOf(0) }

    val stageFocus = remember { FocusRequester() }
    val speedFocus = remember { FocusRequester() }
    val switchSourceFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }
    val exitFocus = remember { FocusRequester() }
    val rewindFocus = remember { FocusRequester() }
    val playPauseFocus = remember { FocusRequester() }
    val forwardFocus = remember { FocusRequester() }

    val keepScreenOn = errorMessage == null &&
        (playing || (player.playWhenReady && buffering))
    LaunchedEffect(keepScreenOn) {
        onKeepScreenOnChanged(keepScreenOn)
    }

    DisposableEffect(player) {
        onPlayerAttached(player)
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                buffering = playbackState == Player.STATE_BUFFERING
                isEnded = playbackState == Player.STATE_ENDED
                isSeekable = player.isCurrentMediaItemSeekable
                val d = player.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: 0L
                if (d > 0L) durationMs = d
                if (playbackState == Player.STATE_ENDED) {
                    overlayVisible = true
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }

            override fun onRenderedFirstFrame() {
                hasRenderedFirstFrame = true
                buffering = false
            }

            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                isSeekable = player.isCurrentMediaItemSeekable
                val d = player.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: 0L
                if (d != durationMs) durationMs = d
            }

            override fun onPlayerError(error: PlaybackException) {
                errorMessage = mapPlaybackError(error)
                playing = false
                buffering = false
                overlayVisible = true
            }
        }
        player.addListener(listener)
        val itemBuilder = MediaItem.Builder().setUri(activeCandidate.url)
        when (activeCandidate.kind) {
            SniffedVideoKind.HLS -> itemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
            SniffedVideoKind.DASH -> itemBuilder.setMimeType(MimeTypes.APPLICATION_MPD)
            SniffedVideoKind.MP4 -> itemBuilder.setMimeType(MimeTypes.VIDEO_MP4)
            SniffedVideoKind.STREAM -> {
                if (activeCandidate.mimeType.isNotBlank()) {
                    itemBuilder.setMimeType(activeCandidate.mimeType)
                }
            }
        }
        player.setMediaItem(itemBuilder.build())
        if (resumePositionMs > 0L) {
            player.seekTo(resumePositionMs)
        }
        player.setPlaybackSpeed(playbackSpeed)
        player.playWhenReady = true
        player.prepare()
        onDispose {
            onPlayerAttached(null)
            player.removeListener(listener)
            player.release()
        }
    }

    LaunchedEffect(player, playing) {
        while (true) {
            positionMs = player.currentPosition.coerceAtLeast(0L)
            val d = player.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: 0L
            if (d != durationMs) durationMs = d
            isSeekable = player.isCurrentMediaItemSeekable
            delay(if (playing) 250L else 500L)
        }
    }

    LaunchedEffect(overlayVisible, playing, candidateDialogOpen, errorMessage, overlayInteractionTick) {
        if (overlayVisible && playing && !candidateDialogOpen && errorMessage == null) {
            delay(OVERLAY_AUTO_HIDE_MS)
            overlayVisible = false
        }
    }

    LaunchedEffect(seekHudTick) {
        if (seekHud != null) {
            delay(SEEK_HUD_AUTO_HIDE_MS)
            seekHud = null
        }
    }

    LaunchedEffect(statusHudTick) {
        if (statusHudText != null) {
            delay(STATUS_HUD_AUTO_HIDE_MS)
            statusHudText = null
        }
    }

    LaunchedEffect(overlayVisible, candidateDialogOpen, errorMessage) {
        if (candidateDialogOpen) return@LaunchedEffect
        val target = when {
            !overlayVisible -> stageFocus
            errorMessage != null -> retryFocus
            else -> pendingOverlayFocus ?: playPauseFocus
        }
        pendingOverlayFocus = null
        repeat(4) {
            withFrameNanos {}
            if (target.requestFocus()) return@LaunchedEffect
        }
    }

    fun stepSeek(deltaMs: Long, showHudIfHidden: Boolean) {
        if (errorMessage != null) return
        val total = player.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: durationMs
        if (!player.isCurrentMediaItemSeekable && total <= 0L) return

        val existingHud = seekHud
        val basePos = existingHud?.targetMs ?: player.currentPosition.coerceAtLeast(0L)
        val targetPos = if (total > 0L) {
            (basePos + deltaMs).coerceIn(0L, total)
        } else {
            (basePos + deltaMs).coerceAtLeast(0L)
        }
        player.seekTo(targetPos)
        positionMs = targetPos
        if (overlayVisible) {
            overlayInteractionTick++
        } else if (showHudIfHidden) {
            if (existingHud == null) seekHudOriginMs = basePos
            seekHud = WebSeekHudState(
                deltaMs = targetPos - seekHudOriginMs,
                targetMs = targetPos,
                durationMs = total,
            )
            seekHudTick++
        }
    }

    fun cyclePlaybackSpeed() {
        val nextIndex = (PLAYBACK_SPEED_STEPS.indexOf(playbackSpeed) + 1) % PLAYBACK_SPEED_STEPS.size
        playbackSpeed = PLAYBACK_SPEED_STEPS[nextIndex]
        player.setPlaybackSpeed(playbackSpeed)
        overlayInteractionTick++
    }

    fun togglePlayPause(showStatusIfHidden: Boolean) {
        if (errorMessage != null) return
        val actionLabel = togglePlayerPlayback(player)
        if (overlayVisible) {
            overlayInteractionTick++
        } else if (showStatusIfHidden) {
            statusHudText = actionLabel
            statusHudTick++
        }
    }

    DisposableEffect(player, errorMessage, overlayVisible) {
        onMediaPlayPauseAttached { togglePlayPause(showStatusIfHidden = true) }
        onDispose { onMediaPlayPauseAttached(null) }
    }

    fun retryCurrentSource() {
        val currentPos = player.currentPosition.coerceAtLeast(0L)
        if (currentPos > 0L) resumePositionMs = currentPos
        errorMessage = null
        hasRenderedFirstFrame = false
        buffering = true
        retryAttempt++
        overlayInteractionTick++
    }

    fun switchToCandidate(index: Int) {
        if (index !in payload.candidates.indices) return
        candidateDialogOpen = false
        if (index != selectedIndex) {
            resumePositionMs = 0L
            errorMessage = null
            hasRenderedFirstFrame = false
            buffering = true
            selectedIndex = index
        }
        overlayVisible = true
        overlayInteractionTick++
    }

    BackHandler(enabled = !candidateDialogOpen) {
        if (overlayVisible && errorMessage == null) {
            overlayVisible = false
        } else {
            onExit()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(stageFocus)
            .onPreviewKeyEvent { event ->
                if (candidateDialogOpen) return@onPreviewKeyEvent false
                val native = event.nativeKeyEvent
                val keyCode = native.keyCode
                val isOk = event.key == Key.DirectionCenter ||
                    event.key == Key.Enter ||
                    event.key == Key.NumPadEnter
                val isMenu = keyCode == AndroidKeyEvent.KEYCODE_MENU ||
                    shortcuts.matches(ShortcutAction.BrowserMenu, keyCode)

                if (!overlayVisible) {
                    val isRewind = event.key == Key.DirectionLeft ||
                        keyCode == AndroidKeyEvent.KEYCODE_MEDIA_REWIND ||
                        shortcuts.matches(ShortcutAction.VideoRewind, keyCode)
                    val isForward = event.key == Key.DirectionRight ||
                        keyCode == AndroidKeyEvent.KEYCODE_MEDIA_FAST_FORWARD ||
                        shortcuts.matches(ShortcutAction.VideoFastForward, keyCode)
                    val isRevealKey = event.key == Key.DirectionUp ||
                        event.key == Key.DirectionDown ||
                        isMenu

                    when {
                        isRewind -> {
                            if (event.type == KeyEventType.KeyDown) stepSeek(-SEEK_STEP_MS, showHudIfHidden = true)
                            true
                        }
                        isForward -> {
                            if (event.type == KeyEventType.KeyDown) stepSeek(SEEK_STEP_MS, showHudIfHidden = true)
                            true
                        }
                        isOk -> {
                            if (event.type == KeyEventType.KeyUp && !native.isCanceled) {
                                togglePlayPause(showStatusIfHidden = true)
                            }
                            true
                        }
                        isRevealKey -> {
                            if (event.type == KeyEventType.KeyUp && !native.isCanceled) {
                                overlayVisible = true
                                overlayInteractionTick++
                            }
                            true
                        }
                        else -> false
                    }
                } else {
                    if (isMenu && errorMessage == null) {
                        if (event.type == KeyEventType.KeyUp && !native.isCanceled) {
                            overlayVisible = false
                        }
                        return@onPreviewKeyEvent true
                    }
                    if (event.type == KeyEventType.KeyDown && event.key != Key.Back) {
                        overlayInteractionTick++
                    }
                    false
                }
            }
            .focusable(),
    ) {
        AndroidView(
            factory = { viewContext ->
                PlayerView(viewContext).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    subtitleView?.isVisible = false
                    isFocusable = false
                    isFocusableInTouchMode = false
                }
            },
            update = { view ->
                if (view.player !== player) view.player = player
                if (view.resizeMode != AspectRatioFrameLayout.RESIZE_MODE_FIT) {
                    view.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        Box(
            modifier = Modifier
                .matchParentSize()
                .pointerInput(errorMessage, candidateDialogOpen) {
                    detectTapGestures {
                        if (!candidateDialogOpen && errorMessage == null) {
                            overlayVisible = !overlayVisible
                            if (overlayVisible) overlayInteractionTick++
                        }
                    }
                }
                .semantics {
                    contentDescription = "网页视频播放画面，点击或按菜单键显示控制栏"
                },
        )

        if (errorMessage == null && (buffering || !hasRenderedFirstFrame) && !isEnded) {
            Box(Modifier.align(Alignment.Center)) {
                TvSpinner(size = 36.dp)
            }
        }

        if (errorMessage != null) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = TvSpacing.huge)
                    .tvLiquidGlass(TvPanelShape, TvColors.GlassOverlay, elevationShadow = true)
                    .padding(horizontal = TvSpacing.xxl, vertical = TvSpacing.xl),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(TvSpacing.sm),
            ) {
                Icon(
                    imageVector = TvIcons.AlertTriangle,
                    contentDescription = null,
                    tint = TvColors.Error,
                    modifier = Modifier.size(36.dp),
                )
                Text(
                    text = errorMessage.orEmpty(),
                    color = TvColors.Error,
                    style = TvType.sectionTitle,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = if (payload.candidates.size > 1) {
                        "请选择上方「重试」或「切换源」"
                    } else {
                        "请选择上方「重试」或「退出」"
                    },
                    color = TvColors.TextSecondary,
                    style = TvType.meta,
                    textAlign = TextAlign.Center,
                )
            }
        }

        val fadeMs = if (motionEnabled) OVERLAY_FADE_MS else 0
        AnimatedVisibility(
            visible = !overlayVisible && errorMessage == null && seekHud != null,
            enter = fadeIn(tween(fadeMs, easing = TvMotion.colorEasing)),
            exit = fadeOut(tween(fadeMs, easing = TvMotion.colorEasing)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = TvSpacing.xxl),
        ) {
            seekHud?.let { hud ->
                WebSeekHudPill(hud = hud)
            }
        }

        AnimatedVisibility(
            visible = !overlayVisible && errorMessage == null && seekHud == null && statusHudText != null,
            enter = fadeIn(tween(fadeMs, easing = TvMotion.colorEasing)),
            exit = fadeOut(tween(fadeMs, easing = TvMotion.colorEasing)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = TvSpacing.xxl),
        ) {
            statusHudText?.let { label ->
                Box(
                    modifier = Modifier
                        .tvLiquidGlass(TvPillShape, TvColors.GlassOverlay, elevationShadow = true)
                        .padding(horizontal = TvSpacing.lg, vertical = TvSpacing.sm),
                ) {
                    Text(
                        text = label,
                        color = TvColors.TextPrimary,
                        style = TvType.label,
                        maxLines = 1,
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = overlayVisible,
            enter = fadeIn(tween(fadeMs, easing = TvMotion.expandEasing)),
            exit = fadeOut(tween(fadeMs, easing = TvMotion.collapseEasing)),
            modifier = Modifier.fillMaxSize(),
        ) {
            val headerFocusOrder = remember(payload.candidates.size, errorMessage) {
                buildList {
                    add(speedFocus)
                    if (payload.candidates.size > 1) add(switchSourceFocus)
                    if (errorMessage != null) add(retryFocus)
                    add(exitFocus)
                }
            }
            val defaultHeaderDownTarget = if (errorMessage != null) FocusRequester.Cancel else playPauseFocus
            val defaultBottomUpTarget = if (errorMessage != null) retryFocus else speedFocus

            Column(modifier = Modifier.fillMaxSize()) {
                // 顶栏液态玻璃控制条
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Black.copy(alpha = 0.72f),
                                1f to Color.Transparent,
                            ),
                        )
                        .padding(horizontal = TvSpacing.xl, vertical = TvSpacing.md),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .tvLiquidGlass(TvPanelShape, TvColors.GlassOverlay, elevationShadow = true)
                            .padding(horizontal = TvSpacing.lg, vertical = TvSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
                    ) {
                        Text(
                            text = streamTitle,
                            modifier = Modifier.weight(1f),
                            color = TvColors.TextPrimary,
                            style = TvType.sectionTitle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        TvChip(
                            text = activeCandidate.kind.label,
                            accent = true,
                        )
                        TvActionButton(
                            icon = TvIcons.Gauge,
                            label = formatSpeedLabel(playbackSpeed),
                            labelMode = TvLabelMode.Always,
                            onClick = ::cyclePlaybackSpeed,
                            contentDescription = "倍速 ${formatSpeedLabel(playbackSpeed)}",
                            modifier = headerItemModifier(
                                requester = speedFocus,
                                order = headerFocusOrder,
                                downTarget = defaultHeaderDownTarget,
                            ),
                        )
                        if (payload.candidates.size > 1) {
                            TvActionButton(
                                icon = TvIcons.Layers,
                                label = "切换源",
                                labelMode = TvLabelMode.Always,
                                onClick = {
                                    overlayInteractionTick++
                                    candidateDialogOpen = true
                                },
                                contentDescription = "切换源",
                                modifier = headerItemModifier(
                                    requester = switchSourceFocus,
                                    order = headerFocusOrder,
                                    downTarget = defaultHeaderDownTarget,
                                ),
                            )
                        }
                        if (errorMessage != null) {
                            TvActionButton(
                                icon = TvIcons.RefreshCw,
                                label = "重试",
                                labelMode = TvLabelMode.Always,
                                tone = TvActionTone.Primary,
                                onClick = ::retryCurrentSource,
                                contentDescription = "重试",
                                modifier = headerItemModifier(
                                    requester = retryFocus,
                                    order = headerFocusOrder,
                                    downTarget = defaultHeaderDownTarget,
                                ),
                            )
                        }
                        TvActionButton(
                            icon = TvIcons.ArrowLeft,
                            label = "退出",
                            labelMode = TvLabelMode.Always,
                            onClick = onExit,
                            contentDescription = "退出",
                            modifier = headerItemModifier(
                                requester = exitFocus,
                                order = headerFocusOrder,
                                downTarget = defaultHeaderDownTarget,
                            ),
                        )
                    }
                }

                Spacer(modifier = Modifier.weight(1f))

                // 底部时间轴与播控液态玻璃栏
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Transparent,
                                1f to Color.Black.copy(alpha = 0.80f),
                            ),
                        )
                        .padding(horizontal = TvSpacing.xl, vertical = TvSpacing.md),
                ) {
                    val progress = if (durationMs > 0L) {
                        (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    val timeLabel = "${formatVideoTime(positionMs)} / " +
                        if (durationMs > 0L) formatVideoTime(durationMs) else "--:--"
                    val canSeek = errorMessage == null && (isSeekable || durationMs > 0L)

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .tvLiquidGlass(TvPanelShape, TvColors.GlassOverlay, elevationShadow = true)
                            .padding(horizontal = TvSpacing.lg, vertical = TvSpacing.md),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
                        ) {
                            TvProgressBar(
                                progress = progress,
                                modifier = Modifier
                                    .weight(1f)
                                    .pointerInput(durationMs, canSeek) {
                                        if (!canSeek || durationMs <= 0L) return@pointerInput
                                        detectTapGestures { offset ->
                                            if (size.width <= 0) return@detectTapGestures
                                            val fraction = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                            val target = (durationMs.toDouble() * fraction).roundToLong()
                                            player.seekTo(target)
                                            positionMs = target
                                            overlayInteractionTick++
                                        }
                                    },
                            )
                            Text(
                                text = timeLabel,
                                color = TvColors.TextSecondary,
                                style = TvType.meta,
                                maxLines = 1,
                            )
                        }
                        Spacer(modifier = Modifier.height(TvSpacing.md))
                        Row(
                            modifier = Modifier.height(TvSizes.action),
                            horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TvActionButton(
                                icon = TvIcons.Rewind,
                                label = "-10s",
                                labelMode = TvLabelMode.Always,
                                enabled = canSeek,
                                onClick = { stepSeek(-SEEK_STEP_MS, showHudIfHidden = false) },
                                contentDescription = "快退 10 秒",
                                modifier = Modifier
                                    .focusRequester(rewindFocus)
                                    .focusProperties {
                                        left = FocusRequester.Cancel
                                        right = playPauseFocus
                                        up = defaultBottomUpTarget
                                        down = FocusRequester.Cancel
                                    },
                            )
                            TvActionButton(
                                icon = when {
                                    isEnded -> TvIcons.RotateCcw
                                    playing -> TvIcons.Pause
                                    else -> TvIcons.Play
                                },
                                label = when {
                                    isEnded -> "重播"
                                    playing -> "暂停"
                                    else -> "播放"
                                },
                                labelMode = TvLabelMode.Always,
                                tone = TvActionTone.Primary,
                                enabled = errorMessage == null,
                                onClick = { togglePlayPause(showStatusIfHidden = false) },
                                contentDescription = if (playing) "暂停" else "播放",
                                modifier = Modifier
                                    .focusRequester(playPauseFocus)
                                    .focusProperties {
                                        left = rewindFocus
                                        right = forwardFocus
                                        up = defaultBottomUpTarget
                                        down = FocusRequester.Cancel
                                    },
                            )
                            TvActionButton(
                                icon = TvIcons.FastForward,
                                label = "+10s",
                                labelMode = TvLabelMode.Always,
                                enabled = canSeek,
                                onClick = { stepSeek(SEEK_STEP_MS, showHudIfHidden = false) },
                                contentDescription = "快进 10 秒",
                                modifier = Modifier
                                    .focusRequester(forwardFocus)
                                    .focusProperties {
                                        left = playPauseFocus
                                        right = FocusRequester.Cancel
                                        up = defaultBottomUpTarget
                                        down = FocusRequester.Cancel
                                    },
                            )
                        }
                    }
                }
            }
        }
    }

    if (candidateDialogOpen) {
        CandidateSwitcherDialog(
            candidates = payload.candidates,
            selectedIndex = selectedIndex,
            onSelect = ::switchToCandidate,
            onDismiss = {
                pendingOverlayFocus = switchSourceFocus
                candidateDialogOpen = false
                overlayInteractionTick++
            },
        )
    }
}

@Composable
private fun CandidateSwitcherDialog(
    candidates: List<SniffedVideoCandidate>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val initialFocus = remember { FocusRequester() }
    val cancelFocus = remember { FocusRequester() }
    val safeIndex = selectedIndex.coerceIn(candidates.indices)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = safeIndex)

    TvDialog(
        visible = true,
        onDismissRequest = onDismiss,
        title = "切换视频源",
        icon = TvIcons.Layers,
        width = 540.dp,
        actions = {
            TvActionButton(
                icon = null,
                label = "取消",
                labelMode = TvLabelMode.Always,
                onClick = onDismiss,
                modifier = Modifier.focusRequester(cancelFocus),
            )
        },
        content = {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp),
                contentPadding = PaddingValues(TvSpacing.xs),
                verticalArrangement = Arrangement.spacedBy(TvSpacing.xs),
            ) {
                itemsIndexed(candidates, key = { idx, item -> "${idx}_${item.url}" }) { index, item ->
                    val selected = index == safeIndex
                    val trailing = if (selected) "${item.kind.label} · 当前" else item.kind.label
                    TvMenuItem(
                        icon = if (selected) TvIcons.Check else TvIcons.Film,
                        label = "${index + 1}. ${formatCandidateLabel(item)}",
                        selected = selected,
                        trailing = trailing,
                        onClick = { onSelect(index) },
                        focusRequester = initialFocus.takeIf { index == safeIndex },
                        labelOverflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusProperties {
                                left = FocusRequester.Cancel
                                right = FocusRequester.Cancel
                                if (index == 0) up = FocusRequester.Cancel
                                if (index == candidates.lastIndex) down = cancelFocus
                            },
                    )
                }
            }
            Spacer(modifier = Modifier.height(TvSpacing.sm))
            Text(
                text = "当前地址：${candidates[safeIndex].url}",
                color = TvColors.TextMuted,
                style = TvType.caption,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            LaunchedEffect(Unit) {
                repeat(5) {
                    withFrameNanos {}
                    if (initialFocus.requestFocus()) return@LaunchedEffect
                }
            }
        },
    )
}

@Composable
private fun EmptyVideoFallback(onExit: () -> Unit) {
    val exitFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        repeat(4) {
            withFrameNanos {}
            if (exitFocus.requestFocus()) return@LaunchedEffect
        }
    }
    BackHandler(onBack = onExit)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(TvColors.Background),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .tvLiquidGlass(TvPanelShape, TvColors.GlassOverlay, elevationShadow = true)
                .padding(horizontal = TvSpacing.huge, vertical = TvSpacing.xxxl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(TvSpacing.lg),
        ) {
            Icon(
                imageVector = TvIcons.AlertTriangle,
                contentDescription = null,
                tint = TvColors.Error,
                modifier = Modifier.size(40.dp),
            )
            Text(
                text = "未收到可播放的视频地址",
                color = TvColors.TextPrimary,
                style = TvType.sectionTitle,
            )
            TvActionButton(
                icon = TvIcons.ArrowLeft,
                label = "退出",
                labelMode = TvLabelMode.Always,
                tone = TvActionTone.Primary,
                onClick = onExit,
                modifier = Modifier.focusRequester(exitFocus),
            )
        }
    }
}

@Composable
private fun WebSeekHudPill(hud: WebSeekHudState) {
    val deltaSec = hud.deltaMs / 1_000L
    val deltaLabel = when {
        deltaSec > 0 -> "+${deltaSec}s"
        deltaSec < 0 -> "${deltaSec}s"
        else -> "0s"
    }
    val timeText = if (hud.durationMs > 0L) {
        "${formatVideoTime(hud.targetMs)} / ${formatVideoTime(hud.durationMs)}"
    } else {
        formatVideoTime(hud.targetMs)
    }
    Row(
        modifier = Modifier
            .tvLiquidGlass(TvPillShape, TvColors.GlassOverlay, elevationShadow = true)
            .padding(horizontal = TvSpacing.lg, vertical = TvSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
    ) {
        Text(
            text = deltaLabel,
            color = TvColors.Accent,
            style = TvType.label,
        )
        Text(
            text = timeText,
            color = TvColors.TextPrimary,
            style = TvType.meta,
        )
    }
}

private fun headerItemModifier(
    requester: FocusRequester,
    order: List<FocusRequester>,
    downTarget: FocusRequester,
): Modifier {
    val idx = order.indexOf(requester)
    return Modifier
        .focusRequester(requester)
        .focusProperties {
            left = order.getOrNull(idx - 1) ?: FocusRequester.Cancel
            right = order.getOrNull(idx + 1) ?: FocusRequester.Cancel
            up = FocusRequester.Cancel
            down = downTarget
        }
}

@OptIn(UnstableApi::class)
private fun buildWebVideoExoPlayer(
    context: Context,
    referer: String,
    userAgent: String,
    cookie: String,
): ExoPlayer {
    val requestProperties = buildMap {
        if (referer.isNotBlank()) put("Referer", referer)
        if (cookie.isNotBlank()) put("Cookie", cookie)
    }
    val dataSourceFactory = DefaultHttpDataSource.Factory()
        .setAllowCrossProtocolRedirects(true)
        .apply {
            if (userAgent.isNotBlank()) setUserAgent(userAgent)
            if (requestProperties.isNotEmpty()) setDefaultRequestProperties(requestProperties)
        }
    val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)
    val renderersFactory = DefaultRenderersFactory(context)
        .setEnableDecoderFallback(true)
    val audioAttributes = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
        .build()

    return ExoPlayer.Builder(context, renderersFactory)
        .setMediaSourceFactory(mediaSourceFactory)
        .setAudioAttributes(audioAttributes, true)
        .setHandleAudioBecomingNoisy(true)
        .build()
}

private fun togglePlayerPlayback(player: ExoPlayer): String {
    return when {
        player.playbackState == Player.STATE_ENDED -> {
            player.seekTo(0L)
            player.play()
            "重新播放"
        }
        player.isPlaying || player.playWhenReady -> {
            player.pause()
            "已暂停"
        }
        else -> {
            player.play()
            "继续播放"
        }
    }
}

private fun parseLaunchPayload(intent: Intent?): WebVideoLaunchPayload {
    val extraUrl = intent?.getStringExtra(BrowserContracts.EXTRA_URL)?.trim().orEmpty()
    val extraTitle = intent?.getStringExtra(BrowserContracts.EXTRA_TITLE)?.trim().orEmpty()
    val extraReferer = intent?.getStringExtra(BrowserContracts.EXTRA_REFERER)?.trim().orEmpty()
    val extraCookie = intent?.getStringExtra(BrowserContracts.EXTRA_COOKIE)?.trim().orEmpty()
    val extraUserAgent = intent?.getStringExtra(BrowserContracts.EXTRA_USER_AGENT)?.trim().orEmpty()
    val rawCandidates = intent?.getStringExtra(BrowserContracts.EXTRA_CANDIDATES_JSON)

    val decoded = WebVideoSniffer.decodeCandidatesJson(rawCandidates)
    val candidates = buildList {
        if (extraUrl.isNotBlank() && decoded.none { it.url == extraUrl }) {
            add(
                SniffedVideoCandidate(
                    url = extraUrl,
                    kind = WebVideoSniffer.classifyUrlKind(extraUrl),
                    referer = extraReferer,
                    userAgent = extraUserAgent,
                    titleHint = extraTitle,
                ),
            )
        }
        addAll(decoded)
    }
    val initialIndex = if (extraUrl.isNotBlank()) {
        candidates.indexOfFirst { it.url == extraUrl }.coerceAtLeast(0)
    } else {
        0
    }
    return WebVideoLaunchPayload(
        url = extraUrl,
        title = extraTitle,
        referer = extraReferer,
        cookie = extraCookie,
        userAgent = extraUserAgent,
        candidates = candidates,
        initialIndex = initialIndex,
    )
}

private fun formatSpeedLabel(speed: Float): String = when (speed) {
    0.75f -> "0.75x"
    1.0f -> "1.0x"
    1.25f -> "1.25x"
    1.5f -> "1.5x"
    2.0f -> "2.0x"
    else -> String.format(Locale.ROOT, "%.2gx", speed)
}

private fun formatCandidateLabel(candidate: SniffedVideoCandidate): String {
    val withoutFragment = candidate.url.substringBefore('#')
    val withoutQuery = withoutFragment.substringBefore('?')
    val afterScheme = withoutQuery.substringAfter("://", withoutQuery)
    val host = afterScheme.substringBefore('/')
    val tail = afterScheme.substringAfter('/', "").substringAfterLast('/')
    val pathSummary = if (tail.isNotBlank()) "$host/.../$tail" else afterScheme
    return if (candidate.titleHint.isNotBlank() && pathSummary.isNotBlank()) {
        "${candidate.titleHint} ($pathSummary)"
    } else {
        pathSummary.ifBlank { candidate.url }
    }
}

@OptIn(UnstableApi::class)
private fun mapPlaybackError(error: PlaybackException): String {
    val httpCause = error.cause as? HttpDataSource.InvalidResponseCodeException
    if (httpCause != null) {
        return "服务器返回异常状态 (HTTP ${httpCause.responseCode})，请尝试切换源"
    }
    return when (error.errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        -> "网络连接失败或超时，请检查网络或切换视频源"
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
        -> "不支持当前视频流封装格式，可尝试切换视频源"
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        -> "当前设备硬件解码失败，可尝试切换视频源"
        else -> "视频播放失败，请重试或切换视频源"
    }
}
