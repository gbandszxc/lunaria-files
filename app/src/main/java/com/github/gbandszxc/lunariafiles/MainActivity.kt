package com.github.gbandszxc.lunariafiles

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager.TaskDescription
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.annotation.OptIn
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil3.ImageLoader
import coil3.SingletonImageLoader
import com.github.gbandszxc.lunariafiles.browser.BrowserActivity
import com.github.gbandszxc.lunariafiles.browser.BrowserContracts
import com.github.gbandszxc.lunariafiles.browser.LocalHtmlProxyServer
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.data.UnsupportedPackageContents
import com.github.gbandszxc.lunariafiles.data.cleanInterruptedPackageDownload
import com.github.gbandszxc.lunariafiles.data.isValidDirectoryName
import com.github.gbandszxc.lunariafiles.data.persistence.canManageLocalFiles
import com.github.gbandszxc.lunariafiles.domain.FileSourceImageFetcher
import com.github.gbandszxc.lunariafiles.domain.ImageModelKeyer
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.playback.MusicPlaybackService
import com.github.gbandszxc.lunariafiles.playback.canTurnScreenOff
import com.github.gbandszxc.lunariafiles.playback.screenOffPermissionIntent
import com.github.gbandszxc.lunariafiles.playback.track
import com.github.gbandszxc.lunariafiles.ui.browser.BrowserScreen
import com.github.gbandszxc.lunariafiles.ui.browser.FileBusyDialog
import com.github.gbandszxc.lunariafiles.ui.browser.FileCancelButton
import com.github.gbandszxc.lunariafiles.ui.browser.FileClipboardDialog
import com.github.gbandszxc.lunariafiles.ui.browser.FileDialogText
import com.github.gbandszxc.lunariafiles.ui.browser.FileInputDialog
import com.github.gbandszxc.lunariafiles.ui.browser.PackageDownloadDialog
import com.github.gbandszxc.lunariafiles.ui.browser.RecycleBinScreen
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvActionTone
import com.github.gbandszxc.lunariafiles.ui.components.TvDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvHintHost
import com.github.gbandszxc.lunariafiles.ui.components.TvHintState
import com.github.gbandszxc.lunariafiles.ui.components.rememberTvHintState
import com.github.gbandszxc.lunariafiles.ui.components.rememberUpdateCheck
import com.github.gbandszxc.lunariafiles.ui.main.MainDockLayout
import com.github.gbandszxc.lunariafiles.ui.music.LibraryRequest
import com.github.gbandszxc.lunariafiles.ui.music.MusicLibraryDialog
import com.github.gbandszxc.lunariafiles.ui.preview.AudioPlayerActions
import com.github.gbandszxc.lunariafiles.ui.preview.AudioPreview
import com.github.gbandszxc.lunariafiles.ui.preview.ImageViewer
import com.github.gbandszxc.lunariafiles.ui.preview.TextPreview
import com.github.gbandszxc.lunariafiles.ui.preview.VideoPreview
import com.github.gbandszxc.lunariafiles.ui.theme.LocalAppShortcuts
import com.github.gbandszxc.lunariafiles.ui.theme.TvDisplayScale
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvTheme
import com.github.gbandszxc.lunariafiles.viewmodel.MainUiState
import com.github.gbandszxc.lunariafiles.viewmodel.MainViewModel
import com.github.gbandszxc.lunariafiles.viewmodel.Screen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private data class PackageDownload(val name: String, val percent: Int? = null, val cancelling: Boolean = false)

    private val viewModel by viewModels<MainViewModel>()
    private var lastGrantedMediaPermissions: Set<String>? = null
    private var lastBackPressedAt = 0L
    private var localAccessPrompt by mutableStateOf(false)
    private var pendingLocalAction: (() -> Unit)? = null
    private var pendingPackageInstall: FileItem? = null
    private var packageInstallJob: Job? = null
    private val packageDownload = MutableStateFlow<PackageDownload?>(null)

    /** Activity 级一次性提示（退出确认等），由 Compose 中的 TvHintHost 展示。 */
    private val uiMessages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    private val screenOffPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (!canTurnScreenOff()) uiMessages.tryEmit("未授权息屏，到时将停止播放并退出")
    }
    private val mediaPermissionsLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        lastGrantedMediaPermissions = grantedMediaPermissions()
        viewModel.onMediaPermissionsChanged()
    }
    private val legacyWritePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        finishLocalAccessRequest()
    }
    private val fileAccessSettings = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        finishLocalAccessRequest()
    }
    private val packageInstallSettings = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val item = pendingPackageInstall ?: return@registerForActivityResult
        pendingPackageInstall = null
        if (canInstallPackages()) startPackageInstall(item)
        else uiMessages.tryEmit("请允许 Lunaria Files 安装未知应用后重试")
    }
    private val historyLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val selection = FileOpenHistoryActivity.parseResult(result.data) ?: return@registerForActivityResult
        when (selection.action) {
            HistoryAction.OpenFile -> if (selection.musicQuery != null) {
                viewModel.playMusicHistory(selection.sourceKey, selection.path, selection.musicQuery)
            } else {
                viewModel.openHistoryItem(selection.sourceKey, selection.path, selection.name, selection.asText)
            }
            HistoryAction.OpenDirectory -> viewModel.openHistoryDirectory(selection.sourceKey, selection.path)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching { ResourcesCompat.getFont(applicationContext, R.font.misans_regular) }
            runCatching { ResourcesCompat.getFont(applicationContext, R.font.misans_semibold) }
            runCatching { ResourcesCompat.getFont(applicationContext, R.font.misans_bold) }
            warmUpVideoCodecs()
        }
        lifecycleScope.launch { cleanInterruptedPackageDownload(applicationContext) }
        val appName = getString(R.string.app_name)
        @Suppress("DEPRECATION")
        val taskDescription = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            TaskDescription.Builder().setLabel(appName).build()
        } else {
            TaskDescription(appName)
        }
        setTaskDescription(taskDescription)
        SingletonImageLoader.setSafe { context ->
            ImageLoader.Builder(context).diskCache { null }.components {
                add(ImageModelKeyer())
                add(FileSourceImageFetcher.Factory())
            }.build()
        }
        setContent {
            TvTheme {
                val state by viewModel.state.collectAsState()
                val music = viewModel.music
                val management = viewModel.fileManagement
                val fileState by management.state.collectAsState()
                var clipboardOpen by remember { mutableStateOf(false) }
                var libraryRequest by remember { mutableStateOf<LibraryRequest?>(null) }
                var createFolderTarget by remember { mutableStateOf<Screen.Browser?>(null) }
                LaunchedEffect(state.screen, fileState.recycleSettings.enabled) {
                    if (state.screen == Screen.RecycleBin && !fileState.recycleSettings.enabled) viewModel.openLocal()
                }
                val audioActions = remember(music) {
                    AudioPlayerActions(
                        onPrevious = music::previous,
                        onNext = music::next,
                        onTogglePlayPause = music::toggle,
                        onSeek = music::seek,
                        onCyclePlayMode = music::cycleMode,
                        onStartSleepTimer = music::startTimer,
                        onCancelSleepTimer = music::cancelTimer,
                        onBack = viewModel::goBack,
                        onStopAndExit = music::stop,
                        onLocate = viewModel::locateMusic,
                        onToggleFavorite = music::toggleFavorite,
                        onChoosePlaylist = {
                            music.state.value.track()?.let { libraryRequest = LibraryRequest(it) }
                        },
                        onOpenLibrary = { libraryRequest = LibraryRequest() },
                        onRequestScreenOff = ::requestScreenOff,
                    )
                }
                val immersivePreviewVisible = state.screen is Screen.ImageViewer || state.screen is Screen.VideoPreview ||
                    state.screen is Screen.TextPreview
                LaunchedEffect(state.screen) { lastBackPressedAt = 0L }
                LaunchedEffect(immersivePreviewVisible) {
                    WindowCompat.setDecorFitsSystemWindows(window, !immersivePreviewVisible)
                    WindowCompat.getInsetsController(window, window.decorView).apply {
                        if (immersivePreviewVisible) {
                            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                            hide(WindowInsetsCompat.Type.systemBars())
                        } else {
                            show(WindowInsetsCompat.Type.navigationBars())
                        }
                    }
                }
                // 持久化比例到位前只显示主题底色，避免首帧按 100% 组合后再缩放。
                TvDisplayScale(fontScale = state.fontScale) {
                    CompositionLocalProvider(LocalAppShortcuts provides state.shortcuts) {
                    BackHandler(onBack = viewModel::goBack)
                    val hint = rememberTvHintState()
                    rememberUpdateCheck(hint, checkOnLaunch = savedInstanceState == null)
                    LaunchedEffect(Unit) { uiMessages.collect { hint.show(it) } }
                    LaunchedEffect(Unit) { viewModel.uiMessages.collect { hint.show(it) } }
                    LaunchedEffect(Unit) {
                        viewModel.htmlBrowserRequests.collect { media ->
                            openMediaInWebBrowser(media)
                        }
                    }
                    Box(Modifier.fillMaxSize()) {
                        when (val screen = state.screen) {
                            is Screen.Browser, Screen.Network, Screen.RecycleBin -> {
                                val createFolderAction = (screen as? Screen.Browser)
                                    ?.takeIf(management::canCreateDirectory)
                                    ?.let { target ->
                                        { withLocalAccess(target.sourceKey == "local") { createFolderTarget = target } }
                                    }
                                MainDockLayout(
                                    currentPath = (screen as? Screen.Browser)?.path.orEmpty(),
                                    networkSelected = screen is Screen.Network || (screen is Screen.Browser && screen.sourceKey.startsWith("smb:")),
                                    showNetworkHub = screen is Screen.Network,
                                    connections = state.smbConnections,
                                    onLocal = viewModel::openLocal,
                                    onNetwork = viewModel::openNetwork,
                                    onOpenSmb = viewModel::openSmb,
                                    onNetworkHub = viewModel::openNetworkHub,
                                    onConnections = { startActivity(Intent(this@MainActivity, ConnectionManagementActivity::class.java)) },
                                    onMusic = { libraryRequest = LibraryRequest() },
                                    onHistory = { historyLauncher.launch(Intent(this@MainActivity, FileOpenHistoryActivity::class.java)) },
                                    onSettings = { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) },
                                    browserViewMode = if (screen is Screen.Browser) state.browserViewMode else null,
                                    onToggleView = viewModel::toggleBrowserViewMode,
                                    onRefresh = viewModel::refresh,
                                    onBack = viewModel::goBack,
                                    browserSort = state.browserSort,
                                    onSortChange = viewModel::setBrowserSort,
                                    browserSearchQuery = state.browserSearchQuery,
                                    onSearchQueryChange = viewModel::setBrowserSearchQuery,
                                    onSystemBack = { if (screen == Screen.RecycleBin) viewModel.goBack() else confirmExit() },
                                    recycleSelected = screen == Screen.RecycleBin,
                                    onRecycle = viewModel::openRecycleBin.takeIf { fileState.recycleSettings.enabled },
                                    clipboardCount = fileState.clipboard.size,
                                    onClipboard = { clipboardOpen = true },
                                    onCreateFolder = createFolderAction,
                                    onOpenWebBrowser = { launchWebBrowserHome() }
                                        .takeIf { state.browserPluginEnabled && state.browserTopBarEntryEnabled },
                                    onOpenBrowserFromDock = { launchWebBrowserHome() }
                                        .takeIf { state.browserPluginEnabled },
                                    onToggleBrowserTopBarEntry = viewModel::setBrowserTopBarEntryEnabled
                                        .takeIf { state.browserPluginEnabled },
                                    onOpenPluginSettings = {
                                        startActivity(
                                            Intent(this@MainActivity, SettingsActivity::class.java)
                                                .putExtra(SettingsActivity.EXTRA_INITIAL_SECTION, SettingsActivity.SECTION_PLUGINS),
                                        )
                                    },
                                ) { focusNavigation ->
                                    if (screen is Screen.Browser) {
                                        // 目录/来源切换时重建浏览器面板：列表滚动状态以锚点初始值重建，
                                        // 避免沿用上一个目录的滚动位置导致首帧闪烁或错误定位。
                                        key(screen.sourceKey, screen.path, state.browserEntryNonce) {
                                            BrowserScreen(
                                                path = screen.path,
                                                canNavigateUp = screen.sourceKey != "local" || screen.path.isNotBlank(),
                                                navigation = focusNavigation,
                                                state = state.browser,
                                                thumbnails = state.thumbnails,
                                                viewMode = state.browserViewMode,
                                                sort = state.browserSort,
                                                searchQuery = state.browserSearchQuery,
                                                searchItems = state.browserSearchItems,
                                                searchLoading = state.browserSearchLoading,
                                                previewMetadata = state.browserPreviewMetadata,
                                                focusAnchorPath = state.focusAnchorPath,
                                                onOpen = viewModel::openItem,
                                                onNavigateUp = viewModel::goBack,
                                                onOpenPath = viewModel::openEnteredPath,
                                                onSortChange = viewModel::setBrowserSort,
                                                onSearchQueryChange = viewModel::setBrowserSearchQuery,
                                                onPreviewMetadataRequest = viewModel::requestBrowserPreviewMetadata,
                                                onThumbnailVisible = viewModel::requestThumbnail,
                                                onThumbnailHidden = viewModel::releaseThumbnail,
                                                management = management,
                                                managementTarget = screen,
                                                recycleLocal = fileState.recycleSettings.retainDeletedFiles,
                                                onLocalAccess = ::withLocalAccess,
                                                onInstallPackage = ::requestPackageInstall,
                                                onCreateFolder = createFolderAction,
                                                forceFocusContent = state.focusBrowserContent,
                                                browserPluginEnabled = state.browserPluginEnabled,
                                                onOpenAsWebPage = viewModel::openHtmlInBrowser,
                                                onOpenAsText = viewModel::openHtmlAsText,
                                            )
                                        }
                                    } else if (screen == Screen.RecycleBin) {
                                        RecycleBinScreen(
                                            navigation = focusNavigation,
                                            loading = fileState.recycleLoading,
                                            entries = fileState.recycleEntries,
                                            days = fileState.recycleSettings.days,
                                            onBack = viewModel::goBack,
                                            onRestore = { entry -> withLocalAccess(true) { management.restore(entry) } },
                                            onDelete = { entry -> withLocalAccess(true) { management.deleteRecycled(entry) } },
                                        )
                                    }
                                }
                            }
                            is Screen.ImageViewer -> ImageViewer(
                                name = screen.name,
                                selectedPath = screen.path,
                                state = state.preview,
                                images = state.previewItems,
                                thumbnails = state.thumbnails,
                                sort = state.browserSort,
                                onReadingOptionsChange = viewModel::setImageReadingOptions,
                                preloadCount = state.imagePreloadCount,
                                onPrevious = { viewModel.movePreviewItem(-1) },
                                onNext = { viewModel.movePreviewItem(1) },
                                onSelect = viewModel::selectPreviewItem,
                                onThumbnailVisible = viewModel::requestThumbnail,
                                onThumbnailHidden = viewModel::releaseThumbnail,
                                onBack = viewModel::goBack,
                            )
                            is Screen.TextPreview -> TextPreview(
                                name = screen.name,
                                state = state.preview,
                                onBack = viewModel::goBack,
                                onOpenWebPage = if (state.browserPluginEnabled) {
                                    { media -> lifecycleScope.launch { openMediaInWebBrowser(media) } }
                                } else null,
                            )
                            is Screen.AudioPreview -> MusicPage(screen, state, audioActions, hint)
                            is Screen.VideoPreview -> VideoPreview(
                                name = screen.name,
                                selectedPath = screen.path,
                                state = state.preview,
                                videos = state.previewItems,
                                onPrevious = { viewModel.movePreviewItem(-1) },
                                onNext = { viewModel.movePreviewItem(1) },
                                onSelect = viewModel::selectPreviewItem,
                                onBack = viewModel::goBack,
                                onRetry = viewModel::retryPreview,
                                seekStepSeconds = state.seekStepSeconds,
                                decoderPreference = state.videoDecoderPreference,
                                playMode = state.videoPlayMode,
                                onPlayModeChange = viewModel::setVideoPlayMode,
                                onSavePosition = if (state.rememberVideoPosition) viewModel::saveVideoPosition else null,
                            )
                        }
                        libraryRequest?.let { request ->
                            MusicLibraryDialog(
                                request = request,
                                library = music.library,
                                playback = music.state,
                                hasDirectoryTracks = state.screen is Screen.Browser && state.browser.items.any { it.kind == FileKind.Audio },
                                onDismiss = { libraryRequest = null },
                                onResume = { viewModel.returnToMusic() },
                                onToggle = music::toggle,
                                onStop = music::stop,
                                onDirectory = viewModel::playMusicDirectory,
                                onPlay = viewModel::playMusicCollection,
                                onHistory = {
                                    historyLauncher.launch(Intent(this@MainActivity, FileOpenHistoryActivity::class.java)
                                        .putExtra(FileOpenHistoryActivity.EXTRA_MUSIC, true))
                                },
                                onMessage = { hint.show(it) },
                            )
                        }
                        if (clipboardOpen) {
                            val target = (state.screen as? Screen.Browser)?.takeIf(management::canPaste)
                            val sourceLabel = if (target?.sourceKey == "local") "本机" else "网络"
                            FileClipboardDialog(
                                entries = fileState.clipboard,
                                destination = target?.let { listOf(sourceLabel, it.path).filter(String::isNotEmpty).joinToString(" / ") },
                                onDismiss = { clipboardOpen = false },
                                onPaste = { handles ->
                                    if (target != null) {
                                        val local = target.sourceKey == "local" || handles.any { it.sourceKind == SourceKind.Local }
                                        withLocalAccess(local) { management.paste(target, handles) }
                                    }
                                },
                            )
                        }
                        createFolderTarget?.let { target ->
                            FileInputDialog(
                                title = "新建文件夹",
                                label = "文件夹名称",
                                placeholder = "输入文件夹名称",
                                action = "创建",
                                icon = TvIcons.FolderPlus,
                                focusInput = true,
                                onDismiss = { createFolderTarget = null },
                                onSubmit = { name ->
                                    createFolderTarget = null
                                    management.createDirectory(target, name)
                                },
                                valid = ::isValidDirectoryName,
                            )
                        }
                        fileState.busy?.let { FileBusyDialog(it) }
                        if (fileState.busy == null) fileState.password?.let { prompt ->
                            FileInputDialog(
                                title = "输入压缩包密码",
                                label = "密码",
                                action = "解压",
                                message = if (prompt.incorrect) "密码不正确，请重试。" else prompt.item.name,
                                keyboard = KeyboardType.Password,
                                onDismiss = management::dismissPassword,
                                onSubmit = management::answerPassword,
                                valid = String::isNotEmpty,
                            )
                        }
                        if (localAccessPrompt) {
                            val cancelFocus = remember { FocusRequester() }
                            TvDialog(true, ::cancelLocalAccess, "本机文件访问", icon = TvIcons.HardDrive, content = {
                                FileDialogText("操作本机文件需要授权访问所有文件。")
                                LaunchedEffect(Unit) { cancelFocus.requestFocus() }
                            }, actions = {
                                FileCancelButton(::cancelLocalAccess, cancelFocus)
                                TvActionButton(
                                    icon = TvIcons.Check,
                                    label = "前往授权",
                                    tone = TvActionTone.Primary,
                                    labelMode = TvLabelMode.Always,
                                    onClick = ::launchLocalAccess,
                                )
                            })
                        }
                        val download by packageDownload.collectAsState()
                        download?.let {
                            PackageDownloadDialog(it.name, it.percent, it.cancelling) {
                                packageDownload.update { current -> current?.copy(cancelling = true) }
                                packageInstallJob?.cancel()
                            }
                        }
                        if (state.screen !is Screen.AudioPreview) TvHintHost(
                            state = hint,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 24.dp)
                                .zIndex(10f),
                        )
                    }
                    }
                }
            }
        }
        if (savedInstanceState == null) {
            requestMissingMediaPermissions()
            handleIncomingIntent(intent)
        }
    }

    // 进度每 250ms 更新一次，订阅仅在播放页可见时生效，避免触发全局导航与弹层重组。
    @Composable
    private fun MusicPage(screen: Screen.AudioPreview, state: MainUiState, actions: AudioPlayerActions, hint: TvHintState) {
        val playback by viewModel.music.state.collectAsStateWithLifecycle()
        AudioPreview(
            name = screen.name,
            selectedPath = screen.path,
            state = state.preview,
            audio = playback,
            tracks = state.previewItems,
            onSelectTrack = viewModel::selectPreviewItem,
            actions = actions,
            hint = hint,
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            MusicPlaybackService.SHOW_PLAYER -> viewModel.returnToMusic(allowRestore = false)
            BrowserContracts.ACTION_OPEN_HTML_AS_TEXT -> {
                val sourceKey = intent.getStringExtra(BrowserContracts.EXTRA_SOURCE_KEY).orEmpty()
                val filePath = intent.getStringExtra(BrowserContracts.EXTRA_FILE_PATH).orEmpty()
                val fileName = intent.getStringExtra(BrowserContracts.EXTRA_FILE_NAME)
                    ?: filePath.substringAfterLast('/')
                if (sourceKey.isNotBlank() && filePath.isNotBlank()) {
                    viewModel.openHistoryItem(sourceKey, filePath, fileName, asText = true)
                }
            }
            BrowserContracts.ACTION_OPEN_DOWNLOADED_FILE -> {
                val sourceKey = intent.getStringExtra(BrowserContracts.EXTRA_SOURCE_KEY).orEmpty()
                val filePath = intent.getStringExtra(BrowserContracts.EXTRA_FILE_PATH).orEmpty()
                if (sourceKey.isNotBlank() && filePath.isNotBlank()) {
                    viewModel.openHistoryDirectory(sourceKey, filePath)
                }
            }
            BrowserContracts.ACTION_INSTALL_PACKAGE_FILE -> {
                val sourceKey = intent.getStringExtra(BrowserContracts.EXTRA_SOURCE_KEY).orEmpty()
                val filePath = intent.getStringExtra(BrowserContracts.EXTRA_FILE_PATH).orEmpty()
                val fileName = intent.getStringExtra(BrowserContracts.EXTRA_FILE_NAME)
                    ?: filePath.substringAfterLast('/')
                if (sourceKey.isNotBlank() && filePath.isNotBlank()) {
                    lifecycleScope.launch {
                        if (!viewModel.awaitSourceReady(sourceKey)) {
                            uiMessages.tryEmit("文件源不存在或尚未就绪")
                            return@launch
                        }
                        val kind = if (sourceKey == "local") SourceKind.Local else SourceKind.Smb
                        requestPackageInstall(
                            FileItem(
                                name = fileName,
                                handle = FileHandle(sourceKey, kind, filePath),
                                kind = FileKind.Other,
                                size = null,
                                modifiedAtMillis = null,
                            ),
                        )
                    }
                }
            }
        }
    }

    private fun launchWebBrowserHome() {
        startActivity(
            Intent(this, BrowserActivity::class.java).apply {
                action = BrowserContracts.ACTION_OPEN_BROWSER
            },
        )
    }

    private suspend fun openMediaInWebBrowser(media: StreamingMedia) {
        try {
            val session = withContext(Dispatchers.IO) {
                LocalHtmlProxyServer.registerSession(media.source, media.item.handle.path)
            }
            startActivity(
                Intent(this, BrowserActivity::class.java).apply {
                    action = BrowserContracts.ACTION_OPEN_HTML_SESSION
                    putExtra(BrowserContracts.EXTRA_URL, session.entryUrl)
                    putExtra(BrowserContracts.EXTRA_TITLE, media.item.name)
                    putExtra(BrowserContracts.EXTRA_SOURCE_KEY, media.item.handle.sourceKey)
                    putExtra(BrowserContracts.EXTRA_FILE_PATH, media.item.handle.path)
                    putExtra(BrowserContracts.EXTRA_FILE_NAME, media.item.name)
                },
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            uiMessages.tryEmit("无法在浏览器中打开此网页文件")
        }
    }

    private fun requestScreenOff() {
        if (canTurnScreenOff()) return
        try {
            screenOffPermission.launch(screenOffPermissionIntent())
        } catch (_: ActivityNotFoundException) {
            uiMessages.tryEmit("设备不支持息屏授权，到时将停止播放并退出")
        } catch (_: SecurityException) {
            uiMessages.tryEmit("设备限制了息屏授权，到时将停止播放并退出")
        }
    }

    override fun onResume() {
        super.onResume()
        val granted = grantedMediaPermissions()
        if (lastGrantedMediaPermissions?.let { it != granted } == true) viewModel.onMediaPermissionsChanged()
        lastGrantedMediaPermissions = granted
    }

    @OptIn(UnstableApi::class)
    private fun warmUpVideoCodecs() {
        val selector = MediaCodecSelector.DEFAULT
        val mimes = arrayOf(
            MimeTypes.VIDEO_H264,
            MimeTypes.VIDEO_H265,
            MimeTypes.VIDEO_AV1,
            MimeTypes.VIDEO_VP9,
            MimeTypes.AUDIO_AAC,
        )
        for (mime in mimes) {
            runCatching { selector.getDecoderInfos(mime, false, false) }
        }
    }

    private fun withLocalAccess(required: Boolean, action: () -> Unit) {
        if (!required || canManageLocalFiles(this)) {
            action()
        } else {
            pendingLocalAction = action
            localAccessPrompt = true
        }
    }

    private fun canInstallPackages(): Boolean =
        packageManager.canRequestPackageInstalls()

    private fun requestPackageInstall(item: FileItem) {
        if (packageInstallJob?.isActive == true || pendingPackageInstall != null) return
        if (canInstallPackages()) {
            startPackageInstall(item)
        } else {
            pendingPackageInstall = item
            try {
                packageInstallSettings.launch(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:$packageName".toUri()),
                )
            } catch (_: ActivityNotFoundException) {
                pendingPackageInstall = null
                uiMessages.tryEmit("此设备无法打开安装权限设置")
            }
        }
    }

    private fun startPackageInstall(item: FileItem) {
        packageInstallJob = lifecycleScope.launch {
            if (item.handle.sourceKind == SourceKind.Smb) {
                packageDownload.value = PackageDownload(item.name)
            } else {
                uiMessages.tryEmit("正在准备安装包…")
            }
            val message = try {
                val status = viewModel.fileManagement.installPackage(
                    item,
                    onDownloadProgress = { percent -> packageDownload.update { it?.copy(percent = percent) } },
                    confirm = {
                        packageDownload.value = null
                        startActivity(it)
                    },
                )
                when (status) {
                    PackageInstaller.STATUS_SUCCESS -> "安装成功"
                    PackageInstaller.STATUS_FAILURE_ABORTED -> "已取消安装"
                    PackageInstaller.STATUS_FAILURE_INVALID -> "安装包无效，请检查 APK 或分包是否完整"
                    PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "安装包与当前设备不兼容"
                    PackageInstaller.STATUS_FAILURE_CONFLICT -> "安装包与已安装的应用冲突"
                    PackageInstaller.STATUS_FAILURE_STORAGE -> "存储空间不足，无法安装"
                    PackageInstaller.STATUS_FAILURE_BLOCKED -> "系统阻止了安装，请检查安装权限"
                    else -> "安装失败，请检查安装包后重试"
                }
            } catch (cancelled: CancellationException) {
                if (packageDownload.value?.cancelling == true) uiMessages.tryEmit("已取消下载")
                throw cancelled
            } catch (error: UnsupportedPackageContents) {
                error.message.orEmpty()
            } catch (_: Exception) {
                val download = packageDownload.value
                if (download != null && download.percent != 100) {
                    "下载安装包失败，请检查网络连接和可用空间后重试"
                } else {
                    "无法读取安装包或启动系统安装器"
                }
            } finally {
                packageDownload.value = null
            }
            uiMessages.tryEmit(message)
        }
    }

    private fun cancelLocalAccess() {
        pendingLocalAction = null
        localAccessPrompt = false
    }

    @SuppressLint("InlinedApi")
    private fun launchLocalAccess() {
        localAccessPrompt = false
        if (Build.VERSION.SDK_INT < 30) {
            legacyWritePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        try {
            fileAccessSettings.launch(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, "package:$packageName".toUri()))
        } catch (_: ActivityNotFoundException) {
            try {
                fileAccessSettings.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            } catch (_: ActivityNotFoundException) {
                pendingLocalAction = null
                uiMessages.tryEmit("此设备无法打开文件访问授权设置")
            }
        }
    }

    private fun finishLocalAccessRequest() {
        val action = pendingLocalAction ?: return
        pendingLocalAction = null
        if (canManageLocalFiles(this)) action() else uiMessages.tryEmit("未授权本机文件访问")
    }

    private fun requestMissingMediaPermissions() {
        val granted = grantedMediaPermissions()
        lastGrantedMediaPermissions = granted
        missingMediaPermissions(Build.VERSION.SDK_INT, granted).takeIf(Array<String>::isNotEmpty)?.let(mediaPermissionsLauncher::launch)
    }

    private fun grantedMediaPermissions(): Set<String> = mediaPermissions(Build.VERSION.SDK_INT)
        .filterTo(mutableSetOf()) { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }

    private fun confirmExit() {
        val now = SystemClock.elapsedRealtime()
        if (isExitConfirmed(lastBackPressedAt, now)) {
            finish()
        } else {
            lastBackPressedAt = now
            uiMessages.tryEmit("再按一次返回退出应用")
        }
    }
}

