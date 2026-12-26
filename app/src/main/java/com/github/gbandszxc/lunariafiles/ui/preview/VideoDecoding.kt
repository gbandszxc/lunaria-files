package com.github.gbandszxc.lunariafiles.ui.preview

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.FileDataSource
import androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.ScrubbingModeParameters
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.FilteringMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.extractor.DefaultExtractorsFactory
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.data.VideoDecoderPreference
import com.github.gbandszxc.lunariafiles.domain.FileSourceDataSource
import com.github.gbandszxc.lunariafiles.domain.SharedMediaReader
import com.github.gbandszxc.lunariafiles.domain.SmbPlaybackLoadPolicy
import com.github.gbandszxc.lunariafiles.domain.SmbPlaybackRecovery
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.domain.supportsFileDescriptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import java.util.Locale

internal enum class VideoDecoder { Smart, Hardware, SystemSoftware, Mpv }

private val mpvPreferredContainers = setOf("rmvb", "rm")

internal fun VideoDecoderPreference.decoderOrder(media: StreamingMedia): List<VideoDecoder> {
    val software = if (media.supportsFileDescriptor()) {
        listOf(VideoDecoder.SystemSoftware, VideoDecoder.Mpv)
    } else {
        listOf(VideoDecoder.SystemSoftware)
    }
    val base = when (this) {
        VideoDecoderPreference.Smart -> listOf(VideoDecoder.Smart) + software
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

internal enum class PlaybackFailure { Container, NoVideoDecoder, Video, Audio, NoAudioDecoder, Engine, Source }

/** 只在本进程复用已成功显示首帧的确定性回退。文件大小、修改时间或来源变化后重新探测。 */
@OptIn(UnstableApi::class)
internal object SmartPlaybackHints {
    data class Hint(val route: DecoderRoute = DecoderRoute(), val video: Format? = null)
    private val proven = LruCache<FileItem, Hint>(32)

    fun initial(item: FileItem, decoders: List<VideoDecoder>): Hint {
        if (decoders.first() != VideoDecoder.Smart) return Hint()
        val hint = proven.get(item) ?: return Hint()
        return hint.takeIf { decoders.getOrNull(it.route.index) == VideoDecoder.Mpv } ?: Hint()
    }

    fun remember(item: FileItem, route: DecoderRoute, video: Format?) {
        if (item.modifiedAtMillis == null || item.size == null) return
        // 命中后跳过 Media3 探测，保留片源规格即可，无需缓存轨道初始化数据或附件。
        val source = video?.let {
            Format.Builder().setSampleMimeType(it.sampleMimeType)
                .setWidth(it.width).setHeight(it.height).setColorInfo(it.colorInfo).build()
        }
        proven.put(item, Hint(route, source))
    }

    fun forget(item: FileItem) {
        proven.remove(item)
    }
}

internal data class DecoderRoute(
    val index: Int = 0,
    val preferFfmpegAudio: Boolean = false,
    val mpvHardware: Boolean = false,
    val knownEightBit: Boolean = false,
) {
    /** 同一条路径最多重试一次音频，其他回退只向前走。网络和文件读取失败不换解码器。 */
    fun next(
        decoders: List<VideoDecoder>,
        failure: PlaybackFailure,
        allowMpvHardware: Boolean = true,
        canRetryAudio: Boolean = false,
        videoAlreadySoftware: Boolean = false,
        knownEightBit: Boolean = false,
    ): DecoderRoute? {
        if (failure == PlaybackFailure.Source) return null
        val current = decoders[index]
        val smart = VideoDecoder.Smart in decoders
        if (failure == PlaybackFailure.Audio && !preferFfmpegAudio && canRetryAudio) {
            return copy(preferFfmpegAudio = true)
        }
        val needsNewEngine = failure == PlaybackFailure.Container ||
            failure == PlaybackFailure.NoAudioDecoder || failure == PlaybackFailure.Audio
        val skipSystemSoftware = needsNewEngine || failure == PlaybackFailure.NoVideoDecoder || videoAlreadySoftware
        if (smart && current != VideoDecoder.Mpv && skipSystemSoftware) {
            val mpv = decoders.indexOf(VideoDecoder.Mpv)
            if (mpv <= index) return null
            val hardware = needsNewEngine && current == VideoDecoder.Smart && allowMpvHardware && !videoAlreadySoftware
            return DecoderRoute(mpv, mpvHardware = hardware, knownEightBit = hardware && knownEightBit)
        }
        val next = nextDecoderIndexAfterError(decoders, index, needsNewEngine)
        if (next !in decoders.indices) return null
        return DecoderRoute(next, preferFfmpegAudio = preferFfmpegAudio && decoders[next] != VideoDecoder.Mpv)
    }
}

@OptIn(UnstableApi::class)
internal fun Format.isHighBitDepthOrHdr(): Boolean {
    val color = colorInfo
    return sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION ||
        ColorInfo.isTransferHdr(color) || color?.hdrStaticInfo != null ||
        (color?.lumaBitdepth ?: 0) > 8 || (color?.chromaBitdepth ?: 0) > 8 ||
        codecs?.substringBefore(',')?.let { highBitDepthCodec.containsMatchIn(it) } == true
}

private val highBitDepthCodec = Regex(
    """^(?:hev1|hvc1)\.[ABC]?2\.|^avc[13]\.(?:6e|7a|f4)|^(?:vp09|av01)\.\d+\.\w+\.(?:10|12)""",
    RegexOption.IGNORE_CASE,
)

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
    recovery: SmbPlaybackRecovery? = null,
): Pair<DataSource.Factory, MediaItem> {
    val localSource = media.source as? LocalFileSource
    val localFile = localSource?.let {
        runCatching { it.resolveExistingFile(media.item.handle.path) }.getOrNull()
    }?.takeIf { it.isFile }
    if (localFile != null) {
        return FileDataSource.Factory() to MediaItem.fromUri(Uri.fromFile(localFile))
    }
    val factory = if (sharedReader != null) {
        FileSourceDataSource.Factory(media, sharedReader, recovery = recovery)
    } else {
        FileSourceDataSource.Factory(media, SharedMediaReader(media), ownsReader = true, recovery = recovery)
            .also { resources += it }
    }
    return factory to MediaItem.fromUri(media.uri)
}

/** 只扩展音频。全局开启扩展还会注册实验性 FFmpeg 视频渲染器，绕过视频解码策略。 */
@OptIn(UnstableApi::class)
private class VideoRenderersFactory(
    context: Context,
    private val preferFfmpegAudio: Boolean,
    private val stats: VideoPlaybackStats,
) : DefaultRenderersFactory(context) {
    override fun getCodecAdapterFactory(): MediaCodecAdapter.Factory {
        val platform = super.getCodecAdapterFactory()
        return MediaCodecAdapter.Factory { config ->
            platform.createAdapter(config).also { stats.recordCodec(config.codecInfo) }
        }
    }

    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioOutputPlaybackParameters: Boolean,
    ): AudioSink {
        // 保留 Media3 对直通、能力变化和缓冲的处理，只观察实际创建的 AudioTrack。
        val platform = AudioTrackAudioOutputProvider.Builder(context).build()
        val observed = object : AudioOutputProvider by platform {
            override fun getAudioOutput(outputConfig: AudioOutputProvider.OutputConfig) =
                platform.getAudioOutput(outputConfig).also { stats.recordAudioTrack(it.audioTrack, outputConfig) }
        }
        return DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParameters)
            .setAudioOutputProvider(observed)
            .build()
    }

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
        val ffmpeg = FfmpegAudioRenderer(eventHandler, eventListener, audioSink)
        out.add(if (preferFfmpegAudio) firstAudioIndex else out.size, ffmpeg)
    }
}

