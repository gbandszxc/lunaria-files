package com.github.gbandszxc.lunariafiles.ui.preview

import android.util.Log
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import com.github.gbandszxc.lunariafiles.BuildConfig
import java.util.concurrent.ConcurrentHashMap

/** 初始化回调可能早于 Format 事件，从实际参与选择的候选列表按名称匹配，避免在主线程重查系统。 */
@OptIn(UnstableApi::class)
internal object CodecCapabilities {
    private val hardware = ConcurrentHashMap<String, Boolean>()
    fun record(candidates: List<MediaCodecInfo>) {
        candidates.forEach { hardware[it.name] = it.hardwareAccelerated }
    }
    fun isHardware(name: String): Boolean? = hardware[name]
}

/** 解码策略只是请求。以初始化事件和实际音频输出为准，播放器复用时沿用尚未释放的解码器。 */
@OptIn(UnstableApi::class)
internal class VideoPlaybackStats(private val player: ExoPlayer) : AnalyticsListener {
    var videoHardware by mutableStateOf<Boolean?>(null)
        private set
    // 发生错误时释放回调可能先于 onPlayerError。
    var lastVideoHardware: Boolean? = null
        private set
    var usingFfmpeg by mutableStateOf(false)
        private set
    private var audioDecoder by mutableStateOf<String?>(null)
    private var compressedOutput by mutableStateOf<String?>(null)
    val audioLabel: String? get() = compressedOutput ?: audioDecoder

    override fun onVideoDecoderInitialized(eventTime: EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
        videoHardware = CodecCapabilities.isHardware(decoderName)
        lastVideoHardware = videoHardware
        playbackDebug("video=$decoderName hardware=$videoHardware initMs=$initializationDurationMs")
    }

    override fun onVideoDecoderReleased(eventTime: EventTime, decoderName: String) {
        videoHardware = null
    }

    override fun onAudioDecoderInitialized(eventTime: EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
        usingFfmpeg = decoderName.startsWith("ffmpeg", ignoreCase = true)
        audioDecoder = if (usingFfmpeg) "FFmpeg 软解"
        else when (CodecCapabilities.isHardware(decoderName)) {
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

    override fun onAudioTrackInitialized(eventTime: EventTime, audioTrackConfig: AudioSink.AudioTrackConfig) {
        compressedOutput = when {
            Util.isEncodingLinearPcm(audioTrackConfig.encoding) -> null
            audioTrackConfig.offload -> "系统音频卸载"
            else -> "音频直通"
        }
    }

    override fun onAudioTrackReleased(eventTime: EventTime, audioTrackConfig: AudioSink.AudioTrackConfig) {
        compressedOutput = null
    }

    override fun onDroppedVideoFrames(eventTime: EventTime, droppedFrames: Int, elapsedMs: Long) {
        playbackDebug("dropped=$droppedFrames elapsedMs=$elapsedMs bufferedMs=${player.totalBufferedDuration}")
    }
}

internal fun playbackDebug(message: String) {
    if (BuildConfig.DEBUG) Log.d("VideoPlayback", message)
}
