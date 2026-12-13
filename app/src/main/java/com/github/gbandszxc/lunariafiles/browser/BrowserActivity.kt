package com.github.gbandszxc.lunariafiles.browser

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent as AndroidKeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.github.gbandszxc.lunariafiles.MainActivity
import com.github.gbandszxc.lunariafiles.R
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserNavMode
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserPluginOptions
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserUserAgent
import com.github.gbandszxc.lunariafiles.data.persistence.DisplaySettingsRepository
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutAction
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutBindings
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutSettingsRepository
import com.github.gbandszxc.lunariafiles.data.persistence.WebBrowserRepository
import com.github.gbandszxc.lunariafiles.data.persistence.WebSitePreferenceEntity
import com.github.gbandszxc.lunariafiles.ui.components.TvHintHost
import com.github.gbandszxc.lunariafiles.ui.components.rememberTvHintState
import com.github.gbandszxc.lunariafiles.ui.theme.LocalAppShortcuts
import com.github.gbandszxc.lunariafiles.ui.theme.LocalTvModalBlurController
import com.github.gbandszxc.lunariafiles.ui.theme.LocalTvMotionEnabled
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvDisplayScale
import com.github.gbandszxc.lunariafiles.ui.theme.TvMotion
import com.github.gbandszxc.lunariafiles.ui.theme.TvTheme
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 供阶段 2（光学光标/广告拦截/书签历史弹窗）、阶段 3（局域网手机协作）与阶段 4（视频嗅探/净化阅读/下载）
 * 无侵入接入的扩展钩子契约。
 */
internal interface BrowserExtensionHooks {
    val sniffedVideoCounts: StateFlow<Map<String, Int>>
    fun shouldInterceptRequest(tabId: String, webView: WebView, request: WebResourceRequest): WebResourceResponse? = null
    fun onCreateWindow(tabId: String, targetUrl: String?, isUserGesture: Boolean): Boolean = isUserGesture
    fun onPageFinished(tabId: String, url: String, title: String?) {}
    fun onDownloadStart(
        url: String,
        userAgent: String,
        contentDisposition: String,
        mimetype: String,
        contentLength: Long,
    ) {}
    fun onDispatchWebViewKeyEvent(event: AndroidKeyEvent): Boolean = false
    fun onOpenCompanion(tab: BrowserTabState) {}
    fun onOpenBookmarksManager() {}
    fun onOpenHistoryManager() {}
    fun onOpenSiteSettings(tab: BrowserTabState) {}
    fun onOpenDownloadsManager() {}
    fun onReadabilityClick(tab: BrowserTabState) {}
    fun onOpenSniffedVideo(tab: BrowserTabState) {}

    @Composable
    fun WebLayerOverlay(
        activeTab: BrowserTabState,
        effectiveNavMode: BrowserNavMode,
        controlsVisible: Boolean,
    ) {}
}

/**
 * 运行于独立 `:browser` 进程的 TV 网页浏览器容器：
 * - 严禁在本进程访问 `SmbFileSource`、`SmbConnectionRepository` 或 Keystore；
 * - 全屏横屏沉浸体验，启用硬件加速并抑制全局 `RenderEffect` 模糊以避免低端 TV GPU 掉帧。
 */
class BrowserActivity : ComponentActivity() {
    private val browserRepo by lazy { WebBrowserRepository(applicationContext) }
    private val displaySettings by lazy { DisplaySettingsRepository(applicationContext) }
    private val shortcutSettings by lazy { ShortcutSettingsRepository(applicationContext) }

    private val hintMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    private val sniffedVideoCountsFlow = MutableStateFlow<Map<String, Int>>(emptyMap())

    private var latestShortcuts: ShortcutBindings = ShortcutBindings.Default
    private var latestPluginOptions: BrowserPluginOptions = BrowserPluginOptions()
    private var latestSitePrefsByHost: Map<String, WebSitePreferenceEntity> = emptyMap()

