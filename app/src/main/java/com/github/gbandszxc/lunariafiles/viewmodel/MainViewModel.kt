package com.github.gbandszxc.lunariafiles.viewmodel

import android.app.Application
import android.database.sqlite.SQLiteException
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.github.gbandszxc.lunariafiles.browser.isHtmlDocument
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.domain.supportsThumbnail
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.FileSource
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.data.SmbConnectionInfo
import com.github.gbandszxc.lunariafiles.data.SmbFileSource
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.data.WritableFileSource
import com.github.gbandszxc.lunariafiles.data.cacheKey
import com.github.gbandszxc.lunariafiles.data.persistence.AppPreferencesSnapshotRepository
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserNavigationRepository
import com.github.gbandszxc.lunariafiles.data.persistence.DisplaySettingsRepository
import com.github.gbandszxc.lunariafiles.data.VideoDecoderPreference
import com.github.gbandszxc.lunariafiles.data.VideoPlayMode
import com.github.gbandszxc.lunariafiles.data.persistence.FileOpenHistoryRepository
import com.github.gbandszxc.lunariafiles.data.persistence.ReadingRepository
import com.github.gbandszxc.lunariafiles.data.persistence.TextSettingsRepository
import com.github.gbandszxc.lunariafiles.data.persistence.WebBrowserRepository
import com.github.gbandszxc.lunariafiles.data.persistence.PlaybackSettingsRepository
import com.github.gbandszxc.lunariafiles.plugins.browser.BrowserLauncherAlias
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutBindings
import com.github.gbandszxc.lunariafiles.data.persistence.ImageReadingOptions
import com.github.gbandszxc.lunariafiles.data.persistence.ImageReadingRepository
import com.github.gbandszxc.lunariafiles.data.persistence.ImageSettingsRepository
import com.github.gbandszxc.lunariafiles.data.persistence.VideoPlaybackPositionRepository
import com.github.gbandszxc.lunariafiles.data.persistence.SmbConnectionRepository
import com.github.gbandszxc.lunariafiles.domain.AudioLyricsRepository
import com.github.gbandszxc.lunariafiles.domain.LoadedVideoSubtitle
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.domain.reader.bookFormat
import com.github.gbandszxc.lunariafiles.domain.reader.canOpenAsText
import com.github.gbandszxc.lunariafiles.domain.reader.isTypeScript
import com.github.gbandszxc.lunariafiles.domain.reader.sampleText
import com.github.gbandszxc.lunariafiles.domain.TimedTextCue
import com.github.gbandszxc.lunariafiles.domain.VideoSidecarMatch
import com.github.gbandszxc.lunariafiles.domain.matchVideoAudio
import com.github.gbandszxc.lunariafiles.domain.matchVideoSubtitles
import com.github.gbandszxc.lunariafiles.domain.readVideoSubtitle
import com.github.gbandszxc.lunariafiles.domain.ImageModel
import com.github.gbandszxc.lunariafiles.domain.PreviewMetadata
import com.github.gbandszxc.lunariafiles.domain.PreviewMetadataRepository
import com.github.gbandszxc.lunariafiles.domain.ThumbnailRepository
import com.github.gbandszxc.lunariafiles.data.persistence.AudioTrack
import com.github.gbandszxc.lunariafiles.playback.AudioSelection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.EmptyCoroutineContext

sealed interface Screen {
    data object Network : Screen
    data object RecycleBin : Screen
    data class Browser(val sourceKey: String, val path: String) : Screen
    data class ImageViewer(val sourceKey: String, val path: String, val name: String) : Screen
    data class TextPreview(val sourceKey: String, val path: String, val name: String) : Screen
    data class AudioPreview(val sourceKey: String, val path: String, val name: String) : Screen
    data class VideoPreview(val sourceKey: String, val path: String, val name: String) : Screen
}

enum class BrowserViewMode { List, Grid }

enum class BrowserSortField { Name, Size, ModifiedTime }

enum class SortDirection { Ascending, Descending }

data class BrowserSort(
    val field: BrowserSortField = BrowserSortField.Name,
    val direction: SortDirection = SortDirection.Ascending,
)

data class BrowserState(
    val loading: Boolean = false,
    val items: List<FileItem> = emptyList(),
    val error: String? = null,
)

internal class BrowserMemoryCache {
    private val states = mutableMapOf<Screen.Browser, BrowserState>()
    operator fun get(screen: Screen.Browser): BrowserState? = states[screen]
    operator fun set(screen: Screen.Browser, state: BrowserState) { states[screen] = state }
    fun remove(screen: Screen.Browser) { states.remove(screen) }
    fun clear() = states.clear()
}

data class PreviewState(
    val loading: Boolean = false,
    val file: File? = null,
    val image: ImageModel? = null,
    val imageOptions: ImageReadingOptions? = null,
    val reader: ReaderController? = null,
    val media: StreamingMedia? = null,
    val timedText: List<TimedTextCue> = emptyList(),
    val videoSubtitle: LoadedVideoSubtitle? = null,
    val videoSubtitleMatches: List<VideoSidecarMatch> = emptyList(),
    val videoAudioMatches: List<VideoSidecarMatch> = emptyList(),
    val videoPositionMs: Long = 0L,
    val cover: File? = null,
    val lyricsLoading: Boolean = false,
    val lyricsSource: String? = null,
    val error: String? = null,
)

data class BrowserPreviewMetadataState(
    val itemKey: String? = null,
    val loading: Boolean = false,
    val metadata: PreviewMetadata = PreviewMetadata(),
    val textSnippet: String? = null,
)

data class MainUiState(
    val screen: Screen = Screen.Browser("local", ""),
    val smbConnections: List<SmbConnectionInfo> = emptyList(),
    val browser: BrowserState = BrowserState(loading = true),
    val focusAnchorPath: String? = null,
    val preview: PreviewState = PreviewState(),
    val previewItems: List<FileItem> = emptyList(),
    val thumbnails: Map<String, File> = emptyMap(),
    val browserViewMode: BrowserViewMode = BrowserViewMode.Grid,
    val browserSort: BrowserSort = BrowserSort(),
    val browserSearchQuery: String = "",
    val browserSearchItems: List<FileItem>? = null,
    val browserSearchLoading: Boolean = false,
    val browserPreviewMetadata: BrowserPreviewMetadataState = BrowserPreviewMetadataState(),
    // null 表示尚未从 Room 读到持久化比例，首页据此门控首帧，避免先按 100% 组合。
    val fontScale: Float? = null,
    val seekStepSeconds: Int = PlaybackSettingsRepository.DEFAULT_SEEK_STEP_SECONDS,
    val videoDecoderPreference: VideoDecoderPreference = VideoDecoderPreference.Smart,
    val videoPlayMode: VideoPlayMode = VideoPlayMode.Off,
    val rememberVideoPosition: Boolean = true,
    val imagePreloadCount: Int = ImageSettingsRepository.DEFAULT_PRELOAD_COUNT,
    val shortcuts: ShortcutBindings = ShortcutBindings.Default,
    val browserEntryNonce: Int = 0,
    val focusBrowserContent: Boolean = false,
    val browserPluginEnabled: Boolean = false,
    val browserTopBarEntryEnabled: Boolean = false,
)

