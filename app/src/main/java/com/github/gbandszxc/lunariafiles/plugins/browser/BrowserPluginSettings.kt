package com.github.gbandszxc.lunariafiles.plugins.browser

import android.content.Context
import android.os.Environment
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.gbandszxc.lunariafiles.R
import com.github.gbandszxc.lunariafiles.ScreenshotDirectoryDialog
import com.github.gbandszxc.lunariafiles.SettingsGroup
import com.github.gbandszxc.lunariafiles.SettingsGroupDivider
import com.github.gbandszxc.lunariafiles.SettingsRow
import com.github.gbandszxc.lunariafiles.browser.companion.CompanionCommand
import com.github.gbandszxc.lunariafiles.browser.companion.CompanionMode
import com.github.gbandszxc.lunariafiles.browser.companion.CompanionServerSnapshot
import com.github.gbandszxc.lunariafiles.browser.companion.LanCompanionServer
import com.github.gbandszxc.lunariafiles.browser.companion.PhoneCompanionDialog
import com.github.gbandszxc.lunariafiles.data.SmbConnectionInfo
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserNavMode
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserPluginOptions
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserSearchEngine
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserUserAgent
import com.github.gbandszxc.lunariafiles.data.persistence.ScreenshotDirectory
import com.github.gbandszxc.lunariafiles.data.persistence.SmbConnectionRepository
import com.github.gbandszxc.lunariafiles.data.persistence.WebBrowserRepository
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvActionTone
import com.github.gbandszxc.lunariafiles.ui.components.TvChip
import com.github.gbandszxc.lunariafiles.ui.components.TvDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvHintHost
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvMenuItem
import com.github.gbandszxc.lunariafiles.ui.components.TvPercentagePicker
import com.github.gbandszxc.lunariafiles.ui.components.rememberTvHintState
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvPillShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvSizes
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 网页浏览器内置插件设置页：管理入口曝光、默认浏览与净化策略、下载位置与系统 WebView 内核诊断升级。
 */
