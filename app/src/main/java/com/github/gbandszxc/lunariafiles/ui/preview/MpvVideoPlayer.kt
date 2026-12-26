package com.github.gbandszxc.lunariafiles.ui.preview

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import com.github.gbandszxc.lunariafiles.R
import com.github.gbandszxc.lunariafiles.domain.SharedMediaReader
import com.github.gbandszxc.lunariafiles.domain.SmbPlaybackRecovery
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.domain.openFileDescriptor
import com.google.common.util.concurrent.Futures
import dev.jdtech.mpv.MPVLib
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@OptIn(UnstableApi::class)
internal class MpvVideoPlayer(
    private val context: Context,
    private val stream: StreamingMedia,
    private var useExternalSubtitles: Boolean,
    private val externalAudio: StreamingMedia? = null,
    private val sharedReader: SharedMediaReader? = null,
    private val tryHardware: Boolean = false,
    private val knownEightBit: Boolean = false,
    private val recovery: SmbPlaybackRecovery? = null,
) : SimpleBasePlayer(Looper.getMainLooper()) {
    private val mediaItem = MediaItem.fromUri(stream.uri)
    private val handler = Handler(Looper.getMainLooper())

    private var mpv: MPVLib? = null
    private var descriptor: ParcelFileDescriptor? = null
    private var audioDescriptor: ParcelFileDescriptor? = null
    private var surfaceView: SurfaceView? = null
    private var surfaceBoundToMpv = false
    private var scaleMode = VideoScaleMode.Fit

    private var state = Player.STATE_IDLE
    private var shouldPlay = false
    private var parameters = PlaybackParameters.DEFAULT
    private var failure: PlaybackException? = null
    private var released = false
    private var fileLoaded = false
    private var loadRequested = false
    private var lastImageReaderFailureMs: Long? = null
    private var hardwareOutputDisabled = false
    var activeHwdec by mutableStateOf<String?>(null)
        private set
    var decodedColor by mutableStateOf(MpvDecodedColor())
        private set
    var audioOutputFormat by mutableStateOf<String?>(null)
        private set
    private var seekable = false
    private var pausedForCache = false
    private var eofReached = false
    private var voConfigured = false
    private var playbackRestarted = false
    private var renderedFrame = false
    private var notifyFirstFrame = false

    private var pendingSeek: Long? = null
    @Volatile private var lastTimePosMs = 0L
    @Volatile private var lastTimePosUptimeMs = 0L
    private var durationMs = C.TIME_UNSET
    @Volatile private var bufferedPositionMs = 0L

    private var videoWidth = 0
    private var videoHeight = 0
    private var videoPixelRatio = 1f
    @Volatile private var videoBitrateBps: Double? = null
    @Volatile private var audioBitrateBps: Double? = null
    @Volatile private var containerFps: Double? = null

    private var parsedTracks: List<MpvTrack> = emptyList()
    private var preferredAudioId: Int? = null
    private var preferredSpuTrack: Int? = null
    private var lastSpuTrack: Int? = null

    var onMediaTracksChanged: (() -> Unit)? = null

    val selectedSubtitleId: String?
        get() = parsedTracks.firstOrNull { it.type == "sub" && !it.external && it.selected }?.let { "mpv:${it.id}" }

    val subtitleTracks: List<EmbeddedVideoTrack>
        get() = parsedTracks.filter { it.type == "sub" && !it.external }.mapIndexed { index, track ->
            val title = track.title.orEmpty()
            EmbeddedVideoTrack("mpv:${track.id}", title.ifBlank { "字幕轨 ${index + 1}" }, embeddedTrackLanguage(title, track.lang))
        }

    val selectedAudioId: String?
        get() = parsedTracks.firstOrNull { it.type == "audio" && !it.external && it.selected }?.let { "mpv:${it.id}" }

    val externalAudioSelected: Boolean
        get() = parsedTracks.any { it.type == "audio" && it.external && it.selected }

    val embeddedAudioTracks: List<EmbeddedVideoTrack>
        get() = parsedTracks.filter { it.type == "audio" && !it.external }.mapIndexed { index, track ->
            val title = track.title.orEmpty()
            EmbeddedVideoTrack("mpv:${track.id}", title.ifBlank { "音轨 ${index + 1}" }, embeddedTrackLanguage(title, track.lang))
        }

    val videoFormat: Format?
        get() {
            val track = parsedTracks.firstOrNull { it.type == "video" && it.selected }
                ?: parsedTracks.firstOrNull { it.type == "video" }
                ?: return null
            val bitrate = (videoBitrateBps ?: track.demuxBitrate)?.takeIf { it > 0 }?.roundToInt() ?: Format.NO_VALUE
            val fps = (containerFps ?: track.demuxFps)?.takeIf { it > 0 }?.toFloat() ?: Format.NO_VALUE.toFloat()
            return Format.Builder()
                .setSampleMimeType(track.codec?.trim()?.takeIf { it.isNotEmpty() }?.let { "video/$it" })
                .setAverageBitrate(bitrate)
                .setFrameRate(fps)
                .setWidth(track.demuxW ?: if (videoWidth > 0) videoWidth else Format.NO_VALUE)
                .setHeight(track.demuxH ?: if (videoHeight > 0) videoHeight else Format.NO_VALUE)
                .build()
        }

    val audioFormat: Format?
        get() {
            val track = parsedTracks.firstOrNull { it.type == "audio" && it.selected } ?: return null
            val bitrate = (audioBitrateBps ?: track.demuxBitrate)?.takeIf { it > 0 }?.roundToInt() ?: Format.NO_VALUE
            return Format.Builder()
                .setSampleMimeType(track.codec?.trim()?.takeIf { it.isNotEmpty() }?.let { "audio/$it" })
                .setAverageBitrate(bitrate)
                .setChannelCount(track.demuxChannels ?: Format.NO_VALUE)
                .setSampleRate(track.demuxSampleRate ?: Format.NO_VALUE)
                .build()
        }

    fun selectAudioTrack(id: String?) {
        preferredAudioId = id?.removePrefix("mpv:")?.toIntOrNull()
        mpv?.let(::applyAudioSelection)
    }

    fun selectSubtitleTrack(id: String?, enabled: Boolean) {
        val preferred = id?.removePrefix("mpv:")?.toIntOrNull()
        if (useExternalSubtitles == !enabled && preferredSpuTrack == preferred) return
        useExternalSubtitles = !enabled
        preferredSpuTrack = preferred
        mpv?.let(::applySubtitleSelection)
    }

    fun attach(view: SurfaceView, mode: VideoScaleMode) {
        if (released) return
        if (surfaceView !== view) {
            surfaceView?.holder?.removeCallback(surfaceCallback)
            unbindSurface()
            surfaceView = view
            view.holder.addCallback(surfaceCallback)
            val holder = view.holder
            if (holder.surface.isValid) {
                val frame = holder.surfaceFrame
                val w = if (view.width > 0) view.width else frame.width()
                val h = if (view.height > 0) view.height else frame.height()
                bindSurface(holder.surface, w, h)
            }
        }
        if (mode != scaleMode) {
            scaleMode = mode
            applyScaleMode()
        }
    }

    fun detach(view: SurfaceView) {
        if (surfaceView !== view) return
        view.holder.removeCallback(surfaceCallback)
        surfaceView = null
        unbindSurface()
    }

    override fun getState(): State {
        val position = PositionSupplier {
            when {
                state == Player.STATE_ENDED && durationMs > 0 -> durationMs
                state == Player.STATE_READY && shouldPlay && !pausedForCache && !eofReached &&
                    (externalAudio == null || externalAudioSelected) -> {
                    val elapsed = (SystemClock.uptimeMillis() - lastTimePosUptimeMs).coerceIn(0L, 250L)
                    val interpolated = lastTimePosMs + (elapsed * parameters.speed).toLong()
                    if (durationMs > 0) interpolated.coerceIn(0L, durationMs) else interpolated
                }
                else -> lastTimePosMs
            }
        }
        val buffered = PositionSupplier {
            val pos = position.get()
            bufferedPositionMs.coerceAtLeast(pos)
        }
        val size = if (videoWidth > 0 && videoHeight > 0) {
            VideoSize(videoWidth, videoHeight, videoPixelRatio)
        } else {
            VideoSize.UNKNOWN
        }
        return State.Builder()
            .setAvailableCommands(COMMANDS)
            .setPlaylist(
                listOf(
                    MediaItemData.Builder(stream.uri)
                        .setMediaItem(mediaItem)
                        .setDurationUs(if (durationMs > 0) durationMs * 1000L else C.TIME_UNSET)
                        .setIsSeekable(seekable)
                        .build(),
                ),
            )
            .setContentPositionMs(position)
            .setContentBufferedPositionMs(buffered)
            .setPlayWhenReady(shouldPlay, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(state)
            .setVideoSize(size)
            .setPlaybackParameters(parameters)
            .setPlayerError(failure)
            .setNewlyRenderedFirstFrame(notifyFirstFrame)
            .build()
    }

    override fun handlePrepare() = Futures.immediateVoidFuture().also {
        if (released) return@also
        val cachedFontDir = MpvFontCache.peekFontDir(context)
        if (cachedFontDir != null) {
            prepareNative(cachedFontDir)
        } else {
            state = Player.STATE_BUFFERING
            invalidateState()
            mpvIoExecutor.execute {
                val fontDir = MpvFontCache.ensureFontDir(context)
                handler.post {
                    if (!released) prepareNative(fontDir)
                }
            }
        }
    }

    private fun prepareNative(fontDir: File?) {
        if (released || mpv != null) return
        try {
            val fileDescriptor = stream.openFileDescriptor(context, sharedReader, recovery, ::onReadFailure)
            descriptor = fileDescriptor
            val native = checkNotNull(MPVLib.create(context.applicationContext)) { "无法初始化 libmpv 实例" }
            mpv = native

            native.requestLogMessages("warn")
            val mpvCacheDir = File(context.cacheDir, "mpv").apply { mkdirs() }

            native.setOptionString("config", "no")
            native.setOptionString("gpu-shader-cache-dir", mpvCacheDir.path)
            native.setOptionString("icc-cache-dir", mpvCacheDir.path)
            native.setOptionString("profile", "fast")
            native.setOptionString("vo", "null")
            native.setOptionString("gpu-context", "android")
            native.setOptionString("opengl-es", "yes")
            native.setOptionString("ao", "aaudio,audiotrack,opensles")
            native.setOptionString("hwdec", if (tryHardware) "mediacodec" else "no")
            if (tryHardware) {
                native.setOptionString("hwdec-software-fallback", "yes")
                // 不走 mediacodec-copy。未知封装无法确认 HEVC / VP9 / AV1 位深，避免 10-bit 转 8-bit。
                val codecs = if (knownEightBit) "h264,mpeg2video,mpeg4,vp8,hevc,vp9,av1" else "h264,mpeg2video,mpeg4,vp8"
                native.setOptionString("hwdec-codecs", codecs)
            }
            native.setOptionString("vd-lavc-threads", "0")
            native.setOptionString("hdr-compute-peak", "no")
            native.setOptionString("tone-mapping", "bt.2390")
            native.setOptionString("force-window", "no")
            native.setOptionString("keep-open", "always")
            native.setOptionString("save-position-on-quit", "no")
            native.setOptionString("ytdl", "no")
            native.setOptionString("osd-level", "0")
            native.setOptionString("audio-set-media-role", "yes")
            native.setOptionString("cache", "yes")
            native.setOptionString("cache-pause-wait", "0.5")
            native.setOptionString("demuxer-readahead-secs", "20")
            native.setOptionString("demuxer-max-bytes", "48MiB")
            native.setOptionString("demuxer-max-back-bytes", "16MiB")
            native.setOptionString("sub-scale-with-window", "yes")
            native.setOptionString("sub-use-margins", "no")
            if (fontDir != null) {
                native.setOptionString("sub-fonts-dir", fontDir.path)
                native.setOptionString("sub-font", "MiSans")
                // 独立字幕读取器不可用时，原生 ASS 轨也只覆盖字体名，保留各样式的字号和特效。
                native.setOptionString("embeddedfonts", "no")
                native.setOptionString("sub-ass-override", "yes")
                native.setOptionString("sub-ass-style-overrides", "FontName=MiSans")
            }
            native.setOptionString("pause", "yes")
            native.setOptionString("sid", if (useExternalSubtitles) "no" else "auto")
            native.setOptionString("speed", parameters.speed.toString())
            native.setOptionString("volume", if (shouldPlay && externalAudio == null) "100" else "0")

            pendingSeek?.takeIf { it > 0 }?.let { startMs ->
                native.setOptionString("start", formatSeconds(startMs))
                lastTimePosMs = startMs
                lastTimePosUptimeMs = SystemClock.uptimeMillis()
                pendingSeek = null
            }

            native.init()
            native.addObserver(mpvObserver)
            if (tryHardware) native.addLogObserver(outputObserver)
            OBSERVED_PROPERTIES.forEach { (name, format) -> native.observeProperty(name, format) }

            state = Player.STATE_BUFFERING
            surfaceView?.let { view ->
                val holder = view.holder
                if (holder.surface.isValid) {
                    val frame = holder.surfaceFrame
                    val w = if (view.width > 0) view.width else frame.width()
                    val h = if (view.height > 0) view.height else frame.height()
                    bindSurface(holder.surface, w, h)
                }
            }

            if (!tryHardware) loadFile(native)
        } catch (error: Exception) {
            fail(error)
        } catch (error: LinkageError) {
            fail(error)
        }
    }

    private fun loadFile(native: MPVLib) {
        if (loadRequested || released) return
        val fd = descriptor?.fd ?: return
        loadRequested = true
        native.command(arrayOf("loadfile", "fd://$fd"))
    }

    fun seekScrub(positionMs: Long) {
        if (released) return
        val target = if (positionMs == C.TIME_UNSET) 0L else positionMs.coerceAtLeast(0L)
        pendingSeek = target
        if (fileLoaded && seekable && (externalAudio == null || externalAudioSelected)) {
            val native = mpv ?: return
            pendingSeek = null
            eofReached = false
            lastTimePosMs = target
            lastTimePosUptimeMs = SystemClock.uptimeMillis()
            native.command(arrayOf("seek", formatSeconds(target), "absolute+keyframes"))
            syncPlaybackAndVolume(native)
            invalidateState()
        }
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean) = Futures.immediateVoidFuture().also {
        shouldPlay = playWhenReady
        val native = mpv ?: return@also
        if (playWhenReady && state == Player.STATE_ENDED) {
            restartFromBeginning(native)
        } else {
            syncPlaybackAndVolume(native)
        }
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int) = Futures.immediateVoidFuture().also {
        val target = if (positionMs == C.TIME_UNSET) 0L else positionMs.coerceAtLeast(0L)
        pendingSeek = target
        if (fileLoaded) applyPendingSeek()
    }

    override fun handleSetPlaybackParameters(playbackParameters: PlaybackParameters) = Futures.immediateVoidFuture().also {
        parameters = playbackParameters
        mpv?.setPropertyDouble("speed", parameters.speed.toDouble())
    }

    override fun handleStop() = Futures.immediateVoidFuture().also {
        recovery?.close()
        mpv?.command(arrayOf("stop"))
        state = Player.STATE_IDLE
    }

    override fun handleRelease() = Futures.immediateVoidFuture().also {
        if (released) return@also
        released = true
        recovery?.close()
        handler.removeCallbacksAndMessages(null)
        surfaceView?.holder?.removeCallback(surfaceCallback)
        surfaceView = null
        unbindSurface()
        val native = mpv
        mpv = null
        val audioFd = audioDescriptor
        audioDescriptor = null
        val mainFd = descriptor
        descriptor = null
        native?.removeObserver(mpvObserver)
        if (tryHardware) native?.removeLogObserver(outputObserver)
        mpvDestroyExecutor.execute {
            try {
                native?.destroy()
            } finally {
                try {
                    audioFd?.let { runCatching { it.close() } }
                } finally {
                    mainFd?.let { runCatching { it.close() } }
                }
            }
        }
    }

    private val surfaceCallback = object : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) {
            if (released || surfaceView?.holder !== holder) return
            val frame = holder.surfaceFrame
            val view = surfaceView
            val w = if (view != null && view.width > 0) view.width else frame.width()
            val h = if (view != null && view.height > 0) view.height else frame.height()
            bindSurface(holder.surface, w, h)
        }

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            if (released || !surfaceBoundToMpv || width <= 0 || height <= 0) return
            mpv?.setPropertyString("android-surface-size", "${width}x$height")
        }

        override fun surfaceDestroyed(holder: SurfaceHolder) {
            if (surfaceView?.holder === holder) {
                unbindSurface()
            }
        }
    }

    private fun bindSurface(surface: Surface, width: Int, height: Int) {
        val native = mpv ?: return
        if (released || !surface.isValid) return
        if (surfaceBoundToMpv) unbindSurface()
        native.attachSurface(surface)
        surfaceBoundToMpv = true
        if (width > 0 && height > 0) {
            native.setPropertyString("android-surface-size", "${width}x$height")
        }
        native.setOptionString("force-window", "yes")
        native.setPropertyString("vo", "gpu")
        applyScaleMode()
        // 硬解需要有效的 Android Surface。vo=null 时提前打开文件会使首次播放落到软解。
        if (tryHardware) loadFile(native)
    }

    private fun unbindSurface() {
        if (!surfaceBoundToMpv) return
        surfaceBoundToMpv = false
        mpv?.let { native ->
            runCatching { native.setPropertyString("vo", "null") }
            runCatching { native.setOptionString("force-window", "no") }
            runCatching { native.detachSurface() }
        }
    }

    private fun applyScaleMode() {
        val native = mpv ?: return
        if (!surfaceBoundToMpv) return
        when (scaleMode) {
            VideoScaleMode.Fit -> {
                native.setOptionString("keepaspect", "yes")
                native.setOptionString("video-unscaled", "no")
                native.setOptionString("panscan", "0.0")
                native.setOptionString("video-aspect-override", "no")
            }
            VideoScaleMode.Fill -> {
                native.setOptionString("keepaspect", "yes")
                native.setOptionString("video-unscaled", "no")
                native.setOptionString("panscan", "1.0")
                native.setOptionString("video-aspect-override", "no")
            }
            VideoScaleMode.Stretch -> {
                native.setOptionString("keepaspect", "no")
                native.setOptionString("video-unscaled", "no")
                native.setOptionString("panscan", "0.0")
                native.setOptionString("video-aspect-override", "no")
            }
            VideoScaleMode.Original -> {
                native.setOptionString("keepaspect", "yes")
                native.setOptionString("video-unscaled", "yes")
                native.setOptionString("panscan", "0.0")
                native.setOptionString("video-aspect-override", "no")
            }
            VideoScaleMode.Ratio16x9 -> {
                native.setOptionString("keepaspect", "yes")
                native.setOptionString("video-unscaled", "no")
                native.setOptionString("panscan", "0.0")
                native.setOptionString("video-aspect-override", "16:9")
            }
            VideoScaleMode.Ratio4x3 -> {
                native.setOptionString("keepaspect", "yes")
                native.setOptionString("video-unscaled", "no")
                native.setOptionString("panscan", "0.0")
                native.setOptionString("video-aspect-override", "4:3")
            }
        }
    }

    // 解码成功但 Android 交不出图像时，mpv 的解码错误回退不会触发。仅检查模块和级别，不记录原始日志。
    private val outputObserver = object : MPVLib.LogObserver {
        override fun logMessage(prefix: String, level: Int, text: String) {
            if (prefix != "vo/gpu/aimagereader" || level > MPVLib.MpvLogLevel.MPV_LOG_LEVEL_ERROR) return
            handler.post {
                val native = mpv ?: return@post
                if (released || !surfaceBoundToMpv || hardwareOutputDisabled) return@post
                // 已有画面时容忍一次瞬时取帧失败。首帧失败或连续取帧失败时仅重置视频解码。
                val now = SystemClock.elapsedRealtime()
                val previous = lastImageReaderFailureMs
                lastImageReaderFailureMs = now
                if (renderedFrame && (previous == null || now - previous > 3_000)) return@post
                hardwareOutputDisabled = true
                playbackDebug("mpv ImageReader failed, switching to software")
                native.setPropertyString("hwdec", "no")
            }
        }
    }

    private val mpvObserver = object : MPVLib.EventObserver {
        override fun event(eventId: Int) {
            handler.post {
                if (released || mpv == null || failure != null) return@post
                onMpvEvent(eventId)
            }
        }

        override fun eventEndFile(reason: Int, error: Int) {
            handler.post {
                if (released || mpv == null) return@post
                if (reason == MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_ERROR ||
                    (error < 0 && reason != MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_STOP &&
                        reason != MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_QUIT) ||
                    (!fileLoaded && reason != MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_STOP &&
                        reason != MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_QUIT)
                ) {
                    fail(IllegalStateException("libmpv playback ended with reason=$reason error=$error"))
                }
            }
        }

        override fun eventProperty(property: String, value: Long) {
            handler.post {
                if (released || mpv == null) return@post
                when (property) {
                    "video-params/w" -> {
                        videoWidth = value.toInt().coerceAtLeast(0)
                        invalidateState()
                    }
                    "video-params/h" -> {
                        videoHeight = value.toInt().coerceAtLeast(0)
                        invalidateState()
                    }
                    else -> return@post
                }
            }
        }

        override fun eventProperty(property: String, value: Double) {
            when (property) {
                "time-pos" -> {
                    lastTimePosMs = (value * 1000.0).roundToLong().coerceAtLeast(0L)
                    lastTimePosUptimeMs = SystemClock.uptimeMillis()
                }
                "demuxer-cache-time" -> {
                    bufferedPositionMs = (value * 1000.0).roundToLong().coerceAtLeast(0L)
                }
                "video-bitrate" -> videoBitrateBps = value
                "audio-bitrate" -> audioBitrateBps = value
                "container-fps" -> containerFps = value
                "video-params/max-cll" -> handler.post {
                    if (!released) decodedColor = decodedColor.copy(hasContentLightLevel = value > 0)
                }
                "duration" -> {
                    val ms = (value * 1000.0).roundToLong()
                    if (ms > 0 && ms != durationMs) {
                        handler.post {
                            if (released || mpv == null) return@post
                            if (ms != durationMs) {
                                durationMs = ms
                                invalidateState()
                            }
                        }
                    }
                }
                "video-params/par" -> {
                    if (value.isFinite() && value > 0.0) {
                        handler.post {
                            if (released || mpv == null) return@post
                            videoPixelRatio = value.toFloat()
                            invalidateState()
                        }
                    }
                }
            }
        }

        override fun eventProperty(property: String, value: Boolean) {
            handler.post {
                if (released || mpv == null || failure != null) return@post
                when (property) {
                    "seekable" -> {
                        seekable = value
                        if (value && fileLoaded) applyPendingSeek()
                        invalidateState()
                    }
                    "paused-for-cache" -> {
                        pausedForCache = value
                        if (fileLoaded && !eofReached) {
                            state = if (value) Player.STATE_BUFFERING else Player.STATE_READY
                            invalidateState()
                        }
                    }
                    "eof-reached" -> {
                        eofReached = value
                        if (value && fileLoaded) {
                            state = Player.STATE_ENDED
                            invalidateState()
                        }
                    }
                    "vo-configured" -> {
                        voConfigured = value
                        maybeNotifyFirstFrame()
                    }
                    else -> return@post
                }
            }
        }

        override fun eventProperty(property: String, value: String) {
            handler.post {
                if (released || mpv == null) return@post
                val native = mpv ?: return@post
                if (property == "hwdec-current") {
                    activeHwdec = value.takeIf { it.isNotEmpty() }
                    playbackDebug("mpv hwdec=$activeHwdec")
                } else if (property == "video-params/gamma") {
                    decodedColor = decodedColor.copy(gamma = value)
                } else if (property == "video-params/pixelformat") {
                    decodedColor = decodedColor.copy(pixelFormat = value)
                } else if (property == "audio-out-params/format") {
                    audioOutputFormat = value
                } else if (property == "track-list") {
                    parsedTracks = parseTrackList(value)
                    applySubtitleSelection(native)
                    applyAudioSelection(native)
                    applyPendingSeek()
                    syncPlaybackAndVolume(native)
                    onMediaTracksChanged?.invoke()
                    invalidateState()
                }
            }
        }
    }

    private fun onMpvEvent(eventId: Int) {
        val native = mpv ?: return
        when (eventId) {
            MPVLib.MpvEvent.MPV_EVENT_FILE_LOADED -> {
                fileLoaded = true
                if (parameters.speed != 1f) native.setPropertyDouble("speed", parameters.speed.toDouble())
                attachExternalAudio(native)
                applyPendingSeek()
            }
            MPVLib.MpvEvent.MPV_EVENT_PLAYBACK_RESTART -> {
                activeHwdec = native.getPropertyString("hwdec-current")
                playbackRestarted = true
                if (!eofReached && !pausedForCache) {
                    state = Player.STATE_READY
                }
                syncPlaybackAndVolume(native)
                maybeNotifyFirstFrame()
                invalidateState()
            }
            MPVLib.MpvEvent.MPV_EVENT_VIDEO_RECONFIG -> {
                maybeNotifyFirstFrame()
            }
            else -> return
        }
    }

    private fun maybeNotifyFirstFrame() {
        if (!renderedFrame && fileLoaded && voConfigured && playbackRestarted) {
            renderedFrame = true
            notifyFirstFrame = true
            invalidateState()
            notifyFirstFrame = false
        }
    }

    private fun attachExternalAudio(native: MPVLib) {
        if (externalAudio == null || audioDescriptor != null) return
        try {
            val file = externalAudio.openFileDescriptor(context, recovery = recovery, onReadFailure = ::onReadFailure)
            audioDescriptor = file
            native.command(arrayOf("audio-add", "fd://${file.fd}", "select"))
        } catch (error: Exception) {
            fail(error)
        }
    }

    private fun applyAudioSelection(native: MPVLib) {
        val id = preferredAudioId ?: return
        if (externalAudio != null) return
        val match = parsedTracks.firstOrNull { it.type == "audio" && !it.external && it.id == id } ?: return
        if (!match.selected) {
            native.setPropertyString("aid", id.toString())
        }
    }

    private fun applySubtitleSelection(native: MPVLib) {
        if (useExternalSubtitles) {
            val current = parsedTracks.firstOrNull { it.type == "sub" && !it.external && it.selected }
            if (current != null) {
                lastSpuTrack = current.id
                native.setPropertyString("sid", "no")
            }
        } else {
            val target = preferredSpuTrack ?: lastSpuTrack
            if (target != null) {
                val match = parsedTracks.firstOrNull { it.type == "sub" && !it.external && it.id == target }
                if (match != null && !match.selected) {
                    native.setPropertyString("sid", target.toString())
                }
            } else if (parsedTracks.any { it.type == "sub" && !it.external } &&
                parsedTracks.none { it.type == "sub" && !it.external && it.selected }
            ) {
                native.setPropertyString("sid", "auto")
            }
        }
    }

    private fun applyPendingSeek() {
        val position = pendingSeek ?: return
        val native = mpv ?: return
        if (!fileLoaded || !seekable || (externalAudio != null && !externalAudioSelected)) return
        pendingSeek = null
        val wasEnded = state == Player.STATE_ENDED || eofReached
        eofReached = false
        if (wasEnded) {
            lastTimePosMs = position
            lastTimePosUptimeMs = SystemClock.uptimeMillis()
            state = Player.STATE_BUFFERING
        }
        native.command(arrayOf("seek", formatSeconds(position), "absolute"))
        syncPlaybackAndVolume(native)
        invalidateState()
    }

    private fun restartFromBeginning(native: MPVLib) {
        pendingSeek = null
        eofReached = false
        lastTimePosMs = 0L
        lastTimePosUptimeMs = SystemClock.uptimeMillis()
        state = Player.STATE_BUFFERING
        native.command(arrayOf("seek", "0.000", "absolute"))
        syncPlaybackAndVolume(native)
        invalidateState()
    }

    private fun syncPlaybackAndVolume(native: MPVLib) {
        val canPlay = shouldPlay && (externalAudio == null || externalAudioSelected)
        native.setPropertyInt("volume", if (canPlay) 100 else 0)
        native.setPropertyBoolean("pause", !canPlay)
        if (canPlay) {
            lastTimePosUptimeMs = SystemClock.uptimeMillis()
        }
    }

    // 代理描述符的 EIO 可能被解复用器当作片尾，先通知播放器读取失败，避免错误连播。
    private fun onReadFailure(error: Exception) {
        handler.post {
            if (released || failure != null) return@post
            recovery?.close()
            state = Player.STATE_IDLE
            failure = PlaybackException("SMB 媒体读取失败", error, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
            invalidateState()
        }
    }

    private fun fail(cause: Throwable? = null) {
        if (failure != null) return
        state = Player.STATE_IDLE
        failure = PlaybackException("libmpv playback failed", cause, PlaybackException.ERROR_CODE_DECODING_FAILED)
        invalidateState()
    }

    private data class MpvTrack(
        val id: Int,
        val type: String,
        val title: String?,
        val lang: String?,
        val codec: String?,
        val selected: Boolean,
        val external: Boolean,
        val demuxW: Int?,
        val demuxH: Int?,
        val demuxFps: Double?,
        val demuxBitrate: Double?,
        val demuxChannels: Int?,
        val demuxSampleRate: Int?,
    )

    private fun parseTrackList(rawJson: String): List<MpvTrack> = try {
        val array = JSONArray(rawJson)
        buildList(array.length()) {
            for (index in 0 until array.length()) {
                val obj = array.optJSONObject(index) ?: continue
                val id = obj.optInt("id", -1)
                val type = obj.optString("type")
                if (id < 0 || type.isBlank()) continue
                add(
                    MpvTrack(
                        id = id,
                        type = type,
                        title = obj.optNullableString("title"),
                        lang = obj.optNullableString("lang"),
                        codec = obj.optNullableString("codec"),
                        selected = obj.optBoolean("selected", false),
                        external = obj.optBoolean("external", false),
                        demuxW = obj.optPositiveInt("demux-w"),
                        demuxH = obj.optPositiveInt("demux-h"),
                        demuxFps = obj.optPositiveDouble("demux-fps"),
                        demuxBitrate = obj.optPositiveDouble("demux-bitrate"),
                        demuxChannels = obj.optPositiveInt("demux-channel-count"),
                        demuxSampleRate = obj.optPositiveInt("demux-samplerate"),
                    ),
                )
            }
        }
    } catch (_: JSONException) {
        emptyList()
    }

    private companion object {
        val mpvIoExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "MpvIoPrep").apply { isDaemon = true }
        }
        val mpvDestroyExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "MpvDestroy").apply { isDaemon = true }
        }

        val COMMANDS = Player.Commands.Builder().addAll(
            Player.COMMAND_PLAY_PAUSE,
            Player.COMMAND_PREPARE,
            Player.COMMAND_STOP,
            Player.COMMAND_RELEASE,
            Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
            Player.COMMAND_SET_SPEED_AND_PITCH,
            Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
            Player.COMMAND_GET_TIMELINE,
        ).build()

        val OBSERVED_PROPERTIES = arrayOf(
            "hwdec-current" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
            "video-params/gamma" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
            "video-params/pixelformat" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
            "video-params/max-cll" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
            "audio-out-params/format" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
            "track-list" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
            "time-pos" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
            "duration" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
            "demuxer-cache-time" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
            "seekable" to MPVLib.MpvFormat.MPV_FORMAT_FLAG,
            "paused-for-cache" to MPVLib.MpvFormat.MPV_FORMAT_FLAG,
            "eof-reached" to MPVLib.MpvFormat.MPV_FORMAT_FLAG,
            "vo-configured" to MPVLib.MpvFormat.MPV_FORMAT_FLAG,
            "video-params/w" to MPVLib.MpvFormat.MPV_FORMAT_INT64,
            "video-params/h" to MPVLib.MpvFormat.MPV_FORMAT_INT64,
            "video-params/par" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
            "video-bitrate" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
            "audio-bitrate" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
            "container-fps" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
        )

        fun formatSeconds(ms: Long): String = String.format(Locale.ROOT, "%.3f", ms / 1000.0)

        fun JSONObject.optNullableString(name: String): String? =
            if (has(name) && !isNull(name)) getString(name) else null

        fun JSONObject.optPositiveInt(name: String): Int? =
            if (has(name) && !isNull(name)) optInt(name, -1).takeIf { it > 0 } else null

        fun JSONObject.optPositiveDouble(name: String): Double? =
            if (has(name) && !isNull(name)) optDouble(name, Double.NaN).takeIf { it.isFinite() && it > 0.0 } else null
    }
}

