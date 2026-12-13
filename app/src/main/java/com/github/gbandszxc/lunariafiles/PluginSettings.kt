package com.github.gbandszxc.lunariafiles

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserPluginOptions
import com.github.gbandszxc.lunariafiles.data.persistence.PluginRepository
import com.github.gbandszxc.lunariafiles.plugins.*
import com.github.gbandszxc.lunariafiles.plugins.browser.BrowserLauncherAlias
import com.github.gbandszxc.lunariafiles.ui.components.*
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
internal fun ColumnScope.PluginSettingsContent(
    title: String,
    menu: FocusRequester,
    first: FocusRequester,
    notify: (String) -> Unit,
) {
    val context = LocalContext.current
    val repo = remember(context) { PluginRepository(context) }
    val entries by repo.installed.collectAsStateWithLifecycle(initialValue = null)
    val available = rememberPluginCatalog()
    var adding by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val entry = entries?.find { it.id == selected }
    val detail = available.find { it.id == selected }
    val subpageTitle = if (adding) "添加插件" else entry?.name
    val choices = if (adding) available.filter { plugin -> entries.orEmpty().none { it.id == plugin.id } } else emptyList()
    val hasContentAction = !adding || choices.isNotEmpty()
    val back = remember { FocusRequester() }
    val lastPlugin = remember { FocusRequester() }
    val listScroll = rememberScrollState()
    var lastOpenedPlugin by remember { mutableStateOf<String?>(null) }
    val row = Modifier.focusProperties { left = menu }
    val firstRow = Modifier.focusRequester(first).focusProperties {
        left = menu
        if (subpageTitle != null) up = back
    }
    var returning by remember { mutableStateOf(false) }

    fun change(action: suspend () -> Unit) {
        scope.launch {
            try { action() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { notify("无法保存插件状态，请重试") }
        }
    }
    fun goBack() {
        selected = null
        adding = false
        returning = true
    }
    BackHandler(enabled = adding || selected != null, onBack = ::goBack)
    LaunchedEffect(adding, selected) {
        if (adding || selected != null || returning) {
            val restorePlugin = returning && entries.orEmpty().any { it.id == lastOpenedPlugin }
            (if (restorePlugin) lastPlugin else first).requestFocus()
            returning = false
        }
    }
    SettingsPageHeader(subpageTitle ?: title) {
        if (subpageTitle != null) {
            TvActionButton(
                TvIcons.ArrowLeft, "返回", ::goBack,
                modifier = Modifier
                    .focusRequester(if (hasContentAction) back else first)
                    .focusProperties {
                        left = menu
                        if (hasContentAction) down = first
                    },
                compact = true,
                contentDescription = "返回插件列表",
            )
        }
    }
    key(adding, selected) {
        val scroll = if (subpageTitle == null) listScroll else rememberScrollState()
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(TvSpacing.lg),
        ) {
            when {
                adding -> {
                    SettingsGroup {
                        if (choices.isEmpty()) {
                            SettingsRow(TvIcons.Info, "暂无可添加的插件", "安装兼容的 Android 扩展应用后回到此页。")
                        }
                        choices.forEachIndexed { index, plugin ->
                            if (index > 0) SettingsGroupDivider()
                            SettingsRow(TvIcons.Plus, plugin.name, pluginDescription(plugin), if (index == 0) firstRow else row,
                                detail = "添加", onClick = { change { repo.add(plugin.id, plugin.name); goBack() } })
                        }
                    }
                }
                entry != null -> {
                    val enablePlugin: @Composable () -> Unit = {
                        SettingsRow(TvIcons.Grid, "启用插件", detail?.let(::pluginDescription) ?: "设备上的扩展应用已移除",
                            firstRow, checked = entry.enabled,
                            enabled = detail != null || entry.enabled, onClick = {
                                val nextEnabled = !entry.enabled
                                change {
                                    repo.enable(entry.id, nextEnabled)
                                    if (entry.id == PluginRepository.BROWSER_ID) {
                                        if (nextEnabled) {
                                            val opts = BrowserPluginOptions.fromMap(repo.options(PluginRepository.BROWSER_ID).first())
                                            BrowserLauncherAlias.sync(context, pluginEnabled = true, showLauncherIcon = opts.showLauncherIcon)
                                        } else {
                                            BrowserLauncherAlias.setEnabled(context, false)
                                        }
                                    }
                                }
                            })
                    }
                    val removePlugin: @Composable () -> Unit = {
                        SettingsRow(TvIcons.Trash2, "移除插件", "移除后可从插件目录重新添加。", row, detail = "移除", onClick = { removing = true })
                    }
                    val settingsContent = detail?.settingsContent
                    if (settingsContent != null) {
                        val settings = remember(repo, detail.id) { repo.options(detail.id) }
                        val values by settings.collectAsStateWithLifecycle(initialValue = emptyMap())
                        settingsContent(values, row, enablePlugin) { key, value -> change { repo.setOption(detail.id, key, value) } }
                        SettingsGroup { removePlugin() }
                    } else {
                        SettingsGroup {
                            enablePlugin()
                            if (detail?.hasSettings == true) {
                                SettingsGroupDivider()
                                SettingsRow(TvIcons.Settings, "插件设置", "打开此扩展提供的设置页。", row, detail = "打开", onClick = {
                                    if (!launchPlugin(context, detail, "settings", "", "")) notify("无法打开插件设置")
                                })
                            }
                            SettingsGroupDivider()
                            removePlugin()
                        }
                    }
                }
                else -> {
                    SettingsGroup {
                        SettingsRow(TvIcons.Plus, "添加插件", "查看内置插件和设备上可用的扩展。", firstRow,
                            detail = "浏览", onClick = { lastOpenedPlugin = null; adding = true })
                        entries.orEmpty().forEach { plugin ->
                            key(plugin.id) {
                                SettingsGroupDivider()
                                SettingsRow(TvIcons.Grid, plugin.name, "管理启停和插件设置",
                                    if (plugin.id == lastOpenedPlugin) row.focusRequester(lastPlugin) else row,
                                    detail = if (plugin.enabled) "已启用" else "已停用", onClick = {
                                        lastOpenedPlugin = plugin.id
                                        selected = plugin.id
                                    })
                            }
                        }
                    }
                }
            }
        }
    }
    if (removing && entry != null) {
        val cancel = remember { FocusRequester() }
        TvDialog(true, { removing = false }, "移除「" + entry.name + "」？", content = {
            Text("此插件的设置将一并清除。", style = TvType.body, color = TvColors.TextSecondary)
            LaunchedEffect(Unit) { cancel.requestFocus() }
        }, actions = {
            TvActionButton(null, "取消", { removing = false }, modifier = Modifier.focusRequester(cancel), labelMode = TvLabelMode.Always)
            TvActionButton(TvIcons.Trash2, "移除", {
                change {
                    repo.remove(entry.id)
                    if (entry.id == PluginRepository.BROWSER_ID) {
                        BrowserLauncherAlias.setEnabled(context, false)
                    }
                    removing = false
                    lastOpenedPlugin = null
                    goBack()
                }
            },
                tone = TvActionTone.Destructive, labelMode = TvLabelMode.Always)
        })
    }
}

private fun pluginDescription(plugin: PluginDescriptor): String = plugin.surfaces.joinToString("、") { surface ->
    when (surface) {
        PluginSurface.Home -> "文件主页"
        PluginSurface.Text -> "文本预览"
        PluginSurface.Audio -> "音频播放"
        PluginSurface.Video -> "视频播放"
        PluginSurface.Image -> "图像预览"
        PluginSurface.Network -> "连接管理"
    }
} + if (plugin.readsFile) " · 打开扩展时可读取当前文件" else ""
