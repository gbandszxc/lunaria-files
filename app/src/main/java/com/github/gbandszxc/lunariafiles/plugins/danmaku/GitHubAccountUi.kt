package com.github.gbandszxc.lunariafiles.plugins.danmaku

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.gbandszxc.lunariafiles.R
import com.github.gbandszxc.lunariafiles.SettingsGroupDivider
import com.github.gbandszxc.lunariafiles.SettingsRow
import com.github.gbandszxc.lunariafiles.data.persistence.GitHubAccount
import com.github.gbandszxc.lunariafiles.ui.components.*
import com.github.gbandszxc.lunariafiles.ui.theme.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

@Composable
internal fun GitHubDeviceDialog(relay: DandanRelay, close: () -> Unit, onLoggedIn: () -> Unit) {
    val cancel = remember { FocusRequester() }
    val onAuthorized by rememberUpdatedState(onLoggedIn)
    var attempt by remember { mutableIntStateOf(0) }
    var device by remember { mutableStateOf<DeviceAuthorization?>(null) }
    var waitMessage by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var canRetry by remember { mutableStateOf(false) }
    LaunchedEffect(relay, attempt) {
        device = null
        waitMessage = null
        failure = null
        canRetry = false
        try {
            val challenge = relay.beginAuthorization()
            device = challenge
            relay.awaitAuthorization(challenge) { waitMessage = it }
            onAuthorized()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            device = null
            failure = (error as? IllegalStateException)?.message?.takeIf(String::isNotBlank)
                ?: "无法连接 GitHub 授权服务，请稍后重试。"
            if (error is RelayHttpError && error.status == 429) {
                error.retryAfter?.takeIf { it > 0 }?.let { delay(it.seconds) }
            }
            canRetry = true
        }
    }
    TvDialog(true, close, "登录 GitHub", icon = TvIcons.Github, width = 520.dp, content = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(TvSpacing.lg)) {
            val challenge = device
            val error = failure
            when {
                error != null -> Text(error, style = TvType.body, color = TvColors.Error)
                challenge == null -> Text("正在获取设备授权码…", style = TvType.body, color = TvColors.TextPrimary)
                else -> GitHubAuthorizationInstructions(challenge.userCode)
            }
            Column(
                Modifier.fillMaxWidth().background(TvColors.GlassSunken, TvInputShape).padding(TvSpacing.md),
                verticalArrangement = Arrangement.spacedBy(TvSpacing.xs),
            ) {
                Text("账号用途", style = TvType.label, color = TvColors.TextPrimary)
                Text(
                    "仅用 GitHub 数字 ID 识别账号并限制弹幕请求，防止滥用。登录名用于显示。",
                    style = TvType.meta,
                    color = TvColors.TextSecondary,
                )
                Text("授权范围为 GitHub 公开信息只读。", style = TvType.meta, color = TvColors.TextSecondary)
            }
        }
        LaunchedEffect(Unit) { cancel.requestFocus() }
    }, actions = {
        if (device != null) {
            Text(waitMessage ?: "等待 GitHub 授权…", Modifier.weight(1f), style = TvType.meta, color = TvColors.TextSecondary)
        }
        TvActionButton(null, "取消", close, Modifier.focusRequester(cancel), labelMode = TvLabelMode.Always)
        if (failure != null) TvActionButton(null, "重新获取验证码", { attempt++ }, enabled = canRetry, labelMode = TvLabelMode.Always)
    })
}

@Composable
private fun GitHubAuthorizationInstructions(userCode: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(TvSpacing.xxl)) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(TvSpacing.sm),
        ) {
            Text("手机扫码", style = TvType.rowTitle, color = TvColors.TextPrimary)
            Image(
                bitmap = ImageBitmap.imageResource(R.drawable.github_device_qr),
                contentDescription = "GitHub 设备授权二维码",
                modifier = Modifier.size(140.dp).clip(TvThumbShape),
                filterQuality = FilterQuality.None,
            )
            Text(
                "二维码仅用于打开授权页",
                style = TvType.caption,
                color = TvColors.TextSecondary,
                textAlign = TextAlign.Center,
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(TvSpacing.sm)) {
            Text("手动打开 GitHub 授权页", style = TvType.rowTitle, color = TvColors.TextPrimary)
            Text(GITHUB_DEVICE_URL, style = TvType.body, color = TvColors.TextPrimary)
            Text("在 GitHub 输入下方授权码", style = TvType.body, color = TvColors.TextSecondary)
            Text(
                userCode,
                Modifier.background(TvColors.GlassSunken, TvInputShape).padding(horizontal = TvSpacing.lg, vertical = TvSpacing.sm),
                style = TvType.pageTitle,
                color = TvColors.TextPrimary,
            )
        }
    }
}

@Composable
internal fun GitHubAccountSettings(modifier: Modifier) {
    val context = LocalContext.current
    val relay = remember(context) { DandanRelay(context) }
    val account by relay.account.collectAsStateWithLifecycle(initialValue = null)
    var login by remember { mutableStateOf(false) }
    var logout by remember { mutableStateOf<GitHubAccount?>(null) }
    var signingOut by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    var restoreFocus by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    SettingsGroupDivider()
    SettingsRow(TvIcons.Server, "GitHub 账号", notice.ifEmpty { account?.let { "GitHub ID ${it.userId}" } ?: "登录后使用此账号的弹幕请求额度。" },
        modifier.focusRequester(focus), detail = account?.userName ?: "登录", onClick = {
            notice = ""
            val current = account
            if (current == null) login = true else logout = current
        })
    fun close() { login = false; logout = null; restoreFocus = true }
    LaunchedEffect(login, logout, restoreFocus) {
        if (!login && logout == null && restoreFocus) { focus.requestFocus(); restoreFocus = false }
    }
    if (login) GitHubDeviceDialog(relay, ::close, ::close)
    logout?.let { current ->
        val back = remember { FocusRequester() }
        TvDialog(true, { if (!signingOut) close() }, "GitHub 账号", icon = TvIcons.Server, content = {
            Text("${current.userName} · GitHub ID ${current.userId}", color = TvColors.TextPrimary, style = TvType.body)
            LaunchedEffect(Unit) { back.requestFocus() }
        }, actions = {
            TvActionButton(null, "返回", ::close, Modifier.focusRequester(back), enabled = !signingOut, labelMode = TvLabelMode.Always)
            TvActionButton(TvIcons.X, "退出登录", {
                if (!signingOut) {
                    signingOut = true
                    scope.launch {
                        try {
                            relay.logout(current)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            notice = "本机已退出，服务端会话将在到期后失效。"
                        } finally { signingOut = false }
                        close()
                    }
                }
            }, enabled = !signingOut, labelMode = TvLabelMode.Always)
        })
    }
}
