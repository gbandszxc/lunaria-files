package com.github.gbandszxc.lunariafiles.ui.preview

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.FileDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.ScrubbingModeParameters
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.FilteringMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.extractor.DefaultExtractorsFactory
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.data.VideoDecoderPreference
import com.github.gbandszxc.lunariafiles.domain.FileSourceDataSource
import com.github.gbandszxc.lunariafiles.domain.SharedMediaReader
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.domain.supportsFileDescriptor
import java.util.Locale

internal enum class VideoDecoder(val label: String) {
    Hardware("硬解"),
    SystemSoftware("软解"),
    Mpv("软解"),
}

private val mpvPreferredContainers = setOf("rmvb", "rm")

internal fun VideoDecoderPreference.decoderOrder(media: StreamingMedia): List<VideoDecoder> {
    val software = if (media.supportsFileDescriptor()) {
        listOf(VideoDecoder.SystemSoftware, VideoDecoder.Mpv)
    } else {
        listOf(VideoDecoder.SystemSoftware)
    }
    val base = when (this) {
        VideoDecoderPreference.HardwareFirst -> listOf(VideoDecoder.Hardware) + software
        VideoDecoderPreference.SoftwareFirst -> software + VideoDecoder.Hardware
    }
    val ext = media.item.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return if (ext in mpvPreferredContainers && VideoDecoder.Mpv in base) {
        listOf(VideoDecoder.Mpv) + base.filterNot { it == VideoDecoder.Mpv }
    } else {
        base
    }
}

internal fun nextDecoderIndexAfterError(
    decoders: List<VideoDecoder>,
    currentIndex: Int,
    isContainerParseError: Boolean,
): Int {
    val next = currentIndex + 1
    if (next !in decoders.indices) return next
    if (isContainerParseError) {
        val mpvIndex = decoders.indexOfFirst { it == VideoDecoder.Mpv }
        if (mpvIndex > currentIndex) return mpvIndex
    }
    return next
}

@OptIn(UnstableApi::class)
internal fun nextDecoderIndexAfterError(
    decoders: List<VideoDecoder>,
    currentIndex: Int,
    error: PlaybackException?,
): Int {
    val isContainerError = error is ExoPlaybackException &&
        error.type == ExoPlaybackException.TYPE_SOURCE &&
        (error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
            error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED)
    return nextDecoderIndexAfterError(decoders, currentIndex, isContainerError)
}

private fun videoTargetBufferBytes(context: Context, isLocal: Boolean): Int {
    val memoryClass = context.getSystemService(ActivityManager::class.java)?.memoryClass ?: 192
    return if (isLocal) {
        if (memoryClass < 192) 24 * 1024 * 1024 else 32 * 1024 * 1024
    } else {
        when {
            memoryClass >= 256 -> 64 * 1024 * 1024
            memoryClass < 192 -> 32 * 1024 * 1024
            else -> 48 * 1024 * 1024
        }
    }
}

@OptIn(UnstableApi::class)
private fun dataSourceFactoryFor(
    media: StreamingMedia,
    sharedReader: SharedMediaReader?,
    resources: MutableList<AutoCloseable>,
): Pair<DataSource.Factory, MediaItem> {
    val localSource = media.source as? LocalFileSource
    val localFile = localSource?.let {
        runCatching { it.resolveExistingFile(media.item.handle.path) }.getOrNull()
    }?.takeIf { it.isFile }
    if (localFile != null) {
        return FileDataSource.Factory() to MediaItem.fromUri(Uri.fromFile(localFile))
    }
    val factory = if (sharedReader != null) {
        FileSourceDataSource.Factory(media, sharedReader, ownsReader = false)
    } else {
        FileSourceDataSource.Factory(media).also { resources += it }
    }
    return factory to MediaItem.fromUri(media.uri)
}

/** 只扩展音频。全局开启扩展还会注册实验性 FFmpeg 视频渲染器，绕过视频解码策略。 */
@OptIn(UnstableApi::class)
private class VideoRenderersFactory(context: Context, private val preferFfmpegAudio: Boolean) :
    DefaultRenderersFactory(context) {
    override fun buildAudioRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        audioSink: AudioSink,
        eventHandler: Handler,
        eventListener: AudioRendererEventListener,
        out: ArrayList<Renderer>,
    ) {
        val firstAudioIndex = out.size
        super.buildAudioRenderers(
            context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback,
            audioSink, eventHandler, eventListener, out,
        )
        // 保留平台直通和解码优先级，仅在音频渲染失败后优先尝试 FFmpeg。
        out.add(if (preferFfmpegAudio) firstAudioIndex else out.size, FfmpegAudioRenderer(eventHandler, eventListener, audioSink))
    }
}

@OptIn(UnstableApi::class)
internal fun createVideoExoPlayer(
    context: Context,
    isLocal: Boolean,
    decoder: VideoDecoder,
    preferFfmpegAudio: Boolean = false,
): ExoPlayer {
    val loadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(
            if (isLocal) 5_000 else 15_000,
            if (isLocal) 15_000 else 30_000,
            if (isLocal) 100 else 250,
            if (isLocal) 250 else 500,
        )
        .setBackBuffer(15_000, true)
        .setPrioritizeTimeOverSizeThresholds(false)
        .setTargetBufferBytes(videoTargetBufferBytes(context, isLocal))
        .build()
    val renderers = VideoRenderersFactory(context, preferFfmpegAudio)
        .setEnableDecoderFallback(true)
        .apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                experimentalSetEnableMediaCodecBufferDecodeOnlyFlag(true)
            }
        }
        .setEnableAudioOutputPlaybackParameters(true)
        .setMediaCodecSelector { mimeType, secure, tunneling ->
            val codecs = MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, secure, tunneling)
            if (MimeTypes.isVideo(mimeType)) {
                codecs.filter { it.hardwareAccelerated == (decoder == VideoDecoder.Hardware) }
            } else {
                codecs
            }
        }
    return ExoPlayer.Builder(context, renderers)
        .setLoadControl(loadControl)
        .experimentalSetDynamicSchedulingEnabled(true)
        .setAudioAttributes(VIDEO_AUDIO_ATTRIBUTES, true)
        .setHandleAudioBecomingNoisy(true)
        // 仅允许向前 0.5 秒吸附关键帧，禁止向后吸附以免单 GOP 短片快进时倒回起点。
        .setSeekParameters(SeekParameters(0L, 500_000L))
        .setScrubbingModeParameters(ScrubbingModeParameters.DEFAULT)
        .build()
}