@OptIn(UnstableApi::class)
internal fun createVideoExoPlayer(
    context: Context,
    isLocal: Boolean,
    decoder: VideoDecoder,
    preferFfmpegAudio: Boolean = false,
    stats: VideoPlaybackStats = VideoPlaybackStats(),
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
    val renderers = VideoRenderersFactory(context, preferFfmpegAudio, stats)
        .setEnableDecoderFallback(true)
        .apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                experimentalSetEnableMediaCodecBufferDecodeOnlyFlag(true)
            }
        }
        .setEnableAudioOutputPlaybackParameters(true)
        .setMediaCodecSelector { mimeType, secure, tunneling ->
            val codecs = MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, secure, tunneling)
            when {
                !MimeTypes.isVideo(mimeType) -> codecs
                // 在一个播放器内完成能力比较和初始化回退，避免为系统软解重读 SMB 文件头。
                decoder == VideoDecoder.Smart -> codecs.sortedByDescending { it.hardwareAccelerated }
                else -> codecs.filter { it.hardwareAccelerated == (decoder == VideoDecoder.Hardware) }
            }
        }
    return ExoPlayer.Builder(context, renderers)
        .apply {
            if (decoder == VideoDecoder.Smart) {
                // 所有候选都超出设备能力时让轨道保持未选中，避免在同一个不支持的系统解码器上重试。
                setTrackSelector(DefaultTrackSelector(context).apply {
                    setParameters(buildUponParameters().setExceedRendererCapabilitiesIfNecessary(false))
                })
            }
        }
        .setLoadControl(loadControl)
        .experimentalSetDynamicSchedulingEnabled(true)
        .setAudioAttributes(VIDEO_AUDIO_ATTRIBUTES, true)
        .setHandleAudioBecomingNoisy(true)
        // 仅允许向前 0.5 秒吸附关键帧，禁止向后吸附以免单 GOP 短片快进时倒回起点。
        .setSeekParameters(SeekParameters(0L, 500_000L))
        .setScrubbingModeParameters(ScrubbingModeParameters.DEFAULT)
        .build()
        .apply {
            addAnalyticsListener(stats)
            setVideoFrameMetadataListener(stats)
        }
}

