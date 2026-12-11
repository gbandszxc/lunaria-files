package com.github.gbandszxc.lunariafiles.ui.preview

import android.media.AudioTrack
import android.media.MediaFormat
import android.util.Log
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import com.github.gbandszxc.lunariafiles.BuildConfig
import java.lang.ref.WeakReference

/** 解码策略只是请求。以初始化事件和实际音频输出为准，播放器复用时沿用尚未释放的解码器。 */
@OptIn(UnstableApi::class)
internal class VideoPlaybackStats : AnalyticsListener, VideoFrameMetadataListener {
    // 渲染线程只发布成功创建的实例信息。不同播放器、不同 MIME 即使使用同名解码器也不会互相污染。
    @Volatile private var videoCodec: MediaCodecInfo? = null
    @Volatile private var audioCodec: MediaCodecInfo? = null
    private class Output(val track: WeakReference<AudioTrack>, val config: AudioOutputProvider.OutputConfig)
    @Volatile private var output: Output? = null
    private var activeVideo by mutableStateOf<MediaCodecInfo?>(null)
    val videoHardware: Boolean? get() = activeVideo?.hardwareAccelerated
    val videoMime: String? get() = activeVideo?.mimeType
    // 发生错误时释放回调可能先于 onPlayerError。
    var lastVideoHardware: Boolean? = null
        private set
    var usingFfmpeg by mutableStateOf(false)
        private set
    var audioDecoder by mutableStateOf<String?>(null)
        private set

    fun recordCodec(info: MediaCodecInfo) {
        if (MimeTypes.isVideo(info.mimeType)) videoCodec = info else audioCodec = info
    }

    fun recordAudioTrack(track: AudioTrack, config: AudioOutputProvider.OutputConfig) {
        // 旧 AudioTrack 异步释放可能晚于新轨道的创建，配置与实例一起保存。
        output = Output(WeakReference(track), config)
    }

    fun audioOutput(): AudioRoute? {
        val current = output ?: return null
        val track = current.track.get()?.takeIf { it.state == AudioTrack.STATE_INITIALIZED } ?: return null
        // 暂停、切换设备、释放期间 getRoutedDevice 可能为空，不能拿已连接设备列表代替。
        val route = runCatching { track.routedDevice?.type }.getOrNull()
        return AudioRoute(route, current.config.encoding, current.config.isOffload)
    }

    private var lastFrameFormat: MediaFormat? = null
    @Volatile var decoderSignal: String? = null
        private set

    override fun onVideoFrameAboutToBeRendered(
        presentationTimeUs: Long,
        releaseTimeNs: Long,
        format: Format,
        mediaFormat: MediaFormat?,
    ) {
        // 每帧回调只比较引用，输出格式改变时才读取解码器元数据。
        if (mediaFormat === lastFrameFormat) return
        lastFrameFormat = mediaFormat
        decoderSignal = mediaFormat?.videoSignal()
    }

    override fun onVideoDecoderInitialized(eventTime: EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
        activeVideo = videoCodec?.takeIf { it.name == decoderName }
        lastVideoHardware = videoHardware
        playbackDebug("video=$decoderName hardware=$videoHardware initMs=$initializationDurationMs")
    }

    override fun onVideoDecoderReleased(eventTime: EventTime, decoderName: String) {
        activeVideo = null
    }

    override fun onAudioDecoderInitialized(eventTime: EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
        usingFfmpeg = decoderName.startsWith("ffmpeg", ignoreCase = true)
        audioDecoder = if (usingFfmpeg) "FFmpeg 软解"
        else when (audioCodec?.takeIf { it.name == decoderName }?.hardwareAccelerated) {
            true -> "系统硬解"
            false -> "系统软解"
            null -> "系统解码"
        }
        playbackDebug("audio=$decoderName initMs=$initializationDurationMs")
    }

    override fun onAudioDecoderReleased(eventTime: EventTime, decoderName: String) {
        usingFfmpeg = false
        audioDecoder = null
    }

    override fun onDroppedVideoFrames(eventTime: EventTime, droppedFrames: Int, elapsedMs: Long) {
        playbackDebug("dropped=$droppedFrames elapsedMs=$elapsedMs bufferedMs=${eventTime.totalBufferedDurationMs}")
    }
}

internal fun playbackDebug(message: String) {
    if (BuildConfig.DEBUG) Log.d("VideoPlayback", message)
}
