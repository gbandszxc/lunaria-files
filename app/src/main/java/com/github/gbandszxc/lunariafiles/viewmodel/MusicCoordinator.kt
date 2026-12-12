package com.github.gbandszxc.lunariafiles.viewmodel

import android.content.Context
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.FileSource
import com.github.gbandszxc.lunariafiles.data.persistence.AudioLibraryRepository
import com.github.gbandszxc.lunariafiles.data.persistence.AudioResume
import com.github.gbandszxc.lunariafiles.data.persistence.AudioTrack
import com.github.gbandszxc.lunariafiles.playback.AudioSelection
import com.github.gbandszxc.lunariafiles.playback.MusicConnection
import com.github.gbandszxc.lunariafiles.playback.MusicPlaybackService
import com.github.gbandszxc.lunariafiles.playback.QueueStep
import com.github.gbandszxc.lunariafiles.playback.track
import com.github.gbandszxc.lunariafiles.ui.preview.AudioPlayMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** 浏览、历史和歌单共用同一个选曲入口。文件源的连接信息不参与持久化队列。 */
internal class MusicCoordinator(
    app: Context,
    private val scope: CoroutineScope,
    private val ui: StateFlow<MainUiState>,
    private val source: suspend (String) -> FileSource?,
    private val show: (AudioSelection, String?) -> Unit,
    private val leave: () -> Unit,
    private val hint: (String) -> Unit,
) {
    val library = AudioLibraryRepository(app)
    private val binding = MusicConnection(
        app, scope, library,
        videoActive = ui.map { it.screen is Screen.VideoPreview }.distinctUntilChanged(),
        onSelection = { selected ->
            // 后台切歌不打断文件浏览、看图和阅读。
            if (ui.value.screen is Screen.AudioPreview) {
                if (selected != null) show(selected, null) else leave()
            }
        },
        onMessage = hint,
    )
    val state = binding.state
    private val service get() = binding.service

    fun previous() { service?.advance(QueueStep.Previous) }
    fun next() { service?.advance(QueueStep.Next) }
    fun select(item: FileItem) { service?.select(item) }
    fun toggle() { service?.toggle() }
    fun seek(positionMs: Long) { service?.seek(positionMs) }
    fun cycleMode() { service?.cycleMode() }
    fun startTimer(minutes: Int) { service?.startTimer(minutes) }
    fun cancelTimer() { service?.cancelTimer() }
    fun stop() { service?.stopPlayback() }
    fun close() = binding.close()

    fun toggleFavorite() {
        val track = state.value.track() ?: return
        scope.launch {
            try {
                hint(if (library.toggleFavorite(track)) "已加入收藏夹" else "已从收藏夹移除")
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                hint("无法更新收藏夹，请检查文件源")
            }
        }
    }

    suspend fun open(item: FileItem, directory: List<FileItem>, anchor: String? = null) = request { music ->
        val fileSource = source(item.handle.sourceKey) ?: return@request hint("文件源不存在或已删除")
        val siblings = mediaDirectoryItems(fileSource, item, directory, listOf(item))
        val queue = previewItems(siblings, ui.value.browserSort, item)
        play(music, queue, item, anchor = anchor)
    }

    suspend fun playDirectory(shuffle: Boolean) = request { music ->
        val current = ui.value
        if (current.screen !is Screen.Browser) return@request
        val queue = filterAndSortBrowserItems(current.browser.items.filter { it.kind == FileKind.Audio }, "", current.browserSort)
        if (queue.isEmpty()) return@request hint("当前目录没有可播放的音频")
        val first = if (shuffle) queue.random() else queue.first()
        play(music, queue, first, mode = if (shuffle) AudioPlayMode.Shuffle else AudioPlayMode.Sequential)
    }

    suspend fun playCollection(selected: AudioTrack, tracks: List<AudioTrack>) = request { music ->
        val queue = tracks.filter { it.sourceKey == selected.sourceKey }.map { it.asFileItem() }
        openStored(music, selected, queue, null)
    }

    suspend fun playHistory(sourceKey: String, path: String, query: String) = request { music ->
        // Intent 只传查询和所选路径，避免将整个历史队列放入 Binder 事务。
        val tracks = library.history(query).first().map { it.track }.filter { it.sourceKey == sourceKey }
        val selected = tracks.firstOrNull { it.path == path } ?: return@request hint("音乐历史已变更")
        openStored(music, selected, tracks.map { it.asFileItem() }, null)
    }

    suspend fun reopen(allowRestore: Boolean) = request { music ->
        music.selection.value?.let { return@request show(it, null) }
        // 通知只可返回正在播放的会话，不能由外部 Intent 在冷启动时自行恢复曲目。
        if (!allowRestore) return@request
        val (resume, queue) = library.restore() ?: return@request hint("暂无可继续播放的音乐")
        openStored(music, resume.track, queue, resume)
    }

    private suspend fun openStored(
        music: MusicPlaybackService, saved: AudioTrack, queue: List<FileItem>, resume: AudioResume?,
    ) {
        val fileSource = source(saved.sourceKey) ?: return hint("文件源不存在或已删除")
        val resolution = resolveHistoryFile(fileSource, saved.path)
        val selected = when (resolution) {
            HistoryOpenResolution.NotFound -> return hint("文件不存在或已移动")
            HistoryOpenResolution.Unsupported -> return hint("曲目已无法播放")
            is HistoryOpenResolution.Found -> resolution.item
        }
        if (selected.kind != FileKind.Audio) return hint("该文件已不是音频")
        val valid = saved.matches(selected)
        val mode = AudioPlayMode.entries.firstOrNull { it.name == resume?.mode }
        val refreshed = queue.map { if (it.handle == selected.handle) selected else it }
        play(
            music, refreshed.takeIf { selected in it } ?: listOf(selected), selected, mode,
            position = if (valid) resume?.positionMs ?: 0L else 0L,
            tags = saved.takeIf { valid },
            restoredQueueId = resume?.queueId?.takeIf { valid && selected in refreshed },
        )
        if (!valid && resume != null) hint("文件有变化，已从头播放")
    }

    private suspend fun play(
        music: MusicPlaybackService, queue: List<FileItem>, item: FileItem,
        mode: AudioPlayMode? = null, position: Long = 0L, tags: AudioTrack? = null, anchor: String? = null,
        restoredQueueId: String? = null,
    ) {
        currentCoroutineContext().ensureActive()
        val key = item.handle.sourceKey
        val smb = if (key == "local") null else ui.value.smbConnections.firstOrNull { "smb:${it.id}" == key }
            ?: return hint("网络连接不存在或已删除")
        music.play(queue, item, smb, mode, position, tags, restoredQueueId)
        music.selection.value?.let { show(it, anchor) }
    }

    private suspend fun request(block: suspend (MusicPlaybackService) -> Unit) {
        val pending = scope.launch {
            delay(500)
            hint("正在打开音乐…")
        }
        try {
            val music = binding.awaitService() ?: return hint("无法连接播放服务，请重试")
            block(music)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            hint("无法播放，请检查文件及来源是否可用")
        } finally {
            pending.cancel()
        }
    }
}