@Composable
internal fun BrowserPluginSettingsScreen(
    values: Map<String, String>,
    modifier: Modifier,
    general: @Composable () -> Unit,
    save: (String, String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val browserRepo = remember(context) { WebBrowserRepository(context) }
    val smbRepo = remember(context) { SmbConnectionRepository(context) }
    val opts = remember(values) { BrowserPluginOptions.fromMap(values) }
    val pluginEnabledState by browserRepo.pluginEnabled.collectAsStateWithLifecycle(initialValue = null)
    val connections by smbRepo.all.collectAsStateWithLifecycle(initialValue = null)
    val hint = rememberTvHintState()

    var diagnostics by remember { mutableStateOf<WebViewDiagnostics?>(null) }
    var diagRefreshToken by remember { mutableIntStateOf(0) }
    var switchSettingsNotice by remember { mutableStateOf<String?>(null) }
    var clearingData by remember { mutableStateOf(false) }

    var choosingNavMode by remember { mutableStateOf(false) }
    var choosingUserAgent by remember { mutableStateOf(false) }
    var choosingZoom by remember { mutableStateOf(false) }
    var choosingSearchEngine by remember { mutableStateOf(false) }
    var choosingDownloadDir by remember { mutableStateOf(false) }
    var showDiagnosticsDetail by remember { mutableStateOf(false) }
    var showPackagePicker by remember { mutableStateOf(false) }
    var showCompanionUpload by remember { mutableStateOf(false) }
    var companionSelectedIp by remember { mutableStateOf<String?>(null) }
    var companionSnapshot by remember { mutableStateOf(CompanionServerSnapshot()) }
    var pendingCompanionUploadFile by remember { mutableStateOf<File?>(null) }
    var confirmClearData by remember { mutableStateOf(false) }

    val navModeFocus = remember { FocusRequester() }
    val userAgentFocus = remember { FocusRequester() }
    val zoomFocus = remember { FocusRequester() }
    val searchEngineFocus = remember { FocusRequester() }
    val downloadDirFocus = remember { FocusRequester() }
    val diagnosticsFocus = remember { FocusRequester() }
    val packagePickerFocus = remember { FocusRequester() }
    val companionUploadFocus = remember { FocusRequester() }
    val clearDataFocus = remember { FocusRequester() }
    var returnTo by remember { mutableStateOf<FocusRequester?>(null) }

    LifecycleResumeEffect(Unit) {
        diagRefreshToken += 1
        onPauseOrDispose { }
    }

    LaunchedEffect(diagRefreshToken) {
        diagnostics = inspectWebView(context)
    }

    LaunchedEffect(pluginEnabledState, opts.showLauncherIcon) {
        val pluginEnabled = pluginEnabledState ?: return@LaunchedEffect
        BrowserLauncherAlias.sync(
            context = context,
            pluginEnabled = pluginEnabled,
            showLauncherIcon = opts.showLauncherIcon,
        )
    }

    val anyDialogOpen = choosingNavMode || choosingUserAgent || choosingZoom ||
        choosingSearchEngine || choosingDownloadDir || showDiagnosticsDetail ||
        showPackagePicker || showCompanionUpload || pendingCompanionUploadFile != null || confirmClearData

    DisposableEffect(showCompanionUpload) {
        if (!showCompanionUpload) {
            companionSnapshot = CompanionServerSnapshot()
            return@DisposableEffect onDispose {}
        }
        val uploadDir = File(context.cacheDir, "companion-uploads").apply { mkdirs() }
        val server = LanCompanionServer(
            uploadDir = uploadDir,
            companionHtmlProvider = {
                context.assets.open("browser_companion/index.html").use { it.readBytes() }
            },
            modeProvider = { CompanionMode.WebViewUploadOnly },
        )
        val collectJob = scope.launch {
            launch { server.snapshot.collect { companionSnapshot = it } }
            launch {
                server.commands.collect { cmd ->
                    if (cmd is CompanionCommand.UploadedPackage) {
                        pendingCompanionUploadFile?.delete()
                        pendingCompanionUploadFile = cmd.file
                        showCompanionUpload = false
                    }
                }
            }
        }
        scope.launch(Dispatchers.IO) {
            server.start()
        }
        onDispose {
            collectJob.cancel()
            server.stop()
            companionSnapshot = CompanionServerSnapshot()
        }
    }

    LaunchedEffect(anyDialogOpen) {
        if (!anyDialogOpen) {
            returnTo?.let { target ->
                runCatching { target.requestFocus() }
                returnTo = null
            }
        }
    }

    var hintPopupActive by remember { mutableStateOf(false) }
    LaunchedEffect(hint.message, hint.revision) {
        if (hint.message != null) {
            hintPopupActive = true
        } else if (hintPopupActive) {
            delay(250)
            hintPopupActive = false
        }
    }

    BrowserSettingsGroup("常规") {
        general()
        SettingsGroupDivider()
        SettingsRow(
            icon = TvIcons.Globe,
            title = "主页顶栏显示独立入口",
            description = "开启后在文件主页顶栏固定「浏览器」快捷图标；关闭时收纳于「扩展」应用坞（与扩展应用页的顶栏固定开关实时同步）。",
            modifier = modifier,
            checked = opts.showTopBarEntry,
            onClick = {
                save(WebBrowserRepository.KEY_SHOW_TOP_BAR_ENTRY, (!opts.showTopBarEntry).toString())
            },
        )
        SettingsGroupDivider()
        SettingsRow(
            icon = TvIcons.ExternalLink,
            title = "在电视桌面显示独立图标",
            description = "启用后在电视桌面显示「Lunaria Browser」独立入口。",
            modifier = modifier,
            checked = opts.showLauncherIcon,
            onClick = {
                val next = !opts.showLauncherIcon
                save(WebBrowserRepository.KEY_SHOW_LAUNCHER_ICON, next.toString())
                scope.launch {
                    val enabled = pluginEnabledState ?: browserRepo.pluginEnabled.first()
                    BrowserLauncherAlias.sync(
                        context = context,
                        pluginEnabled = enabled,
                        showLauncherIcon = next,
                    )
                }
            },
        )
    }

    BrowserSettingsGroup("浏览与净化") {
        SettingsRow(
            icon = TvIcons.MousePointer,
            title = "默认导航模式",
            description = "选择网页遥控器交互方式；也可在浏览器工具栏中按站点切换。",
            modifier = modifier.focusRequester(navModeFocus),
            detail = opts.defaultNavMode.label,
            onClick = {
                returnTo = navModeFocus
                choosingNavMode = true
            },
        )
        SettingsGroupDivider()
        SettingsRow(
            icon = TvIcons.Monitor,
            title = "默认浏览器标识",
            description = "设置网页请求默认使用的 User-Agent 身份。",
            modifier = modifier.focusRequester(userAgentFocus),
            detail = opts.defaultUserAgent.label,
            onClick = {
                returnTo = userAgentFocus
                choosingUserAgent = true
            },
        )
        SettingsGroupDivider()
        SettingsRow(
            icon = TvIcons.Shield,
            title = "广告与恶意弹窗拦截",
            description = "拦截常见网页广告资源请求与自动弹出的恶意跳转窗口。",
            modifier = modifier,
            checked = opts.adBlockEnabled,
            onClick = {
                save(WebBrowserRepository.KEY_AD_BLOCK, (!opts.adBlockEnabled).toString())
            },
        )
        SettingsGroupDivider()
        SettingsRow(
            icon = TvIcons.ZoomIn,
            title = "默认页面缩放",
            description = "调整网页排版与文字在电视屏幕上的默认显示比例。",
            modifier = modifier.focusRequester(zoomFocus),
            detail = "${opts.defaultZoomPercent}%",
            onClick = {
                returnTo = zoomFocus
                choosingZoom = true
            },
        )
        SettingsGroupDivider()
        SettingsRow(
            icon = TvIcons.Search,
            title = "默认搜索引擎",
            description = "地址栏输入关键词时使用的默认检索服务。",
            modifier = modifier.focusRequester(searchEngineFocus),
            detail = opts.searchEngine.label,
            onClick = {
                returnTo = searchEngineFocus
                choosingSearchEngine = true
            },
        )
    }

    BrowserSettingsGroup("下载与影音") {
        SettingsRow(
            icon = TvIcons.Film,
            title = "网页视频流嗅探提示",
            description = "检测到可播放的网页视频或 M3U8 流时，提示调用原生播放器播放。",
            modifier = modifier,
            checked = opts.videoSniffEnabled,
            onClick = {
                save(WebBrowserRepository.KEY_VIDEO_SNIFF, (!opts.videoSniffEnabled).toString())
            },
        )
        SettingsGroupDivider()
        SettingsRow(
            icon = TvIcons.Folder,
            title = "默认下载位置",
            description = formatDownloadDirectory(context, opts.downloadDirectory, connections.orEmpty()),
            modifier = modifier.focusRequester(downloadDirFocus),
            detail = "选择目录",
            onClick = {
                returnTo = downloadDirFocus
                choosingDownloadDir = true
            },
        )
    }

    BrowserSettingsGroup("WebView 内核管理") {
        val currentDiag = diagnostics
        val summaryDescription = when {
            currentDiag == null -> "正在检测系统 WebView 环境与内核能力…"
            currentDiag.healthLevel == WebViewHealth.Missing ->
                "未检测到可用系统 WebView · 设备架构 ${currentDiag.primaryAbi.ifBlank { "未知" }}"
            else ->
                "${currentDiag.packageName} · Chromium ${currentDiag.majorVersion ?: "-"} (${currentDiag.versionName ?: "-"}) · ${currentDiag.primaryAbi.ifBlank { "未知" }}"
        }
        val summaryDetail = currentDiag?.let { "${it.healthLevel.label} · 详情" } ?: "检测中"

        SettingsRow(
            icon = TvIcons.Info,
            title = "当前 WebView 内核",
            description = summaryDescription,
            modifier = modifier.focusRequester(diagnosticsFocus),
            detail = summaryDetail,
            enabled = currentDiag != null,
            onClick = {
                if (currentDiag != null) {
                    returnTo = diagnosticsFocus
                    showDiagnosticsDetail = true
                }
            },
        )
        SettingsGroupDivider()
        SettingsRow(
            icon = TvIcons.Archive,
            title = "从本机或 NAS 选包升级",
            description = "选择本机或 SMB 共享中的 .apk / .apks / .apkm / .xapk 安装包，自动校验架构与签名。",
            modifier = modifier.focusRequester(packagePickerFocus),
            detail = "选择安装包",
            onClick = {
                returnTo = packagePickerFocus
                showPackagePicker = true
            },
        )
        SettingsGroupDivider()
        SettingsRow(
            icon = TvIcons.QrCode,
            title = "手机扫码传包升级",
            description = "开启纯局域网扫码上传通道，用手机浏览器将 .apk / .apks / .apkm / .xapk 发送至电视校验安装。",
            modifier = modifier.focusRequester(companionUploadFocus),
            detail = "扫码传包",
            onClick = {
                returnTo = companionUploadFocus
                showCompanionUpload = true
            },
        )
        SettingsGroupDivider()
        SettingsRow(
            icon = TvIcons.ArrowLeftRight,
            title = "切换系统 WebView 实现",
            description = switchSettingsNotice ?: "打开 Android 系统开发者选项中的 WebView 实现选择页。",
            modifier = modifier,
            detail = "打开",
            onClick = {
                if (openSystemWebViewSettings(context)) {
                    switchSettingsNotice = null
                } else {
                    val msg = "此电视系统未开放 WebView 切换设置页，可通过上方「从本机或 NAS 选包升级」安装兼容包"
                    switchSettingsNotice = msg
                    hint.show(msg)
                }
            },
        )
        SettingsGroupDivider()
        SettingsRow(
            icon = TvIcons.Trash2,
            title = "清理浏览器缓存与站点数据",
            description = "清除内置浏览器的 Cookie、站点存储与网页缓存，保留书签、历史与站点偏好。",
            modifier = modifier.focusRequester(clearDataFocus),
            detail = if (clearingData) "清理中…" else "清理",
            enabled = !clearingData,
            onClick = {
                returnTo = clearDataFocus
                confirmClearData = true
            },
        )
    }

    if (choosingNavMode) {
        BrowserOptionChoiceDialog(
            title = "默认导航模式",
            icon = TvIcons.MousePointer,
            items = BrowserNavMode.entries,
            selected = opts.defaultNavMode,
            label = { it.label },
            description = ::navModeDescription,
            onDismiss = { choosingNavMode = false },
            onSelect = { mode ->
                save(WebBrowserRepository.KEY_NAV_MODE, mode.storageValue)
                choosingNavMode = false
            },
        )
    }

    if (choosingUserAgent) {
        BrowserOptionChoiceDialog(
            title = "默认浏览器标识",
            icon = TvIcons.Monitor,
            items = BrowserUserAgent.entries,
            selected = opts.defaultUserAgent,
            label = { it.label },
            description = ::userAgentDescription,
            onDismiss = { choosingUserAgent = false },
            onSelect = { ua ->
                save(WebBrowserRepository.KEY_USER_AGENT, ua.storageValue)
                choosingUserAgent = false
            },
        )
    }

    if (choosingSearchEngine) {
        BrowserOptionChoiceDialog(
            title = "默认搜索引擎",
            icon = TvIcons.Search,
            items = BrowserSearchEngine.entries,
            selected = opts.searchEngine,
            label = { it.label },
            description = ::searchEngineDescription,
            onDismiss = { choosingSearchEngine = false },
            onSelect = { engine ->
                save(WebBrowserRepository.KEY_SEARCH_ENGINE, engine.storageValue)
                choosingSearchEngine = false
            },
        )
    }

    if (choosingZoom) {
        var draft by remember(opts.defaultZoomPercent) { mutableIntStateOf(opts.defaultZoomPercent) }
        val decrease = remember { FocusRequester() }
        val increase = remember { FocusRequester() }
        TvDialog(
            visible = true,
            onDismissRequest = { choosingZoom = false },
            title = "默认页面缩放",
            icon = TvIcons.ZoomIn,
            content = {
                TvPercentagePicker(
                    value = draft,
                    range = BrowserPluginOptions.ZOOM_RANGE,
                    onValueChange = { draft = it },
                    decreaseModifier = Modifier.focusRequester(decrease),
                    increaseModifier = Modifier.focusRequester(increase),
                    trailingAction = {
                        TvActionButton(
                            icon = TvIcons.RotateCcw,
                            label = "恢复默认",
                            onClick = { draft = BrowserPluginOptions.DEFAULT_ZOOM_PERCENT },
                            enabled = draft != BrowserPluginOptions.DEFAULT_ZOOM_PERCENT,
                            labelMode = TvLabelMode.Always,
                        )
                    },
                )
                LaunchedEffect(Unit) {
                    (if (draft > BrowserPluginOptions.ZOOM_RANGE.first) decrease else increase).requestFocus()
                }
            },
            actions = {
                TvActionButton(null, "取消", { choosingZoom = false }, labelMode = TvLabelMode.Always)
                TvActionButton(
                    icon = TvIcons.Check,
                    label = "保存",
                    onClick = {
                        save(WebBrowserRepository.KEY_PAGE_ZOOM, draft.toString())
                        choosingZoom = false
                    },
                    tone = TvActionTone.Primary,
                    labelMode = TvLabelMode.Always,
                )
            },
        )
    }

    if (choosingDownloadDir) {
        ScreenshotDirectoryDialog(
            current = opts.downloadDirectory,
            connections = connections.orEmpty(),
            connectionsLoaded = connections != null,
            onSave = browserRepo::setDownloadDirectory,
            onClose = { choosingDownloadDir = false },
            title = "选择默认下载位置",
        )
    }

    if (showDiagnosticsDetail) {
        diagnostics?.let { diag ->
            WebViewDiagnosticsDialog(
                diagnostics = diag,
                onDismiss = { showDiagnosticsDetail = false },
            )
        }
    }

    if (showPackagePicker) {
        WebViewPackagePickerDialog(
            connections = connections.orEmpty(),
            connectionsLoaded = connections != null,
            currentDiagnostics = diagnostics,
            onNotify = hint::show,
            onInstalled = { diagRefreshToken += 1 },
            onClose = { showPackagePicker = false },
        )
    }

    PhoneCompanionDialog(
        visible = showCompanionUpload,
        snapshot = companionSnapshot,
        mode = CompanionMode.WebViewUploadOnly,
        selectedIp = companionSelectedIp,
        onSelectIp = { companionSelectedIp = it },
        onDisconnect = { showCompanionUpload = false },
        onHideAndKeepAlive = { showCompanionUpload = false },
    )

    WebViewUploadedArchiveHost(
        uploadedFile = pendingCompanionUploadFile,
        currentDiagnostics = diagnostics,
        onNotify = hint::show,
        onInstalled = { diagRefreshToken += 1 },
        onDismiss = { pendingCompanionUploadFile = null },
    )

    if (confirmClearData) {
        val cancelFocus = remember { FocusRequester() }
        TvDialog(
            visible = true,
            onDismissRequest = { if (!clearingData) confirmClearData = false },
            title = "清理浏览器缓存与站点数据？",
            icon = TvIcons.Trash2,
            dismissible = !clearingData,
            content = {
                Text(
                    text = "将删除网页 Cookie、站点存储与页面缓存。已保存的书签、浏览历史和站点偏好设置会保留。",
                    color = TvColors.TextSecondary,
                    style = TvType.body,
                )
                LaunchedEffect(Unit) { cancelFocus.requestFocus() }
            },
            actions = {
                TvActionButton(
                    icon = null,
                    label = "取消",
                    onClick = { confirmClearData = false },
                    enabled = !clearingData,
                    modifier = Modifier.focusRequester(cancelFocus),
                    labelMode = TvLabelMode.Always,
                )
                TvActionButton(
                    icon = TvIcons.Trash2,
                    label = if (clearingData) "清理中…" else "确认清理",
                    onClick = {
                        if (clearingData) return@TvActionButton
                        clearingData = true
                        scope.launch {
                            try {
                                clearBrowserData(context)
                                confirmClearData = false
                                hint.show("已清理浏览器缓存与站点数据")
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                confirmClearData = false
                                hint.show("清理浏览器数据失败，请重试")
                            } finally {
                                clearingData = false
                            }
                        }
                    },
                    enabled = !clearingData,
                    tone = TvActionTone.Destructive,
                    labelMode = TvLabelMode.Always,
                )
            },
        )
    }

    if (hintPopupActive) {
        val density = LocalDensity.current
        Popup(
            alignment = Alignment.BottomCenter,
            properties = PopupProperties(focusable = false),
        ) {
            CompositionLocalProvider(LocalDensity provides density) {
                TvHintHost(
                    state = hint,
                    modifier = Modifier.padding(bottom = TvSpacing.xxl),
                )
            }
        }
    }
}

@Composable
private fun BrowserSettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            text = title,
            modifier = Modifier.padding(start = TvSpacing.md, bottom = TvSpacing.xs).semantics { heading() },
            color = TvColors.TextSecondary,
            style = TvType.label,
        )
        SettingsGroup(content = content)
    }
}

