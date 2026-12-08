package com.github.gbandszxc.lunariafiles.ui.preview

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.domain.openFileDescriptor
import com.google.common.util.concurrent.Futures
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.util.VLCVideoLayout

@UnstableApi
internal class VlcVideoPlayer(
    private val context: Context,
    private val stream: StreamingMedia,
    private var useExternalSubtitles: Boolean,
    private val externalAudio: StreamingMedia? = null,
) : SimpleBasePlayer(Looper.getMainLooper()) {
    private val mediaItem = MediaItem.fromUri(stream.uri)
    private var library: LibVLC? = null
    private var player: MediaPlayer? = null
    private var descriptor: ParcelFileDescriptor? = null
    private var audioDescriptor: ParcelFileDescriptor? = null
    private var originalAudioIds: Set<Int>? = null
    private var preferredAudioId: Int? = null
    private var layout: VLCVideoLayout? = null
    private var scaleMode = VideoScaleMode.Fit

    private var state = Player.STATE_IDLE
    private var shouldPlay = false
    private var parameters = PlaybackParameters.DEFAULT
    private var failure: PlaybackException? = null
    private var renderedFrame = false
    private var notifyFirstFrame = false
    private var pendingSeek: Long? = null
    private var lastSpuTrack = -1
    private var preferredSpuTrack: Int? = null
    private var durationMs = C.TIME_UNSET
    private val handler = Handler(Looper.getMainLooper())
    private var firstFrameChecks = 0
    private val checkFirstFrame = object : Runnable {
        override fun run() {
            val nativePlayer = player ?: return
            val media = nativePlayer.media ?: return
            val displayed = try {
                (media.stats?.displayedPictures ?: 0) > 0
            } finally {
                media.release()
            }
            if (displayed) {
                renderedFrame = true
                if (!shouldPlay && (externalAudio == null || externalAudioSelected)) nativePlayer.pause()
                notifyFirstFrame = true
                invalidateState()
                notifyFirstFrame = false
            } else {
                val intervalMs = if (firstFrameChecks++ < 15) 16L else 50L
                handler.postDelayed(this, intervalMs)
            }
        }
    }

    var onMediaTracksChanged: (() -> Unit)? = null
    val selectedSubtitleId: String? get() = player?.spuTrack?.takeIf { it != -1 }?.let { "vlc:$it" }
    val subtitleTracks: List<EmbeddedVideoTrack>
        get() = player?.spuTracks.orEmpty().filter { it.id != -1 }.mapIndexed { index, track ->
            val title = track.name.orEmpty()
            EmbeddedVideoTrack("vlc:${track.id}", title.ifBlank { "字幕轨 ${index + 1}" }, embeddedTrackLanguage(title, null))
        }

    val selectedAudioId: String? get() = player?.audioTrack?.takeIf { it >= 0 }?.let { "vlc:$it" }

    val externalAudioSelected: Boolean get() {
        val originals = originalAudioIds ?: return false
        val id = player?.audioTrack ?: return false
        return id >= 0 && id !in originals
    }

    val embeddedAudioTracks: List<EmbeddedVideoTrack>
        get() = player?.audioTracks.orEmpty().filter { it.id >= 0 && originalAudioIds?.contains(it.id) != false }
            .mapIndexed { index, track ->
                val name = track.name.orEmpty()
                val title = if (name.endsWith(']')) name.substringBeforeLast(" - [") else name
                EmbeddedVideoTrack("vlc:${track.id}", title.ifBlank { "音轨 ${index + 1}" }, embeddedTrackLanguage(name, null))
            }

    fun selectAudioTrack(id: String?) {
        preferredAudioId = id?.removePrefix("vlc:")?.toIntOrNull()
        player?.let(::applyAudioSelection)
    }

    private fun applyAudioSelection(nativePlayer: MediaPlayer) {
        val id = preferredAudioId ?: return
        if (externalAudio == null && nativePlayer.audioTrack != id && nativePlayer.audioTracks.orEmpty().any { it.id == id }) {
            nativePlayer.setAudioTrack(id)
        }
    }

    private fun attachExternalAudio(nativePlayer: MediaPlayer) {
        if (externalAudio == null || audioDescriptor != null) return
        try {
            val file = externalAudio.openFileDescriptor(context)
            audioDescriptor = file
            originalAudioIds = nativePlayer.audioTracks.orEmpty().mapTo(mutableSetOf()) { it.id }
            check(nativePlayer.addSlave(IMedia.Slave.Type.Audio, Uri.parse("fd://${file.fd}"), true))
        } catch (error: Exception) {
            fail(error)
        }
    }

    fun selectSubtitleTrack(id: String?, enabled: Boolean) {
        val preferred = id?.removePrefix("vlc:")?.toIntOrNull()
        if (useExternalSubtitles == !enabled && preferredSpuTrack == preferred) return
        useExternalSubtitles = !enabled
        preferredSpuTrack = preferred
        player?.let(::applySubtitleSelection)
    }

    private fun applySubtitleSelection(nativePlayer: MediaPlayer) {
        if (useExternalSubtitles) {
            hideEmbeddedSubtitles(nativePlayer)
        } else {
            val track = preferredSpuTrack ?: lastSpuTrack
            if (track != -1 && nativePlayer.spuTrack != track) nativePlayer.setSpuTrack(track)
        }
    }

    private fun hideEmbeddedSubtitles(nativePlayer: MediaPlayer) {
        val track = nativePlayer.spuTrack
        if (track != -1) {
            lastSpuTrack = track
            nativePlayer.setSpuTrack(-1)
        }
    }

    val videoFormat: Format?
        get() = player?.currentVideoTrack?.let { track ->
            Format.Builder()
                .setSampleMimeType(track.codec?.trim()?.let { "video/$it" })
                .setAverageBitrate(track.bitrate)
                .setFrameRate(if (track.frameRateDen > 0) track.frameRateNum.toFloat() / track.frameRateDen else Format.NO_VALUE.toFloat())
                .build()
        }

    val audioFormat: Format?
        get() {
            val nativePlayer = player ?: return null
            val selected = nativePlayer.audioTrack
            val media = nativePlayer.media ?: return null
            try {
                for (index in 0 until media.trackCount) {
                    val track = media.getTrack(index) as? IMedia.AudioTrack ?: continue
                    if (track.id != selected) continue
                    return Format.Builder()
                        .setSampleMimeType(track.codec?.trim()?.let { "audio/$it" })
                        .setAverageBitrate(track.bitrate)
                        .setChannelCount(track.channels)
                        .setSampleRate(track.rate)
                        .build()
                }
                return null
            } finally {
                media.release()
            }
        }

    fun attach(view: VLCVideoLayout, mode: VideoScaleMode) {
        if (layout !== view) {
            layout = view
            attachLayout()
        }
        if (mode != scaleMode) {
            scaleMode = mode
            updateScale()
        }
    }

    override fun getState(): State {
        val nativePlayer = player
        val track = nativePlayer?.currentVideoTrack
        val position = PositionSupplier {
            if (state == Player.STATE_ENDED && durationMs > 0) durationMs
            else (player?.time ?: 0L).coerceAtLeast(0L)
        }
        return State.Builder()
            .setAvailableCommands(COMMANDS)
            .setPlaylist(listOf(MediaItemData.Builder(stream.uri)
                .setMediaItem(mediaItem)
                .setDurationUs(if (durationMs > 0) durationMs * 1000 else C.TIME_UNSET)
                .setIsSeekable(nativePlayer?.isSeekable == true)
                .build()))
            .setContentPositionMs(position)
            .setContentBufferedPositionMs(position)
            .setPlayWhenReady(shouldPlay, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(state)
            .setVideoSize(if (track != null) VideoSize(track.width, track.height) else VideoSize.UNKNOWN)
            .setPlaybackParameters(parameters)
            .setPlayerError(failure)
            .setNewlyRenderedFirstFrame(notifyFirstFrame)
            .build()
    }

    override fun handlePrepare() = Futures.immediateVoidFuture().also {
        try {
            descriptor = stream.openFileDescriptor(context)
            firstFrameChecks = 0
            val vlc = LibVLC(context.applicationContext, arrayListOf("--no-video-title-show"))
            library = vlc
            val nativePlayer = MediaPlayer(vlc)
            player = nativePlayer
            val media = Media(vlc, checkNotNull(descriptor).fileDescriptor)
            try {
                media.setHWDecoderEnabled(false, false)
                if (externalAudio != null) {
                    pendingSeek?.takeIf { it > 0 }?.let { startMs ->
                        // Start the master clock at the saved position before attaching the audio input.
                        media.addOption(":start-time=${startMs / 1000.0}")
                        pendingSeek = null
                    }
                }
                nativePlayer.media = media
            } finally {
                media.release()
            }
            state = Player.STATE_BUFFERING
            nativePlayer.setEventListener(::onVlcEvent)
            attachLayout()
        } catch (error: Exception) {
            fail(error)
        } catch (error: LinkageError) {
            fail(error)
        }
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean) = Futures.immediateVoidFuture().also {
        shouldPlay = playWhenReady
        val nativePlayer = player ?: return@also
        if (playWhenReady) {
            if (state == Player.STATE_ENDED) {
                nativePlayer.stop()
                try {
                    audioDescriptor?.close()
                    audioDescriptor = null
                    originalAudioIds = null
                    if (externalAudio != null) {
                        nativePlayer.media?.let { media ->
                            try {
                                media.addOption(":start-time=0")
                            } finally {
                                media.release()
                            }
                        }
                    }
                    // VLC reopens the input, but duplicated descriptors share the file offset.
                    Os.lseek(checkNotNull(descriptor).fileDescriptor, 0, OsConstants.SEEK_SET)
                } catch (error: Exception) {
                    fail(error)
                    return@also
                }
                state = Player.STATE_BUFFERING
            }
            updateAudioVolume(nativePlayer)
            nativePlayer.play()
        } else if (renderedFrame) {
            nativePlayer.pause()
        } else {
            nativePlayer.volume = 0
        }
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int) = Futures.immediateVoidFuture().also {
        pendingSeek = if (positionMs == C.TIME_UNSET) 0L else positionMs
        if (state != Player.STATE_ENDED) applyPendingSeek()
    }

    override fun handleSetPlaybackParameters(playbackParameters: PlaybackParameters) = Futures.immediateVoidFuture().also {
        parameters = playbackParameters
        player?.setRate(parameters.speed)
    }

    override fun handleStop() = Futures.immediateVoidFuture().also {
        handler.removeCallbacks(checkFirstFrame)
        player?.stop()
        state = Player.STATE_IDLE
    }

    override fun handleRelease() = Futures.immediateVoidFuture().also {
        handler.removeCallbacks(checkFirstFrame)
        try {
            player?.let { nativePlayer ->
                nativePlayer.setEventListener(null)
                nativePlayer.detachViews()
                nativePlayer.release()
            }
        } finally {
            player = null
            try {
                library?.release()
            } finally {
                try {
                    audioDescriptor?.close()
                } finally {
                    descriptor?.close()
                }
            }
        }
    }

    private fun attachLayout() {
        val view = layout ?: return
        val nativePlayer = player ?: return
        nativePlayer.setUseOrientationFromBounds(true)
        // shortcut: Android 6 TextureView can include VLC's native subtitles, use separate surfaces on PixelCopy-capable devices.
        nativePlayer.attachViews(view, null, true, Build.VERSION.SDK_INT < 24)
        updateScale()
        // LibVLC needs to run the decoder to display a frame in a paused preview.
        updateAudioVolume(nativePlayer)
        nativePlayer.play()
        if (!renderedFrame) handler.post(checkFirstFrame)
    }

    private fun updateScale() {
        player?.setVideoScale(when (scaleMode) {
            VideoScaleMode.Fit -> MediaPlayer.ScaleType.SURFACE_BEST_FIT
            VideoScaleMode.Fill -> MediaPlayer.ScaleType.SURFACE_FIT_SCREEN
            VideoScaleMode.Stretch -> MediaPlayer.ScaleType.SURFACE_FILL
            VideoScaleMode.Original -> MediaPlayer.ScaleType.SURFACE_ORIGINAL
            VideoScaleMode.Ratio16x9 -> MediaPlayer.ScaleType.SURFACE_16_9
            VideoScaleMode.Ratio4x3 -> MediaPlayer.ScaleType.SURFACE_4_3
        })
    }

    private fun onVlcEvent(event: MediaPlayer.Event) {
        val nativePlayer = player ?: return
        when (event.type) {
            MediaPlayer.Event.Playing, MediaPlayer.Event.Paused -> {
                state = Player.STATE_READY
                applySubtitleSelection(nativePlayer)
                applyAudioSelection(nativePlayer)
                if (event.type == MediaPlayer.Event.Playing) attachExternalAudio(nativePlayer)
                if (event.type == MediaPlayer.Event.Paused && shouldPlay) nativePlayer.play()
                if (parameters.speed != 1f) nativePlayer.setRate(parameters.speed)
                applyPendingSeek()
                updateAudioVolume(nativePlayer)
                onMediaTracksChanged?.invoke()
            }
            MediaPlayer.Event.SeekableChanged -> applyPendingSeek()
            MediaPlayer.Event.ESAdded, MediaPlayer.Event.ESDeleted, MediaPlayer.Event.ESSelected -> {
                if (event.type != MediaPlayer.Event.ESSelected) {
                    applySubtitleSelection(nativePlayer)
                    applyAudioSelection(nativePlayer)
                }
                applyPendingSeek()
                updateAudioVolume(nativePlayer)
                if (!shouldPlay && renderedFrame && externalAudio != null && externalAudioSelected) nativePlayer.pause()
                onMediaTracksChanged?.invoke()
            }
            MediaPlayer.Event.LengthChanged -> durationMs = event.lengthChanged
            MediaPlayer.Event.Vout -> Unit
            MediaPlayer.Event.EndReached -> state = Player.STATE_ENDED
            MediaPlayer.Event.EncounteredError -> fail()
            else -> return
        }
        invalidateState()
    }

    private fun updateAudioVolume(nativePlayer: MediaPlayer) {
        val volume = if (shouldPlay && (externalAudio == null || externalAudioSelected)) 100 else 0
        if (nativePlayer.volume != volume) nativePlayer.volume = volume
    }

    private fun applyPendingSeek() {
        val position = pendingSeek ?: return
        val nativePlayer = player ?: return
        if (nativePlayer.isSeekable && (externalAudio == null || externalAudioSelected)) {
            pendingSeek = null
            nativePlayer.setTime(position)
        }
    }

    private fun fail(cause: Throwable? = null) {
        handler.removeCallbacks(checkFirstFrame)
        state = Player.STATE_IDLE
        failure = PlaybackException("LibVLC playback failed", cause, PlaybackException.ERROR_CODE_DECODING_FAILED)
    }

    private companion object {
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
    }
}