internal fun shouldNavigateUp(path: String, contentFocused: Boolean): Boolean =
    path.isNotBlank() && contentFocused

internal fun isExitConfirmed(previousBackAt: Long, now: Long): Boolean =
    previousBackAt != 0L && now - previousBackAt in 0L..2_000L

@SuppressLint("InlinedApi")
internal fun mediaPermissions(sdkInt: Int): Array<String> = when {
    sdkInt >= 34 -> arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        Manifest.permission.READ_MEDIA_AUDIO,
    )
    sdkInt >= 33 -> arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.READ_MEDIA_AUDIO,
    )
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

@SuppressLint("InlinedApi")
internal fun missingMediaPermissions(sdkInt: Int, granted: Set<String>): Array<String> = buildList {
    if (sdkInt >= 34) {
        if (Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED !in granted) {
            if (Manifest.permission.READ_MEDIA_IMAGES !in granted) add(Manifest.permission.READ_MEDIA_IMAGES)
            if (Manifest.permission.READ_MEDIA_VIDEO !in granted) add(Manifest.permission.READ_MEDIA_VIDEO)
            if (isNotEmpty()) add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        }
        if (Manifest.permission.READ_MEDIA_AUDIO !in granted) add(Manifest.permission.READ_MEDIA_AUDIO)
    } else {
        addAll(mediaPermissions(sdkInt).filterNot(granted::contains))
    }
}.toTypedArray()
