package com.github.gbandszxc.lunariafiles.plugins

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.view.View
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import com.github.gbandszxc.lunariafiles.data.persistence.PluginRepository
import com.github.gbandszxc.lunariafiles.plugins.danmaku.DanmakuSession
import com.github.gbandszxc.lunariafiles.plugins.danmaku.DanmakuSettings
import com.github.gbandszxc.lunariafiles.plugins.browser.BrowserPluginSettingsScreen
import com.github.gbandszxc.lunariafiles.ui.components.*
import com.github.gbandszxc.lunariafiles.ui.preview.VideoScreenshotToastState
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class PluginSurface { Home, Text, Audio, Video, Image, Network }

internal interface VideoPluginSession {
    val actionLabel: String
    val actionIcon: ImageVector
    val screenshotOverlay: View? get() = null
    @Composable fun Overlay(player: Player)

    /** 视频页右下角结果通知，供会话在动作完成后反馈状态；可为 null。 */
    @Composable fun Dialog(player: Player, toast: VideoScreenshotToastState?, close: () -> Unit)
}

internal data class PluginDescriptor(
    val id: String,
    val name: String,
    val surfaces: Set<PluginSurface>,
    val hasSettings: Boolean,
    val readsFile: Boolean = false,
    val builtin: Boolean = false,
    val openVideo: ((StreamingMedia) -> VideoPluginSession)? = null,
    val settingsContent: (@Composable (
        values: Map<String, String>,
        modifier: Modifier,
        general: @Composable () -> Unit,
        save: (String, String) -> Unit,
    ) -> Unit)? = null,
)

private const val ACTION = "com.github.gbandszxc.lunariafiles.PLUGIN_V1"
internal val danmakuPlugin = PluginDescriptor(
    PluginRepository.DANMAKU_ID, PluginRepository.builtin.name, setOf(PluginSurface.Video), true,
    builtin = true,
    openVideo = ::DanmakuSession,
    settingsContent = { values, modifier, general, save -> DanmakuSettings(values, modifier, general, save) },
)
internal val browserPlugin = PluginDescriptor(
    PluginRepository.BROWSER_ID, PluginRepository.builtinBrowser.name, setOf(PluginSurface.Home, PluginSurface.Text), true,
    builtin = true,
    settingsContent = { values, modifier, general, save -> BrowserPluginSettingsScreen(values, modifier, general, save) },
)
private val builtinPlugins = listOf(danmakuPlugin, browserPlugin)
private val builtinPluginIds = builtinPlugins.mapTo(HashSet()) { it.id }

@Suppress("DEPRECATION")
internal fun discoverPlugins(context: Context): List<PluginDescriptor> {
    val pm = context.packageManager
    return builtinPlugins + pm.queryIntentActivities(Intent(ACTION), PackageManager.GET_META_DATA)
        .mapNotNull { result ->
            val info = result.activityInfo
            if (!info.exported || info.packageName == context.packageName) return@mapNotNull null
            val points = info.metaData?.getString("lunaria.surfaces").orEmpty().split(',')
            val surfaces = PluginSurface.entries.filterTo(mutableSetOf()) { surface ->
                points.any { it.trim().equals(surface.name, ignoreCase = true) }
            }
            if (surfaces.isEmpty()) return@mapNotNull null
            PluginDescriptor(
                ComponentName(info.packageName, info.name).flattenToString(), result.loadLabel(pm).toString(),
                surfaces, info.metaData.getBoolean("lunaria.settings"), info.metaData.getBoolean("lunaria.readFile"),
            )
        }.distinctBy { it.id }.sortedBy { it.name }
}

@Composable
internal fun rememberPluginCatalog(): List<PluginDescriptor> {
    val context = LocalContext.current
    var generation by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        generation++
        onPauseOrDispose { }
    }
    val available by produceState(builtinPlugins, context, generation) {
        value = withContext(Dispatchers.IO) { discoverPlugins(context) }
    }
    return available
}

internal val LocalEnabledPluginsOverride =
    staticCompositionLocalOf<((PluginSurface) -> List<PluginDescriptor>)?>(defaultFactory = { null })

@Composable
internal fun enabledPlugins(surface: PluginSurface): List<PluginDescriptor> {
    LocalEnabledPluginsOverride.current?.let { return it(surface) }
    val context = LocalContext.current
    val repo = remember(context) { PluginRepository(context) }
    val installed by repo.installed.collectAsStateWithLifecycle(initialValue = emptyList())
    val enabledIds = remember(installed) {
        installed.asSequence().filter { it.enabled }.map { it.id }.toSet()
    }
    if (enabledIds.isEmpty()) return emptyList()
    val available = if (enabledIds.all { it in builtinPluginIds }) {
        builtinPlugins
    } else {
        rememberPluginCatalog()
    }
    return remember(available, enabledIds, surface) {
        available.filter { plugin -> surface in plugin.surfaces && plugin.id in enabledIds }
    }
}

@Composable
internal fun externalEnabledPlugins(surface: PluginSurface): List<PluginDescriptor> =
    enabledPlugins(surface).filterNot { it.builtin }

internal fun launchPlugin(
    context: Context, plugin: PluginDescriptor, surface: String, name: String, path: String,
    uri: Uri? = null, launch: (Intent) -> Unit = context::startActivity,
): Boolean {
    val component = ComponentName.unflattenFromString(plugin.id) ?: return false
    val intent = Intent(ACTION).setComponent(component)
        .putExtra("surface", surface).putExtra("name", name).putExtra("path", path)
    return try {
        if (uri != null) intent.setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        launch(intent)
        true
    } catch (_: android.content.ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}

@Composable
internal fun PluginActions(
    plugins: List<PluginDescriptor>, surface: PluginSurface,
    name: String = "", path: String = "", modifier: Modifier = Modifier, media: StreamingMedia? = null,
) {
    val external = plugins.filterNot { it.builtin }
    if (external.isEmpty()) return
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    val grant = remember { mutableStateOf<Uri?>(null) }
    fun release() {
        grant.value?.let { uri ->
            PluginFileProvider.release(uri)
            context.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            grant.value = null
        }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { release() }
    DisposableEffect(Unit) { onDispose { release() } }
    var failed by remember { mutableStateOf(false) }
    TvActionButton(TvIcons.Grid, "扩展", { open = true }, modifier = modifier, labelMode = TvLabelMode.OnFocus)
    if (!open) return
    val first = remember { FocusRequester() }
    fun close() { open = false; failed = false }
    TvDialog(true, ::close, "扩展", icon = TvIcons.Grid, content = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            external.forEachIndexed { index, plugin ->
                TvMenuItem(icon = TvIcons.Link, label = plugin.name, modifier = Modifier.fillMaxWidth(),
                    focusRequester = first.takeIf { index == 0 }, onClick = {
                        release()
                        if (media != null && plugin.readsFile) grant.value = PluginFileProvider.grant(context, media)
                        if (launchPlugin(context, plugin, surface.name.lowercase(), name, path, grant.value) { launcher.launch(it) }) close()
                        else { release(); failed = true }
                    })
            }
        }
        if (failed) Text("无法打开插件，请在设置中检查安装状态。", color = TvColors.Error, style = TvType.body)
        LaunchedEffect(Unit) { first.requestFocus() }
    }, actions = { TvActionButton(null, "关闭", ::close, labelMode = TvLabelMode.Always) })
}
