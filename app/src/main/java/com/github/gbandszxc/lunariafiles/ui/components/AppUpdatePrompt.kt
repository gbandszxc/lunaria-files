package com.github.gbandszxc.lunariafiles.ui.components

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.github.gbandszxc.lunariafiles.BuildConfig
import com.github.gbandszxc.lunariafiles.data.GitHubReleases
import com.github.gbandszxc.lunariafiles.data.ReleaseApk
import com.github.gbandszxc.lunariafiles.data.deviceReleaseAbi
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
internal fun rememberUpdateCheck(hint: TvHintState, checkOnLaunch: Boolean = false): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var update by remember { mutableStateOf<ReleaseApk?>(null) }
    var download by remember { mutableStateOf<Job?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    fun check(manual: Boolean) {
        if (checking) return
        checking = true
        if (manual) hint.show("正在检查更新…")
        scope.launch {
            try {
                update = GitHubReleases.check(deviceReleaseAbi)
                if (manual && update == null) hint.show("当前已是可用的最新版本")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (manual) hint.show("检查更新失败，请检查网络后重试")
            } finally {
                checking = false
            }
        }
    }

    fun startDownload(release: ReleaseApk) {
        if (download != null) return
        message = null
        download = scope.launch {
            try {
                val apk = GitHubReleases.download(context, release)
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
                context.startActivity(Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                })
                update = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = "无法下载或打开安装包，请重试"
            } finally {
                download = null
            }
        }
    }

    val installPermission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (context.canInstallUpdates()) {
            update?.let(::startDownload)
        } else {
            message = "请允许此应用安装更新后重试"
        }
    }
    LaunchedEffect(Unit) { if (checkOnLaunch && !BuildConfig.DEBUG) check(manual = false) }

    update?.let { release ->
        val cancelFocus = remember { FocusRequester() }
        val installFocus = remember { FocusRequester() }
        val dismiss = {
            download?.cancel()
            update = null
            message = null
        }
        TvDialog(
            visible = true,
            onDismissRequest = dismiss,
            title = "发现新版本 v${release.version}",
            icon = TvIcons.RefreshCw,
            content = {
                val description = when {
                    BuildConfig.DEBUG -> "调试版无法使用正式版安装包覆盖安装。"
                    message != null -> message.orEmpty()
                    download != null -> "正在下载更新…"
                    else -> "当前 v${BuildConfig.VERSION_NAME} · ${release.abi} 安装包"
                }
                Text(description, style = TvType.body, color = if (message == null) TvColors.TextSecondary else TvColors.Error)
            },
            actions = {
                LaunchedEffect(release) { cancelFocus.requestFocus() }
                TvActionButton(
                    icon = null,
                    label = if (BuildConfig.DEBUG) "关闭" else "取消",
                    onClick = dismiss,
                    labelMode = TvLabelMode.Always,
                    modifier = Modifier.focusRequester(cancelFocus).focusProperties { right = if (BuildConfig.DEBUG) FocusRequester.Cancel else installFocus },
                )
                if (!BuildConfig.DEBUG) {
                    TvActionButton(
                        icon = null,
                        label = if (download == null) "下载并安装" else "正在下载",
                        onClick = {
                            if (download == null) {
                                message = null
                                if (context.canInstallUpdates()) {
                                    startDownload(release)
                                } else {
                                    try {
                                        installPermission.launch(Intent(
                                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                            "package:${context.packageName}".toUri(),
                                        ))
                                    } catch (_: Exception) {
                                        message = "无法打开安装权限设置"
                                    }
                                }
                            }
                        },
                        tone = TvActionTone.Primary,
                        labelMode = TvLabelMode.Always,
                        modifier = Modifier.focusRequester(installFocus).focusProperties { left = cancelFocus },
                    )
                }
            },
        )
    }
    return { check(manual = true) }
}

private fun Context.canInstallUpdates(): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.O || packageManager.canRequestPackageInstalls()
