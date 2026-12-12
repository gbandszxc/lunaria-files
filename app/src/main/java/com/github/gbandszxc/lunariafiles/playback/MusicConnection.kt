package com.github.gbandszxc.lunariafiles.playback

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import com.github.gbandszxc.lunariafiles.data.persistence.AudioLibraryRepository
import com.github.gbandszxc.lunariafiles.data.persistence.AudioPlaylist
import com.github.gbandszxc.lunariafiles.ui.preview.AudioPlaybackState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** 绑定只用于同进程控制，解绑不停止正在前台播放的服务。播放器在第一次选曲时才创建。 */
internal class MusicConnection(
    context: Context,
    scope: CoroutineScope,
    library: AudioLibraryRepository,
    videoActive: Flow<Boolean>,
    onSelection: (AudioSelection?) -> Unit,
    onMessage: (String) -> Unit,
) : ServiceConnection {
    private val app = context.applicationContext
    private val connected = MutableStateFlow<MusicPlaybackService?>(null)
    private val _state = MutableStateFlow(AudioPlaybackState())
    val state = _state.asStateFlow()
    val service get() = connected.value
    private var bound = false

    init {
        scope.launch {
            connected.collectLatest { music ->
                if (music == null) {
                    _state.value = AudioPlaybackState()
                    onSelection(null)
                    return@collectLatest
                }
                coroutineScope {
                    launch { videoActive.collect(music::setVideoActive) }
                    launch { music.messages.collect { onMessage(it) } }
                    launch {
                        music.state.collect { playback ->
                            _state.update { old ->
                                playback.copy(favorite = old.media == playback.media && old.favorite)
                            }
                        }
                    }
                    music.selection.collectLatest { selection ->
                        onSelection(selection)
                        if (selection != null) {
                            library.memberships(selection.media.item).collect { ids ->
                                _state.update { current ->
                                    if (current.media == selection.media)
                                        current.copy(favorite = AudioPlaylist.favorites.id in ids)
                                    else current
                                }
                            }
                        }
                    }
                }
            }
        }
        bind()
    }

    private fun bind() {
        if (bound) return
        val intent = Intent(app, MusicPlaybackService::class.java).setAction(MusicPlaybackService.BIND_LOCAL)
        bound = app.bindService(intent, this, Context.BIND_AUTO_CREATE)
    }

    suspend fun awaitService(): MusicPlaybackService? {
        bind()
        return if (bound) withTimeoutOrNull(5_000) { connected.filterNotNull().first() } else null
    }

    override fun onServiceConnected(name: ComponentName, binder: IBinder) {
        connected.value = (binder as MusicPlaybackService.LocalBinder).service
    }

    override fun onServiceDisconnected(name: ComponentName) {
        connected.value = null
    }

    override fun onBindingDied(name: ComponentName) {
        close()
        bind()
    }

    fun close() {
        if (bound) app.unbindService(this)
        bound = false
        connected.value = null
    }
}
