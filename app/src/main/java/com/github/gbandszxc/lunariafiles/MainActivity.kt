package com.github.gbandszxc.lunariafiles

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil3.ImageLoader
import coil3.SingletonImageLoader
import com.github.gbandszxc.lunariafiles.domain.FileSourceImageFetcher
import com.github.gbandszxc.lunariafiles.domain.ImageModelKeyer
import com.github.gbandszxc.lunariafiles.ui.browser.BrowserScreen
import com.github.gbandszxc.lunariafiles.ui.components.TvHintHost
import com.github.gbandszxc.lunariafiles.ui.components.rememberTvHintState
import com.github.gbandszxc.lunariafiles.ui.components.rememberUpdateCheck
import com.github.gbandszxc.lunariafiles.ui.main.MainDockLayout
import com.github.gbandszxc.lunariafiles.ui.preview.AudioPlayerActions
import com.github.gbandszxc.lunariafiles.ui.preview.AudioPreview
import com.github.gbandszxc.lunariafiles.ui.preview.ImageViewer
import com.github.gbandszxc.lunariafiles.ui.preview.TextPreview
import com.github.gbandszxc.lunariafiles.ui.preview.VideoPreview
import com.github.gbandszxc.lunariafiles.ui.theme.TvDisplayScale
import com.github.gbandszxc.lunariafiles.ui.theme.TvTheme
import com.github.gbandszxc.lunariafiles.viewmodel.MainViewModel
import com.github.gbandszxc.lunariafiles.viewmodel.Screen
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collect

class MainActivity : ComponentActivity() {
    private val viewModel by viewModels<MainViewModel>()
    private var lastGrantedMediaPermissions: Set<String>? = null
    private var lastBackPressedAt = 0L

    /** Activity 级一次性提示（退出确认等），由 Compose 中的 TvHintHost 展示。 */
    private val uiMessages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    private val mediaPermissionsLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        lastGrantedMediaPermissions = grantedMediaPermissions()
        viewModel.onMediaPermissionsChanged()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SingletonImageLoader.setSafe { context ->
            ImageLoader.Builder(context).diskCache { null }.components {
                add(ImageModelKeyer())
                add(FileSourceImageFetcher.Factory())
            }.build()
        }
        setContent {
            TvTheme {
                val state by viewModel.state.collectAsState()
                val audio by viewModel.audioState.collectAsState()
                val audioActions = remember(viewModel) {
                    AudioPlayerActions(
                        onPrevious = viewModel::playPreviousAudio,
                        onNext = viewModel::playNextAudio,
                        onTogglePlayPause = viewModel::toggleAudioPlayPause,
                        onSeek = viewModel::seekAudio,
                        onCyclePlayMode = viewModel::cycleAudioPlayMode,
                        onStartSleepTimer = viewModel::startAudioSleepTimer,
                        onCancelSleepTimer = viewModel::cancelAudioSleepTimer,
                        onBack = viewModel::goBack,
                    )
                }
                val immersivePreviewVisible = state.screen is Screen.ImageViewer || state.screen is Screen.VideoPreview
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
                    BackHandler(onBack = viewModel::goBack)
                    val hint = rememberTvHintState()
                    rememberUpdateCheck(hint, checkOnLaunch = savedInstanceState == null)
                    LaunchedEffect(Unit) { uiMessages.collect { hint.show(it) } }
                    LaunchedEffect(Unit) { viewModel.uiMessages.collect { hint.show(it) } }
                    Box(Modifier.fillMaxSize()) {
                        when (val screen = state.screen) {
                            is Screen.Browser, Screen.Network -> MainDockLayout(
                                networkSelected = screen is Screen.Network || (screen is Screen.Browser && screen.sourceKey.startsWith("smb:")),
                                showNetworkHub = screen is Screen.Network,
                                connections = state.smbConnections,
                                onLocal = viewModel::openLocal,
                                onNetwork = viewModel::openNetwork,
                                onOpenSmb = viewModel::openSmb,
                                onNetworkHub = viewModel::openNetworkHub,
                                onConnections = { startActivity(Intent(this@MainActivity, ConnectionManagementActivity::class.java)) },
                                onHistory = { startActivity(Intent(this@MainActivity, FileOpenHistoryActivity::class.java)) },
                                onSettings = { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) },
                                browserViewMode = if (screen is Screen.Browser) state.browserViewMode else null,
                                onToggleView = viewModel::toggleBrowserViewMode,
                                onRefresh = viewModel::refresh,
                                onBack = viewModel::goBack,
                                browserSort = state.browserSort,
                                onSortChange = viewModel::setBrowserSort,
                                browserSearchQuery = state.browserSearchQuery,
                                onSearchQueryChange = viewModel::setBrowserSearchQuery,
                                onSystemBack = { confirmExit() },
                            ) { focusNavigation ->
                                if (screen is Screen.Browser) {
                                    // 目录/来源切换时重建浏览器面板：列表滚动状态以锚点初始值重建，
                                    // 避免沿用上一个目录的滚动位置导致首帧闪烁或错误定位。
                                    key(screen.sourceKey + screen.path) {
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
                                onPrevious = { viewModel.movePreviewItem(-1) },
                                onNext = { viewModel.movePreviewItem(1) },
                                onSelect = viewModel::selectPreviewItem,
                                onThumbnailVisible = viewModel::requestThumbnail,
                                onThumbnailHidden = viewModel::releaseThumbnail,
                                onBack = viewModel::goBack,
                            )
                            is Screen.TextPreview -> TextPreview(screen.name, state.preview, viewModel::goBack)
                            is Screen.AudioPreview -> AudioPreview(
                                name = screen.name,
                                selectedPath = screen.path,
                                state = state.preview,
                                audio = audio,
                                tracks = state.previewItems,
                                onSelectTrack = viewModel::selectPreviewItem,
                                actions = audioActions,
                            )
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
                            )
                        }
                        TvHintHost(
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
        if (savedInstanceState == null) requestMissingMediaPermissions()
    }

    override fun onResume() {
        super.onResume()
        val granted = grantedMediaPermissions()
        if (lastGrantedMediaPermissions?.let { it != granted } == true) viewModel.onMediaPermissionsChanged()
        lastGrantedMediaPermissions = granted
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
