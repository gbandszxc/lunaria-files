package com.github.gbandszxc.lunariafiles.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.webkit.ScriptHandler
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.WebViewMediaIntegrityApiStatusConfig
import com.github.gbandszxc.lunariafiles.browser.media.WebVideoSniffer
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserNavMode
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserPluginOptions
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserUserAgent
import java.util.IdentityHashMap
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 浏览器当前活跃标签的高频加载进度状态，与标签列表快照隔离以避免加载期整页重组。
 */
@Immutable
data class BrowserProgressState(
    val isLoading: Boolean = false,
    val progress: Int = 0,
)

/**
 * 浏览器渲染舞台状态：
 * 在新标签或新页面首次上屏前保留旧标签 WebView 或主页作为过渡垫层（Paint-Holding），
 * 消除切页时暴露底色造成的紫色闪屏。
 */
data class WebViewStageState(
    val activeWebView: WebView? = null,
    val holdoverWebView: WebView? = null,
    val holdoverHomePage: Boolean = false,
)

/**
 * 浏览器单标签页不可变 UI 状态与站点/标签级运行时覆盖配置。
 */
@Immutable
data class BrowserTabState(
    val id: String,
    val url: String,
    val title: String,
    val isHome: Boolean,
    val progress: Int,
    val isLoading: Boolean,
    val canGoBack: Boolean,
    val canGoForward: Boolean,
    val isLocalHtml: Boolean = false,
    val localSourceKey: String? = null,
    val localFilePath: String? = null,
    val localFileName: String? = null,
    val navModeOverride: BrowserNavMode? = null,
    val userAgentOverride: BrowserUserAgent? = null,
    val zoomPercentOverride: Int? = null,
    val adBlockOverride: Boolean? = null,
    val savedBundle: Bundle? = null,
    val thumbnail: ImageBitmap? = null,
)

/**
 * 供阶段 2/3/4 扩展能力（广告拦截、弹窗拦截、历史记录、视频嗅探、下载与全屏视频）接入的回调契约。
 */
interface BrowserTabCallbacks {
    fun resolveUserAgent(tab: BrowserTabState): BrowserUserAgent = BrowserUserAgent.Desktop
    fun resolveZoomPercent(tab: BrowserTabState): Int = BrowserPluginOptions.DEFAULT_ZOOM_PERCENT
    fun shouldInterceptRequest(tabId: String, webView: WebView, request: WebResourceRequest): WebResourceResponse? = null
    fun onCreateWindow(tabId: String, targetUrl: String?, isUserGesture: Boolean): Boolean = isUserGesture
    fun shouldOverrideUrlLoading(tabId: String, request: WebResourceRequest): Boolean = false
    fun onPageStarted(tabId: String, url: String) {}
    fun onPageFinished(tabId: String, url: String, title: String?) {}
    fun onProgressChanged(tabId: String, progress: Int) {}
    fun onReceivedTitle(tabId: String, title: String) {}
    fun onShowCustomView(view: View, callback: WebChromeClient.CustomViewCallback) {}
    fun onHideCustomView() {}
    fun onDownloadStart(
        url: String,
        userAgent: String,
        contentDisposition: String,
        mimetype: String,
        contentLength: Long,
    ) {}
    fun onExternalSchemeBlocked(url: String) {}
    fun onMainFrameError(tabId: String, description: String) {}
}

/**
 * 从 URL 提取规范化小写主机名；非法或非网络地址返回空串。
 */
internal fun extractHost(url: String): String = runCatching {
    Uri.parse(url).host.orEmpty().lowercase(Locale.ROOT)
}.getOrDefault("")

/**
 * 多标签硬件加速 WebView 管理器：
 * 按电视设备内存上限维持 1~2 个活跃 WebView 的 LRU 池，切换或淘汰时抓取轻量缩略图、
 * 保存后退栈与滚动状态 Bundle，并立即销毁淘汰实例以防低端电视 OOM。
 */
