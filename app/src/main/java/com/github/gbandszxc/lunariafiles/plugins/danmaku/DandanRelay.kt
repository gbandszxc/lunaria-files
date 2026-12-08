package com.github.gbandszxc.lunariafiles.plugins.danmaku

import android.content.Context
import com.github.gbandszxc.lunariafiles.BuildConfig
import com.github.gbandszxc.lunariafiles.data.persistence.GitHubAccount
import com.github.gbandszxc.lunariafiles.data.persistence.GitHubSessionRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.FilterInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.time.Duration.Companion.seconds

internal const val GITHUB_DEVICE_URL = "https://github.com/login/device"
private const val EXPIRED_CODE = "验证码已过期或已使用，请重新获取。"
private val deviceCodeFormat = Regex("[A-Z0-9]{4}-[A-Z0-9]{4}")

internal class GitHubLoginRequired : IllegalStateException("请登录 GitHub 后使用联网弹幕。")

internal class RelayHttpError(val status: Int, val retryAfter: Long?, detail: String? = null) : IllegalStateException(
    when (status) {
        429 -> retryAfter?.takeIf { it > 0 }?.let { "请求次数已达上限，请在 $it 秒后重试" } ?: "请求次数已达上限，请稍后重试"
        401 -> if (detail != null) "GitHub 登录已失效" else "无法通过弹幕服务验证，请稍后重试"
        403 -> detail ?: "弹幕服务尚未获准执行此操作"
        410 -> EXPIRED_CODE
        400 -> detail ?: "提交的信息有误，请检查后重试"
        502, 503, 504 -> detail ?: "弹幕服务暂时不可用，请稍后重试"
        else -> detail ?: "弹幕服务请求失败（HTTP $status）"
    }
) {
    val loginRequired = status == 401 && detail != null
}

internal class DeviceAuthorization(val loginId: String, val userCode: String, val interval: Long, val expiresAt: Long)

internal class DandanRelay(
    private val accounts: GitHubSessionRepository,
    private val exchange: (String, JSONObject?, String?) -> InputStream = ::relayRequest,
) {
    constructor(context: Context) : this(GitHubSessionRepository(context))
    val account get() = accounts.account

    private suspend fun authData(path: String, body: JSONObject) = withContext(Dispatchers.IO) {
        exchange(path, body, null).use { relayData(it, 16 * 1024) }
    }

    suspend fun beginAuthorization(): DeviceAuthorization {
        val data = authData("/auth/github/device", JSONObject())
        check(data.getString("verificationUri") == GITHUB_DEVICE_URL) { "GitHub 设备验证地址无效，请稍后重试。" }
        val code = data.opt("userCode") as? String
        val loginId = data.opt("loginId") as? String
        check(code != null && code.matches(deviceCodeFormat) && loginId != null && loginId.length in 1..512 && loginId.none(Char::isISOControl)) {
            "GitHub 验证码无效，请重新获取。"
        }
        val expiresAt = data.getLong("expiresAt")
        check(expiresAt > System.currentTimeMillis()) { EXPIRED_CODE }
        return DeviceAuthorization(loginId, code, data.pollInterval(), expiresAt)
    }

    suspend fun awaitAuthorization(device: DeviceAuthorization, onWait: (String?) -> Unit) {
        var interval = device.interval
        val body = JSONObject().put("loginId", device.loginId)
        while (true) {
            val remaining = device.expiresAt - System.currentTimeMillis()
            check(remaining > 0) { EXPIRED_CODE }
            delay(minOf(interval.seconds.inWholeMilliseconds, remaining))
            check(System.currentTimeMillis() < device.expiresAt) { EXPIRED_CODE }
            val data = try {
                authData("/auth/github/poll", body)
            } catch (failure: RelayHttpError) {
                when (failure.status) {
                    403 -> error("这次 GitHub 授权已被拒绝。")
                    410 -> error(EXPIRED_CODE)
                    429 -> {
                        val retry = failure.retryAfter?.takeIf { it > 0 } ?: throw failure
                        interval = maxOf(interval, retry)
                        onWait(failure.message)
                        continue
                    }
                    else -> throw failure
                }
            }
            when (data.getString("status")) {
                "pending" -> { interval = data.pollInterval(); onWait(null) }
                "authorized" -> {
                    val id = data.opt("userId")?.toString()?.toLongOrNull() ?: error("授权服务返回的 GitHub ID 无效。")
                    val name = data.opt("userName") as? String ?: error("授权服务返回的 GitHub 用户名无效。")
                    val token = data.opt("sessionToken") as? String ?: error("授权服务返回的会话无效。")
                    accounts.save(GitHubAccount(id, name, data.getLong("expiresAt")), token)
                    return
                }
                else -> error("无法识别 GitHub 授权状态，请重新获取验证码。")
            }
        }
    }

    suspend fun logout(expected: GitHubAccount) = withContext(Dispatchers.IO) {
        try {
            val access = accounts.access()?.takeIf { it.account == expected } ?: return@withContext
            exchange("/auth/github/logout", JSONObject(), access.token).close()
        } catch (error: RelayHttpError) {
            if (!error.loginRequired) throw error
        } finally {
            withContext(NonCancellable) { accounts.clear(expected) }
        }
    }

    suspend fun request(path: String, body: JSONObject?): InputStream = withContext(Dispatchers.IO) {
        val access = accounts.access()
        try {
            exchange(path, body, access?.token)
        } catch (error: RelayHttpError) {
            if (!error.loginRequired) throw error
            if (access != null) accounts.clear(access.account)
            throw GitHubLoginRequired()
        }
    }

    private fun JSONObject.pollInterval() = getLong("interval").also {
        check(it > 0) { "GitHub 验证码轮询间隔无效。" }
    }
}