@Composable
private fun <T> BrowserOptionChoiceDialog(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    items: List<T>,
    selected: T,
    label: (T) -> String,
    description: (T) -> String,
    onDismiss: () -> Unit,
    onSelect: (T) -> Unit,
) {
    val focusRequesters = remember(items) { List(items.size) { FocusRequester() } }
    val selectedIndex = items.indexOf(selected).coerceAtLeast(0)
    LaunchedEffect(Unit) {
        runCatching { focusRequesters[selectedIndex].requestFocus() }
    }
    TvDialog(
        visible = true,
        onDismissRequest = onDismiss,
        title = title,
        icon = icon,
        width = 480.dp,
        content = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(TvSpacing.xs),
            ) {
                items.forEachIndexed { index, item ->
                    val isSelected = item == selected
                    TvMenuItem(
                        icon = if (isSelected) TvIcons.Check else null,
                        label = label(item),
                        selected = isSelected,
                        onClick = { onSelect(item) },
                        focusRequester = focusRequesters[index],
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = description(item),
                        modifier = Modifier.padding(start = 42.dp, end = TvSpacing.md, bottom = TvSpacing.xs),
                        color = TvColors.TextMuted,
                        style = TvType.caption,
                    )
                }
            }
        },
        actions = {
            TvActionButton(null, "取消", onDismiss, labelMode = TvLabelMode.Always)
        },
    )
}

