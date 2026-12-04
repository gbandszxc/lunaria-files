package com.github.gbandszxc.lunariafiles.plugins.danmaku

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.gbandszxc.lunariafiles.SettingsGroupDivider
import com.github.gbandszxc.lunariafiles.SettingsRow
import com.github.gbandszxc.lunariafiles.data.persistence.DanmakuAccount
import com.github.gbandszxc.lunariafiles.ui.components.*
import com.github.gbandszxc.lunariafiles.ui.theme.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun DanmakuLoginDialog(relay: DandanRelay, close: () -> Unit, onLoggedIn: () -> Unit) {
    val first = remember { FocusRequester() }
    var userName by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val tooLong = userName.trim().length > 50 || password.length > 50
    val feedback = if (tooLong) "用户名和密码各限 50 个字符。" else error
    TvDialog(true, close, "登录弹弹play", icon = TvIcons.Server, content = {
        TvTextField(userName, { userName = it.take(128); error = "" }, "弹弹play 用户名", Modifier.focusRequester(first), enabled = !busy)
        Spacer(Modifier.height(TvSpacing.sm))
        TvTextField(password, { password = it.take(256); error = "" }, "密码", enabled = !busy, keyboardType = KeyboardType.Password,
            visualTransformation = PasswordVisualTransformation(), imeAction = ImeAction.Done)
        Spacer(Modifier.height(TvSpacing.sm))
        Text(feedback.ifEmpty { "通过 Lunaria 服务验证账号，密码仅用于本次登录。" }, style = TvType.caption,
            color = if (feedback.isEmpty()) TvColors.TextSecondary else TvColors.Error)
        LaunchedEffect(Unit) { first.requestFocus() }
    }, actions = {
        TvActionButton(null, "取消", close, labelMode = TvLabelMode.Always)
        TvActionButton(TvIcons.Check, if (busy) "登录中…" else "登录", {
            if (!busy) {
                busy = true
                error = ""
                scope.launch {
                    try {
                        relay.login(userName, password)
                        password = ""
                        onLoggedIn()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: RelayHttpError) {
                        error = failure.message.orEmpty()
                    } catch (_: Exception) {
                        error = "登录未完成，请检查网络连接或稍后重试。"
                    } finally { busy = false }
                }
            }
        }, enabled = !busy && !tooLong && userName.isNotBlank() && password.isNotEmpty(), labelMode = TvLabelMode.Always)
    })
}

@Composable
internal fun DanmakuAccountSettings(modifier: Modifier) {
    val context = LocalContext.current
    val relay = remember(context) { DandanRelay(context) }
    val account by relay.account.collectAsStateWithLifecycle(initialValue = null)
    var login by remember { mutableStateOf(false) }
    var logout by remember { mutableStateOf<DanmakuAccount?>(null) }
    var signingOut by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    var restoreFocus by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    SettingsGroupDivider()
    SettingsRow(TvIcons.Server, "弹弹play 账号", notice.ifEmpty { account?.let { "弹弹 ID ${it.userId}" } ?: "登录后使用此账号的弹幕请求额度。" },
        modifier.focusRequester(focus), detail = account?.userName ?: "登录", onClick = {
            notice = ""
            val current = account
            if (current == null) login = true else logout = current
        })
    fun close() { login = false; logout = null; restoreFocus = true }
    LaunchedEffect(login, logout, restoreFocus) {
        if (!login && logout == null && restoreFocus) { focus.requestFocus(); restoreFocus = false }
    }
    if (login) DanmakuLoginDialog(relay, ::close, ::close)
    logout?.let { current ->
        val back = remember { FocusRequester() }
        TvDialog(true, { if (!signingOut) close() }, "弹弹play 账号", icon = TvIcons.Server, content = {
            Text("${current.userName} · 弹弹 ID ${current.userId}", color = TvColors.TextPrimary, style = TvType.body)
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
