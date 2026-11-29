package com.github.gbandszxc.lunariafiles.ui.preview

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.github.gbandszxc.lunariafiles.data.VideoDecoderPreference
import com.github.gbandszxc.lunariafiles.domain.FileSourceDataSource
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.domain.supportsFileDescriptor

internal enum class VideoDecoder(val label: String) {
    Hardware("硬解"),
    SystemSoftware("软解"),
    Vlc("软解"),
}

internal fun VideoDecoderPreference.decoderOrder(media: StreamingMedia): List<VideoDecoder> {
    val software = if (media.supportsFileDescriptor()) {
        listOf(VideoDecoder.SystemSoftware, VideoDecoder.Vlc)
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
): ExoPlayer {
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
    return ExoPlayer.Builder(context, renderers)
        .setMediaSourceFactory(DefaultMediaSourceFactory(FileSourceDataSource.Factory(media), assSubtitles.extractorsFactory()))
        .build()
}

/** VLC owns video and audio; the same Matroska extractor still supplies ASS packets. */
@OptIn(UnstableApi::class)
internal fun createAssSubtitleReader(context: Context, media: StreamingMedia, subtitles: AssSubtitles): ExoPlayer =
    ExoPlayer.Builder(context)
        .setMediaSourceFactory(DefaultMediaSourceFactory(FileSourceDataSource.Factory(media), subtitles.extractorsFactory()))
        .build().apply {
            trackSelectionParameters = trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                .build()
            addListener(object : Player.Listener {
                override fun onTracksChanged(tracks: Tracks) {
                    if (tracks.selectedAssFormat() != null) return
                    val group = tracks.groups.firstOrNull {
                        it.type == C.TRACK_TYPE_TEXT && it.getTrackFormat(0).codecs == MimeTypes.TEXT_SSA
                    } ?: return
                    trackSelectionParameters = trackSelectionParameters.buildUpon()
                        .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0))
                        .build()
                }
            })
            setMediaItem(MediaItem.fromUri(media.uri))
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