@Composable
private fun WebViewDiagnosticsDialog(
    diagnostics: WebViewDiagnostics,
    onDismiss: () -> Unit,
) {
    val closeFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { closeFocus.requestFocus() }

    val scrollState = rememberScrollState()
    val density = LocalDensity.current
    val scrollStepPx = with(density) { 72.dp.toPx() }
    val scrollPageFallbackPx = with(density) { 300.dp.toPx() }
    val scrollKeyHandler: (KeyEvent) -> Boolean = { event ->
        if (event.type != KeyEventType.KeyDown || scrollState.maxValue <= 0) {
            false
        } else {
            val pagePx = scrollState.viewportSize.takeIf { it > 0 }?.toFloat() ?: scrollPageFallbackPx
            when (event.key) {
                Key.DirectionUp -> {
                    scrollState.dispatchRawDelta(-scrollStepPx)
                    true
                }
                Key.DirectionDown -> {
                    scrollState.dispatchRawDelta(scrollStepPx)
                    true
                }
                Key.PageUp -> {
                    scrollState.dispatchRawDelta(-pagePx)
                    true
                }
                Key.PageDown -> {
                    scrollState.dispatchRawDelta(pagePx)
                    true
                }
                else -> false
            }
        }
    }

    TvDialog(
        visible = true,
        onDismissRequest = onDismiss,
        title = "WebView 内核体检详情",
        icon = TvIcons.Info,
        width = 540.dp,
        titleTrailing = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
            ) {
                if (scrollState.maxValue > 0) {
                    Text("按 ↑ ↓ 滚动", color = TvColors.TextMuted, style = TvType.caption)
                }
                TvChip(
                    text = diagnostics.healthLevel.label,
                    accent = diagnostics.healthLevel == WebViewHealth.Modern,
                )
            }
        },
        onPreviewKeyEvent = scrollKeyHandler,
        content = {
            Box(Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp)
                        .verticalScroll(scrollState),
                    verticalArrangement = Arrangement.spacedBy(TvSpacing.md),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "内核概要",
                            color = TvColors.Accent,
                            style = TvType.label.copy(fontWeight = FontWeight.Bold),
                        )
                        DiagnosticRow("提供包名", diagnostics.packageName ?: "未检测到")
                        DiagnosticRow(
                            "内核版本",
                            diagnostics.versionName?.let {
                                "$it (主版本 ${diagnostics.majorVersion ?: "-"} / Code ${diagnostics.versionCode})"
                            } ?: "未知",
                        )
                        DiagnosticRow("设备主架构", diagnostics.primaryAbi.ifBlank { "未知" })
                        DiagnosticRow(
                            "签名校验",
                            diagnostics.signatureSha256 ?: "受系统可见性限制未能读取",
                        )
                        DiagnosticRow(
                            "直接覆盖",
                            when {
                                diagnostics.healthLevel == WebViewHealth.Missing -> "需先安装 WebView"
                                diagnostics.canDirectOverwrite -> "支持（Google 官方组件，需同签名高版本）"
                                else -> "受限（AOSP / 厂商签名包，需同签名或系统切换）"
                            },
                        )
                    }

                    Box(Modifier.fillMaxWidth().height(1.dp).background(TvColors.Divider))

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "升级兼容性分析",
                            color = TvColors.Accent,
                            style = TvType.label.copy(fontWeight = FontWeight.Bold),
                        )
                        Text(
                            text = diagnostics.upgradabilitySummary,
                            color = TvColors.TextSecondary,
                            style = TvType.body,
                        )
                    }

                    Box(Modifier.fillMaxWidth().height(1.dp).background(TvColors.Divider))

                    Column(verticalArrangement = Arrangement.spacedBy(TvSpacing.sm)) {
                        Text(
                            text = "WebViewFeature 能力检测 (${diagnostics.supportedFeatures.size}/${webViewCheckedFeatures.size})",
                            color = TvColors.Accent,
                            style = TvType.label.copy(fontWeight = FontWeight.Bold),
                        )
                        val supportedSet = diagnostics.supportedFeatures.toSet()
                        webViewCheckedFeatures.forEach { feature ->
                            val supported = feature.flag in supportedSet
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
                            ) {
                                Icon(
                                    imageVector = if (supported) TvIcons.Check else TvIcons.X,
                                    contentDescription = if (supported) "已支持" else "不支持",
                                    tint = if (supported) TvColors.Accent else TvColors.TextMuted,
                                    modifier = Modifier.padding(top = 2.dp).size(TvSizes.icon),
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = feature.label,
                                            modifier = Modifier.weight(1f),
                                            color = if (supported) TvColors.TextPrimary else TvColors.TextSecondary,
                                            style = TvType.label,
                                        )
                                        Text(
                                            text = if (supported) "已支持" else "不支持",
                                            color = if (supported) TvColors.Accent else TvColors.TextMuted,
                                            style = TvType.caption,
                                        )
                                    }
                                    Text(
                                        text = "${feature.flag} · ${feature.description}",
                                        color = TvColors.TextMuted,
                                        style = TvType.caption,
                                    )
                                }
                            }
                        }
                    }
                }
                if (scrollState.maxValue > 0) {
                    DiagnosticsScrollIndicator(
                        scrollState = scrollState,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = TvSpacing.sm),
                    )
                }
            }
        },
        actions = {
            TvActionButton(
                icon = null,
                label = "关闭",
                onClick = onDismiss,
                tone = TvActionTone.Primary,
                labelMode = TvLabelMode.Always,
                modifier = Modifier.focusRequester(closeFocus),
            )
        },
    )
}

