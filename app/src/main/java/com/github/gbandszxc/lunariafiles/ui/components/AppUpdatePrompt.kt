package com.github.gbandszxc.lunariafiles.ui.components

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.progressSemantics
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.github.gbandszxc.lunariafiles.BuildConfig
import com.github.gbandszxc.lunariafiles.data.GitHubReleases
import com.github.gbandszxc.lunariafiles.data.ReleaseApk
import com.github.gbandszxc.lunariafiles.data.deviceReleaseAbi
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun rememberUpdateCheck(hint: TvHintState, checkOnLaunch: Boolean = false): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var update by remember { mutableStateOf<ReleaseApk?>(null) }
    var download by remember { mutableStateOf<Job?>(null) }
    var downloadPercent by remember { mutableStateOf<Int?>(null) }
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
                val apk = GitHubReleases.download(context, release) { percent ->
                    withContext(Dispatchers.Main.immediate) { downloadPercent = percent }
                }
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
                downloadPercent = null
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

    fun requestInstall(release: ReleaseApk) {
        if (download != null) return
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

    LaunchedEffect(Unit) { if (checkOnLaunch && !BuildConfig.DEBUG) check(manual = false) }

    update?.let { release ->
        val description = when {
            BuildConfig.DEBUG -> "调试版无法使用正式版安装包覆盖安装。"
            message != null -> message.orEmpty()
            downloadPercent == 100 -> "正在校验安装包…"
            download != null -> "正在下载更新…"
            else -> "当前 v${BuildConfig.VERSION_NAME} · ${release.abi} 安装包"
        }
        AppUpdateDialog(
            version = release.version,
            description = description,
            progressPercent = downloadPercent,
            isDownloading = download != null,
            isError = message != null,
            onDismiss = {
                download?.cancel()
                update = null
                message = null
            },
            onInstall = if (BuildConfig.DEBUG) null else { { requestInstall(release) } },
        )
    }
    return { check(manual = true) }
}

@Composable
internal fun AppUpdatePreview(onDismiss: () -> Unit) {
    var progressPercent by remember { mutableStateOf<Int?>(null) }
    val isDownloading = progressPercent?.let { it < 100 } == true
    LaunchedEffect(isDownloading) {
        if (isDownloading) {
            for (percent in 1..100) {
                delay(60)
                progressPercent = percent
            }
        }
    }

    val currentVersion = BuildConfig.VERSION_NAME.removeSuffix("-debug")
    val abi = deviceReleaseAbi.ifEmpty { "universal" }
    AppUpdateDialog(
        version = "9.9.9",
        description = when {
            isDownloading -> "正在模拟下载…"
            progressPercent == 100 -> "模拟下载完成"
            else -> "当前 v$currentVersion · $abi 安装包（预览）"
        },
        progressPercent = progressPercent,
        isDownloading = isDownloading,
        onDismiss = onDismiss,
        onInstall = { if (!isDownloading) progressPercent = 0 },
        installLabel = if (progressPercent == 100) "重新预览" else "下载并安装",
    )
}

@Composable
private fun AppUpdateDialog(
    version: String,
    description: String,
    onDismiss: () -> Unit,
    onInstall: (() -> Unit)?,
    progressPercent: Int? = null,
    isDownloading: Boolean = false,
    isError: Boolean = false,
    installLabel: String = "下载并安装",
) {
    val cancelFocus = remember { FocusRequester() }
    val installFocus = remember { FocusRequester() }
    TvDialog(
        visible = true,
        onDismissRequest = onDismiss,
        title = "发现新版本 v$version",
        icon = TvIcons.RefreshCw,
        content = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    description,
                    modifier = Modifier.weight(1f),
                    style = TvType.body,
                    color = if (isError) TvColors.Error else TvColors.TextSecondary,
                )
                if (progressPercent != null) {
                    Text("$progressPercent%", style = TvType.meta, color = TvColors.TextSecondary)
                } else if (isDownloading) {
                    TvSpinner(modifier = Modifier.progressSemantics(), size = 16.dp)
                }
            }
            if (progressPercent != null) {
                val fraction = progressPercent / 100f
                TvProgressBar(
                    progress = fraction,
                    modifier = Modifier.padding(top = TvSpacing.sm).progressSemantics(fraction),
                )
            }
        },
        actions = {
            LaunchedEffect(version) { cancelFocus.requestFocus() }
            TvActionButton(
                icon = null,
                label = if (onInstall == null) "关闭" else "取消",
                onClick = onDismiss,
                labelMode = TvLabelMode.Always,
                modifier = Modifier.focusRequester(cancelFocus).focusProperties {
                    right = if (onInstall == null) FocusRequester.Cancel else installFocus
                },
            )
            if (onInstall != null) {
                TvActionButton(
                    icon = null,
                    label = if (isDownloading) "正在下载" else installLabel,
                    onClick = onInstall,
                    tone = TvActionTone.Primary,
                    labelMode = TvLabelMode.Always,
                    modifier = Modifier.focusRequester(installFocus).focusProperties { left = cancelFocus },
                )
            }
        },
    )
}

private fun Context.canInstallUpdates(): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.O || packageManager.canRequestPackageInstalls()