internal fun filterAndSortBrowserItems(
    items: List<FileItem>,
    query: String,
    sort: BrowserSort,
): List<FileItem> {
    val normalizedQuery = query.trim()
    val itemComparator = Comparator<FileItem> { left, right ->
        val primary = when (sort.field) {
            BrowserSortField.Name -> compareFileNames(left, right)
            BrowserSortField.Size -> (left.size ?: 0L).compareTo(right.size ?: 0L)
            BrowserSortField.ModifiedTime -> (left.modifiedAtMillis ?: 0L).compareTo(right.modifiedAtMillis ?: 0L)
        }
        val directed = if (sort.direction == SortDirection.Descending) -primary else primary
        if (directed != 0) {
            directed
        } else {
            compareFileNames(left, right)
                .takeIf { it != 0 }
                ?: left.handle.path.compareTo(right.handle.path)
        }
    }
    return items.asSequence()
        .filter { normalizedQuery.isBlank() || it.name.contains(normalizedQuery, ignoreCase = true) }
        .sortedWith(compareBy<FileItem> { it.kind != FileKind.Directory }.then(itemComparator))
        .toList()
}

internal fun previewItems(items: List<FileItem>, sort: BrowserSort, selected: FileItem): List<FileItem> =
    filterAndSortBrowserItems(items, "", sort).filter { it.kind == selected.kind }.let {
        if (it.any { item -> item.handle == selected.handle }) it else listOf(selected)
    }

internal suspend fun mediaDirectoryItems(
    source: FileSource,
    selected: FileItem,
    browserItems: List<FileItem>,
    fallback: List<FileItem>,
): List<FileItem> {
    if (browserItems.any { it.handle == selected.handle }) return browserItems
    return try {
        source.list(selected.handle.path.substringBeforeLast('/', ""))
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        fallback
    }
}

private fun compareFileNames(left: FileItem, right: FileItem): Int =
    left.name.lowercase(Locale.ROOT).compareTo(right.name.lowercase(Locale.ROOT))

internal suspend fun searchDirectoryTree(
    source: FileSource,
    rootPath: String,
    rootItems: List<FileItem>,
    query: String,
): List<FileItem> {
    val visitedDirectories = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    visitedDirectories.add(rootPath)
    val listSemaphore = Semaphore(6)

    suspend fun visit(items: List<FileItem>): List<FileItem> {
        val localMatches = mutableListOf<FileItem>()
        val subdirectories = mutableListOf<FileItem>()
        items.forEach { item ->
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (item.name.contains(query, ignoreCase = true)) localMatches += item
            if (item.kind == FileKind.Directory && visitedDirectories.add(item.handle.path)) {
                subdirectories += item
            }
        }
        if (subdirectories.isEmpty()) return localMatches
        val nestedMatches = coroutineScope {
            subdirectories.map { directory ->
                async(Dispatchers.IO) {
                    val children = listSemaphore.withPermit {
                        try {
                            source.list(directory.handle.path)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            emptyList()
                        }
                    }
                    visit(children)
                }
            }.awaitAll()
        }
        return buildList(localMatches.size + nestedMatches.sumOf(List<FileItem>::size)) {
            addAll(localMatches)
            nestedMatches.forEach(::addAll)
        }
    }

    return visit(rootItems)
}

internal fun navigateBack(
    state: MainUiState,
    openNetwork: () -> Unit,
    openLocal: () -> Unit,
    openBrowser: (sourceKey: String, path: String, focusAnchor: String?) -> Unit,
    restore: (MainUiState) -> Unit,
) {
    when (val screen = state.screen) {
        Screen.Network, Screen.RecycleBin -> openLocal()
        is Screen.Browser -> {
            val parent = screen.path.trim('/').substringBeforeLast('/', "")
            when {
                screen.path.isNotBlank() -> openBrowser(screen.sourceKey, parent, null)
                screen.sourceKey == "local" -> Unit
                else -> openNetwork()
            }
        }
        is Screen.ImageViewer -> restore(
            state.copy(
                screen = Screen.Browser(screen.sourceKey, screen.path.substringBeforeLast('/', "")),
                focusAnchorPath = screen.path,
                preview = PreviewState(),
                previewItems = emptyList(),
            ),
        )
        is Screen.TextPreview, is Screen.AudioPreview, is Screen.VideoPreview -> {
            val (sourceKey, current) = when (screen) {
                is Screen.TextPreview -> screen.sourceKey to screen.path
                is Screen.AudioPreview -> screen.sourceKey to screen.path
                is Screen.VideoPreview -> screen.sourceKey to screen.path
            }
            openBrowser(
                sourceKey,
                current.substringBeforeLast('/', ""),
                current,
            )
        }
    }
}

internal fun prepareImageThumbnailWork(
    key: String,
    cancelOtherRequests: Boolean,
    requestThumbnailWork: () -> Boolean,
    cancelAllExcept: (String) -> Unit,
): Boolean {
    val held = requestThumbnailWork()
    if (cancelOtherRequests) cancelAllExcept(key)
    return held
}

internal fun restoreImagePreview(
    state: MainUiState,
    cancelPreview: () -> Unit,
    restore: (MainUiState) -> Unit,
) {
    cancelPreview()
    restore(state)
}

internal fun loadImageModel(source: FileSource, item: FileItem): ImageModel = ImageModel(source, item)

internal fun resolveBrowserPath(currentPath: String, enteredPath: String): String {
    val entered = enteredPath.trim().replace('\\', '/')
    val cleaned = entered.trimEnd('/').ifEmpty { if (entered.startsWith('/')) "/" else "" }
    if (entered.startsWith('/')) {
        return if (currentPath.trim().startsWith('/')) cleaned else cleaned.trimStart('/')
    }
    return (if (currentPath.trim().startsWith('/')) "/" else "") + listOf(currentPath.trim('/'), cleaned)
        .filter(String::isNotBlank).joinToString("/")
}

internal fun historyParentPath(filePath: String): String =
    filePath.trim('/').substringBeforeLast('/', "")

internal sealed interface HistoryOpenResolution {
    data class Found(
        val parentPath: String,
        val item: FileItem,
        val directoryItems: List<FileItem>,
    ) : HistoryOpenResolution
    data object NotFound : HistoryOpenResolution
    data object Unsupported : HistoryOpenResolution
}