@Composable
private fun DiagnosticRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            color = TvColors.TextSecondary,
            style = TvType.meta,
            modifier = Modifier.width(96.dp),
            maxLines = 1,
        )
        Text(
            text = value,
            color = TvColors.TextPrimary,
            style = TvType.meta,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun DiagnosticsScrollIndicator(
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
) {
    val viewportPx = scrollState.viewportSize
    val contentPx = viewportPx + scrollState.maxValue
    if (viewportPx <= 0 || contentPx <= 0 || scrollState.maxValue <= 0) return
    val density = LocalDensity.current
    val trackHeight = with(density) { viewportPx.toDp() }
    val thumbHeight = (trackHeight * (viewportPx.toFloat() / contentPx.toFloat()))
        .coerceAtLeast(24.dp)
        .coerceAtMost(trackHeight)
    val thumbOffset = (trackHeight - thumbHeight) *
        (scrollState.value.toFloat() / scrollState.maxValue.toFloat())

    Box(
        modifier = modifier
            .width(3.dp)
            .height(trackHeight)
            .background(TvColors.OutlineVariant, TvPillShape),
    ) {
        Box(
            Modifier
                .offset(y = thumbOffset)
                .fillMaxWidth()
                .height(thumbHeight)
                .background(TvColors.Accent, TvPillShape),
        )
    }
}

private fun formatDownloadDirectory(
    context: Context,
    directory: ScreenshotDirectory?,
    connections: List<SmbConnectionInfo>,
): String {
    if (directory == null) {
        return "${Environment.DIRECTORY_DOWNLOADS}/${context.getString(R.string.app_name)}（默认）"
    }
    val source = if (directory.sourceKey == "local") {
        "本机"
    } else {
        connections.firstOrNull { "smb:${it.id}" == directory.sourceKey }?.name ?: "网络"
    }
    return if (directory.path.isEmpty()) "$source（根目录）" else "$source / ${directory.path}"
}

private fun navModeDescription(mode: BrowserNavMode): String = when (mode) {
    BrowserNavMode.MagneticCursor -> "遥控器移动虚拟光标，自动吸附附近链接与按钮。"
    BrowserNavMode.SpatialFocus -> "方向键直接在网页可交互控件之间跳焦。"
    BrowserNavMode.ScrollReader -> "方向键优先平滑滚屏，适合阅读长网页与文档。"
}

private fun userAgentDescription(ua: BrowserUserAgent): String = when (ua) {
    BrowserUserAgent.Desktop -> "优先请求桌面完整网页排版与播放器界面。"
    BrowserUserAgent.Mobile -> "请求移动端轻量页面，适配部分只开放手机播放的站点。"
    BrowserUserAgent.Tv -> "使用标准 Android 大屏 Chrome 标识（不含 WebView 与 Mobile 标记），适合电视或平板网页。"
}

private fun searchEngineDescription(engine: BrowserSearchEngine): String = when (engine) {
    BrowserSearchEngine.Bing -> "使用必应搜索（www.bing.com）"
    BrowserSearchEngine.Baidu -> "使用百度搜索（www.baidu.com）"
    BrowserSearchEngine.Google -> "使用 Google 搜索（www.google.com）"
    BrowserSearchEngine.DuckDuckGo -> "使用 DuckDuckGo 隐私搜索（duckduckgo.com）"
}