    private var controlsVisible by mutableStateOf(false)
    private var toolsDialogOpen by mutableStateOf(false)

    private val extensionHooks: BrowserExtensionHooks = object : BrowserExtensionHooks {
        override val sniffedVideoCounts: StateFlow<Map<String, Int>> = sniffedVideoCountsFlow.asStateFlow()

        override fun onOpenCompanion(tab: BrowserTabState) {
            hintMessages.tryEmit("手机扫码协作将在后续阶段接入")
        }

        override fun onOpenBookmarksManager() {
            hintMessages.tryEmit("书签管理将在后续阶段接入")
        }

        override fun onOpenHistoryManager() {
            hintMessages.tryEmit("浏览历史管理将在后续阶段接入")
        }

        override fun onOpenSiteSettings(tab: BrowserTabState) {
            hintMessages.tryEmit("站点设置将在后续阶段接入")
        }

        override fun onOpenDownloadsManager() {
            hintMessages.tryEmit("下载管理将在后续阶段接入")
        }

        override fun onReadabilityClick(tab: BrowserTabState) {
            hintMessages.tryEmit("净化阅读模式将在后续阶段接入")
        }

        override fun onOpenSniffedVideo(tab: BrowserTabState) {
            hintMessages.tryEmit("原生播放器接管将在后续阶段接入")
        }

        override fun onDownloadStart(
            url: String,
            userAgent: String,
            contentDisposition: String,
            mimetype: String,
            contentLength: Long,
        ) {
            hintMessages.tryEmit("下载服务将在后续阶段接入")
        }
    }