private object MpvFontCache {
    private val fonts = listOf(
        "misans_regular.otf" to R.font.misans_regular,
        "misans_bold.otf" to R.font.misans_bold,
    )
    private val expectedSizes = mutableMapOf<String, Long>()

    @Synchronized
    fun peekFontDir(context: Context): File? {
        val dir = File(context.cacheDir, "mpv/fonts")
        for ((name, _) in fonts) {
            val target = File(dir, name)
            val knownSize = expectedSizes[name]
            val valid = target.isFile && if (knownSize != null) target.length() == knownSize else target.length() > 0L
            if (!valid) return null
        }
        return dir
    }

    @Synchronized
    fun ensureFontDir(context: Context): File? = try {
        val dir = File(context.cacheDir, "mpv/fonts").apply { mkdirs() }
        val resources = context.resources
        for ((name, resId) in fonts) {
            val target = File(dir, name)
            val knownSize = expectedSizes[name]
            val valid = target.isFile && if (knownSize != null) target.length() == knownSize else target.length() > 0L
            if (!valid) {
                val temp = File(dir, "$name.tmp")
                resources.openRawResource(resId).use { input ->
                    temp.outputStream().use { output -> input.copyTo(output) }
                }
                if (temp.length() > 0L && temp.renameTo(target)) {
                    expectedSizes[name] = target.length()
                } else {
                    temp.delete()
                }
            }
        }
        dir
    } catch (error: Exception) {
        Log.w("MpvFontCache", "Cannot prepare mpv fonts", error)
        null
    }
}