@OptIn(UnstableApi::class)
internal fun createVideoMediaSource(
    media: StreamingMedia,
    assSubtitles: AssSubtitles,
    externalAudio: StreamingMedia?,
    trackBitrates: VideoTrackBitrates,
    sharedReader: SharedMediaReader?,
    resources: MutableList<AutoCloseable> = mutableListOf(),
    recovery: SmbPlaybackRecovery? = null,
): MediaSource {
    val (videoFactory, videoItem) = dataSourceFactoryFor(media, sharedReader, resources, recovery)
    val video = DefaultMediaSourceFactory(videoFactory, trackBitrates.observe(assSubtitles.extractorsFactory(), source = 0))
        .apply { if (recovery != null) setLoadErrorHandlingPolicy(SmbPlaybackLoadPolicy) }
        .createMediaSource(videoItem)
    if (externalAudio == null) return video
    val (audioFactory, audioItem) = dataSourceFactoryFor(externalAudio, null, resources, recovery)
    val audio = DefaultMediaSourceFactory(
        audioFactory,
        trackBitrates.observe(DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true), source = 1),
    ).apply { if (recovery != null) setLoadErrorHandlingPolicy(SmbPlaybackLoadPolicy) }
        .createMediaSource(audioItem)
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
    recovery: SmbPlaybackRecovery? = null,
): ExoPlayer {
    val (factory, mediaItem) = dataSourceFactoryFor(media, sharedReader, resources, recovery)
    val loadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(2_000, 5_000, 100, 200)
        .setTargetBufferBytes(4 * 1024 * 1024)
        .setPrioritizeTimeOverSizeThresholds(false)
        .build()
    return ExoPlayer.Builder(context)
        .setLoadControl(loadControl)
        .setMediaSourceFactory(DefaultMediaSourceFactory(factory, subtitles.extractorsFactory()).apply {
            if (recovery != null) setLoadErrorHandlingPolicy(SmbPlaybackLoadPolicy)
        })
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
internal fun ExoPlayer.classifyFailure(error: PlaybackException): PlaybackFailure {
    if (error !is ExoPlaybackException) return PlaybackFailure.Source
    return when (error.type) {
        ExoPlaybackException.TYPE_RENDERER -> when (error.rendererIndex.takeIf { it in 0 until rendererCount }?.let(::getRendererType)) {
            C.TRACK_TYPE_VIDEO -> PlaybackFailure.Video
            C.TRACK_TYPE_AUDIO -> PlaybackFailure.Audio
            else -> PlaybackFailure.Source
        }
        ExoPlaybackException.TYPE_SOURCE -> when (error.errorCode) {
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> PlaybackFailure.Container
            else -> PlaybackFailure.Source
        }
        ExoPlaybackException.TYPE_UNEXPECTED -> PlaybackFailure.Engine
        else -> PlaybackFailure.Source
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