    private lateinit var tabManager: BrowserTabManager
    private val clearDataReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == BrowserContracts.ACTION_CLEAR_WEBVIEW_DATA && ::tabManager.isInitialized) {
                tabManager.clearAllWebViewData()
                hintMessages.tryEmit("已清理浏览器缓存与站点数据")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureTaskDescription()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideSystemBars()

        tabManager = BrowserTabManager(
            context = this,
            callbacks = object : BrowserTabCallbacks {
                override fun resolveUserAgent(tab: BrowserTabState): BrowserUserAgent {
                    val host = extractHost(tab.url)
                    val siteUa = latestSitePrefsByHost[host]?.userAgent?.let(BrowserUserAgent::fromStorage)
                    return siteUa ?: latestPluginOptions.defaultUserAgent
                }

                override fun resolveZoomPercent(tab: BrowserTabState): Int {
                    val host = extractHost(tab.url)
                    return latestSitePrefsByHost[host]?.zoomPercent ?: latestPluginOptions.defaultZoomPercent
                }

                override fun shouldInterceptRequest(
                    tabId: String,
                    webView: WebView,
                    request: WebResourceRequest,
                ): WebResourceResponse? = extensionHooks.shouldInterceptRequest(tabId, webView, request)

                override fun onCreateWindow(tabId: String, targetUrl: String?, isUserGesture: Boolean): Boolean =
                    extensionHooks.onCreateWindow(tabId, targetUrl, isUserGesture)

                override fun onPageFinished(tabId: String, url: String, title: String?) {
                    val tab = tabManager.tabs.value.firstOrNull { it.id == tabId }
                    if (tab != null && !tab.isLocalHtml) {
                        lifecycleScope.launch { browserRepo.recordHistory(url, title.orEmpty()) }
                    }
                    extensionHooks.onPageFinished(tabId, url, title)
                }

                override fun onDownloadStart(
                    url: String,
                    userAgent: String,
                    contentDisposition: String,
                    mimetype: String,
                    contentLength: Long,
                ) {
                    extensionHooks.onDownloadStart(url, userAgent, contentDisposition, mimetype, contentLength)
                }

                override fun onExternalSchemeBlocked(url: String) {
                    hintMessages.tryEmit("已拦截外部应用跳转请求")
                }
            },
        )

        if (savedInstanceState == null) {
            handleBrowserIntent(intent, isNewIntent = false)
        }
        ContextCompat.registerReceiver(
            this,
            clearDataReceiver,
            IntentFilter(BrowserContracts.ACTION_CLEAR_WEBVIEW_DATA),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        setContent {
            TvTheme {
                val blurController = LocalTvModalBlurController.current
                DisposableEffect(blurController) {
                    blurController?.suspendBlur = true
                    onDispose { blurController?.suspendBlur = false }
                }

                val fontScale: Float? by displaySettings.fontScale.collectAsState(initial = null)
                val shortcuts by shortcutSettings.bindings.collectAsState(initial = ShortcutBindings.Default)
                val pluginOptions by browserRepo.options.collectAsState(initial = BrowserPluginOptions())
                val bookmarks by browserRepo.bookmarks.collectAsState(initial = emptyList())
                val history by browserRepo.history.collectAsState(initial = emptyList())
                val sitePreferences by browserRepo.sitePreferences.collectAsState(initial = emptyList())

                val sitePrefsByHost = remember(sitePreferences) {
                    sitePreferences.associateBy { it.host }
                }
                LaunchedEffect(shortcuts) { latestShortcuts = shortcuts }
                LaunchedEffect(pluginOptions, sitePrefsByHost) {
                    latestPluginOptions = pluginOptions
                    latestSitePrefsByHost = sitePrefsByHost
                    tabManager.applyRuntimeSettings(
                        defaultUserAgent = pluginOptions.defaultUserAgent,
                        defaultZoomPercent = pluginOptions.defaultZoomPercent,
                    )
                }

                TvDisplayScale(fontScale = fontScale) {
                    CompositionLocalProvider(LocalAppShortcuts provides shortcuts) {
                        val scope = rememberCoroutineScope()
                        val hint = rememberTvHintState()
                        LaunchedEffect(Unit) { hintMessages.collect { hint.show(it) } }

                        val tabs by tabManager.tabs.collectAsState()
                        val activeTabId by tabManager.activeTabId.collectAsState()
                        val activeWebView by tabManager.activeWebViewFlow.collectAsState()
                        val customFullscreenView by tabManager.customFullscreenView.collectAsState()
                        val sniffedCounts by extensionHooks.sniffedVideoCounts.collectAsState()

                        val activeTab = remember(tabs, activeTabId) {
                            tabs.firstOrNull { it.id == activeTabId } ?: tabs.first()
                        }
                        val activeHost = remember(activeTab.url) { extractHost(activeTab.url) }
                        val activeSitePref = sitePrefsByHost[activeHost]

                        val effectiveNavMode = activeTab.navModeOverride
                            ?: activeSitePref?.navMode?.let(BrowserNavMode::fromStorage)
                            ?: pluginOptions.defaultNavMode
                        val effectiveUserAgent = activeTab.userAgentOverride
                            ?: activeSitePref?.userAgent?.let(BrowserUserAgent::fromStorage)
                            ?: pluginOptions.defaultUserAgent
                        val effectiveZoomPercent = (activeTab.zoomPercentOverride
                            ?: activeSitePref?.zoomPercent
                            ?: pluginOptions.defaultZoomPercent)
                            .coerceIn(BrowserPluginOptions.ZOOM_RANGE)
                        val effectiveAdBlockEnabled = activeTab.adBlockOverride
                            ?: activeSitePref?.adBlockEnabled
                            ?: pluginOptions.adBlockEnabled

                        val isBookmarked by remember(activeTab.url) {
                            browserRepo.isBookmarked(activeTab.url)
                        }.collectAsState(initial = false)

                        val isVideoFullscreen = customFullscreenView != null
                        LaunchedEffect(isVideoFullscreen) {
                            if (isVideoFullscreen) {
                                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                            } else {
                                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                            }
                        }

                        BackHandler {
                            when {
                                toolsDialogOpen -> toolsDialogOpen = false
                                tabManager.exitCustomFullscreen() -> Unit
                                controlsVisible -> controlsVisible = false
                                tabManager.goBackOrClose() -> Unit
                                else -> finish()
                            }
                        }

                        val blockWebViewFocus =
                            controlsVisible || toolsDialogOpen || isVideoFullscreen || activeTab.isHome

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(TvColors.Background)
                                .onKeyEvent { event ->
                                    if (event.type == KeyEventType.KeyUp &&
                                        !event.nativeKeyEvent.isCanceled &&
                                        !toolsDialogOpen &&
                                        !isVideoFullscreen &&
                                        isMenuToggleKey(event.nativeKeyEvent.keyCode)
                                    ) {
                                        if (!controlsVisible) tabManager.updateActiveTabThumbnail()
                                        controlsVisible = !controlsVisible
                                        true
                                    } else {
                                        false
                                    }
                                },
                        ) {
                            // 底层硬件加速 WebView 舞台
                            WebViewStage(
                                activeWebView = activeWebView,
                                blockFocus = blockWebViewFocus,
                                modifier = Modifier.fillMaxSize(),
                            )

                            // 主页模式（覆盖在空舞台上方，不渲染 WebView）
                            if (activeTab.isHome && !isVideoFullscreen) {
                                BrowserHomePage(
                                    bookmarks = bookmarks,
                                    history = history,
                                    searchEngine = pluginOptions.searchEngine,
                                    controlsVisible = controlsVisible,
                                    onNavigate = { targetUrl ->
                                        tabManager.openUrl(targetUrl, newTab = false)
                                        controlsVisible = false
                                    },
                                    onOpenCompanion = { extensionHooks.onOpenCompanion(activeTab) },
                                    onRemoveBookmark = { url ->
                                        scope.launch {
                                            browserRepo.removeBookmark(url)
                                            hint.show("已移除书签")
                                        }
                                    },
                                    onRemoveHistory = { url ->
                                        scope.launch {
                                            browserRepo.deleteHistory(url)
                                            hint.show("已删除访问记录")
                                        }
                                    },
                                    onOpenTools = { toolsDialogOpen = true },
                                    onOpenBookmarksManager = { extensionHooks.onOpenBookmarksManager() },
                                    onOpenHistoryManager = { extensionHooks.onOpenHistoryManager() },
                                )
                            }

                            // 阶段 2 光标/辅助交互插槽
                            if (!activeTab.isHome && !isVideoFullscreen) {
                                with(extensionHooks) {
                                    WebLayerOverlay(
                                        activeTab = activeTab,
                                        effectiveNavMode = effectiveNavMode,
                                        controlsVisible = controlsVisible,
                                    )
                                }
                            }

                            // 顶部 2dp 网页加载进度条
                            TopLoadingProgressBar(
                                visible = !activeTab.isHome && activeTab.isLoading && !isVideoFullscreen,
                                progress = activeTab.progress,
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .zIndex(8f),
                            )

                            // 悬浮液态玻璃控制台与标签胶卷
                            if (controlsVisible && !isVideoFullscreen) {
                                BrowserChromeOverlay(
                                    tabs = tabs,
                                    activeTab = activeTab,
                                    effectiveNavMode = effectiveNavMode,
                                    isBookmarked = isBookmarked,
                                    searchEngine = pluginOptions.searchEngine,
                                    sniffedVideoCount = sniffedCounts[activeTab.id] ?: 0,
                                    onHome = {
                                        tabManager.goHome()
                                        controlsVisible = false
                                    },
                                    onBack = { tabManager.goBack() },
                                    onForward = { tabManager.goForward() },
                                    onReloadOrStop = {
                                        if (activeTab.isLoading) tabManager.stopLoading() else tabManager.reload()
                                    },
                                    onNavigate = { targetUrl ->
                                        tabManager.openUrl(targetUrl, newTab = false)
                                        controlsVisible = false
                                    },
                                    onOpenCompanion = { extensionHooks.onOpenCompanion(activeTab) },
                                    onCycleNavMode = {
                                        val entries = BrowserNavMode.entries
                                        val next = entries[(entries.indexOf(effectiveNavMode) + 1) % entries.size]
                                        if (activeTab.isHome) {
                                            scope.launch {
                                                browserRepo.setOption(WebBrowserRepository.KEY_NAV_MODE, next.storageValue)
                                            }
                                        } else {
                                            tabManager.updateTabOverrides(activeTab.id, navModeOverride = next)
                                        }
                                        hint.show("操作模式：${next.label}")
                                    },
                                    onToggleBookmark = {
                                        if (!activeTab.isHome && activeTab.url.isNotBlank() && !activeTab.isLocalHtml) {
                                            scope.launch {
                                                val added = browserRepo.toggleBookmark(activeTab.url, activeTab.title)
                                                hint.show(if (added) "已添加到书签" else "已取消书签")
                                            }
                                        }
                                    },
                                    onReadabilityClick = { extensionHooks.onReadabilityClick(activeTab) },
                                    onOpenSniffedVideo = { extensionHooks.onOpenSniffedVideo(activeTab) },
                                    onOpenTools = { toolsDialogOpen = true },
                                    onSelectTab = { id ->
                                        tabManager.selectTab(id)
                                        controlsVisible = false
                                    },
                                    onCloseTab = { id -> tabManager.closeTab(id) },
                                    onNewTab = {
                                        tabManager.openHomeTab()
                                        controlsVisible = false
                                    },
                                    onCloseControls = { controlsVisible = false },
                                    modifier = Modifier.zIndex(12f),
                                )
                            }

                            // 网页全屏视频层
                            customFullscreenView?.let { fsView ->
                                CustomFullscreenVideoOverlay(
                                    view = fsView,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .zIndex(20f),
                                )
                            }

                            // 工具弹窗（同时支持从主页或控制台唤起）
                            BrowserToolsDialog(
                                visible = toolsDialogOpen,
                                tab = activeTab,
                                effectiveZoomPercent = effectiveZoomPercent,
                                effectiveUserAgent = effectiveUserAgent,
                                effectiveAdBlockEnabled = effectiveAdBlockEnabled,
                                onDismissRequest = { toolsDialogOpen = false },
                                onZoomPercentChange = { zoom ->
                                    if (activeTab.isHome) {
                                        scope.launch {
                                            browserRepo.setOption(WebBrowserRepository.KEY_PAGE_ZOOM, zoom.toString())
                                        }
                                    } else {
                                        tabManager.updateTabOverrides(activeTab.id, zoomPercentOverride = zoom)
                                    }
                                },
                                onUserAgentChange = { ua ->
                                    if (activeTab.isHome) {
                                        scope.launch {
                                            browserRepo.setOption(WebBrowserRepository.KEY_USER_AGENT, ua.storageValue)
                                        }
                                    } else {
                                        tabManager.updateTabOverrides(
                                            tabId = activeTab.id,
                                            userAgentOverride = ua,
                                            reloadIfUserAgentChanged = true,
                                        )
                                    }
                                    hint.show("已切换为${ua.label}")
                                },
                                onAdBlockChange = { enabled ->
                                    if (activeTab.isHome) {
                                        scope.launch {
                                            browserRepo.setOption(WebBrowserRepository.KEY_AD_BLOCK, enabled.toString())
                                        }
                                    } else {
                                        tabManager.updateTabOverrides(activeTab.id, adBlockOverride = enabled)
                                    }
                                },
                                onOpenBookmarksManager = { extensionHooks.onOpenBookmarksManager() },
                                onOpenHistoryManager = { extensionHooks.onOpenHistoryManager() },
                                onOpenSiteSettings = { extensionHooks.onOpenSiteSettings(activeTab) },
                                onOpenDownloadsManager = { extensionHooks.onOpenDownloadsManager() },
                                onOpenLocalHtmlAsText = { openLocalHtmlAsText(activeTab) },
                            )

                            TvHintHost(
                                state = hint,
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(bottom = 24.dp)
                                    .zIndex(30f),
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleBrowserIntent(intent, isNewIntent = true)
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        if (::tabManager.isInitialized) tabManager.onActivityResume()
    }

    override fun onPause() {
        if (::tabManager.isInitialized) tabManager.onActivityPause()
        super.onPause()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(clearDataReceiver) }
        if (::tabManager.isInitialized) tabManager.destroyAll()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun dispatchKeyEvent(event: AndroidKeyEvent): Boolean {
        if (::tabManager.isInitialized &&
            !controlsVisible &&
            !toolsDialogOpen &&
            tabManager.customFullscreenView.value == null &&
            !tabManager.currentActiveTab().isHome
        ) {
            if (isMenuToggleKey(event.keyCode)) {
                if (event.action == AndroidKeyEvent.ACTION_DOWN) return true
                if (event.action == AndroidKeyEvent.ACTION_UP && !event.isCanceled) {
                    tabManager.updateActiveTabThumbnail()
                    controlsVisible = true
                    return true
                }
            }
            if (extensionHooks.onDispatchWebViewKeyEvent(event)) {
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun handleBrowserIntent(intent: Intent?, isNewIntent: Boolean) {
        if (intent == null) return
        when (intent.action) {
            BrowserContracts.ACTION_OPEN_HTML_SESSION -> {
                val url = intent.getStringExtra(BrowserContracts.EXTRA_URL)?.trim().orEmpty()
                if (url.isNotEmpty()) {
                    val sourceKey = intent.getStringExtra(BrowserContracts.EXTRA_SOURCE_KEY)
                    val filePath = intent.getStringExtra(BrowserContracts.EXTRA_FILE_PATH)
                    val fileName = intent.getStringExtra(BrowserContracts.EXTRA_FILE_NAME)
                    val title = intent.getStringExtra(BrowserContracts.EXTRA_TITLE)
                        ?.takeIf { it.isNotBlank() }
                        ?: fileName
                    val current = tabManager.currentActiveTab()
                    val reuseInitialHome =
                        !isNewIntent && tabManager.tabs.value.size == 1 && current.isHome && current.savedBundle == null
                    tabManager.openUrl(
                        url = url,
                        newTab = !reuseInitialHome,
                        title = title,
                        isLocalHtml = true,
                        localSourceKey = sourceKey,
                        localFilePath = filePath,
                        localFileName = fileName,
                    )
                    controlsVisible = false
                }
            }

            BrowserContracts.ACTION_CLEAR_WEBVIEW_DATA -> {
                tabManager.clearAllWebViewData()
                hintMessages.tryEmit("已清理浏览器缓存与站点数据")
            }

            else -> {
                val url = intent.getStringExtra(BrowserContracts.EXTRA_URL)?.trim()?.takeIf { it.isNotEmpty() }
                    ?: intent.dataString?.trim()?.takeIf { it.isNotEmpty() }
                val explicitNewTab = intent.getBooleanExtra(BrowserContracts.EXTRA_OPEN_IN_NEW_TAB, false)
                if (url != null) {
                    val current = tabManager.currentActiveTab()
                    val openInNewTab = explicitNewTab || (isNewIntent && !current.isHome)
                    tabManager.openUrl(
                        url = url,
                        newTab = openInNewTab,
                        title = intent.getStringExtra(BrowserContracts.EXTRA_TITLE),
                    )
                    controlsVisible = false
                } else if (isNewIntent && !tabManager.currentActiveTab().isHome) {
                    tabManager.openHomeTab()
                    controlsVisible = false
                }
            }
        }
    }

    private fun openLocalHtmlAsText(tab: BrowserTabState) {
        val backToMain = Intent(this, MainActivity::class.java).apply {
            action = BrowserContracts.ACTION_OPEN_HTML_AS_TEXT
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(BrowserContracts.EXTRA_SOURCE_KEY, tab.localSourceKey)
            putExtra(BrowserContracts.EXTRA_FILE_PATH, tab.localFilePath)
            putExtra(BrowserContracts.EXTRA_FILE_NAME, tab.localFileName)
        }
        startActivity(backToMain)
        finish()
    }

    private fun isMenuToggleKey(keyCode: Int): Boolean =
        keyCode == AndroidKeyEvent.KEYCODE_MENU ||
            latestShortcuts.matches(ShortcutAction.BrowserMenu, keyCode)

    private fun configureTaskDescription() {
        val appName = getString(R.string.app_name)
        @Suppress("DEPRECATION")
        val taskDescription = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ActivityManager.TaskDescription.Builder().setLabel(appName).build()
        } else {
            ActivityManager.TaskDescription(appName)
        }
        setTaskDescription(taskDescription)
    }

    private fun hideSystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }
}

@Composable
private fun WebViewStage(
    activeWebView: WebView?,
    blockFocus: Boolean,
    modifier: Modifier = Modifier,
) {
    AndroidView(
        factory = { context ->
            FrameLayout(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            }
        },
        update = { container ->
            container.descendantFocusability = if (blockFocus) {
                ViewGroup.FOCUS_BLOCK_DESCENDANTS
            } else {
                ViewGroup.FOCUS_AFTER_DESCENDANTS
            }

            if (activeWebView == null) {
                if (container.childCount > 0) container.removeAllViews()
                return@AndroidView
            }

            val currentChild = if (container.childCount == 1) container.getChildAt(0) else null
            if (currentChild !== activeWebView) {
                container.removeAllViews()
                (activeWebView.parent as? ViewGroup)?.removeView(activeWebView)
                container.addView(
                    activeWebView,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
            }

            if (blockFocus) {
                activeWebView.clearFocus()
            } else if (!activeWebView.hasFocus()) {
                activeWebView.requestFocus()
            }
        },
        modifier = modifier,
    )
}

@Composable
private fun TopLoadingProgressBar(
    visible: Boolean,
    progress: Int,
    modifier: Modifier = Modifier,
) {
    val motionEnabled = LocalTvMotionEnabled.current
    val animatedFraction by animateFloatAsState(
        targetValue = (progress / 100f).coerceIn(0.05f, 1f),
        animationSpec = TvMotion.colorSpec(motionEnabled, durationMs = 160),
        label = "browser-load-progress",
    )

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = TvMotion.colorSpec(motionEnabled)),
        exit = fadeOut(animationSpec = TvMotion.colorSpec(motionEnabled)),
        modifier = modifier.fillMaxWidth().height(2.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(TvColors.OutlineVariant.copy(alpha = 0.25f)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(animatedFraction)
                    .background(TvColors.Accent),
            )
        }
    }
}

@Composable
private fun CustomFullscreenVideoOverlay(
    view: View,
    modifier: Modifier = Modifier,
) {
    AndroidView(
        factory = { context ->
            FrameLayout(context).apply {
                setBackgroundColor(AndroidColor.BLACK)
                keepScreenOn = true
            }
        },
        update = { container ->
            container.keepScreenOn = true
            val currentChild = if (container.childCount == 1) container.getChildAt(0) else null
            if (currentChild !== view) {
                container.removeAllViews()
                (view.parent as? ViewGroup)?.removeView(view)
                container.addView(
                    view,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
            }
            view.requestFocus()
        },
        onRelease = { container ->
            container.removeAllViews()
        },
        modifier = modifier,
    )
}
