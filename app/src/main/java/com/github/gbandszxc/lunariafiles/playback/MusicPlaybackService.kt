package com.github.gbandszxc.lunariafiles.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.github.gbandszxc.lunariafiles.MainActivity
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileSource
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.data.SmbConnectionInfo
import com.github.gbandszxc.lunariafiles.data.SmbFileSource
import com.github.gbandszxc.lunariafiles.data.persistence.AudioLibraryRepository
import com.github.gbandszxc.lunariafiles.data.persistence.AudioPreferencesRepository
import com.github.gbandszxc.lunariafiles.data.persistence.AudioResume
import com.github.gbandszxc.lunariafiles.data.persistence.AudioSleepAction
import com.github.gbandszxc.lunariafiles.data.persistence.AudioTrack
import com.github.gbandszxc.lunariafiles.data.persistence.SmbConnectionRepository
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.ui.preview.AudioPlayMode
import com.github.gbandszxc.lunariafiles.ui.preview.AudioPlaybackController
import com.github.gbandszxc.lunariafiles.ui.preview.AudioPlaybackState
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

internal data class AudioSelection(val media: StreamingMedia, val queue: List<FileItem>)

internal fun AudioPlaybackState.track(): AudioTrack? {
    val current = media ?: return null
    val item = current.item
    return AudioTrack(
        current.source.key, current.source.title, item.handle.path, item.name, item.size,
        item.modifiedAtMillis, title.ifBlank { item.name }, artist, album,
    )
}

