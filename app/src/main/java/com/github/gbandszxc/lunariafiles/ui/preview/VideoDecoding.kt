package com.github.gbandszxc.lunariafiles.ui.preview

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.FilteringMediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.extractor.DefaultExtractorsFactory
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.data.VideoDecoderPreference
import com.github.gbandszxc.lunariafiles.domain.FileSourceDataSource
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.domain.supportsFileDescriptor

internal enum class VideoDecoder(val label: String) {
    Hardware("硬解"),
    SystemSoftware("软解"),
    Mpv("软解"),
}

internal fun VideoDecoderPreference.decoderOrder(media: StreamingMedia): List<VideoDecoder> {
    val software = if (media.supportsFileDescriptor()) {
        listOf(VideoDecoder.SystemSoftware, VideoDecoder.Mpv)
    } else {
        listOf(VideoDecoder.SystemSoftware)
    }
    return when (this) {
        VideoDecoderPreference.HardwareFirst -> listOf(VideoDecoder.Hardware) + software
        VideoDecoderPreference.SoftwareFirst -> software + VideoDecoder.Hardware
    }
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
): ExoPlayer {
    val isLocal = media.source is LocalFileSource
    val loadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(
            if (isLocal) 5_000 else 15_000,
            if (isLocal) 15_000 else 30_000,
            if (isLocal) 250 else 500,
            if (isLocal) 500 else 1_000,
        )
        .setBackBuffer(5_000, true)
        .setPrioritizeTimeOverSizeThresholds(true)
        .setTargetBufferBytes(if (isLocal) 32 * 1024 * 1024 else 48 * 1024 * 1024)
        .build()
    val renderers = DefaultRenderersFactory(context)
        .setEnableDecoderFallback(true)
        .setMediaCodecSelector { mimeType, secure, tunneling ->
            val codecs = MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, secure, tunneling)
            if (MimeTypes.isVideo(mimeType)) {
                codecs.filter { it.hardwareAccelerated == (decoder == VideoDecoder.Hardware) }
            } else {
                codecs
            }
        }
    val videoFactory = FileSourceDataSource.Factory(media).also { resources += it }
    val video = DefaultMediaSourceFactory(videoFactory, trackBitrates.observe(assSubtitles.extractorsFactory(), source = 0))
        .createMediaSource(MediaItem.fromUri(media.uri))
    val source = if (externalAudio == null) video else {
        val audioFactory = FileSourceDataSource.Factory(externalAudio).also { resources += it }
        val audio = DefaultMediaSourceFactory(
            audioFactory,
            trackBitrates.observe(DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true), source = 1),
        ).createMediaSource(MediaItem.fromUri(externalAudio.uri))
        MergingMediaSource(true, video, FilteringMediaSource(audio, C.TRACK_TYPE_AUDIO))
    }
    return ExoPlayer.Builder(context, renderers)
        .setLoadControl(loadControl)
        .build()
        .apply { setMediaSource(source) }
}

/** libmpv plays video and audio while the Matroska extractor supplies subtitle tracks. */
@OptIn(UnstableApi::class)
internal fun createVideoSubtitleReader(
    context: Context,
    media: StreamingMedia,
    subtitles: AssSubtitles,
    resources: MutableList<AutoCloseable> = mutableListOf(),
): ExoPlayer {
    val factory = FileSourceDataSource.Factory(media).also { resources += it }
    return ExoPlayer.Builder(context)
        .setMediaSourceFactory(DefaultMediaSourceFactory(factory, subtitles.extractorsFactory()))
        .build().apply {
            trackSelectionParameters = trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                .build()
            setMediaItem(MediaItem.fromUri(media.uri))
        }
}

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
