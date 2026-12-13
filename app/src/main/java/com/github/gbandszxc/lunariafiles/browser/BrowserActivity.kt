package com.github.gbandszxc.lunariafiles.browser

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.text.style.TextOverflow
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
import com.github.gbandszxc.lunariafiles.browser.companion.CompanionCommand
import com.github.gbandszxc.lunariafiles.browser.companion.CompanionMode
import com.github.gbandszxc.lunariafiles.browser.companion.CompanionServerSnapshot
import com.github.gbandszxc.lunariafiles.browser.companion.CompanionTvState
import com.github.gbandszxc.lunariafiles.browser.companion.LanCompanionServer
import com.github.gbandszxc.lunariafiles.browser.companion.PhoneCompanionDialog
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserNavMode
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserPluginOptions
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserUserAgent
import com.github.gbandszxc.lunariafiles.data.persistence.DisplaySettingsRepository
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutAction
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutBindings
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutSettingsRepository
import com.github.gbandszxc.lunariafiles.data.persistence.WebBrowserRepository
import com.github.gbandszxc.lunariafiles.data.persistence.WebSitePreferenceEntity
import com.github.gbandszxc.lunariafiles.plugins.browser.WebViewDiagnostics
import com.github.gbandszxc.lunariafiles.plugins.browser.WebViewUploadedArchiveHost
import com.github.gbandszxc.lunariafiles.plugins.browser.inspectWebView
import java.io.File
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvActionTone
import com.github.gbandszxc.lunariafiles.ui.components.TvHintHost
import com.github.gbandszxc.lunariafiles.ui.components.rememberTvHintState
import com.github.gbandszxc.lunariafiles.ui.theme.LocalAppShortcuts
import com.github.gbandszxc.lunariafiles.ui.theme.LocalTvModalBlurController
import com.github.gbandszxc.lunariafiles.ui.theme.LocalTvMotionEnabled
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvDisplayScale
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvMotion
import com.github.gbandszxc.lunariafiles.ui.theme.TvPillShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvTheme
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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

    @Volatile
    private var latestShortcuts: ShortcutBindings = ShortcutBindings.Default
    @Volatile
    private var latestPluginOptions: BrowserPluginOptions = BrowserPluginOptions()
    @Volatile
    private var latestSitePrefsByHost: Map<String, WebSitePreferenceEntity> = emptyMap()
    @Volatile
    private var latestEffectiveNavMode: BrowserNavMode = BrowserNavMode.MagneticCursor
    @Volatile
    private var adBlockEngine: AdBlockEngine? = null

    private val tabUrlsById = ConcurrentHashMap<String, String>()
    private val tabAdBlockById = ConcurrentHashMap<String, Boolean>()
    private val cursorController = OpticalCursorController()
    private lateinit var browserKeyRouter: BrowserKeyRouter

    private var controlsVisible by mutableStateOf(false)
    private var toolsDialogOpen by mutableStateOf(false)
    private var bookmarksDialogOpen by mutableStateOf(false)
    private var historyDialogOpen by mutableStateOf(false)
    private var siteSettingsDialogOpen by mutableStateOf(false)
    private var linkContextTarget by mutableStateOf<WebInteractiveTarget?>(null)
    private var blockedPopupNotice by mutableStateOf<BlockedPopupNotice?>(null)
    private var companionDialogOpen by mutableStateOf(false)
    private var companionSelectedIp by mutableStateOf<String?>(null)
    private var companionSnapshot by mutableStateOf(CompanionServerSnapshot())
    private var pendingUploadedWebViewFile by mutableStateOf<File?>(null)
    private var currentWebViewDiagnostics by mutableStateOf<WebViewDiagnostics?>(null)

    private var companionServer: LanCompanionServer? = null
    private var companionCollectJob: Job? = null
    @Volatile
    private var latestCompanionEditableFocused: Boolean = false

    private val extensionHooks: BrowserExtensionHooks = object : BrowserExtensionHooks {
        override val sniffedVideoCounts: StateFlow<Map<String, Int>> = sniffedVideoCountsFlow.asStateFlow()

        override fun shouldInterceptRequest(
            tabId: String,
            webView: WebView,
            request: WebResourceRequest,
        ): WebResourceResponse? {
            val engine = adBlockEngine ?: AdBlockEngine.load(applicationContext).also { adBlockEngine = it }
            val requestUrl = request.url?.toString().orEmpty()
            val pageUrl = tabUrlsById[tabId]
            val adBlockEnabled = tabAdBlockById[tabId] ?: latestPluginOptions.adBlockEnabled
            return if (engine.shouldBlockRequest(requestUrl, pageUrl, adBlockEnabled)) {
                engine.emptyBlockedResponse()
            } else {
                null
            }
        }

        override fun onCreateWindow(tabId: String, targetUrl: String?, isUserGesture: Boolean): Boolean {
            val engine = adBlockEngine ?: AdBlockEngine.load(applicationContext).also { adBlockEngine = it }
            val tab = if (::tabManager.isInitialized) {
                tabManager.tabs.value.firstOrNull { it.id == tabId }
            } else {
                null
            }
            val host = tab?.url?.let(::extractHost).orEmpty()
            val adBlockEnabled = tab?.adBlockOverride
                ?: latestSitePrefsByHost[host]?.adBlockEnabled
                ?: latestPluginOptions.adBlockEnabled
            val decision = engine.evaluateWindowOpen(
                targetUrl = targetUrl,
                isUserGesture = isUserGesture,
                adBlockEnabled = adBlockEnabled,
            )
            if (decision == PopupDecision.BlockWithNotice) {
                val cleanTarget = targetUrl?.trim().orEmpty()
                when {
                    cleanTarget.isNotEmpty() && engine.isDangerousExternalScheme(cleanTarget) -> {
                        hintMessages.tryEmit("已拦截外部应用跳转请求")
                    }
                    cleanTarget.isNotEmpty() -> {
                        blockedPopupNotice = BlockedPopupNotice(cleanTarget)
                        hintMessages.tryEmit("已拦截弹窗，按菜单键可放行")
                    }
                    else -> {
                        hintMessages.tryEmit("已拦截自动弹窗")
                    }
                }
                return false
            }
            return true
        }

        override fun onDispatchWebViewKeyEvent(event: AndroidKeyEvent): Boolean =
            ::browserKeyRouter.isInitialized && browserKeyRouter.handleKeyEvent(
                event = event,
                webView = tabManager.activeWebView,
                navMode = latestEffectiveNavMode,
                shortcuts = latestShortcuts,
                isStageActive = true,
            )

        override fun onOpenCompanion(tab: BrowserTabState) {
            toolsDialogOpen = false
            ensureCompanionStarted()
            companionDialogOpen = true
        }

        override fun onOpenBookmarksManager() {
            toolsDialogOpen = false
            bookmarksDialogOpen = true
        }

        override fun onOpenHistoryManager() {
            toolsDialogOpen = false
            historyDialogOpen = true
        }

        override fun onOpenSiteSettings(tab: BrowserTabState) {
            toolsDialogOpen = false
            siteSettingsDialogOpen = true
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

        @Composable
        override fun WebLayerOverlay(
            activeTab: BrowserTabState,
            effectiveNavMode: BrowserNavMode,
            controlsVisible: Boolean,
        ) {
            OpticalCursorOverlay(
                controller = cursorController,
                navMode = effectiveNavMode,
                webViewProvider = { tabManager.activeWebView },
                visible = !controlsVisible && !hasOpenModalDialog(),
            )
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

        lifecycleScope.launch(Dispatchers.IO) {
            adBlockEngine = AdBlockEngine.load(applicationContext)
        }

        browserKeyRouter = BrowserKeyRouter(
            cursorController = cursorController,
            onOpenControls = {
                if (::tabManager.isInitialized) {
                    tabManager.updateActiveTabThumbnail()
                }
                controlsVisible = true
            },
            onLongPressTarget = { target ->
                val active = tabManager.currentActiveTab()
                val resolvedTarget = target ?: if (!active.isHome && active.url.isNotBlank()) {
                    WebInteractiveTarget(
                        leftPx = 0f,
                        topPx = 0f,
                        rightPx = 0f,
                        bottomPx = 0f,
                        centerX = 0f,
                        centerY = 0f,
                        label = active.title.ifBlank { "当前页面" },
                        href = null,
                        isEditable = false,
                        tagName = "PAGE",
                    )
                } else {
                    null
                }
                if (resolvedTarget != null) {
                    cursorController.clearHeldDirections()
                    linkContextTarget = resolvedTarget
                }
            },
            onNavigateBack = { tabManager.goBack() },
            onNavigateForward = { tabManager.goForward() },
        )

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

                override fun onPageStarted(tabId: String, url: String) {
                    if (url.isNotBlank()) tabUrlsById[tabId] = url
                    if (::tabManager.isInitialized && tabManager.activeTabId.value == tabId) {
                        cursorController.clearTarget()
                    }
                }

                override fun onPageFinished(tabId: String, url: String, title: String?) {
                    if (url.isNotBlank()) tabUrlsById[tabId] = url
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

                        LaunchedEffect(tabs, pluginOptions, sitePrefsByHost) {
                            val activeIds = tabs.mapTo(HashSet()) { it.id }
                            tabUrlsById.keys.retainAll(activeIds)
                            tabAdBlockById.keys.retainAll(activeIds)
                            tabs.forEach { tab ->
                                if (tab.isHome || tab.url.isBlank()) {
                                    tabUrlsById.remove(tab.id)
                                } else {
                                    tabUrlsById[tab.id] = tab.url
                                }
                                val tabHost = extractHost(tab.url)
                                val tabAdBlock = tab.adBlockOverride
                                    ?: sitePrefsByHost[tabHost]?.adBlockEnabled
                                    ?: pluginOptions.adBlockEnabled
                                tabAdBlockById[tab.id] = tabAdBlock
                            }
                        }

                        val activeTab = remember(tabs, activeTabId) {
                            tabs.firstOrNull { it.id == activeTabId } ?: tabs.first()
                        }
                        val activeHost = remember(activeTab.url) { extractHost(activeTab.url) }
                        val activeSitePref = sitePrefsByHost[activeHost]

                        val effectiveNavMode = activeTab.navModeOverride
                            ?: activeSitePref?.navMode?.let(BrowserNavMode::fromStorage)
                            ?: pluginOptions.defaultNavMode
                        LaunchedEffect(effectiveNavMode) {
                            latestEffectiveNavMode = effectiveNavMode
                        }
                        LaunchedEffect(activeTabId, activeTab.url) {
                            cursorController.clearTarget()
                            blockedPopupNotice = null
                            latestCompanionEditableFocused = false
                        }
                        LaunchedEffect(
                            activeTabId,
                            activeTab.url,
                            activeTab.title,
                            activeTab.isHome,
                            companionSnapshot.connectedClients,
                            cursorController.snappedTarget,
                        ) {
                            if (companionSnapshot.connectedClients > 0) {
                                pushCompanionState()
                                if (!activeTab.isHome && activeWebView != null) {
                                    refreshCompanionEditableState(activeWebView)
                                }
                            }
                        }
                        LaunchedEffect(cursorController.pressed) {
                            if (!cursorController.pressed && companionSnapshot.connectedClients > 0) {
                                delay(140L)
                                refreshCompanionEditableState(tabManager.activeWebView)
                            }
                        }
                        LaunchedEffect(blockedPopupNotice, controlsVisible) {
                            if (blockedPopupNotice != null && !controlsVisible) {
                                delay(8_000L)
                                blockedPopupNotice = null
                            }
                        }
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
                                pendingUploadedWebViewFile != null -> Unit
                                companionDialogOpen -> dismissCompanionDialog()
                                linkContextTarget != null -> linkContextTarget = null
                                siteSettingsDialogOpen -> siteSettingsDialogOpen = false
                                historyDialogOpen -> historyDialogOpen = false
                                bookmarksDialogOpen -> bookmarksDialogOpen = false
                                toolsDialogOpen -> toolsDialogOpen = false
                                tabManager.exitCustomFullscreen() -> Unit
                                controlsVisible -> controlsVisible = false
                                tabManager.goBackOrClose() -> Unit
                                else -> finish()
                            }
                        }

                        val hasModalDialog = hasOpenModalDialog()
                        val blockWebViewFocus =
                            controlsVisible || hasModalDialog || isVideoFullscreen || activeTab.isHome

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(TvColors.Background)
                                .onKeyEvent { event ->
                                    if (event.type == KeyEventType.KeyUp &&
                                        !event.nativeKeyEvent.isCanceled &&
                                        !hasModalDialog &&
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

                            val currentBlockedNotice = blockedPopupNotice
                            if (currentBlockedNotice != null && !isVideoFullscreen && !hasModalDialog) {
                                BlockedPopupBanner(
                                    notice = currentBlockedNotice,
                                    actionsInteractive = controlsVisible,
                                    onAllowOpen = {
                                        val popupUrl = currentBlockedNotice.url
                                        blockedPopupNotice = null
                                        tabManager.openUrl(popupUrl, newTab = true)
                                        controlsVisible = false
                                    },
                                    onDismiss = { blockedPopupNotice = null },
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .padding(top = if (controlsVisible) 92.dp else 18.dp)
                                        .zIndex(14f),
                                )
                            }

                            BrowserBookmarksDialog(
                                visible = bookmarksDialogOpen,
                                bookmarks = bookmarks,
                                currentUrl = if (activeTab.isHome || activeTab.isLocalHtml) "" else activeTab.url,
                                currentTitle = if (activeTab.isHome || activeTab.isLocalHtml) "" else activeTab.title,
                                onDismissRequest = { bookmarksDialogOpen = false },
                                onOpenUrl = { url ->
                                    bookmarksDialogOpen = false
                                    controlsVisible = false
                                    tabManager.openUrl(url, newTab = false)
                                },
                                onAddBookmark = { url, title ->
                                    scope.launch {
                                        val added = browserRepo.toggleBookmark(url, title)
                                        hint.show(if (added) "已添加到书签" else "已移除书签")
                                    }
                                },
                                onEditBookmarkTitle = { url, title ->
                                    scope.launch {
                                        browserRepo.saveBookmark(url, title)
                                        hint.show("已更新书签标题")
                                    }
                                },
                                onRemoveBookmark = { url ->
                                    scope.launch {
                                        browserRepo.removeBookmark(url)
                                        hint.show("已删除书签")
                                    }
                                },
                            )

                            BrowserHistoryDialog(
                                visible = historyDialogOpen,
                                history = history,
                                onDismissRequest = { historyDialogOpen = false },
                                onOpenUrl = { url ->
                                    historyDialogOpen = false
                                    controlsVisible = false
                                    tabManager.openUrl(url, newTab = false)
                                },
                                onDeleteHistory = { url ->
                                    scope.launch {
                                        browserRepo.deleteHistory(url)
                                        hint.show("已删除该访问记录")
                                    }
                                },
                                onClearHistory = {
                                    scope.launch {
                                        browserRepo.clearHistory()
                                        hint.show("已清空浏览历史")
                                    }
                                },
                            )

                            BrowserSiteSettingsDialog(
                                visible = siteSettingsDialogOpen,
                                host = if (activeTab.isHome || activeTab.isLocalHtml) "" else activeHost,
                                sitePreference = activeSitePref,
                                defaultOptions = pluginOptions,
                                onDismissRequest = { siteSettingsDialogOpen = false },
                                onSavePreference = { preference ->
                                    scope.launch {
                                        browserRepo.saveSitePreference(preference)
                                        if (!activeTab.isHome && activeHost == preference.host) {
                                            tabManager.updateTabOverrides(
                                                tabId = activeTab.id,
                                                navModeOverride = null,
                                                userAgentOverride = null,
                                                zoomPercentOverride = null,
                                                adBlockOverride = null,
                                                reloadIfUserAgentChanged = true,
                                            )
                                        }
                                        siteSettingsDialogOpen = false
                                        hint.show("已保存 ${preference.host} 站点设置")
                                    }
                                },
                                onClearPreference = { host ->
                                    scope.launch {
                                        browserRepo.clearSitePreference(host)
                                        if (!activeTab.isHome && activeHost == host) {
                                            tabManager.updateTabOverrides(
                                                tabId = activeTab.id,
                                                navModeOverride = null,
                                                userAgentOverride = null,
                                                zoomPercentOverride = null,
                                                adBlockOverride = null,
                                                reloadIfUserAgentChanged = true,
                                            )
                                        }
                                        siteSettingsDialogOpen = false
                                        hint.show("已恢复站点默认设置")
                                    }
                                },
                            )

                            LinkContextMenuDialog(
                                target = linkContextTarget,
                                onDismissRequest = { linkContextTarget = null },
                                onOpenInCurrentTab = { url ->
                                    tabManager.openUrl(url, newTab = false)
                                    controlsVisible = false
                                },
                                onOpenInNewTab = { url ->
                                    tabManager.openUrl(url, newTab = true)
                                    controlsVisible = false
                                },
                                onAddBookmark = { url, title ->
                                    scope.launch {
                                        val added = browserRepo.toggleBookmark(url, title)
                                        hint.show(if (added) "已添加到书签" else "已取消书签")
                                    }
                                },
                                onDownloadLink = { url ->
                                    extensionHooks.onDownloadStart(
                                        url = url,
                                        userAgent = tabManager.activeWebView?.settings?.userAgentString.orEmpty(),
                                        contentDisposition = "",
                                        mimetype = "",
                                        contentLength = -1L,
                                    )
                                },
                                onOpenInPhone = { extensionHooks.onOpenCompanion(activeTab) },
                                fallbackPageUrl = if (activeTab.isHome || activeTab.isLocalHtml) "" else activeTab.url,
                                fallbackPageTitle = if (activeTab.isHome) "" else activeTab.title,
                                onCopied = { hint.show("已复制链接地址") },
                            )

                            PhoneCompanionDialog(
                                visible = companionDialogOpen,
                                snapshot = companionSnapshot,
                                mode = CompanionMode.Full,
                                selectedIp = companionSelectedIp,
                                onSelectIp = { companionSelectedIp = it },
                                onDisconnect = {
                                    companionDialogOpen = false
                                    stopCompanionServer()
                                    hint.show("已断开手机扫码连接")
                                },
                                onHideAndKeepAlive = { dismissCompanionDialog() },
                            )

                            WebViewUploadedArchiveHost(
                                uploadedFile = pendingUploadedWebViewFile,
                                currentDiagnostics = currentWebViewDiagnostics,
                                onNotify = { msg -> hint.show(msg) },
                                onInstalled = {
                                    lifecycleScope.launch(Dispatchers.IO) {
                                        currentWebViewDiagnostics = inspectWebView(applicationContext)
                                    }
                                },
                                onDismiss = { pendingUploadedWebViewFile = null },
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
        if (::browserKeyRouter.isInitialized) browserKeyRouter.reset()
        if (::tabManager.isInitialized) tabManager.onActivityPause()
        super.onPause()
    }

    override fun onDestroy() {
        stopCompanionServer()
        runCatching { unregisterReceiver(clearDataReceiver) }
        if (::tabManager.isInitialized) tabManager.destroyAll()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun dispatchKeyEvent(event: AndroidKeyEvent): Boolean {
        if (::tabManager.isInitialized && ::browserKeyRouter.isInitialized) {
            val isWebStageActive =
                !controlsVisible &&
                    !hasOpenModalDialog() &&
                    tabManager.customFullscreenView.value == null &&
                    !tabManager.currentActiveTab().isHome

            if (isWebStageActive) {
                if (isMenuToggleKey(event.keyCode)) {
                    browserKeyRouter.reset()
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
            } else {
                browserKeyRouter.reset()
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun hasOpenModalDialog(): Boolean =
        toolsDialogOpen ||
            bookmarksDialogOpen ||
            historyDialogOpen ||
            siteSettingsDialogOpen ||
            companionDialogOpen ||
            pendingUploadedWebViewFile != null ||
            linkContextTarget != null

    private fun companionUploadDirectory(): File =
        File(cacheDir, "companion-uploads").apply { mkdirs() }

    private fun ensureCompanionStarted() {
        val existing = companionServer
        if (existing != null && companionSnapshot.running) return
        val uploadDir = companionUploadDirectory()
        val server = existing ?: LanCompanionServer(
            uploadDir = uploadDir,
            companionHtmlProvider = {
                applicationContext.assets.open("browser_companion/index.html").use { it.readBytes() }
            },
            modeProvider = { CompanionMode.Full },
            tvStateProvider = { currentCompanionTvState() },
        ).also { created ->
            companionServer = created
            companionCollectJob?.cancel()
            companionCollectJob = lifecycleScope.launch {
                launch {
                    created.snapshot.collect { snap ->
                        companionSnapshot = snap
                    }
                }
                launch {
                    created.commands.collect { command ->
                        handleCompanionCommand(command)
                    }
                }
            }
        }
        lifecycleScope.launch(Dispatchers.IO) {
            server.start()
        }
    }

    private fun dismissCompanionDialog() {
        companionDialogOpen = false
        if (companionSnapshot.connectedClients <= 0) {
            stopCompanionServer()
        }
    }

    private fun stopCompanionServer() {
        companionCollectJob?.cancel()
        companionCollectJob = null
        companionServer?.stop()
        companionServer = null
        companionSnapshot = CompanionServerSnapshot()
        latestCompanionEditableFocused = false
        val keepFile = pendingUploadedWebViewFile
        companionUploadDirectory().listFiles()?.forEach { file ->
            if (keepFile == null || file.absolutePath != keepFile.absolutePath) {
                runCatching { file.delete() }
            }
        }
    }

    private fun currentCompanionTvState(
        editableFocused: Boolean = latestCompanionEditableFocused,
    ): CompanionTvState {
        if (!::tabManager.isInitialized) return CompanionTvState(mode = CompanionMode.Full)
        val active = tabManager.currentActiveTab()
        return CompanionTvState(
            mode = CompanionMode.Full,
            title = if (active.isHome) "新标签页" else active.title,
            url = if (active.isHome || active.isLocalHtml) "" else active.url,
            editableFocused = editableFocused,
            editableLabel = if (editableFocused) {
                cursorController.snappedTarget?.label?.takeIf { it.isNotBlank() }.orEmpty()
            } else {
                ""
            },
        )
    }

    private fun pushCompanionState(editableFocused: Boolean = latestCompanionEditableFocused) {
        val server = companionServer ?: return
        if (companionSnapshot.connectedClients <= 0) return
        server.broadcastTvState(currentCompanionTvState(editableFocused))
    }

    private fun refreshCompanionEditableState(webView: WebView?) {
        val targetView = webView ?: return
        WebNavigationProbe.queryActiveEditableState(targetView) { focused ->
            latestCompanionEditableFocused = focused
            pushCompanionState(editableFocused = focused)
        }
    }

    private fun handleCompanionCommand(command: CompanionCommand) {
        if (!::tabManager.isInitialized) return
        when (command) {
            is CompanionCommand.OpenUrl -> {
                val targetUrl = WebBrowserRepository.buildNavigateTarget(
                    command.url,
                    latestPluginOptions.searchEngine,
                )
                tabManager.openUrl(targetUrl, newTab = command.newTab)
                controlsVisible = false
                companionDialogOpen = false
                hintMessages.tryEmit("已按手机端推送打开网页")
            }

            is CompanionCommand.InputText -> {
                val active = tabManager.currentActiveTab()
                val targetView = tabManager.activeWebView
                if (active.isHome || targetView == null) {
                    val targetUrl = WebBrowserRepository.buildNavigateTarget(
                        command.text,
                        latestPluginOptions.searchEngine,
                    )
                    tabManager.openUrl(targetUrl, newTab = false)
                    controlsVisible = false
                    companionDialogOpen = false
                    hintMessages.tryEmit("已将手机文本作为搜索/网址打开")
                } else {
                    WebNavigationProbe.injectTextIntoActiveElement(
                        webView = targetView,
                        text = command.text,
                        submit = command.submit,
                    ) { injected ->
                        if (injected) {
                            latestCompanionEditableFocused = true
                            pushCompanionState(editableFocused = true)
                            hintMessages.tryEmit("已将手机文本填入当前输入框")
                        } else {
                            hintMessages.tryEmit("当前网页未聚焦可输入文本框，请先点击输入框")
                        }
                    }
                }
            }

            is CompanionCommand.TouchpadMove -> {
                val active = tabManager.currentActiveTab()
                val targetView = tabManager.activeWebView
                if (!active.isHome && targetView != null) {
                    if (controlsVisible) controlsVisible = false
                    if (companionDialogOpen) companionDialogOpen = false
                    if (latestEffectiveNavMode != BrowserNavMode.MagneticCursor) {
                        tabManager.updateTabOverrides(
                            tabId = active.id,
                            navModeOverride = BrowserNavMode.MagneticCursor,
                        )
                        latestEffectiveNavMode = BrowserNavMode.MagneticCursor
                    }
                    cursorController.moveByDelta(command.dx * 2.2f, command.dy * 2.2f, targetView)
                }
            }

            CompanionCommand.TouchpadClick -> {
                val active = tabManager.currentActiveTab()
                val targetView = tabManager.activeWebView
                if (!active.isHome && !controlsVisible && !hasOpenModalDialog() && targetView != null) {
                    cursorController.clickAtCursor(targetView)
                    window.decorView.postDelayed({ refreshCompanionEditableState(targetView) }, 160L)
                } else {
                    synthesizeKeyPress(AndroidKeyEvent.KEYCODE_DPAD_CENTER)
                }
            }

            is CompanionCommand.TouchpadScroll -> {
                val active = tabManager.currentActiveTab()
                val targetView = tabManager.activeWebView
                if (!active.isHome && targetView != null) {
                    cursorController.scrollWebView(targetView, command.dx * 2f, command.dy * 2f)
                }
            }

            is CompanionCommand.RemoteKey -> handleCompanionRemoteKey(command.key)

            is CompanionCommand.UploadedPackage -> {
                pendingUploadedWebViewFile?.let { previous ->
                    if (previous.absolutePath != command.file.absolutePath) {
                        runCatching { previous.delete() }
                    }
                }
                pendingUploadedWebViewFile = command.file
                companionDialogOpen = false
                lifecycleScope.launch(Dispatchers.IO) {
                    currentWebViewDiagnostics = inspectWebView(applicationContext)
                }
            }
        }
    }

    private fun handleCompanionRemoteKey(key: String) {
        when (key.lowercase()) {
            "up" -> synthesizeKeyPress(AndroidKeyEvent.KEYCODE_DPAD_UP)
            "down" -> synthesizeKeyPress(AndroidKeyEvent.KEYCODE_DPAD_DOWN)
            "left" -> synthesizeKeyPress(AndroidKeyEvent.KEYCODE_DPAD_LEFT)
            "right" -> synthesizeKeyPress(AndroidKeyEvent.KEYCODE_DPAD_RIGHT)
            "ok" -> {
                synthesizeKeyPress(AndroidKeyEvent.KEYCODE_DPAD_CENTER)
                window.decorView.postDelayed({ refreshCompanionEditableState(tabManager.activeWebView) }, 160L)
            }
            "back" -> onBackPressedDispatcher.onBackPressed()
            "menu" -> {
                if (!hasOpenModalDialog() && tabManager.customFullscreenView.value == null) {
                    if (!controlsVisible) tabManager.updateActiveTabThumbnail()
                    controlsVisible = !controlsVisible
                } else {
                    synthesizeKeyPress(AndroidKeyEvent.KEYCODE_MENU)
                }
            }
            "home" -> {
                if (!hasOpenModalDialog() && tabManager.customFullscreenView.value == null) {
                    tabManager.goHome()
                    controlsVisible = false
                }
            }
            "reload" -> {
                if (!tabManager.currentActiveTab().isHome) tabManager.reload()
            }
            "prev_tab", "next_tab" -> {
                val allTabs = tabManager.tabs.value
                if (allTabs.size > 1) {
                    val currentIndex = allTabs.indexOfFirst { it.id == tabManager.activeTabId.value }.coerceAtLeast(0)
                    val delta = if (key.lowercase() == "prev_tab") -1 else 1
                    val nextIndex = (currentIndex + delta + allTabs.size) % allTabs.size
                    tabManager.selectTab(allTabs[nextIndex].id)
                    controlsVisible = false
                }
            }
        }
    }

    private fun synthesizeKeyPress(keyCode: Int) {
        val now = SystemClock.uptimeMillis()
        dispatchKeyEvent(AndroidKeyEvent(now, now, AndroidKeyEvent.ACTION_DOWN, keyCode, 0))
        dispatchKeyEvent(AndroidKeyEvent(now, now + 10L, AndroidKeyEvent.ACTION_UP, keyCode, 0))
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

@Composable
private fun BlockedPopupBanner(
    notice: BlockedPopupNotice,
    actionsInteractive: Boolean,
    onAllowOpen: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val host = remember(notice.url) { extractDomainHost(notice.url).ifBlank { notice.url } }
    Row(
        modifier = modifier
            .widthIn(max = 680.dp)
            .tvLiquidGlass(TvPillShape, tint = TvColors.GlassOverlay, elevationShadow = true)
            .padding(horizontal = TvSpacing.lg, vertical = TvSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
    ) {
        Icon(
            imageVector = TvIcons.Shield,
            contentDescription = null,
            tint = TvColors.Accent,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = if (actionsInteractive) {
                "已拦截弹窗：$host"
            } else {
                "已拦截弹窗：$host · 按菜单键可放行"
            },
            color = TvColors.TextPrimary,
            style = TvType.label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (actionsInteractive) {
            TvActionButton(
                icon = null,
                label = "仍要打开",
                onClick = onAllowOpen,
                tone = TvActionTone.Primary,
                compact = true,
            )
            TvActionButton(
                icon = null,
                label = "忽略",
                onClick = onDismiss,
                tone = TvActionTone.Neutral,
                compact = true,
            )
        }
    }
}