internal suspend fun resolveHistoryFile(
    source: FileSource,
    normalizedPath: String,
    asText: Boolean = false,
): HistoryOpenResolution {
    val trimmed = normalizedPath.trim('/')
    if (trimmed.isEmpty()) return HistoryOpenResolution.NotFound
    val parentPath = historyParentPath(trimmed)
    val items = source.list(parentPath)
    val matched = items.firstOrNull { it.handle.path.trim('/') == trimmed }
        ?: return HistoryOpenResolution.NotFound
    if (asText && matched.canOpenAsText() || matched.kind == FileKind.Video && source.isTypeScript(matched)) {
        return HistoryOpenResolution.Found(parentPath, matched.copy(kind = FileKind.Text), items)
    }
    if (matched.kind == FileKind.Directory || matched.kind == FileKind.Other) {
        return HistoryOpenResolution.Unsupported
    }
    return HistoryOpenResolution.Found(parentPath, matched, items)
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val local = LocalFileSource()
    private val connectionsStore = SmbConnectionRepository(app)
    private val displaySettings = DisplaySettingsRepository(app)
    private val preferencesSnapshot = AppPreferencesSnapshotRepository(app)
    private val playbackSettings = PlaybackSettingsRepository(app)
    private val navigation = BrowserNavigationRepository(app)
    private val history = FileOpenHistoryRepository(app)
    private val reading = ReadingRepository(app)
    private val textSettings = TextSettingsRepository(app)
    private val videoPositions = VideoPlaybackPositionRepository(app)
    private val imageReading = ImageReadingRepository(app)
    private val webBrowserRepo = WebBrowserRepository(app)
    private val videoPositionMutex = Mutex()
    private val videoPositionCache = ConcurrentHashMap<String, CachedVideoPosition>()
    private val thumbnails = ThumbnailRepository(app)
    private val previewMetadata = PreviewMetadataRepository()
    private val audioLyrics = AudioLyricsRepository()
    private val sources = mutableMapOf<String, FileSource>(local.key to local)
    private val thumbnailSources = mutableMapOf<String, FileSource>(local.key to local)
    private val thumbnailRequests = RefCountedRequestRegistry(viewModelScope)
    private val browserCache = BrowserMemoryCache()
    private val smbSourcesReady = CompletableDeferred<Unit>()
    private val previewMetadataCache = object : LinkedHashMap<String, CachedPreviewMetadata>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedPreviewMetadata>?): Boolean =
            size > PREVIEW_METADATA_CACHE_LIMIT
    }
    private val fastThumbnailSemaphore = Semaphore(6)
    private val videoThumbnailSemaphore = Semaphore(2)
    private val pendingThumbnails = mutableMapOf<String, File>()
    private var imagePreviewThumbnail: FileItem? = null
    private var thumbnailBatchJob: Job? = null
    private var navigationJob: Job? = null
    private var browserJob: Job? = null
    private var searchJob: Job? = null
    private var browserMetadataJob: Job? = null
    private var previewJob: Job? = null
    private val _state = MutableStateFlow(MainUiState())
    val state: StateFlow<MainUiState> = _state.asStateFlow()

    /** 一次性 UI 提示（由 Activity 的 TvHintHost 展示），不承担业务状态。 */
    private val _uiMessages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val uiMessages: SharedFlow<String> = _uiMessages.asSharedFlow()
    private val _htmlBrowserRequests = MutableSharedFlow<StreamingMedia>(extraBufferCapacity = 4)
    internal val htmlBrowserRequests: SharedFlow<StreamingMedia> = _htmlBrowserRequests.asSharedFlow()
    internal val fileManagement: FileManagement = FileManagement(
        scope = viewModelScope,
        app = app,
        source = { sources[it] as? WritableFileSource },
        filesChanged = { focusPath ->
            browserCache.clear()
            synchronized(previewMetadataCache) { previewMetadataCache.clear() }
            val screen = _state.value.screen as? Screen.Browser
            if (screen != null) {
                viewModelScope.launch {
                    openBrowser(screen.sourceKey, screen.path, forceRefresh = true, explicitFocusAnchor = focusPath)
                }
            } else if (_state.value.screen == Screen.RecycleBin) {
                fileManagement.refreshRecycleBin()
            }
        },
        showMessage = { _uiMessages.tryEmit(it) },
    )
    private data class AudioOrigin(val screen: Screen, val anchor: String?, val refresh: Boolean = false)
    private var audioOrigin: AudioOrigin? = null
    internal val music = MusicCoordinator(
        app, viewModelScope, state, ::awaitSource, ::showMusic, ::leaveMusic,
        hint = { _uiMessages.tryEmit(it) },
    )

    init {
        viewModelScope.launch {
            connectionsStore.all.collectLatest { connections ->
                // 首次发射仅是启动时读到的 SMB 连接清单，此时 sources 里还没有任何旧 SMB 源需要失效；
                // 若无条件取消，会误伤 openLocal() 同时启动的本地目录列表任务，使浏览器一直停在加载骨架。
                // 后续连接清单变化时仍有旧 SMB 源，按原逻辑取消并重建。
                val hadSmbSources = sources.keys.any { it.startsWith("smb:") }
                if (hadSmbSources) {
                    browserJob?.cancel()
                    previewJob?.cancel()
                    cancelThumbnailRequests()
                }
                browserCache.clear()
                synchronized(previewMetadataCache) { previewMetadataCache.clear() }
                videoPositionCache.keys.removeIf { it.startsWith("smb:") }
                val oldSources = sources.values.filterIsInstance<SmbFileSource>()
                val oldThumbnailSources = thumbnailSources.values.filterIsInstance<SmbFileSource>()
                sources.keys.filter { it.startsWith("smb:") }.forEach { sources.remove(it) }
                thumbnailSources.keys.filter { it.startsWith("smb:") }.forEach { thumbnailSources.remove(it) }
                withContext(Dispatchers.IO) {
                    oldSources.forEach(SmbFileSource::close)
                    oldThumbnailSources.forEach(SmbFileSource::close)
                }
                connections.forEach { info ->
                    sources["smb:${info.id}"] = SmbFileSource(info)
                    thumbnailSources["smb:${info.id}"] = SmbFileSource(info)
                }
                fileManagement.removeMissingSources()
                _state.update { it.copy(smbConnections = connections) }
                smbSourcesReady.complete(Unit)
            }
        }
        viewModelScope.launch {
            preferencesSnapshot.startupPreferences.collectLatest { settings ->
                _state.update {
                    it.copy(
                        fontScale = settings.fontScale,
                        seekStepSeconds = settings.seekStepSeconds,
                        videoDecoderPreference = settings.videoDecoderPreference,
                        videoPlayMode = settings.videoPlayMode,
                        rememberVideoPosition = settings.rememberVideoPosition,
                        imagePreloadCount = settings.imagePreloadCount,
                        shortcuts = settings.shortcuts,
                    )
                }
            }
        }
        viewModelScope.launch {
            combine(webBrowserRepo.pluginEnabled, webBrowserRepo.options) { enabled, options ->
                enabled to options
            }.collectLatest { (enabled, options) ->
                _state.update {
                    it.copy(
                        browserPluginEnabled = enabled,
                        browserTopBarEntryEnabled = options.showTopBarEntry,
                    )
                }
                val desiredAlias = enabled && options.showLauncherIcon
                withContext(Dispatchers.IO) {
                    if (BrowserLauncherAlias.isEnabled(app) != desiredAlias) {
                        BrowserLauncherAlias.sync(app, enabled, options.showLauncherIcon)
                    }
                }
            }
        }
        openLocal()
    }
    fun openNetwork() {
        navigationJob?.cancel()
        navigationJob = viewModelScope.launch {
            navigation.lastNetworkLocation()?.takeIf { sources.containsKey(it.sourceKey) }?.let { location ->
                openBrowser(location.sourceKey, location.path)
            } ?: openNetworkHub()
        }
    }


    fun openNetworkHub() {
        navigationJob?.cancel()
        browserJob?.cancel()
        previewJob?.cancel()
        cancelThumbnailRequests()
        _state.update { it.copy(screen = Screen.Network, preview = PreviewState(), focusBrowserContent = false) }
    }

    internal fun openRecycleBin() {
        if (!fileManagement.state.value.recycleSettings.enabled) return
        navigationJob?.cancel()
        browserJob?.cancel()
        searchJob?.cancel()
        browserMetadataJob?.cancel()
        previewJob?.cancel()
        cancelThumbnailRequests()
        _state.update { it.copy(screen = Screen.RecycleBin, preview = PreviewState(), focusBrowserContent = false) }
        fileManagement.refreshRecycleBin()
    }

    fun openLocal() {
        navigationJob?.cancel()
        navigationJob = viewModelScope.launch {
            val savedPath = withContext(Dispatchers.IO) { navigation.locationFor(local.key)?.path.orEmpty() }
            openBrowser(local.key, savedPath)
        }
    }

    fun openSmb(id: String) {
        val sourceKey = "smb:$id"
        navigationJob?.cancel()
        navigationJob = viewModelScope.launch {
            openBrowser(sourceKey, navigation.locationFor(sourceKey)?.path.orEmpty())
        }
    }

    fun addSmb(info: SmbConnectionInfo) {
        viewModelScope.launch { connectionsStore.save(info) }
    }

    fun refresh() {
        navigationJob?.cancel()
        if (_state.value.screen == Screen.RecycleBin) {
            fileManagement.refreshRecycleBin()
            return
        }
        val screen = _state.value.screen as? Screen.Browser ?: return
        navigationJob = viewModelScope.launch { openBrowser(screen.sourceKey, screen.path, forceRefresh = true) }
    }

    fun onMediaPermissionsChanged() {
        browserCache.clear()
        synchronized(previewMetadataCache) { previewMetadataCache.clear() }
        val screen = (_state.value.screen as? Screen.Browser)?.takeIf { it.sourceKey == local.key } ?: return
        viewModelScope.launch { openBrowser(screen.sourceKey, screen.path, forceRefresh = true) }
    }

    fun toggleBrowserViewMode() {
        _state.update {
            it.copy(
                browserViewMode = if (it.browserViewMode == BrowserViewMode.Grid) BrowserViewMode.List else BrowserViewMode.Grid,
                focusBrowserContent = false,
            )
        }
    }

    fun setBrowserSort(sort: BrowserSort) {
        _state.update { it.copy(browserSort = sort, focusBrowserContent = false) }
    }

    fun setBrowserSearchQuery(query: String) {
        searchJob?.cancel()
        val screen = _state.value.screen as? Screen.Browser ?: return
        if (query.isBlank()) {
            _state.update {
                it.copy(
                    browserSearchQuery = "",
                    browserSearchItems = null,
                    browserSearchLoading = false,
                    focusBrowserContent = false,
                )
            }
            return
        }
        val source = sources[screen.sourceKey] ?: return
        _state.update { it.copy(focusBrowserContent = false) }
        startBrowserSearch(screen, source, _state.value.browser.items, query)
    }

    fun requestBrowserPreviewMetadata(item: FileItem) {
        val key = thumbKey(item)
        if (_state.value.browserPreviewMetadata.itemKey == key) return
        browserMetadataJob?.cancel()
        if (item.kind !in PREVIEW_METADATA_KINDS) {
            _state.update { it.copy(browserPreviewMetadata = BrowserPreviewMetadataState(itemKey = key)) }
            return
        }
        synchronized(previewMetadataCache) { previewMetadataCache[key] }?.let { cached ->
            _state.update {
                it.copy(
                    browserPreviewMetadata = BrowserPreviewMetadataState(
                        itemKey = key,
                        metadata = cached.metadata,
                        textSnippet = cached.textSnippet,
                    ),
                )
            }
            return
        }
        val source = sources[item.handle.sourceKey] ?: return
        _state.update { it.copy(browserPreviewMetadata = BrowserPreviewMetadataState(itemKey = key, loading = true)) }
        browserMetadataJob = viewModelScope.launch {
            try {
                if (source.kind == SourceKind.Smb) delay(120)
                val metadata = previewMetadata.read(source, item)
                val textSnippet = if (item.kind == FileKind.Text && item.bookFormat == null) {
                    sampleText(source.readPrefix(item, 2048)).text.trim().take(240)
                } else null
                synchronized(previewMetadataCache) {
                    previewMetadataCache[key] = CachedPreviewMetadata(metadata, textSnippet)
                }
                if (_state.value.browserPreviewMetadata.itemKey == key) {
                    _state.update { it.copy(browserPreviewMetadata = BrowserPreviewMetadataState(itemKey = key, metadata = metadata, textSnippet = textSnippet)) }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (_state.value.browserPreviewMetadata.itemKey == key) {
                    _state.update { it.copy(browserPreviewMetadata = BrowserPreviewMetadataState(itemKey = key)) }
                }
            }
        }
    }

    private fun startBrowserSearch(
        screen: Screen.Browser,
        source: FileSource,
        rootItems: List<FileItem>,
        query: String,
    ) {
        searchJob?.cancel()
        _state.update { it.copy(browserSearchQuery = query, browserSearchItems = rootItems, browserSearchLoading = true) }
        searchJob = viewModelScope.launch {
            delay(200)
            val results = searchDirectoryTree(source, screen.path, rootItems, query)
            if (_state.value.screen == screen && _state.value.browserSearchQuery == query) {
                _state.update { it.copy(browserSearchItems = results, browserSearchLoading = false) }
            }
        }
    }

    fun setFontScale(value: Float) {
        viewModelScope.launch { displaySettings.setFontScale(value) }
    }

    fun openEnteredPath(path: String) {
        navigationJob?.cancel()
        val screen = _state.value.screen as? Screen.Browser ?: return
        navigationJob = viewModelScope.launch { openBrowser(screen.sourceKey, resolveBrowserPath(screen.path, path)) }
    }

    fun openHistoryDirectory(sourceKey: String, filePath: String) {
        navigationJob?.cancel()
        navigationJob = viewModelScope.launch {
            val source = awaitSource(sourceKey) ?: run {
                _uiMessages.tryEmit("文件源不存在或已删除")
                return@launch
            }
            val normalizedPath = normalizeHistoryPath(source, filePath) ?: run {
                _uiMessages.tryEmit("无法定位该文件所在目录")
                return@launch
            }
            val parentPath = historyParentPath(normalizedPath)
            if (source is LocalFileSource && parentPath.isNotEmpty()) {
                val exists = withContext(Dispatchers.IO) {
                    runCatching { source.resolveExistingFile(parentPath).isDirectory }.getOrDefault(false)
                }
                if (!exists) {
                    _uiMessages.tryEmit("所在目录不存在或已移动")
                    return@launch
                }
            }
            withContext(Dispatchers.IO) {
                navigation.recordFocusAnchor(sourceKey, parentPath, normalizedPath, System.currentTimeMillis())
            }
            openBrowser(
                sourceKey = sourceKey,
                requestedPath = parentPath,
                forceRefresh = true,
                explicitFocusAnchor = normalizedPath,
                forceFocusContent = true,
                clearSearchOnSameScreen = true,
            )
        }
    }

    fun openHistoryItem(sourceKey: String, path: String, name: String, asText: Boolean = false) {
        navigationJob?.cancel()
        navigationJob = viewModelScope.launch {
            val source = awaitSource(sourceKey) ?: run {
                _uiMessages.tryEmit("文件源不存在或已删除")
                return@launch
            }
            val normalizedPath = normalizeHistoryPath(source, path) ?: run {
                _uiMessages.tryEmit("无法打开此文件")
                return@launch
            }
            val hintJob = launch {
                delay(300)
                _uiMessages.tryEmit("正在打开 $name…")
            }
            val resolution = try {
                resolveHistoryFile(source, normalizedPath, asText)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _uiMessages.tryEmit("无法打开：${readable(error)}")
                return@launch
            } finally {
                hintJob.cancel()
            }
            when (resolution) {
                HistoryOpenResolution.NotFound -> {
                    _uiMessages.tryEmit("文件不存在或已移动")
                    return@launch
                }
                HistoryOpenResolution.Unsupported -> {
                    _uiMessages.tryEmit("暂不支持打开此文件类型")
                    return@launch
                }
                is HistoryOpenResolution.Found -> Unit
            }
            ensureActive()
            val (parentPath, resolved, directoryItems) = resolution
            if (resolved.kind == FileKind.Audio) {
                music.open(resolved, directoryItems)
                return@launch
            }
            browserJob?.cancel()
            searchJob?.cancel()
            browserMetadataJob?.cancel()
            previewJob?.cancel()
            cancelThumbnailRequests()

            val parentScreen = Screen.Browser(sourceKey, parentPath)
            browserCache[parentScreen] = BrowserState(items = directoryItems)
            thumbnails.rememberDirectory(sourceKey, parentPath, directoryItems)
            val preCached = thumbnails.findCachedFiles(directoryItems)
            val thumbnailKeys = directoryItems.asSequence()
                .filter { it.supportsThumbnail() }
                .map(::thumbKey)
                .toSet()

            _state.update {
                it.copy(
                    browser = BrowserState(items = directoryItems),
                    focusAnchorPath = resolved.handle.path,
                    browserSearchQuery = "",
                    browserSearchItems = null,
                    browserSearchLoading = false,
                    browserPreviewMetadata = BrowserPreviewMetadataState(),
                    thumbnails = it.thumbnails.filterKeys(thumbnailKeys::contains) + preCached,
                    focusBrowserContent = false,
                )
            }
            val now = System.currentTimeMillis()
            withContext(Dispatchers.IO) {
                navigation.recordLocation(sourceKey, parentPath, now)
                navigation.recordFocusAnchor(sourceKey, parentPath, resolved.handle.path, now)
            }
            val siblingPreviewItems = previewItems(directoryItems, _state.value.browserSort, resolved)
            when (resolved.kind) {
                FileKind.Image -> prepareImage(resolved, siblingPreviewItems)
                FileKind.Text -> if (!asText && resolved.isHtmlDocument() && _state.value.browserPluginEnabled) {
                    recordFileOpen(resolved, source.title)
                    _htmlBrowserRequests.tryEmit(StreamingMedia(source, resolved))
                } else {
                    prepareText(resolved)
                }
                FileKind.Audio -> Unit // 音频在上方保留了原浏览上下文。
                FileKind.Video -> prepareVideo(resolved, siblingPreviewItems)
                FileKind.Directory, FileKind.Other -> _uiMessages.tryEmit("暂不支持打开此文件类型")
            }
        }
    }

    private suspend fun awaitSource(sourceKey: String): FileSource? {
        sources[sourceKey]?.let { return it }
        if (sourceKey.startsWith("smb:")) {
            smbSourcesReady.await()
            return sources[sourceKey]
        }
        return null
    }

    private suspend fun normalizeHistoryPath(source: FileSource, rawPath: String): String? {
        if (rawPath.isBlank()) return null
        return if (source is LocalFileSource) {
            withContext(Dispatchers.IO) { source.normalizePath(rawPath) }.takeIf(String::isNotBlank)
        } else {
            rawPath.trim('/').takeIf(String::isNotBlank)
        }
    }

    private suspend fun openBrowser(
        sourceKey: String,
        requestedPath: String,
        forceRefresh: Boolean = false,
        explicitFocusAnchor: String? = null,
        forceFocusContent: Boolean = false,
        clearSearchOnSameScreen: Boolean = false,
    ) {
        val source = sources[sourceKey] ?: return showError("文件源不存在")
        val path = if (sourceKey == local.key) withContext(Dispatchers.IO) { local.normalizePath(requestedPath) } else requestedPath
        val screen = Screen.Browser(sourceKey, path)
        val clearSearch = clearSearchOnSameScreen || _state.value.screen != screen
        viewModelScope.launch(Dispatchers.IO) {
            navigation.recordLocation(sourceKey, path, System.currentTimeMillis())
        }
        browserJob?.cancel()
        searchJob?.cancel()
        browserMetadataJob?.cancel()
        previewJob?.cancel()
        cancelThumbnailRequests()
        if (forceRefresh) {
            browserCache.remove(screen)
            synchronized(previewMetadataCache) { previewMetadataCache.clear() }
        }
        browserCache[screen]?.let { cached ->
            val focusAnchorPath = explicitFocusAnchor ?: withContext(Dispatchers.IO) {
                navigation.focusAnchorFor(sourceKey, path)
            }
            _state.update {
                it.copy(
                    screen = screen,
                    browser = cached,
                    focusAnchorPath = focusAnchorPath,
                    browserSearchQuery = if (clearSearch) "" else it.browserSearchQuery,
                    browserSearchItems = if (clearSearch) null else it.browserSearchItems,
                    browserSearchLoading = if (clearSearch) false else it.browserSearchLoading,
                    browserPreviewMetadata = BrowserPreviewMetadataState(),
                    focusBrowserContent = forceFocusContent,
                    browserEntryNonce = if (forceFocusContent) it.browserEntryNonce + 1 else it.browserEntryNonce,
                )
            }
            browserJob = viewModelScope.launch {
                val preCached = thumbnails.findCachedFiles(cached.items)
                if (preCached.isNotEmpty() && _state.value.screen == screen) {
                    _state.update { state ->
                        if (state.screen == screen) state.copy(thumbnails = state.thumbnails + preCached) else state
                    }
                }
            }
            return
        }
        _state.update {
            it.copy(
                screen = screen,
                browser = BrowserState(loading = true),
                focusAnchorPath = explicitFocusAnchor,
                browserSearchQuery = if (clearSearch) "" else it.browserSearchQuery,
                browserSearchItems = if (clearSearch) null else it.browserSearchItems,
                browserSearchLoading = if (clearSearch) false else it.browserSearchLoading,
                browserPreviewMetadata = BrowserPreviewMetadataState(),
                focusBrowserContent = forceFocusContent,
                browserEntryNonce = if (forceFocusContent) it.browserEntryNonce + 1 else it.browserEntryNonce,
            )
        }
        browserJob = viewModelScope.launch {
            try {
                if (source is SmbFileSource) {
                    launch { thumbnailSources[sourceKey]?.warmUp(path) }
                }
                val focusAnchorDeferred = async(Dispatchers.IO) {
                    explicitFocusAnchor ?: navigation.focusAnchorFor(sourceKey, path)
                }
                val items = source.list(path)
                val focusAnchorPath = focusAnchorDeferred.await()
                thumbnails.rememberDirectory(sourceKey, path, items)
                val preCached = thumbnails.findCachedFiles(items)
                if (_state.value.screen == screen) {
                    val thumbnailKeys = items.asSequence().filter { it.supportsThumbnail() }.map(::thumbKey).toSet()
                    val browser = BrowserState(items = items)
                    browserCache[screen] = browser
                    _state.update {
                        it.copy(
                            browser = browser,
                            focusAnchorPath = focusAnchorPath,
                            thumbnails = it.thumbnails.filterKeys(thumbnailKeys::contains) + preCached,
                        )
                    }
                    _state.value.browserSearchQuery.takeIf(String::isNotBlank)?.let { query ->
                        startBrowserSearch(screen, source, items, query)
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (_state.value.screen == screen) {
                    _state.update { it.copy(browser = BrowserState(error = readable(error))) }
                }
            }
        }
    }

    fun openItem(item: FileItem) {
        navigationJob?.cancel()
        viewModelScope.launch {
            navigation.recordFocusAnchor(
                sourceKey = item.handle.sourceKey,
                parentPath = item.handle.path.substringBeforeLast('/', ""),
                childPath = item.handle.path,
                updatedAtMillis = System.currentTimeMillis(),
            )
        }
        when (item.kind) {
            FileKind.Directory -> navigationJob = viewModelScope.launch {
                openBrowser(item.handle.sourceKey, item.handle.path)
            }
            FileKind.Image -> prepareImage(item, previewItems(_state.value.browser.items, _state.value.browserSort, item))
            FileKind.Text -> if (item.isHtmlDocument() && _state.value.browserPluginEnabled) {
                openHtmlInBrowser(item)
            } else {
                prepareText(item)
            }
            FileKind.Audio -> navigationJob = viewModelScope.launch {
                music.open(item, _state.value.browser.items, item.handle.path)
            }
            FileKind.Video -> {
                val siblings = previewItems(_state.value.browser.items, _state.value.browserSort, item)
                if (item.name.endsWith(".ts", true)) {
                    navigationJob = viewModelScope.launch {
                        val source = sources[item.handle.sourceKey] ?: return@launch showError("文件源不存在")
                        if (withContext(Dispatchers.IO) { source.isTypeScript(item) }) {
                            prepareText(item.copy(kind = FileKind.Text))
                        } else {
                            prepareVideo(item, siblings)
                        }
                    }
                } else {
                    prepareVideo(item, siblings)
                }
            }
            FileKind.Other -> _uiMessages.tryEmit("暂不支持打开此文件类型")
        }
    }

    fun requestThumbnail(item: FileItem) {
        requestThumbnailWork(item)
    }

    private fun requestThumbnailWork(item: FileItem): Boolean {
        if (!item.supportsThumbnail()) return false
        val key = thumbKey(item)
        if (_state.value.thumbnails.containsKey(key) || pendingThumbnails.containsKey(key)) return false
        val source = thumbnailSources[item.handle.sourceKey] ?: return false
        val semaphore = if (item.kind == FileKind.Video) videoThumbnailSemaphore else fastThumbnailSemaphore
        thumbnailRequests.request(key) {
            try {
                semaphore.withPermit { thumbnails.thumbnailFile(source, item) }
                    ?.let { queueThumbnail(key, it) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // A missing thumbnail leaves the file tile usable and can be retried when it becomes visible again.
            }
        }
        return true
    }

    fun setBrowserTopBarEntryEnabled(enabled: Boolean) {
        viewModelScope.launch {
            webBrowserRepo.setOption(WebBrowserRepository.KEY_SHOW_TOP_BAR_ENTRY, enabled.toString())
        }
    }

    fun openHtmlInBrowser(item: FileItem) {
        navigationJob?.cancel()
        val source = sources[item.handle.sourceKey] ?: return showError("文件源不存在")
        viewModelScope.launch {
            navigation.recordFocusAnchor(
                sourceKey = item.handle.sourceKey,
                parentPath = item.handle.path.substringBeforeLast('/', ""),
                childPath = item.handle.path,
                updatedAtMillis = System.currentTimeMillis(),
            )
        }
        recordFileOpen(item, source.title)
        _htmlBrowserRequests.tryEmit(StreamingMedia(source, item))
    }

    fun openHtmlAsText(item: FileItem) {
        navigationJob?.cancel()
        viewModelScope.launch {
            navigation.recordFocusAnchor(
                sourceKey = item.handle.sourceKey,
                parentPath = item.handle.path.substringBeforeLast('/', ""),
                childPath = item.handle.path,
                updatedAtMillis = System.currentTimeMillis(),
            )
        }
        prepareText(item.copy(kind = FileKind.Text))
    }

    internal suspend fun awaitSourceReady(sourceKey: String): Boolean =
        awaitSource(sourceKey) != null

    fun releaseThumbnail(item: FileItem) {
        thumbnailRequests.release(thumbKey(item))
    }

    fun selectPreviewItem(item: FileItem) {
        val items = _state.value.previewItems
        if (item !in items) return
        when (item.kind) {
            FileKind.Image -> prepareImage(item, items)
            FileKind.Audio -> music.select(item)
            FileKind.Video -> prepareVideo(item, items)
            else -> Unit
        }
    }

    fun movePreviewItem(offset: Int) {
        val state = _state.value
        val path = when (val screen = state.screen) {
            is Screen.ImageViewer -> screen.path
            is Screen.AudioPreview -> screen.path
            is Screen.VideoPreview -> screen.path
            else -> return
        }
        val index = state.previewItems.indexOfFirst { it.handle.path == path }
        state.previewItems.getOrNull(index + offset)?.let(::selectPreviewItem)
    }

    /** 视频预览失败后重试当前条目：复用预览列表重新走媒体准备流程。 */
    fun retryPreview() {
        val state = _state.value
        val path = (state.screen as? Screen.VideoPreview)?.path ?: return
        state.previewItems.firstOrNull { it.handle.path == path }?.let(::selectPreviewItem)
    }

    fun setVideoPlayMode(mode: VideoPlayMode) {
        viewModelScope.launch {
            try {
                playbackSettings.setVideoPlayMode(mode)
            } catch (error: SQLiteException) {
                _uiMessages.tryEmit("无法保存连播方式")
            }
        }
    }

    fun saveVideoPosition(item: FileItem, positionMs: Long, durationMs: Long?) {
        if (!_state.value.rememberVideoPosition) return
        val key = thumbKey(item)
        videoPositionCache[key] = CachedVideoPosition(item.size, item.modifiedAtMillis, positionMs)
        if (positionMs == 0L) {
            _state.update { state ->
                if (state.preview.media?.item == item && state.preview.videoPositionMs != 0L) {
                    state.copy(preview = state.preview.copy(videoPositionMs = 0L))
                } else {
                    state
                }
            }
        }
        viewModelScope.launch {
            try {
                videoPositionMutex.withLock {
                    if (_state.value.rememberVideoPosition) videoPositions.save(item, positionMs, durationMs)
                }
            } catch (error: SQLiteException) {
                Log.w("MainViewModel", "无法保存视频播放位置", error)
            }
        }
    }

    internal fun playMusicDirectory(shuffle: Boolean) {
        navigationJob?.cancel()
        navigationJob = viewModelScope.launch { music.playDirectory(shuffle) }
    }

    internal fun playMusicCollection(track: AudioTrack, tracks: List<AudioTrack>) {
        navigationJob?.cancel()
        navigationJob = viewModelScope.launch { music.playCollection(track, tracks) }
    }

    internal fun playMusicHistory(sourceKey: String, path: String, query: String) {
        navigationJob?.cancel()
        navigationJob = viewModelScope.launch { music.playHistory(sourceKey, path, query) }
    }

    internal fun returnToMusic(allowRestore: Boolean = true) {
        if (_state.value.screen is Screen.AudioPreview) return
        // 冷启动时先让导航找到原目录，即便收到过期的通知也不能中断首页加载。
        val startup = if (!allowRestore) navigationJob else null
        if (startup != null) {
            navigationJob = viewModelScope.launch {
                startup.join()
                music.reopen(allowRestore = false)
            }
            return
        }
        navigationJob?.cancel()
        navigationJob = viewModelScope.launch { music.reopen(allowRestore) }
    }

    internal fun locateMusic() {
        val playing = music.state.value.media?.item ?: return
        val from = (audioOrigin?.screen as? Screen.Browser)?.sourceKey
        if (from != null && from != playing.handle.sourceKey) {
            _uiMessages.tryEmit("正在切换到 ${music.state.value.media?.source?.title.orEmpty()}")
        }
        openHistoryDirectory(playing.handle.sourceKey, playing.handle.path)
    }

    private fun leaveMusic() {
        if (_state.value.screen !is Screen.AudioPreview) return
        previewJob?.cancel()
        previewJob = null
        val origin = audioOrigin
        audioOrigin = null
        if (origin == null) return openLocal()
        val target = origin.screen
        if (target is Screen.Browser && target.sourceKey !in sources) return openNetworkHub()
        if (target is Screen.Browser && (origin.refresh || _state.value.browser.loading)) {
            navigationJob = viewModelScope.launch {
                openBrowser(target.sourceKey, target.path, explicitFocusAnchor = origin.anchor, forceFocusContent = true)
            }
            return
        }
        _state.update {
            it.copy(
                screen = target,
                focusAnchorPath = origin.anchor,
                focusBrowserContent = target is Screen.Browser && origin.anchor != null,
                browserEntryNonce = it.browserEntryNonce + 1,
                preview = PreviewState(),
                previewItems = emptyList(),
            )
        }
    }

    fun goBack() {
        navigationJob?.cancel()
        if (_state.value.screen is Screen.AudioPreview) return leaveMusic()
        navigateBack(_state.value, ::openNetworkHub, ::openLocal, { sourceKey, path, focusAnchor ->
            focusAnchor?.let { anchor ->
                viewModelScope.launch {
                    navigation.recordFocusAnchor(
                        sourceKey = sourceKey,
                        parentPath = path,
                        childPath = anchor,
                        updatedAtMillis = System.currentTimeMillis(),
                    )
                }
            }
            navigationJob = viewModelScope.launch { openBrowser(sourceKey, path, explicitFocusAnchor = focusAnchor) }
        }) { state ->
            val screen = _state.value.screen
            if (screen is Screen.ImageViewer) {
                viewModelScope.launch {
                    navigation.recordFocusAnchor(
                        sourceKey = screen.sourceKey,
                        parentPath = screen.path.substringBeforeLast('/', ""),
                        childPath = screen.path,
                        updatedAtMillis = System.currentTimeMillis(),
                    )
                }
            }
            restoreImagePreview(
                state = state,
                cancelPreview = {
                    previewJob?.cancel()
                    previewJob = null
                    imagePreviewThumbnail?.let(::releaseThumbnail)
                    imagePreviewThumbnail = null
                },
                restore = { _state.value = it },
            )
        }
    }

    private fun prepareImage(item: FileItem, items: List<FileItem>) {
        val source = sources[item.handle.sourceKey] ?: return showError("文件源不存在")
        recordFileOpen(item, source.title)
        val screen = Screen.ImageViewer(item.handle.sourceKey, item.handle.path, item.name)
        val previous = _state.value
        val directory = item.handle.path.substringBeforeLast('/', "")
        val sameDirectory = previous.screen is Screen.ImageViewer && previous.screen.sourceKey == screen.sourceKey &&
            previous.screen.path.substringBeforeLast('/', "") == directory
        viewModelScope.launch {
            navigation.recordFocusAnchor(
                sourceKey = item.handle.sourceKey,
                parentPath = directory,
                childPath = item.handle.path,
                updatedAtMillis = System.currentTimeMillis(),
            )
        }
        if (!sameDirectory) previewJob?.cancel()
        if (imagePreviewThumbnail != item) {
            imagePreviewThumbnail?.let(::releaseThumbnail)
            val held = prepareImageThumbnailWork(
                key = thumbKey(item),
                cancelOtherRequests = _state.value.screen !is Screen.ImageViewer,
                requestThumbnailWork = { requestThumbnailWork(item) },
                cancelAllExcept = thumbnailRequests::cancelAllExcept,
            )
            imagePreviewThumbnail = item.takeIf { held }
        }
        _state.update {
            it.copy(
                screen = screen,
                previewItems = items,
                preview = PreviewState(
                    image = loadImageModel(source, item),
                    imageOptions = previous.preview.imageOptions.takeIf { sameDirectory },
                ),
            )
        }
        if (sameDirectory) return
        previewJob = viewModelScope.launch {
            val options = try {
                imageReading.load(item.handle)
            } catch (_: SQLiteException) {
                _uiMessages.tryEmit("无法读取本目录的阅读设置")
                ImageReadingOptions()
            }
            fun isCurrent(state: MainUiState): Boolean {
                val visible = state.screen as? Screen.ImageViewer ?: return false
                return visible.sourceKey == screen.sourceKey && visible.path.substringBeforeLast('/', "") == directory
            }
            _state.update { if (isCurrent(it)) it.copy(preview = it.preview.copy(imageOptions = options)) else it }
            // 从跨目录搜索结果进入时补齐同目录图片，不阻塞指定页显示。
            if (items.size == 1 && previous.browser.items.none { it.handle == item.handle }) {
                val siblings = mediaDirectoryItems(source, item, previous.browser.items, items)
                val ordered = previewItems(siblings, previous.browserSort, item)
                _state.update { if (isCurrent(it)) it.copy(previewItems = ordered) else it }
            }
        }
    }

    fun setImageReadingOptions(options: ImageReadingOptions) {
        val current = _state.value
        val file = current.preview.image?.item?.handle ?: return
        if (current.preview.imageOptions == null || current.preview.imageOptions == options) return
        _state.update { it.copy(preview = it.preview.copy(imageOptions = options)) }
        viewModelScope.launch {
            try {
                imageReading.save(file, options)
            } catch (_: SQLiteException) {
                _uiMessages.tryEmit("无法保存本目录的阅读设置")
            }
        }
    }

    private fun recordFileOpen(item: FileItem, sourceTitle: String) {
        val openedAtMillis = System.currentTimeMillis()
        viewModelScope.launch {
            try {
                history.record(item, sourceTitle, openedAtMillis)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w("FileOpenHistory", "Unable to record file open: ${error.javaClass.simpleName}")
            }
        }
    }

    private fun prepareText(item: FileItem) {
        val handle = item.handle
        val source = sources[handle.sourceKey] ?: return showError("文件源不存在")
        val screen = Screen.TextPreview(handle.sourceKey, handle.path, item.name)
        val media = StreamingMedia(source, item)
        val reader = ReaderController(media, reading, textSettings)
        previewJob?.cancel()
        _state.update { it.copy(screen = screen, preview = PreviewState(reader = reader, media = media)) }
        previewJob = viewModelScope.launch {
            reader.run {
                if (_state.value.preview.reader === reader) recordFileOpen(item, source.title)
            }
        }
    }

    private fun prepareVideo(item: FileItem, items: List<FileItem>) {
        val source = sources[item.handle.sourceKey] ?: return showError("文件源不存在")
        cancelThumbnailRequests()
        browserMetadataJob?.cancel()
        searchJob?.cancel()
        recordFileOpen(item, source.title)
        val screen: Screen = Screen.VideoPreview(item.handle.sourceKey, item.handle.path, item.name)
        viewModelScope.launch {
            navigation.recordFocusAnchor(
                sourceKey = item.handle.sourceKey,
                parentPath = item.handle.path.substringBeforeLast('/', ""),
                childPath = item.handle.path,
                updatedAtMillis = System.currentTimeMillis(),
            )
        }
        val media = StreamingMedia(source, item)
        val browserItems = _state.value.browser.items
        val inBrowserDir = browserItems.any { it.handle == item.handle }
        val immediateSubMatches = if (inBrowserDir) matchVideoSubtitles(item, browserItems) else emptyList()
        val immediateAudioMatches = if (inBrowserDir) matchVideoAudio(item, browserItems) else emptyList()
        val auxSource = thumbnailSources[item.handle.sourceKey] ?: source
        val rememberPosition = _state.value.rememberVideoPosition
        val positionKey = thumbKey(item)
        val cachedPositionMs = if (!rememberPosition) {
            0L
        } else {
            videoPositionCache[positionKey]
                ?.takeIf { it.size == item.size && it.modifiedAtMillis == item.modifiedAtMillis }
                ?.positionMs
        }
        val wasInVideoPreview = _state.value.screen is Screen.VideoPreview
        previewJob?.cancel()
        if (cachedPositionMs != null) {
            _state.update {
                it.copy(
                    screen = screen,
                    previewItems = items,
                    preview = PreviewState(
                        media = media,
                        videoSubtitleMatches = immediateSubMatches,
                        videoAudioMatches = immediateAudioMatches,
                        videoPositionMs = cachedPositionMs,
                    ),
                )
            }
        } else {
            _state.update {
                it.copy(
                    screen = screen,
                    previewItems = items,
                    preview = if (wasInVideoPreview) it.preview else PreviewState(loading = true),
                )
            }
        }
        previewJob = viewModelScope.launch {
            if (cachedPositionMs == null) {
                if (source is SmbFileSource) {
                    launch { source.warmUp(item.handle.path) }
                }
                val positionMs = try {
                    videoPositionMutex.withLock {
                        if (_state.value.rememberVideoPosition) videoPositions.positionFor(item) else 0L
                    }
                } catch (error: SQLiteException) {
                    Log.w("MainViewModel", "无法读取视频播放位置", error)
                    0L
                }
                videoPositionCache[positionKey] = CachedVideoPosition(item.size, item.modifiedAtMillis, positionMs)
                _state.update {
                    if (it.screen != screen) it else it.copy(
                        preview = PreviewState(
                            media = media,
                            videoSubtitleMatches = immediateSubMatches,
                            videoAudioMatches = immediateAudioMatches,
                            videoPositionMs = if (it.rememberVideoPosition) positionMs else 0L,
                        ),
                    )
                }
            }
            val siblings = mediaDirectoryItems(auxSource, item, browserItems, items)
            val subMatches = if (inBrowserDir) immediateSubMatches else matchVideoSubtitles(item, siblings)
            val audioMatches = if (inBrowserDir) immediateAudioMatches else matchVideoAudio(item, siblings)
            if (_state.value.screen == screen && (!inBrowserDir || subMatches != immediateSubMatches || audioMatches != immediateAudioMatches)) {
                _state.update {
                    it.copy(
                        previewItems = if (inBrowserDir) it.previewItems else previewItems(siblings, it.browserSort, item),
                        preview = it.preview.copy(
                            videoSubtitleMatches = subMatches,
                            videoAudioMatches = audioMatches,
                        ),
                    )
                }
            }
            val subtitle = subMatches.firstNotNullOfOrNull { (file) ->
                try {
                    LoadedVideoSubtitle(file, readVideoSubtitle(auxSource, file.handle.path))
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    null
                }
            }
            if (subtitle != null && _state.value.screen == screen) {
                _state.update { it.copy(preview = it.preview.copy(videoSubtitle = subtitle)) }
            }
        }
    }

    private fun showMusic(selection: AudioSelection, anchor: String?) {
        val (media, queue) = selection
        val item = media.item
        val screen = Screen.AudioPreview(item.handle.sourceKey, item.handle.path, item.name)
        val current = _state.value
        if (current.screen is Screen.AudioPreview && current.preview.media == media && current.previewItems == queue) return
        if (current.screen !is Screen.AudioPreview) {
            audioOrigin = when (val from = current.screen) {
                is Screen.Browser, Screen.Network, Screen.RecycleBin -> AudioOrigin(from, anchor ?: current.focusAnchorPath)
                is Screen.ImageViewer -> AudioOrigin(Screen.Browser(from.sourceKey, historyParentPath(from.path)), from.path, true)
                is Screen.TextPreview -> AudioOrigin(Screen.Browser(from.sourceKey, historyParentPath(from.path)), from.path, true)
                is Screen.VideoPreview -> AudioOrigin(Screen.Browser(from.sourceKey, historyParentPath(from.path)), from.path, true)
                is Screen.AudioPreview -> null
            }
            cancelThumbnailRequests()
            browserMetadataJob?.cancel()
        }
        val browserItems = current.browser.items
        val cachedCover = current.thumbnails[thumbKey(item)] ?: thumbnails.peekCachedFile(item)
        previewJob?.cancel()
        _state.update {
            it.copy(
                screen = screen,
                previewItems = queue,
                preview = PreviewState(media = media, cover = cachedCover, lyricsLoading = true),
            )
        }
        previewJob = viewModelScope.launch {
            val source = awaitSource(item.handle.sourceKey) ?: return@launch
            val auxSource = thumbnailSources[item.handle.sourceKey] ?: source
            val siblings = mediaDirectoryItems(auxSource, item, browserItems, queue)
            coroutineScope {
                if (cachedCover == null) {
                    launch {
                        try {
                            val cover = thumbnails.thumbnailFile(auxSource, item)
                            if (cover != null && _state.value.screen == screen) {
                                _state.update { it.copy(preview = it.preview.copy(cover = cover)) }
                            }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            // 封面失败不影响播放
                        }
                    }
                }
                launch {
                    // 歌词异常不写入 preview.error，按无歌词处理。
                    val lyrics = try {
                        val lrcName = "${item.name.substringBeforeLast('.', item.name)}.lrc"
                        audioLyrics.load(auxSource, item, siblings.firstOrNull { it.name.equals(lrcName, ignoreCase = true) })
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        null
                    }
                    if (_state.value.screen == screen) {
                        _state.update {
                            it.copy(
                                preview = it.preview.copy(
                                    timedText = lyrics?.cues.orEmpty(),
                                    lyricsLoading = false,
                                    lyricsSource = lyrics?.source?.label?.takeIf { label -> label.isNotBlank() },
                                ),
                            )
                        }
                    }
                }
            }
        }
    }

    private fun showError(message: String) {
        _state.update { it.copy(browser = it.browser.copy(error = message)) }
    }

    private fun readable(e: Throwable): String = e.message ?: "操作失败"

    private fun queueThumbnail(key: String, file: File) {
        pendingThumbnails[key] = file
        if (thumbnailBatchJob?.isActive == true) return
        thumbnailBatchJob = viewModelScope.launch {
            delay(16)
            val batch = pendingThumbnails.toMap()
            pendingThumbnails.clear()
            _state.update { state -> state.copy(thumbnails = state.thumbnails + batch) }
        }
    }

    private fun cancelThumbnailRequests() {
        imagePreviewThumbnail = null
        thumbnailRequests.cancelAll()
        clearThumbnailBatch()
    }

    private fun clearThumbnailBatch() {
        thumbnailBatchJob?.cancel()
        thumbnailBatchJob = null
        pendingThumbnails.clear()
    }

    override fun onCleared() {
        music.close()
        navigationJob?.cancel()
        browserJob?.cancel()
        previewJob?.cancel()
        cancelThumbnailRequests()
        val oldSources = sources.values.filterIsInstance<SmbFileSource>()
        val oldThumbnailSources = thumbnailSources.values.filterIsInstance<SmbFileSource>()
        Dispatchers.IO.dispatch(EmptyCoroutineContext) {
            oldSources.forEach(SmbFileSource::close)
            oldThumbnailSources.forEach(SmbFileSource::close)
        }
        super.onCleared()
    }

    private data class CachedPreviewMetadata(
        val metadata: PreviewMetadata,
        val textSnippet: String?,
    )

    private data class CachedVideoPosition(
        val size: Long?,
        val modifiedAtMillis: Long?,
        val positionMs: Long,
    )

    companion object {
        private const val PREVIEW_METADATA_CACHE_LIMIT = 256
        private val PREVIEW_METADATA_KINDS = setOf(FileKind.Image, FileKind.Audio, FileKind.Video, FileKind.Text)
        fun thumbKey(item: FileItem): String = item.cacheKey()
    }

}