private fun readRelayEnvelope(input: InputStream, limit: Int): JSONObject {
    val reader = input.bufferedReader()
    val body = StringBuilder()
    val chars = CharArray(4096)
    while (true) {
        val n = reader.read(chars)
        if (n < 0) break
        require(body.length + n <= limit) { "服务响应过大，请缩小搜索范围" }
        body.append(chars, 0, n)
    }
    return JSONObject(body.toString())
}

internal fun relayData(input: InputStream, limit: Int = 1024 * 1024): JSONObject {
    val reply = readRelayEnvelope(input, limit)
    check(reply.optInt("code") == 200) { "弹幕服务暂时无法处理此请求" }
    return reply.getJSONObject("data")
}

internal fun relayHttpError(status: Int, retryAfter: Long?, input: InputStream?): RelayHttpError {
    val detail = try {
        input?.use {
            val reply = readRelayEnvelope(it, 4096)
            (reply.opt("message") as? String)?.takeIf { message ->
                reply.optInt("code") == status && message.isNotBlank() &&
                    message.length <= 160 && message.none(Char::isISOControl)
            }
        }
    } catch (_: Exception) { null }
    return RelayHttpError(status, retryAfter, detail)
}

private fun relayRequest(path: String, body: JSONObject?, token: String?): InputStream {
    val url = URL(BuildConfig.DANMAKU_API_BASE_URL + path)
    check(url.protocol == "https" && url.userInfo == null) { "弹幕服务地址需要 HTTPS" }
    val connection = (url.openConnection() as HttpURLConnection).apply {
        connectTimeout = 8_000
        readTimeout = 20_000
        useCaches = false
        instanceFollowRedirects = false
        setRequestProperty("Accept", "application/json")
        setRequestProperty("User-Agent", "LunariaFiles/" + BuildConfig.VERSION_NAME)
        if (token != null) setRequestProperty("Authorization", "Bearer $token")
    }
    try {
        if (body != null) {
            val bytes = body.toString().toByteArray(Charsets.UTF_8)
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
        }
        val status = connection.responseCode
        if (status !in 200..299) {
            throw relayHttpError(status, connection.getHeaderField("Retry-After")?.toLongOrNull(), connection.errorStream)
        }
        return object : FilterInputStream(connection.inputStream) {
            override fun close() { try { super.close() } finally { connection.disconnect() } }
        }
    } catch (error: Exception) {
        connection.disconnect()
        throw error
    }
}