@OptIn(UnstableApi::class)
internal fun createVideoMediaSource(
    media: StreamingMedia,
    assSubtitles: AssSubtitles,
    externalAudio: StreamingMedia?,
    trackBitrates: VideoTrackBitrates,
    sharedReader: SharedMediaReader?,
    resources: MutableList<AutoCloseable> = mutableListOf(),
): MediaSource {
    val (videoFactory, videoItem) = dataSourceFactoryFor(media, sharedReader, resources)
    val video = DefaultMediaSourceFactory(videoFactory, trackBitrates.observe(assSubtitles.extractorsFactory(), source = 0))
        .createMediaSource(videoItem)
    if (externalAudio == null) return video
    val (audioFactory, audioItem) = dataSourceFactoryFor(externalAudio, sharedReader = null, resources = resources)
    val audio = DefaultMediaSourceFactory(
        audioFactory,
        trackBitrates.observe(DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true), source = 1),
    ).createMediaSource(audioItem)
    return MergingMediaSource(true, video, FilteringMediaSource(audio, C.TRACK_TYPE_AUDIO))
}

@OptIn(UnstableApi::class)
internal fun createMediaCodecVideoPlayer(
    context: Context,
    media: StreamingMedia,
    decoder: VideoDecoder,
    assSubtitles: AssSubtitles,
    externalAudio: StreamingMedia?,
    trackBitrates: VideoTrackBitrates,
    resources: MutableList<AutoCloseable> = mutableListOf(),
    sharedReader: SharedMediaReader? = null,
): ExoPlayer = createVideoExoPlayer(context, media.source is LocalFileSource, decoder).apply {
    setMediaSource(createVideoMediaSource(media, assSubtitles, externalAudio, trackBitrates, sharedReader, resources))
}

/** libmpv plays video and audio while the Matroska extractor supplies subtitle tracks. */
@OptIn(UnstableApi::class)
internal fun createVideoSubtitleReader(
    context: Context,
    media: StreamingMedia,
    subtitles: AssSubtitles,
    resources: MutableList<AutoCloseable> = mutableListOf(),
    sharedReader: SharedMediaReader? = null,
): ExoPlayer {
    val (factory, mediaItem) = dataSourceFactoryFor(media, sharedReader, resources)
    val loadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(2_000, 5_000, 100, 200)
        .setTargetBufferBytes(4 * 1024 * 1024)
        .setPrioritizeTimeOverSizeThresholds(false)
        .build()
    return ExoPlayer.Builder(context)
        .setLoadControl(loadControl)
        .setMediaSourceFactory(DefaultMediaSourceFactory(factory, subtitles.extractorsFactory()))
        .build().apply {
            trackSelectionParameters = trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                .build()
            setMediaItem(mediaItem)
        }
}

private val VIDEO_AUDIO_ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
    .setUsage(C.USAGE_MEDIA)
    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
    .build()

@OptIn(UnstableApi::class)
internal fun ExoPlayer.canRetryVideoWithAnotherDecoder(error: PlaybackException): Boolean {
    if (error !is ExoPlaybackException) return false
    return when (error.type) {
        ExoPlaybackException.TYPE_RENDERER ->
            error.rendererIndex in 0 until rendererCount && getRendererType(error.rendererIndex) == C.TRACK_TYPE_VIDEO
        ExoPlaybackException.TYPE_SOURCE -> when (error.errorCode) {
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> true
            else -> false
        }
        ExoPlaybackException.TYPE_UNEXPECTED -> true
        else -> false
    }
}

/**
 * Ensures [Player] state queries inside coroutine effects execute on the Android main thread,
 * avoiding `IllegalStateException` when Compose test dispatchers resume on an instrumentation thread.
 */
internal suspend inline fun <T> onPlayerMainThread(crossinline block: () -> T): T =
    if (Looper.myLooper() == Looper.getMainLooper()) {
        block()
    } else {
        withContext(Dispatchers.Main.immediate) { block() }
    }

/**
 * Binds [Player.Listener] inside [DisposableEffect] so listener registration and removal stay on
 * the main thread even when the consuming `LaunchedEffect` is driven by a test dispatcher.
 */
@Composable
internal fun rememberPlayerWakeupChannel(
    player: Player?,
    key1: Any? = Unit,
    key2: Any? = Unit,
    key3: Any? = Unit,
): Channel<Unit> {
    val wakeups = remember(player, key1, key2, key3) { Channel<Unit>(Channel.CONFLATED) }
    DisposableEffect(player, key1, key2, key3) {
        if (player == null) return@DisposableEffect onDispose {}
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(
                        Player.EVENT_IS_PLAYING_CHANGED,
                        Player.EVENT_POSITION_DISCONTINUITY,
                        Player.EVENT_PLAYBACK_PARAMETERS_CHANGED,
                        Player.EVENT_PLAYBACK_STATE_CHANGED,
                    )
                ) {
                    wakeups.trySend(Unit)
                }
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    return wakeups
}
