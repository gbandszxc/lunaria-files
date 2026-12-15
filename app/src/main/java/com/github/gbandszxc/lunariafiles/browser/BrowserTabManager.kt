package com.github.gbandszxc.lunariafiles.browser

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Bundle
import android.os.Message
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
import androidx.compose.ui.graphics.toArgb
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.github.gbandszxc.lunariafiles.browser.media.WebVideoSniffer
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserNavMode
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserPluginOptions
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserUserAgent
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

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

    private val _activeWebView = MutableStateFlow<WebView?>(null)
    val activeWebViewFlow: StateFlow<WebView?> = _activeWebView.asStateFlow()
    val activeWebView: WebView?
        get() = _activeWebView.value

    private val _customFullscreenView = MutableStateFlow<View?>(null)
    val customFullscreenView: StateFlow<View?> = _customFullscreenView.asStateFlow()

    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var fullscreenWebView: WebView? = null

    /** 按最近使用顺序保存活跃 WebView；头部是最久未使用的可淘汰实例。 */
    private val liveWebViews = LinkedHashMap<String, WebView>(4, 0.75f, false)
    private val localHtmlFlags = mutableMapOf<String, Boolean>()
    private val desktopViewportScripts = mutableMapOf<String, ScriptHandler>()
    private val appliedDesktopSpecs = mutableMapOf<String, DesktopViewportSpec>()
    private val systemDefaultUserAgent: String by lazy {
        runCatching { WebSettings.getDefaultUserAgent(context) }.getOrDefault("")
    }

    private var defaultUserAgent: BrowserUserAgent = BrowserUserAgent.Desktop
    private var defaultZoomPercent: Int = BrowserPluginOptions.DEFAULT_ZOOM_PERCENT

    fun currentActiveTab(): BrowserTabState =
        _tabs.value.firstOrNull { it.id == _activeTabId.value } ?: _tabs.value.first()

    /** 新建并切换到主页标签。 */
    fun openHomeTab(): String {
        if (_customFullscreenView.value != null) exitCustomFullscreen()
        val currentId = _activeTabId.value
        pauseAndSnapshot(currentId)
        val homeTab = createHomeTabState()
        _tabs.update { it + homeTab }
        _activeTabId.value = homeTab.id
        _activeWebView.value = null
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
            _activeWebView.value = targetView
            targetView.onResume()
            targetView.loadUrl(normalizedUrl)
            return current.id
        }

        val currentId = _activeTabId.value
        pauseAndSnapshot(currentId)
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
        val webView = ensureWebViewForTab(created, loadInitialUrl = true)
        _activeWebView.value = webView
        return created.id
    }

    /** 切换到指定标签，并在需要时重建或恢复其 WebView。 */
    fun selectTab(id: String) {
        if (_customFullscreenView.value != null) exitCustomFullscreen()
        val target = _tabs.value.firstOrNull { it.id == id } ?: return
        val currentId = _activeTabId.value
        if (currentId != id) {
            pauseAndSnapshot(currentId)
            _activeTabId.value = id
        }
        if (target.isHome) {
            _activeWebView.value = null
            return
        }
        val webView = ensureWebViewForTab(target, loadInitialUrl = true)
        webView.onResume()
        _activeWebView.value = webView
    }

    /** 关闭指定标签并销毁其关联 WebView；若为最后一个标签则退回全新主页标签。 */
    fun closeTab(id: String) {
        if (_customFullscreenView.value != null && _activeTabId.value == id) {
            exitCustomFullscreen()
        }
        val currentTabs = _tabs.value
        val removedIndex = currentTabs.indexOfFirst { it.id == id }
        if (removedIndex < 0) return

        liveWebViews.remove(id)?.let(::destroyWebView)
        localHtmlFlags.remove(id)
        clearDesktopViewportState(id)

        val remaining = currentTabs.filterNot { it.id == id }
        if (remaining.isEmpty()) {
            val freshHome = createHomeTabState()
            _tabs.value = listOf(freshHome)
            _activeTabId.value = freshHome.id
            _activeWebView.value = null
            return
        }

        _tabs.value = remaining
        if (_activeTabId.value == id) {
            val fallback = remaining[removedIndex.coerceAtMost(remaining.lastIndex)]
            _activeTabId.value = fallback.id
            if (fallback.isHome) {
                _activeWebView.value = null
            } else {
                val webView = ensureWebViewForTab(fallback, loadInitialUrl = true)
                webView.onResume()
                _activeWebView.value = webView
            }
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
        val current = currentActiveTab()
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
        _activeWebView.value = null
    }

    fun reload() {
        val active = currentActiveTab()
        if (!active.isHome) {
            _activeWebView.value?.reload()
        }
    }

    fun stopLoading() {
        val active = currentActiveTab()
        _activeWebView.value?.stopLoading()
        updateTab(active.id) { it.copy(isLoading = false) }
    }

    fun goBack() {
        val view = _activeWebView.value ?: return
        if (view.canGoBack()) view.goBack()
    }

    fun goForward() {
        val view = _activeWebView.value ?: return
        if (view.canGoForward()) view.goForward()
    }

    /** 在打开控制台前刷新当前活跃标签预览图，保证胶卷卡片显示实时截图。 */
    fun updateActiveTabThumbnail() {
        val activeId = _activeTabId.value
        val webView = liveWebViews[activeId] ?: return
        val thumb = captureThumbnail(webView) ?: return
        updateTab(activeId) { it.copy(thumbnail = thumb) }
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
        }
        _tabs.update { list ->
            list.map { it.copy(canGoBack = false, canGoForward = false, savedBundle = null) }
        }
    }

    /** 销毁所有 WebView 实例，在 Activity 销毁时调用。 */
    fun destroyAll() {
        exitCustomFullscreen()
        desktopViewportScripts.values.forEach { runCatching { it.remove() } }
        desktopViewportScripts.clear()
        appliedDesktopSpecs.clear()
        liveWebViews.values.toList().forEach(::destroyWebView)
        liveWebViews.clear()
        localHtmlFlags.clear()
        _activeWebView.value = null
    }

    /** 按规格创建硬件加速 WebView 并写入完整安全/渲染参数。 */
    @SuppressLint("SetJavaScriptEnabled")
    fun createWebViewForTab(tab: BrowserTabState): WebView {
        val webView = WebView(context)
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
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

        val tabId = tab.id
        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                callbacks.shouldInterceptRequest(tabId, view, request)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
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
                if (resolvedUrl.isNotBlank()) callbacks.onPageStarted(tabId, resolvedUrl)
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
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
                if (view != null) {
                    applyDesktopViewportRuntime(tabId, view, checkOverflow = false)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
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
                if (view != null) {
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
                    updateTab(tabId) { current ->
                        current.copy(isLoading = false, progress = 100)
                    }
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
                    val status = errorResponse?.statusCode ?: 0
                    if (status >= 400) {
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
                updateTab(tabId) { current ->
                    current.copy(
                        progress = newProgress.coerceIn(0, 100),
                        isLoading = newProgress in 1..99,
                        canGoBack = view?.canGoBack() ?: current.canGoBack,
                        canGoForward = view?.canGoForward() ?: current.canGoForward,
                    )
                }
                callbacks.onProgressChanged(tabId, newProgress)
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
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
                val probe = WebView(context)
                var handled = false
                fun dispatchPopup(popupUrl: String?) {
                    if (handled) return
                    val clean = popupUrl?.trim().orEmpty()
                    if (clean.isBlank() || clean == "about:blank") return
                    handled = true
                    if (callbacks.onCreateWindow(tabId, clean, isUserGesture)) {
                        openUrl(clean, newTab = true)
                    }
                    probe.post { destroyWebView(probe) }
                }
                probe.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        dispatchPopup(request.url.toString())
                        return true
                    }

                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                        dispatchPopup(url)
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        if (!handled) {
                            handled = true
                            probe.post { destroyWebView(probe) }
                        }
                    }
                }
                transport.webView = probe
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
        return webView
    }

    private fun ensureWebViewForTab(tab: BrowserTabState, loadInitialUrl: Boolean): WebView {
        val existing = liveWebViews[tab.id]
        if (existing != null) {
            touchLru(tab.id, existing)
            applySettingsToWebView(existing, tab)
            return existing
        }

        while (liveWebViews.size >= maxLiveWebViews) {
            val eldestId = liveWebViews.keys.firstOrNull { it != tab.id } ?: break
            val eldestView = liveWebViews.remove(eldestId) ?: break
            localHtmlFlags.remove(eldestId)
            clearDesktopViewportState(eldestId)
            val bundle = Bundle()
            val thumb = captureThumbnail(eldestView)
            val saved = runCatching { eldestView.saveState(bundle) != null }.getOrDefault(false)
            updateTab(eldestId) { prev ->
                prev.copy(
                    savedBundle = if (saved) bundle else prev.savedBundle,
                    thumbnail = thumb ?: prev.thumbnail,
                )
            }
            destroyWebView(eldestView)
        }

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

    private fun pauseAndSnapshot(tabId: String) {
        val view = liveWebViews[tabId] ?: return
        val bundle = Bundle()
        val thumb = captureThumbnail(view)
        val saved = runCatching { view.saveState(bundle) != null }.getOrDefault(false)
        runCatching { view.onPause() }
        updateTab(tabId) { current ->
            current.copy(
                savedBundle = if (saved) bundle else current.savedBundle,
                thumbnail = thumb ?: current.thumbnail,
            )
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

    private fun applySettingsToWebView(webView: WebView, tab: BrowserTabState) {
        val effectiveUa = tab.userAgentOverride ?: callbacks.resolveUserAgent(tab)
        val uaString = mapUserAgent(effectiveUa)
        val spec = computeSpecForTab(webView, tab)
        webView.settings.apply {
            if (textZoom != spec.textZoomPercent) textZoom = spec.textZoomPercent
            if (loadWithOverviewMode != spec.loadWithOverviewMode) {
                loadWithOverviewMode = spec.loadWithOverviewMode
            }
            if (userAgentString != uaString) userAgentString = uaString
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

    private fun mapUserAgent(mode: BrowserUserAgent): String = when (mode) {
        BrowserUserAgent.Desktop -> DESKTOP_USER_AGENT
        BrowserUserAgent.Mobile -> MOBILE_USER_AGENT
        BrowserUserAgent.Tv -> systemDefaultUserAgent
    }

    private fun captureThumbnail(webView: WebView): ImageBitmap? = runCatching {
        if (webView.width <= 0 || webView.height <= 0) return@runCatching null
        val bitmap = Bitmap.createBitmap(THUMB_WIDTH, THUMB_HEIGHT, Bitmap.Config.RGB_565)
        val canvas = Canvas(bitmap)
        canvas.drawColor(TvColors.Background.toArgb())
        val scaleX = THUMB_WIDTH.toFloat() / webView.width.toFloat()
        val scaleY = THUMB_HEIGHT.toFloat() / webView.height.toFloat()
        canvas.scale(scaleX, scaleY)
        canvas.translate(-webView.scrollX.toFloat(), -webView.scrollY.toFloat())
        webView.draw(canvas)
        bitmap.asImageBitmap()
    }.getOrNull()

    private fun destroyWebView(webView: WebView) {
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
        private const val DEFAULT_HOME_TITLE = "新标签页"

        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val MOBILE_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        private val ALLOWED_WEB_SCHEMES = setOf("http", "https", "about", "data", "blob", "javascript")
        private val ALLOWED_LOCAL_SCHEMES = setOf("file", "content")
    }
}