/** 本机 UI 通过私有绑定发出操作。媒体会话和读文件的连接只属于服务，不依赖当前目录或页面。 */
@OptIn(UnstableApi::class)
class MusicPlaybackService : MediaSessionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val library by lazy { AudioLibraryRepository(this) }
    private val writeLock = Mutex()
    private val _selection = MutableStateFlow<AudioSelection?>(null)
    private val _state = MutableStateFlow(AudioPlaybackState())
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 2)
    internal val selection = _selection.asStateFlow()
    internal val state = _state.asStateFlow()
    internal val messages = _messages.asSharedFlow()
    private var player: AudioPlaybackController? = null
    private var transport: QueuePlayer? = null
    private var session: MediaSession? = null
    private var playerJob: Job? = null
    private var sourceJob: Job? = null
    private var source: FileSource? = null
    private var connection: SmbConnectionInfo? = null
    private var queueId = ""
    private var order = AudioQueueOrder(0, queueId)
    private var lastSaveTime = 0L
    private var switchingTrack = false

    internal inner class LocalBinder : Binder() {
        val service get() = this@MusicPlaybackService
    }

    override fun onBind(intent: Intent?): IBinder? {
        val binder = super.onBind(intent)
        return if (intent?.action == BIND_LOCAL) LocalBinder() else binder
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    private fun ensurePlayer(): AudioPlaybackController {
        player?.let { return it }
        val controller = AudioPlaybackController(this, scope, onEnded = { advance(QueueStep.Ended) }, onSleepTimerExpired = ::expireTimer)
        player = controller
        val transport = QueuePlayer(controller.player, ::advance) {
            // 先让 Media3 处理完本次 stop，再移除会话。
            scope.launch {
                yield()
                if (player === controller) stopPlayback()
            }
        }
        this.transport = transport
        attachSession(transport)
        playerJob = scope.launch {
            controller.state.collect { current ->
                val prior = _state.value
                _state.value = current
                if (!switchingTrack && current.media != null && (
                        prior.playing != current.playing || prior.playMode != current.playMode ||
                            prior.title != current.title || prior.artist != current.artist || prior.album != current.album ||
                            current.playing && SystemClock.elapsedRealtime() - lastSaveTime >= 5_000
                        )
                ) savePosition()
            }
        }
        return controller
    }

    private fun attachSession(transport: QueuePlayer) {
        val openPlayer = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).apply {
                action = SHOW_PLAYER
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, transport)
            .setSessionActivity(openPlayer)
            .setCallback(object : MediaSession.Callback {
                override fun onConnect(
                    session: MediaSession, controller: MediaSession.ControllerInfo,
                ): MediaSession.ConnectionResult {
                    if (controller.packageName != packageName && !controller.isTrusted) {
                        return MediaSession.ConnectionResult.reject()
                    }
                    return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                        .setAvailablePlayerCommands(
                            MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                                .remove(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                                .remove(Player.COMMAND_SET_MEDIA_ITEM)
                                .remove(Player.COMMAND_SET_REPEAT_MODE)
                                .remove(Player.COMMAND_SET_SHUFFLE_MODE)
                                .build(),
                        ).build()
                }
            })
            .build().also(::addSession)
    }

    private fun detachSession() {
        val previous = session ?: return
        session = null
        removeSession(previous)
        previous.release()
    }

    internal fun play(
        queue: List<FileItem>,
        selected: FileItem,
        smb: SmbConnectionInfo?,
        mode: AudioPlayMode? = null,
        positionMs: Long = 0L,
        tags: AudioTrack? = null,
        restoredQueueId: String? = null,
    ) {
        val key = if (smb == null) "local" else "smb:${smb.id}"
        require(queue.any { it.handle == selected.handle } && queue.all { it.handle.sourceKey == key })
        if (source == null || connection != smb) {
            releaseSource()
            connection = smb
            source = if (smb == null) LocalFileSource() else SmbFileSource(smb)
            if (smb != null) sourceJob = scope.launch {
                SmbConnectionRepository(this@MusicPlaybackService).all.collect { entries ->
                    if (entries.none { it == smb }) {
                        _messages.tryEmit("网络连接已更改，已停止播放")
                        stopPlayback()
                    }
                }
            }
        }
        queueId = restoredQueueId ?: UUID.randomUUID().toString()
        order = AudioQueueOrder(queue.size, queueId)
        startTrack(selected, queue, positionMs, tags, mode)
    }

    private fun startTrack(
        item: FileItem, queue: List<FileItem>, positionMs: Long = 0L,
        tags: AudioTrack? = null, mode: AudioPlayMode? = null,
    ) {
        val media = StreamingMedia(source ?: return, item)
        val controller = ensurePlayer()
        switchingTrack = true
        try {
            if (mode != null) controller.setPlayMode(mode)
            controller.load(media, positionMs.coerceAtLeast(0), tags)
            _state.value = controller.state.value
            _selection.value = AudioSelection(media, queue)
        } finally {
            switchingTrack = false
        }
        savePosition(openedAt = System.currentTimeMillis())
    }

    internal fun select(item: FileItem) {
        val current = _selection.value ?: return
        current.queue.firstOrNull { it.handle == item.handle }?.let { startTrack(it, current.queue) }
    }

    internal fun advance(step: QueueStep) {
        if (session == null) return
        val current = _selection.value ?: return
        val index = current.queue.indexOfFirst { it.handle == current.media.item.handle }
        val next = order.destination(index, _state.value.playMode, step)
        if (next != null) startTrack(current.queue[next], current.queue)
    }

    internal fun toggle() = player?.togglePlayPause()
    internal fun seek(positionMs: Long) {
        player?.seekTo(positionMs)
        savePosition()
    }
    internal fun cycleMode() = player?.cyclePlayMode()
    internal fun startTimer(minutes: Int) = player?.startSleepTimer(minutes)
    internal fun cancelTimer() = player?.cancelSleepTimer()

    internal fun setVideoActive(active: Boolean) {
        val transport = transport ?: return
        if (active) {
            // 仅暂停仍会响应系统播放和切歌指令。让出媒体会话，保留原有队列、进度和解码器。
            player?.player?.pause()
            cancelTimer()
            detachSession()
        } else if (session == null) {
            // 退出视频只恢复媒体键，由用户决定何时继续听歌。
            attachSession(transport)
        }
    }

    private fun savePosition(openedAt: Long? = null) {
        val current = _selection.value ?: return
        val controller = player ?: return
        val state = controller.state.value
        val track = state.track() ?: return
        if (!track.matches(current.media.item)) return
        val position = if (controller.player.playbackState == Player.STATE_ENDED) 0L
        else controller.player.currentPosition.coerceAtLeast(0L)
        val snapshot = AudioResume(track, queueId, position, state.playMode.name)
        lastSaveTime = SystemClock.elapsedRealtime()
        scope.launch {
            // 退出时的最后一次写入也必须排在更早的保存之后。
            withContext(NonCancellable) {
                try {
                    writeLock.withLock { library.save(snapshot, current.queue, openedAt) }
                } catch (error: Exception) {
                    Log.w("AudioSession", "无法保存音频播放记录：${error.javaClass.simpleName}")
                }
            }
        }
    }

    private fun expireTimer() {
        val expired = player
        scope.launch {
            val action = try {
                AudioPreferencesRepository(this@MusicPlaybackService).settings.first().sleepAction
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                AudioSleepAction.Stop
            }
            if (player !== expired) return@launch
            _messages.tryEmit("定时结束，已停止播放")
            stopPlayback()
            if (action != AudioSleepAction.Stop) finishListening(action)
        }
    }

    internal fun stopPlayback() {
        closePlayer()
        stopSelf()
    }

    private fun releaseSource() {
        sourceJob?.cancel()
        sourceJob = null
        val previous = source as? SmbFileSource
        if (previous != null) scope.launch(Dispatchers.IO + NonCancellable) { previous.close() }
        connection = null
        source = null
    }

    private fun closePlayer() {
        savePosition()
        playerJob?.cancel()
        playerJob = null
        detachSession()
        transport = null
        player?.release()
        player = null
        releaseSource()
        _state.value = AudioPlaybackState()
        _selection.value = null
        order = AudioQueueOrder(0, "")
    }

    override fun onDestroy() {
        closePlayer()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        internal const val BIND_LOCAL = "com.github.gbandszxc.lunariafiles.BIND_MUSIC"
        internal const val SHOW_PLAYER = "com.github.gbandszxc.lunariafiles.SHOW_MUSIC"
    }
}

/** ExoPlayer 一次只打开一首，避免大目录为所有 SMB 歌曲创建读取器。系统媒体键使用同一队列。 */
@OptIn(UnstableApi::class)
private class QueuePlayer(
    player: Player,
    private val advance: (QueueStep) -> Unit,
    private val stopSession: () -> Unit,
) : ForwardingSimpleBasePlayer(player) {
    override fun getState(): State {
        val current = super.getState()
        val commands = current.availableCommands.buildUpon().addAll(
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        ).build()
        return current.buildUpon().setAvailableCommands(commands).build()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        when (seekCommand) {
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> advance(QueueStep.Next)
            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> advance(QueueStep.Previous)
            else -> return super.handleSeek(mediaItemIndex, positionMs, seekCommand)
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleStop(): ListenableFuture<*> {
        stopSession()
        return super.handleStop()
    }
}