class BrowserTabManager(
    private val context: Context,
    private val callbacks: BrowserTabCallbacks,
) {
    private val maxLiveWebViews: Int =
        if ((context.getSystemService(ActivityManager::class.java)?.memoryClass ?: 192) >= 256) 2 else 1

    private val initialHomeTab = createHomeTabState()
    private val _tabs = MutableStateFlow(listOf(initialHomeTab))
    val tabs: StateFlow<List<BrowserTabState>> = _tabs.asStateFlow()

    private val _activeTabId = MutableStateFlow(initialHomeTab.id)
    val activeTabId: StateFlow<String> = _activeTabId.asStateFlow()

    private enum class PopupPromoteResult { Defer, Promoted, Blocked }

    private val _activeWebView = MutableStateFlow<WebView?>(null)
    val activeWebViewFlow: StateFlow<WebView?> = _activeWebView.asStateFlow()
    val activeWebView: WebView?
        get() = _activeWebView.value

    private val _stageState = MutableStateFlow(WebViewStageState())
    val stageState: StateFlow<WebViewStageState> = _stageState.asStateFlow()

    private val _activeProgress = MutableStateFlow(BrowserProgressState())
    val activeProgress: StateFlow<BrowserProgressState> = _activeProgress.asStateFlow()

    private val _customFullscreenView = MutableStateFlow<View?>(null)
    val customFullscreenView: StateFlow<View?> = _customFullscreenView.asStateFlow()

    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var fullscreenWebView: WebView? = null

    /** 按最近使用顺序保存活跃 WebView；头部是最久未使用的可淘汰实例。 */
    private val liveWebViews = LinkedHashMap<String, WebView>(4, 0.75f, false)
    private val localHtmlFlags = mutableMapOf<String, Boolean>()
    private val committedTabIds = mutableSetOf<String>()
    private val desktopViewportScripts = mutableMapOf<String, ScriptHandler>()
    private val appliedDesktopSpecs = mutableMapOf<String, DesktopViewportSpec>()
    private val pendingPopupWebViews = LinkedHashMap<WebView, Runnable>()
    private val systemDefaultUserAgent: String by lazy {
        runCatching { WebSettings.getDefaultUserAgent(context) }.getOrDefault("")
    }
    private val webViewPackageVersion: String? by lazy {
        runCatching { WebViewCompat.getCurrentWebViewPackage(context)?.versionName }.getOrNull()
    }
    private val engineVersion: ChromiumEngineVersion by lazy {
        BrowserUserAgentPolicy.resolveEngineVersion(webViewPackageVersion, systemDefaultUserAgent)
    }
    private var defaultMetadataSnapshot: BaseUserAgentMetadataSnapshot? = null
    private val appliedUaByView = IdentityHashMap<WebView, BrowserUserAgent>()
    private var lastCookieFlushElapsedMs: Long = 0L

    private val mainHandler = Handler(Looper.getMainLooper())
    private var pixelCopyThread: HandlerThread? = null
    private var pixelCopyHandler: Handler? = null
    private var pendingHoldoverTabId: String? = null
    private var pendingHoldoverWebView: WebView? = null
    private val stageTransitionTimeoutRunnable = Runnable {
        completeStageTransition(expectedTabId = null)
    }

    private var defaultUserAgent: BrowserUserAgent = BrowserUserAgent.Desktop
    private var defaultZoomPercent: Int = BrowserPluginOptions.DEFAULT_ZOOM_PERCENT

    fun currentActiveTab(): BrowserTabState =
        _tabs.value.firstOrNull { it.id == _activeTabId.value } ?: _tabs.value.first()

    /** 新建并切换到主页标签。 */
    fun openHomeTab(): String {
        if (_customFullscreenView.value != null) exitCustomFullscreen()
        clearPendingHoldover()
        val currentId = _activeTabId.value
        val currentView = _activeWebView.value
        if (currentView != null) captureThumbnailAsync(currentId, currentView)
        pauseAndSnapshot(currentId)
        val homeTab = createHomeTabState()
        _tabs.update { it + homeTab }
        _activeTabId.value = homeTab.id
        _activeProgress.value = BrowserProgressState()
        _activeWebView.value = null
        _stageState.value = WebViewStageState()
        updateRendererPriorities(homeTab.id)
        return homeTab.id
    }

    /**
     * 在当前标签或新标签中打开 URL（或本地 HTML 会话）。
     */
    fun openUrl(
        url: String,
        newTab: Boolean = false,
        title: String? = null,
        isLocalHtml: Boolean = false,
        localSourceKey: String? = null,
        localFilePath: String? = null,
        localFileName: String? = null,
    ): String {
        if (_customFullscreenView.value != null) exitCustomFullscreen()
        val normalizedUrl = url.trim()
        if (normalizedUrl.isBlank()) return openHomeTab()

        val resolvedTitle = title?.takeIf { it.isNotBlank() }
            ?: localFileName?.takeIf { it.isNotBlank() }
            ?: normalizedUrl

        if (!newTab) {
            val current = currentActiveTab()
            val previousWasHome = current.isHome
            val updated = current.copy(
                url = normalizedUrl,
                title = resolvedTitle,
                isHome = false,
                progress = 5,
                isLoading = true,
                canGoBack = false,
                canGoForward = false,
                isLocalHtml = isLocalHtml,
                localSourceKey = localSourceKey,
                localFilePath = localFilePath,
                localFileName = localFileName,
                savedBundle = null,
                thumbnail = null,
            )
            updateTab(current.id) { updated }
            syncActiveProgressFromTab(updated)
            committedTabIds.remove(current.id)

            val existingView = liveWebViews[current.id]
            val localAccessChanged = localHtmlFlags[current.id] != isLocalHtml
            val targetView = if (existingView != null && !localAccessChanged) {
                touchLru(current.id, existingView)
                applySettingsToWebView(existingView, updated)
                existingView
            } else {
                if (existingView != null) {
                    liveWebViews.remove(current.id)
                    clearDesktopViewportState(current.id)
                    destroyWebView(existingView)
                }
                ensureWebViewForTab(updated, loadInitialUrl = false)
            }
            if (previousWasHome) {
                beginStageTransition(
                    newTabId = current.id,
                    newWebView = targetView,
                    previousWebView = null,
                    previousTabId = null,
                    previousWasHome = true,
                )
            } else {
                clearPendingHoldover()
                _activeWebView.value = targetView
                _stageState.value = WebViewStageState(activeWebView = targetView)
            }
            updateRendererPriorities(current.id)
            targetView.onResume()
            targetView.loadUrl(normalizedUrl)
            return current.id
        }

        val previousTab = currentActiveTab()
        val previousWebView = _activeWebView.value
        if (previousWebView != null && !previousTab.isHome) {
            captureThumbnailAsync(previousTab.id, previousWebView)
        }
        val created = BrowserTabState(
            id = UUID.randomUUID().toString(),
            url = normalizedUrl,
            title = resolvedTitle,
            isHome = false,
            progress = 5,
            isLoading = true,
            canGoBack = false,
            canGoForward = false,
            isLocalHtml = isLocalHtml,
            localSourceKey = localSourceKey,
            localFilePath = localFilePath,
            localFileName = localFileName,
        )
        _tabs.update { it + created }
        _activeTabId.value = created.id
        syncActiveProgressFromTab(created)
        val webView = ensureWebViewForTab(
            tab = created,
            loadInitialUrl = true,
            preserveTabId = previousTab.id,
        )
        beginStageTransition(
            newTabId = created.id,
            newWebView = webView,
            previousWebView = previousWebView,
            previousTabId = previousTab.id,
            previousWasHome = previousTab.isHome,
        )
        updateRendererPriorities(created.id)
        return created.id
    }

    /** 切换到指定标签，并在需要时重建或恢复其 WebView。 */
    fun selectTab(id: String) {
        if (_customFullscreenView.value != null) exitCustomFullscreen()
        val target = _tabs.value.firstOrNull { it.id == id } ?: return
        val currentId = _activeTabId.value
        if (currentId == id) {
            if (!target.isHome) {
                val webView = ensureWebViewForTab(target, loadInitialUrl = true)
                webView.onResume()
                _activeWebView.value = webView
                if (_stageState.value.activeWebView !== webView && _stageState.value.holdoverWebView == null) {
                    _stageState.value = WebViewStageState(activeWebView = webView)
                }
            }
            return
        }

        val previousTab = currentActiveTab()
        val previousWebView = _activeWebView.value
        if (previousWebView != null && !previousTab.isHome) {
            captureThumbnailAsync(previousTab.id, previousWebView)
        }
        _activeTabId.value = id
        syncActiveProgressFromTab(target)

        if (target.isHome) {
            clearPendingHoldover()
            pauseAndSnapshot(previousTab.id)
            _activeWebView.value = null
            _stageState.value = WebViewStageState()
            updateRendererPriorities(id)
            return
        }

        val alreadyCommitted = liveWebViews[target.id] != null && target.id in committedTabIds
        val webView = ensureWebViewForTab(
            tab = target,
            loadInitialUrl = true,
            preserveTabId = if (alreadyCommitted) null else previousTab.id,
        )
        webView.onResume()
        if (alreadyCommitted) {
            clearPendingHoldover()
            if (previousWebView != null && previousWebView !== webView) {
                pauseAndSnapshot(previousTab.id)
            }
            _activeWebView.value = webView
            _stageState.value = WebViewStageState(activeWebView = webView)
        } else {
            beginStageTransition(
                newTabId = target.id,
                newWebView = webView,
                previousWebView = previousWebView,
                previousTabId = previousTab.id,
                previousWasHome = previousTab.isHome,
            )
        }
        updateRendererPriorities(id)
    }

    /** 关闭指定标签并销毁其关联 WebView；若为最后一个标签则退回全新主页标签。 */
    fun closeTab(id: String) {
        if (_customFullscreenView.value != null && _activeTabId.value == id) {
            exitCustomFullscreen()
        }
        val currentTabs = _tabs.value
        val removedIndex = currentTabs.indexOfFirst { it.id == id }
        if (removedIndex < 0) return

        val wasActive = _activeTabId.value == id
        if (pendingHoldoverTabId == id || wasActive) {
            clearPendingHoldover()
        }

        committedTabIds.remove(id)
        liveWebViews.remove(id)?.let(::destroyWebView)
        localHtmlFlags.remove(id)
        clearDesktopViewportState(id)

        val remaining = currentTabs.filterNot { it.id == id }
        if (remaining.isEmpty()) {
            val freshHome = createHomeTabState()
            _tabs.value = listOf(freshHome)
            _activeTabId.value = freshHome.id
            _activeProgress.value = BrowserProgressState()
            _activeWebView.value = null
            _stageState.value = WebViewStageState()
            return
        }

        _tabs.value = remaining
        if (wasActive) {
            val fallback = remaining[removedIndex.coerceAtMost(remaining.lastIndex)]
            _activeTabId.value = fallback.id
            syncActiveProgressFromTab(fallback)
            if (fallback.isHome) {
                _activeWebView.value = null
                _stageState.value = WebViewStageState()
            } else {
                val webView = ensureWebViewForTab(fallback, loadInitialUrl = true)
                webView.onResume()
                _activeWebView.value = webView
                _stageState.value = WebViewStageState(activeWebView = webView)
            }
            updateRendererPriorities(fallback.id)
        }
    }

    /**
     * 处理系统返回：先尝试网页后退，否则关闭子标签或返回主页；已无退路时返回 false 交由 Activity 退出。
     */
    fun goBackOrClose(): Boolean {
        if (exitCustomFullscreen()) return true
        val active = currentActiveTab()
        val view = _activeWebView.value
        if (!active.isHome) {
            if (view != null && view.canGoBack()) {
                view.goBack()
                return true
            }
            if (_tabs.value.size > 1) {
                closeTab(active.id)
                return true
            }
            if (!active.isLocalHtml) {
                goHome()
                return true
            }
            return false
        }
        if (_tabs.value.size > 1) {
            closeTab(active.id)
            return true
        }
        return false
    }

    /** 将当前标签重置为主页，清理其 WebView 后退栈。 */
    fun goHome() {
        if (_customFullscreenView.value != null) exitCustomFullscreen()
        clearPendingHoldover()
        val current = currentActiveTab()
        committedTabIds.remove(current.id)
        liveWebViews.remove(current.id)?.let(::destroyWebView)
        localHtmlFlags.remove(current.id)
        clearDesktopViewportState(current.id)
        updateTab(current.id) {
            it.copy(
                url = "",
                title = DEFAULT_HOME_TITLE,
                isHome = true,
                progress = 0,
                isLoading = false,
                canGoBack = false,
                canGoForward = false,
                isLocalHtml = false,
                localSourceKey = null,
                localFilePath = null,
                localFileName = null,
                savedBundle = null,
                thumbnail = null,
            )
        }
        _activeProgress.value = BrowserProgressState()
        _activeWebView.value = null
        _stageState.value = WebViewStageState()
    }

    fun reload() {
        val active = currentActiveTab()
        if (!active.isHome) {
            committedTabIds.remove(active.id)
            syncActiveProgressIfCurrent(active.id, isLoading = true, progress = 10)
            _activeWebView.value?.reload()
        }
    }

    fun stopLoading() {
        val active = currentActiveTab()
        _activeWebView.value?.stopLoading()
        updateTab(active.id) { it.copy(isLoading = false) }
        syncActiveProgressIfCurrent(active.id, isLoading = false, progress = 100)
    }

    fun goBack() {
        val view = _activeWebView.value ?: return
        if (view.canGoBack()) view.goBack()
    }

    fun goForward() {
        val view = _activeWebView.value ?: return
        if (view.canGoForward()) view.goForward()
    }

    /** 在打开控制台前异步刷新当前活跃标签预览图，避免主线程软件绘制阻塞 UI。 */
    fun updateActiveTabThumbnail() {
        val activeId = _activeTabId.value
        val webView = liveWebViews[activeId] ?: return
        captureThumbnailAsync(activeId, webView)
    }

    /** 更新标签级覆盖配置（如 UA、缩放、导航模式或广告拦截）。 */
    fun updateTabOverrides(
        tabId: String,
        navModeOverride: BrowserNavMode? = currentActiveTab().navModeOverride,
        userAgentOverride: BrowserUserAgent? = currentActiveTab().userAgentOverride,
        zoomPercentOverride: Int? = currentActiveTab().zoomPercentOverride,
        adBlockOverride: Boolean? = currentActiveTab().adBlockOverride,
        reloadIfUserAgentChanged: Boolean = false,
    ) {
        var uaChanged = false
        updateTab(tabId) { tab ->
            uaChanged = tab.userAgentOverride != userAgentOverride
            tab.copy(
                navModeOverride = navModeOverride,
                userAgentOverride = userAgentOverride,
                zoomPercentOverride = zoomPercentOverride,
                adBlockOverride = adBlockOverride,
            )
        }
        val tab = _tabs.value.firstOrNull { it.id == tabId } ?: return
        liveWebViews[tabId]?.let { view ->
            applySettingsToWebView(view, tab)
            if (reloadIfUserAgentChanged && uaChanged && !tab.isHome) {
                view.reload()
            }
        }
    }

    /** 同步全局与站点设置到全部存活 WebView 实例。 */
    fun applyRuntimeSettings(
        defaultUserAgent: BrowserUserAgent,
        defaultZoomPercent: Int,
    ) {
        this.defaultUserAgent = defaultUserAgent
        this.defaultZoomPercent = defaultZoomPercent.coerceIn(BrowserPluginOptions.ZOOM_RANGE)
        val tabById = _tabs.value.associateBy { it.id }
        liveWebViews.forEach { (tabId, webView) ->
            tabById[tabId]?.let { applySettingsToWebView(webView, it) }
        }
    }

    /** 供阶段 2/4 在当前活跃网页注入脚本。 */
    fun evaluateJavascript(script: String, onResult: ((String?) -> Unit)? = null) {
        _activeWebView.value?.evaluateJavascript(script) { result -> onResult?.invoke(result) }
    }

    fun exitCustomFullscreen(): Boolean {
        val custom = _customFullscreenView.value ?: return false
        _customFullscreenView.value = null
        val callback = customViewCallback
        val hostWebView = fullscreenWebView ?: _activeWebView.value
        customViewCallback = null
        fullscreenWebView = null
        hostWebView?.visibility = View.VISIBLE
        runCatching { callback?.onCustomViewHidden() }
        callbacks.onHideCustomView()
        (custom.parent as? ViewGroup)?.removeView(custom)
        hostWebView?.evaluateJavascript(WebVideoSniffer.exitFullscreenJs(), null)
        return true
    }

    fun onActivityResume() {
        _activeWebView.value?.let {
            it.onResume()
            it.resumeTimers()
        }
    }

    fun onActivityPause() {
        clearPendingHoldover()
        flushCookiesAsync(force = true)
        _activeWebView.value?.let {
            it.onPause()
            it.pauseTimers()
        }
    }

    /** 清理全部 WebView 缓存、Cookie、DOM 存储与后退历史。 */
    fun clearAllWebViewData() {
        runCatching {
            liveWebViews.values.forEach { webView ->
                webView.clearCache(true)
                webView.clearFormData()
                webView.clearHistory()
            }
            WebStorage.getInstance().deleteAllData()
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            lastCookieFlushElapsedMs = SystemClock.elapsedRealtime()
        }
        _tabs.update { list ->
            list.map { it.copy(canGoBack = false, canGoForward = false, savedBundle = null) }
        }
    }

    /** 销毁所有 WebView 实例，在 Activity 销毁时调用。 */
    fun destroyAll() {
        flushCookiesAsync(force = true)
        exitCustomFullscreen()
        clearPendingHoldover()
        pendingPopupWebViews.entries.toList().forEach { (popupView, timeoutRunnable) ->
            mainHandler.removeCallbacks(timeoutRunnable)
            destroyWebView(popupView)
        }
        pendingPopupWebViews.clear()
        desktopViewportScripts.values.forEach { runCatching { it.remove() } }
        desktopViewportScripts.clear()
        appliedDesktopSpecs.clear()
        appliedUaByView.clear()
        committedTabIds.clear()
        liveWebViews.values.toList().forEach(::destroyWebView)
        liveWebViews.clear()
        localHtmlFlags.clear()
        _activeProgress.value = BrowserProgressState()
        _activeWebView.value = null
        _stageState.value = WebViewStageState()
        pixelCopyThread?.quitSafely()
        pixelCopyThread = null
        pixelCopyHandler = null
    }

    /** 按规格创建默认硬件渲染节点 WebView 并写入完整安全/渲染参数。 */
    @SuppressLint("SetJavaScriptEnabled")
    fun createWebViewForTab(tab: BrowserTabState): WebView {
        val webView = configureWebViewInstance(WebView(context), tab)
        installWebViewClients(webView = webView, tabId = tab.id, popupPromotion = null)
        return webView
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebViewInstance(webView: WebView, tab: BrowserTabState): WebView {
        // 保持默认的 View.LAYER_TYPE_NONE：Window 已开启硬件加速，WebView 直接通过 GPU RenderNode 合成，
        // 避免 LAYER_TYPE_HARDWARE 额外分配全屏离屏 FBO 纹理导致的掉帧与显存开销。
        webView.isFocusable = true
        webView.isFocusableInTouchMode = true
        webView.overScrollMode = View.OVER_SCROLL_NEVER

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            @Suppress("DEPRECATION")
            databaseEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            mediaPlaybackRequiresUserGesture = false
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            setSupportMultipleWindows(true)
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            allowFileAccess = tab.isLocalHtml
            allowContentAccess = tab.isLocalHtml
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
        }
        if (defaultMetadataSnapshot == null) {
            defaultMetadataSnapshot = extractBaseUserAgentMetadata(webView.settings)
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
            runCatching {
                WebSettingsCompat.setRequestedWithHeaderOriginAllowList(webView.settings, emptySet())
            }
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEBVIEW_MEDIA_INTEGRITY_API_STATUS)) {
            runCatching {
                val config = WebViewMediaIntegrityApiStatusConfig.Builder(
                    WebViewMediaIntegrityApiStatusConfig.WEBVIEW_MEDIA_INTEGRITY_API_ENABLED_WITHOUT_APP_IDENTITY,
                ).build()
                WebSettingsCompat.setWebViewMediaIntegrityApiStatus(webView.settings, config)
            }
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.BACK_FORWARD_CACHE)) {
            runCatching {
                WebSettingsCompat.setBackForwardCacheEnabled(webView.settings, true)
            }
        }
        applySettingsToWebView(webView, tab)

        var lastLayoutWidth = 0
        webView.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
            val newWidth = right - left
            if (newWidth > 0 && newWidth != lastLayoutWidth) {
                lastLayoutWidth = newWidth
                val currentTab = _tabs.value.firstOrNull { it.id == tab.id }
                if (currentTab != null) {
                    applySettingsToWebView(webView, currentTab)
                }
            }
        }

        runCatching {
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
        }
        return webView
    }

    private fun installWebViewClients(
        webView: WebView,
        tabId: String,
        popupPromotion: ((String?) -> PopupPromoteResult)?,
    ) {
        var promoted = popupPromotion == null

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                callbacks.shouldInterceptRequest(tabId, view, request)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.isForMainFrame && popupPromotion != null && !promoted) {
                    when (popupPromotion(request.url?.toString())) {
                        PopupPromoteResult.Promoted -> promoted = true
                        PopupPromoteResult.Defer -> return false
                        PopupPromoteResult.Blocked -> return true
                    }
                }
                if (callbacks.shouldOverrideUrlLoading(tabId, request)) return true
                val scheme = request.url.scheme?.lowercase(Locale.ROOT).orEmpty()
                val allowed = scheme in ALLOWED_WEB_SCHEMES ||
                    (isTabLocalHtml(tabId) && scheme in ALLOWED_LOCAL_SCHEMES)
                if (!allowed) {
                    if (request.isForMainFrame) {
                        callbacks.onExternalSchemeBlocked(request.url.toString())
                    }
                    return true
                }
                return false
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (popupPromotion != null && !promoted) {
                    when (popupPromotion(url)) {
                        PopupPromoteResult.Promoted -> promoted = true
                        PopupPromoteResult.Defer -> return
                        PopupPromoteResult.Blocked -> {
                            view?.stopLoading()
                            return
                        }
                    }
                }
                val resolvedUrl = url.orEmpty()
                updateTab(tabId) { current ->
                    current.copy(
                        url = resolvedUrl.ifBlank { current.url },
                        isHome = false,
                        isLoading = true,
                        progress = 10,
                        canGoBack = view?.canGoBack() ?: current.canGoBack,
                        canGoForward = view?.canGoForward() ?: current.canGoForward,
                    )
                }
                syncActiveProgressIfCurrent(tabId, isLoading = true, progress = 10)
                if (resolvedUrl.isNotBlank()) callbacks.onPageStarted(tabId, resolvedUrl)
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                if (!promoted) return
                val resolvedUrl = url.orEmpty()
                updateTab(tabId) { current ->
                    current.copy(
                        url = resolvedUrl.ifBlank { current.url },
                        canGoBack = view?.canGoBack() ?: current.canGoBack,
                        canGoForward = view?.canGoForward() ?: current.canGoForward,
                    )
                }
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                if (!promoted) return
                val cleanUrl = url?.trim().orEmpty()
                if (cleanUrl != "about:blank") {
                    committedTabIds.add(tabId)
                    if (tabId == _activeTabId.value) {
                        completeStageTransition(expectedTabId = tabId)
                    }
                }
                if (view != null && !desktopViewportScripts.containsKey(tabId)) {
                    applyDesktopViewportRuntime(tabId, view, checkOverflow = false)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (!promoted) return
                val cleanUrl = url?.trim().orEmpty()
                if (cleanUrl != "about:blank") {
                    committedTabIds.add(tabId)
                    if (tabId == _activeTabId.value) {
                        completeStageTransition(expectedTabId = tabId)
                    }
                    if (!isTabLocalHtml(tabId)) {
                        flushCookiesAsync(force = false)
                    }
                }
                val pageTitle = view?.title?.takeIf { it.isNotBlank() }
                val resolvedUrl = url.orEmpty()
                updateTab(tabId) { current ->
                    current.copy(
                        url = resolvedUrl.ifBlank { current.url },
                        title = pageTitle ?: current.title,
                        isLoading = false,
                        progress = 100,
                        canGoBack = view?.canGoBack() ?: current.canGoBack,
                        canGoForward = view?.canGoForward() ?: current.canGoForward,
                    )
                }
                syncActiveProgressIfCurrent(tabId, isLoading = false, progress = 100)
                if (view != null && !desktopViewportScripts.containsKey(tabId)) {
                    applyDesktopViewportRuntime(tabId, view, checkOverflow = true)
                    view.postDelayed(
                        {
                            if (liveWebViews[tabId] === view) {
                                applyDesktopViewportRuntime(tabId, view, checkOverflow = true)
                            }
                        },
                        450L,
                    )
                }
                callbacks.onPageFinished(tabId, resolvedUrl, pageTitle)
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?,
            ) {
                if (request?.isForMainFrame == true) {
                    if (!promoted) return
                    if (tabId == _activeTabId.value) {
                        completeStageTransition(expectedTabId = tabId)
                    }
                    updateTab(tabId) { current ->
                        current.copy(isLoading = false, progress = 100)
                    }
                    syncActiveProgressIfCurrent(tabId, isLoading = false, progress = 100)
                    callbacks.onMainFrameError(
                        tabId = tabId,
                        description = error?.description?.toString().orEmpty(),
                    )
                }
            }

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: WebResourceResponse?,
            ) {
                if (request?.isForMainFrame == true) {
                    if (!promoted) return
                    val status = errorResponse?.statusCode ?: 0
                    if (status >= 400) {
                        if (tabId == _activeTabId.value) {
                            completeStageTransition(expectedTabId = tabId)
                        }
                        callbacks.onMainFrameError(
                            tabId = tabId,
                            description = "HTTP $status ${errorResponse?.reasonPhrase.orEmpty()}".trim(),
                        )
                    }
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (!promoted) return
                val clamped = newProgress.coerceIn(0, 100)
                val loading = clamped in 1..99
                if (tabId == _activeTabId.value) {
                    _activeProgress.value = BrowserProgressState(isLoading = loading, progress = clamped)
                }
                val back = view?.canGoBack()
                val forward = view?.canGoForward()
                val currentTab = _tabs.value.firstOrNull { it.id == tabId }
                if (currentTab != null && (
                        currentTab.isLoading != loading ||
                            (back != null && currentTab.canGoBack != back) ||
                            (forward != null && currentTab.canGoForward != forward)
                    )
                ) {
                    updateTab(tabId) { current ->
                        current.copy(
                            progress = clamped,
                            isLoading = loading,
                            canGoBack = back ?: current.canGoBack,
                            canGoForward = forward ?: current.canGoForward,
                        )
                    }
                }
                callbacks.onProgressChanged(tabId, newProgress)
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                if (!promoted) return
                val clean = title?.trim().orEmpty()
                if (clean.isNotEmpty()) {
                    updateTab(tabId) { it.copy(title = clean) }
                    callbacks.onReceivedTitle(tabId, clean)
                }
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?,
            ): Boolean {
                val hit = view?.hitTestResult
                val targetUrl = hit?.takeIf {
                    it.type == WebView.HitTestResult.SRC_ANCHOR_TYPE
                }?.extra
                if (!callbacks.onCreateWindow(tabId, targetUrl, isUserGesture)) return false
                if (!targetUrl.isNullOrBlank()) {
                    openUrl(targetUrl, newTab = true)
                    return false
                }
                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                val popupWebView = createPopupWebView(sourceTabId = tabId, isUserGesture = isUserGesture)
                transport.webView = popupWebView
                resultMsg.sendToTarget()
                return true
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view == null || callback == null) {
                    callback?.onCustomViewHidden()
                    return
                }
                if (_customFullscreenView.value != null) {
                    callback.onCustomViewHidden()
                    return
                }
                customViewCallback = callback
                fullscreenWebView = webView
                callbacks.onShowCustomView(view, callback)
                _customFullscreenView.value = view
            }

            override fun onHideCustomView() {
                exitCustomFullscreen()
            }
        }

        webView.setDownloadListener { url, userAgent, contentDisposition, mimetype, contentLength ->
            callbacks.onDownloadStart(url, userAgent, contentDisposition, mimetype, contentLength)
        }
    }

    private fun createPopupWebView(
        sourceTabId: String,
        isUserGesture: Boolean,
    ): WebView {
        val popupId = UUID.randomUUID().toString()
        val sourceTab = _tabs.value.firstOrNull { it.id == sourceTabId }
        val placeholderTab = BrowserTabState(
            id = popupId,
            url = "",
            title = "",
            isHome = false,
            progress = 5,
            isLoading = true,
            canGoBack = false,
            canGoForward = false,
            navModeOverride = sourceTab?.navModeOverride,
            userAgentOverride = sourceTab?.userAgentOverride,
            zoomPercentOverride = sourceTab?.zoomPercentOverride,
            adBlockOverride = sourceTab?.adBlockOverride,
        )
        val popupWebView = configureWebViewInstance(WebView(context), placeholderTab)
        var promoted = false
        var cancelled = false

        val timeoutRunnable = Runnable {
            if (!promoted && !cancelled) {
                cancelled = true
                pendingPopupWebViews.remove(popupWebView)
                destroyWebView(popupWebView)
            }
        }
        pendingPopupWebViews[popupWebView] = timeoutRunnable
        mainHandler.postDelayed(timeoutRunnable, POPUP_ORPHAN_TIMEOUT_MS)

        fun abortPopup() {
            if (!cancelled) {
                cancelled = true
                pendingPopupWebViews.remove(popupWebView)?.let(mainHandler::removeCallbacks)
                popupWebView.post { destroyWebView(popupWebView) }
            }
        }

        installWebViewClients(popupWebView, popupId) { rawUrl ->
            if (cancelled) return@installWebViewClients PopupPromoteResult.Blocked
            if (promoted) return@installWebViewClients PopupPromoteResult.Promoted
            val clean = rawUrl?.trim().orEmpty()
            if (clean.isBlank() || clean == "about:blank") {
                return@installWebViewClients PopupPromoteResult.Defer
            }
            val scheme = runCatching { Uri.parse(clean).scheme?.lowercase(Locale.ROOT).orEmpty() }.getOrDefault("")
            if (scheme !in ALLOWED_WEB_SCHEMES) {
                callbacks.onExternalSchemeBlocked(clean)
                abortPopup()
                return@installWebViewClients PopupPromoteResult.Blocked
            }
            if (!callbacks.onCreateWindow(sourceTabId, clean, isUserGesture)) {
                abortPopup()
                return@installWebViewClients PopupPromoteResult.Blocked
            }

            // 直接复用当前已绑定 WebViewTransport 的实例晋升为正式新标签，避免创建双 WebView 导致的加载卡顿与紫色闪屏。
            promoted = true
            pendingPopupWebViews.remove(popupWebView)?.let(mainHandler::removeCallbacks)

            val previousTab = currentActiveTab()
            val previousWebView = _activeWebView.value
            if (previousWebView != null && !previousTab.isHome) {
                captureThumbnailAsync(previousTab.id, previousWebView)
            }

            val created = placeholderTab.copy(
                url = clean,
                title = clean,
                progress = 10,
                isLoading = true,
            )
            evictExcessForIncomingTab(incomingTabId = popupId, preserveTabId = previousTab.id)
            liveWebViews[popupId] = popupWebView
            localHtmlFlags[popupId] = false
            _tabs.update { it + created }
            _activeTabId.value = popupId
            syncActiveProgressFromTab(created)
            applySettingsToWebView(popupWebView, created)
            beginStageTransition(
                newTabId = popupId,
                newWebView = popupWebView,
                previousWebView = previousWebView,
                previousTabId = previousTab.id,
                previousWasHome = previousTab.isHome,
            )
            updateRendererPriorities(popupId)
            PopupPromoteResult.Promoted
        }
        return popupWebView
    }

    private fun ensureWebViewForTab(
        tab: BrowserTabState,
        loadInitialUrl: Boolean,
        preserveTabId: String? = null,
    ): WebView {
        val existing = liveWebViews[tab.id]
        if (existing != null) {
            touchLru(tab.id, existing)
            applySettingsToWebView(existing, tab)
            return existing
        }

        evictExcessForIncomingTab(incomingTabId = tab.id, preserveTabId = preserveTabId)

        val created = createWebViewForTab(tab)
        liveWebViews[tab.id] = created
        localHtmlFlags[tab.id] = tab.isLocalHtml

        if (loadInitialUrl) {
            val restored = tab.savedBundle?.let { bundle ->
                runCatching { created.restoreState(bundle) != null }.getOrDefault(false)
            } ?: false
            if (!restored && tab.url.isNotBlank()) {
                created.loadUrl(tab.url)
            }
        }
        return created
    }

    private fun evictExcessForIncomingTab(incomingTabId: String, preserveTabId: String?) {
        while (liveWebViews.size >= maxLiveWebViews) {
            val eldestId = liveWebViews.keys.firstOrNull { it != incomingTabId && it != preserveTabId } ?: break
            evictLiveWebView(eldestId)
        }
    }

    private fun evictExcessLiveWebViews(activeId: String) {
        while (liveWebViews.size > maxLiveWebViews) {
            val eldestId = liveWebViews.keys.firstOrNull { it != activeId } ?: break
            evictLiveWebView(eldestId)
        }
    }

    private fun evictLiveWebView(tabId: String) {
        val eldestView = liveWebViews.remove(tabId) ?: return
        localHtmlFlags.remove(tabId)
        committedTabIds.remove(tabId)
        clearDesktopViewportState(tabId)
        val bundle = Bundle()
        val saved = runCatching { eldestView.saveState(bundle) != null }.getOrDefault(false)
        updateTab(tabId) { prev ->
            prev.copy(savedBundle = if (saved) bundle else prev.savedBundle)
        }
        destroyWebView(eldestView)
    }

    private fun beginStageTransition(
        newTabId: String,
        newWebView: WebView,
        previousWebView: WebView?,
        previousTabId: String?,
        previousWasHome: Boolean,
    ) {
        // 若上一轮过渡尚未完成，先立刻收尾并清理旧垫层，避免同时挂载超过 2 个 WebView。
        if (pendingHoldoverWebView != null || _stageState.value.holdoverHomePage) {
            clearPendingHoldover()
        }
        if (newTabId in committedTabIds) {
            _activeWebView.value = newWebView
            _stageState.value = WebViewStageState(activeWebView = newWebView)
            return
        }
        val useWebHoldover = previousWebView != null && previousWebView !== newWebView
        val useHomeHoldover = previousWasHome && !useWebHoldover
        if (!useWebHoldover && !useHomeHoldover) {
            _activeWebView.value = newWebView
            _stageState.value = WebViewStageState(activeWebView = newWebView)
            return
        }
        pendingHoldoverTabId = previousTabId
        pendingHoldoverWebView = if (useWebHoldover) previousWebView else null
        _activeWebView.value = newWebView
        _stageState.value = WebViewStageState(
            activeWebView = newWebView,
            holdoverWebView = pendingHoldoverWebView,
            holdoverHomePage = useHomeHoldover,
        )
        mainHandler.postDelayed(stageTransitionTimeoutRunnable, STAGE_TRANSITION_TIMEOUT_MS)
    }

    private fun completeStageTransition(expectedTabId: String?) {
        if (expectedTabId != null && expectedTabId != _activeTabId.value) return
        val retiredTabId = pendingHoldoverTabId
        val retiredView = pendingHoldoverWebView
        val hadHoldover = retiredView != null || _stageState.value.holdoverHomePage
        mainHandler.removeCallbacks(stageTransitionTimeoutRunnable)
        pendingHoldoverTabId = null
        pendingHoldoverWebView = null
        val currentActive = _activeWebView.value
        if (hadHoldover || _stageState.value.activeWebView !== currentActive) {
            _stageState.value = WebViewStageState(activeWebView = currentActive)
        }
        if (retiredTabId != null && retiredView != null && retiredTabId != _activeTabId.value && retiredView !== currentActive) {
            if (liveWebViews[retiredTabId] === retiredView) {
                val bundle = Bundle()
                val saved = runCatching { retiredView.saveState(bundle) != null }.getOrDefault(false)
                runCatching { retiredView.onPause() }
                updateTab(retiredTabId) { prev ->
                    prev.copy(savedBundle = if (saved) bundle else prev.savedBundle)
                }
            }
            evictExcessLiveWebViews(activeId = _activeTabId.value)
        }
        updateRendererPriorities(_activeTabId.value)
    }

    private fun clearPendingHoldover() {
        completeStageTransition(expectedTabId = null)
    }

    private fun pauseAndSnapshot(tabId: String) {
        val view = liveWebViews[tabId] ?: return
        val bundle = Bundle()
        val saved = runCatching { view.saveState(bundle) != null }.getOrDefault(false)
        runCatching { view.onPause() }
        updateTab(tabId) { current ->
            current.copy(savedBundle = if (saved) bundle else current.savedBundle)
        }
    }

    private fun syncActiveProgressFromTab(tab: BrowserTabState?) {
        _activeProgress.value = if (tab == null || tab.isHome) {
            BrowserProgressState()
        } else {
            BrowserProgressState(isLoading = tab.isLoading, progress = tab.progress)
        }
    }

    private fun syncActiveProgressIfCurrent(tabId: String, isLoading: Boolean, progress: Int) {
        if (tabId == _activeTabId.value) {
            _activeProgress.value = BrowserProgressState(
                isLoading = isLoading,
                progress = progress.coerceIn(0, 100),
            )
        }
    }

    private fun updateRendererPriorities(activeId: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        liveWebViews.forEach { (id, view) ->
            runCatching {
                val priority = if (id == activeId) {
                    WebView.RENDERER_PRIORITY_IMPORTANT
                } else {
                    WebView.RENDERER_PRIORITY_BOUND
                }
                view.setRendererPriorityPolicy(priority, true)
            }
        }
    }

    private fun ensurePixelCopyHandler(): Handler {
        pixelCopyHandler?.let { return it }
        val thread = HandlerThread("lunaria-thumb-copy").apply {
            isDaemon = true
            start()
        }
        val handler = Handler(thread.looper)
        pixelCopyThread = thread
        pixelCopyHandler = handler
        return handler
    }

    private fun captureThumbnailAsync(tabId: String, webView: WebView) {
        val activity = context as? Activity ?: return
        val window = activity.window ?: return
        if (!webView.isAttachedToWindow || webView.windowVisibility != View.VISIBLE ||
            webView.width <= 0 || webView.height <= 0
        ) {
            return
        }
        val decor = window.decorView
        if (decor.width <= 0 || decor.height <= 0) return

        val loc = IntArray(2)
        webView.getLocationInWindow(loc)
        val srcRect = Rect(loc[0], loc[1], loc[0] + webView.width, loc[1] + webView.height)
        if (!srcRect.intersect(0, 0, decor.width, decor.height)) return
        if (srcRect.width() <= 0 || srcRect.height() <= 0) return

        val bitmap = Bitmap.createBitmap(THUMB_WIDTH, THUMB_HEIGHT, Bitmap.Config.ARGB_8888)
        val handler = ensurePixelCopyHandler()
        runCatching {
            PixelCopy.request(
                window,
                srcRect,
                bitmap,
                { result ->
                    if (result == PixelCopy.SUCCESS) {
                        val thumb = bitmap.asImageBitmap()
                        mainHandler.post {
                            updateTab(tabId) { current ->
                                if (current.isHome) {
                                    bitmap.recycle()
                                    current
                                } else {
                                    current.copy(thumbnail = thumb)
                                }
                            }
                        }
                    } else {
                        bitmap.recycle()
                    }
                },
                handler,
            )
        }.onFailure {
            bitmap.recycle()
        }
    }

    private fun touchLru(tabId: String, webView: WebView) {
        liveWebViews.remove(tabId)
        liveWebViews[tabId] = webView
    }

    private fun computeSpecForTab(webView: WebView, tab: BrowserTabState): DesktopViewportSpec {
        val effectiveZoom = (tab.zoomPercentOverride ?: callbacks.resolveZoomPercent(tab))
            .coerceIn(BrowserPluginOptions.ZOOM_RANGE)
        val effectiveUa = tab.userAgentOverride ?: callbacks.resolveUserAgent(tab)
        val widthPx = webView.width.takeIf { it > 0 } ?: context.resources.displayMetrics.widthPixels
        val density = webView.resources.displayMetrics.density
        return DesktopViewportAdapter.computeSpec(
            viewportWidthPx = widthPx,
            density = density,
            zoomPercent = effectiveZoom,
            userAgent = effectiveUa,
        )
    }

    private fun applyDesktopViewportRuntime(
        tabId: String,
        webView: WebView,
        checkOverflow: Boolean,
    ) {
        val tab = _tabs.value.firstOrNull { it.id == tabId } ?: return
        if (tab.isHome) return
        val spec = computeSpecForTab(webView, tab)
        if (spec.enabled) {
            webView.evaluateJavascript(
                DesktopViewportAdapter.buildRuntimeApplyScript(
                    spec = spec,
                    checkOverflow = checkOverflow && spec.allowAutoFitOverflow,
                ),
                null,
            )
        }
    }

    private fun clearDesktopViewportState(tabId: String) {
        desktopViewportScripts.remove(tabId)?.let { runCatching { it.remove() } }
        appliedDesktopSpecs.remove(tabId)
    }

    fun resolveUserAgentString(tab: BrowserTabState = currentActiveTab()): String {
        val effectiveUa = tab.userAgentOverride ?: callbacks.resolveUserAgent(tab)
        return resolveIdentity(effectiveUa).userAgent
    }

    private fun resolveIdentity(mode: BrowserUserAgent): BrowserIdentitySpec =
        BrowserUserAgentPolicy.resolveIdentity(
            mode = mode,
            engineVersion = engineVersion,
            base = defaultMetadataSnapshot ?: BaseUserAgentMetadataSnapshot(),
            androidRelease = Build.VERSION.RELEASE.orEmpty(),
        )

    private fun applySettingsToWebView(webView: WebView, tab: BrowserTabState) {
        val effectiveUa = tab.userAgentOverride ?: callbacks.resolveUserAgent(tab)
        val identity = resolveIdentity(effectiveUa)
        val spec = computeSpecForTab(webView, tab)
        val settings = webView.settings
        if (settings.textZoom != spec.textZoomPercent) settings.textZoom = spec.textZoomPercent
        if (settings.loadWithOverviewMode != spec.loadWithOverviewMode) {
            settings.loadWithOverviewMode = spec.loadWithOverviewMode
        }
        if (appliedUaByView[webView] != effectiveUa || settings.userAgentString != identity.userAgent) {
            // 先设置传统 User-Agent，再同步 UserAgentMetadata，保证双通道请求头与 navigator.userAgentData 一致。
            settings.userAgentString = identity.userAgent
            if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
                runCatching {
                    WebSettingsCompat.setUserAgentMetadata(settings, identity.metadata.toWebKitMetadata())
                }
            }
            appliedUaByView[webView] = effectiveUa
        }
        if (spec.enabled) {
            val previousSpec = appliedDesktopSpecs[tab.id]
            if (previousSpec != spec) {
                appliedDesktopSpecs[tab.id] = spec
                desktopViewportScripts.remove(tab.id)?.let { runCatching { it.remove() } }
                if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                    runCatching {
                        WebViewCompat.addDocumentStartJavaScript(
                            webView,
                            DesktopViewportAdapter.buildDocumentStartScript(spec),
                            setOf("*"),
                        )
                    }.getOrNull()?.let { ref ->
                        desktopViewportScripts[tab.id] = ref
                    }
                }
                if (!tab.isHome && !tab.isLoading) {
                    webView.evaluateJavascript(
                        DesktopViewportAdapter.buildRuntimeApplyScript(
                            spec = spec,
                            checkOverflow = spec.allowAutoFitOverflow,
                        ),
                        null,
                    )
                }
            }
        } else {
            clearDesktopViewportState(tab.id)
        }
    }

    private fun flushCookiesAsync(force: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (!force && lastCookieFlushElapsedMs != 0L && now - lastCookieFlushElapsedMs < COOKIE_FLUSH_THROTTLE_MS) {
            return
        }
        lastCookieFlushElapsedMs = now
        runCatching { CookieManager.getInstance().flush() }
    }

    private fun destroyWebView(webView: WebView) {
        appliedUaByView.remove(webView)
        runCatching {
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.stopLoading()
            webView.onPause()
            webView.removeAllViews()
            webView.destroy()
        }
    }

    private fun isTabLocalHtml(tabId: String): Boolean =
        _tabs.value.firstOrNull { it.id == tabId }?.isLocalHtml == true

    private inline fun updateTab(tabId: String, transform: (BrowserTabState) -> BrowserTabState) {
        _tabs.update { list ->
            list.map { if (it.id == tabId) transform(it) else it }
        }
    }

    private fun createHomeTabState(): BrowserTabState = BrowserTabState(
        id = UUID.randomUUID().toString(),
        url = "",
        title = DEFAULT_HOME_TITLE,
        isHome = true,
        progress = 0,
        isLoading = false,
        canGoBack = false,
        canGoForward = false,
    )

    companion object {
        private const val THUMB_WIDTH = 256
        private const val THUMB_HEIGHT = 144
        private const val STAGE_TRANSITION_TIMEOUT_MS = 2_500L
        private const val POPUP_ORPHAN_TIMEOUT_MS = 8_000L
        private const val COOKIE_FLUSH_THROTTLE_MS = 5_000L
        private const val DEFAULT_HOME_TITLE = "新标签页"

        private val ALLOWED_WEB_SCHEMES = setOf("http", "https", "about", "data", "blob", "javascript")
        private val ALLOWED_LOCAL_SCHEMES = setOf("file", "content")
    }
}
