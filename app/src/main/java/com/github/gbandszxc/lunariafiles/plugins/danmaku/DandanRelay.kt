package com.github.gbandszxc.lunariafiles.plugins.danmaku

import android.content.Context
import com.github.gbandszxc.lunariafiles.BuildConfig
import com.github.gbandszxc.lunariafiles.data.persistence.DanmakuAccount
import com.github.gbandszxc.lunariafiles.data.persistence.DanmakuAccountRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.FilterInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

internal class DanmakuLoginRequired : IllegalStateException("请登录弹弹play 账号后使用联网匹配")

internal class RelayHttpError(val status: Int, retryAfter: Long?, detail: String? = null) : IllegalStateException(
    if (status == 429) {
        retryAfter?.takeIf { it > 0 }?.let { "请求次数已达上限，请在 $it 秒后重试" } ?: "请求次数已达上限，请稍后重试"
    } else detail ?: when (status) {
        400 -> "提交的信息有误，请检查后重试"
        401 -> "弹弹play 用户名或密码有误"
        403 -> "弹弹play 尚未授权此操作"
        502, 503, 504 -> "弹幕服务暂时不可用，请稍后重试"
        else -> "弹幕服务请求失败（HTTP $status）"
    }
)

internal class DandanRelay(
    private val accounts: DanmakuAccountRepository,
    private val exchange: (String, JSONObject?, String?) -> InputStream = ::relayRequest,
) {
    constructor(context: Context) : this(DanmakuAccountRepository(context))
    val account get() = accounts.account

    suspend fun login(userName: String, password: String) = withContext(Dispatchers.IO) {
        val name = userName.trim()
        require(name.length in 1..50 && password.length in 1..50) { "用户名和密码各限 1 至 50 个字符" }
        val body = JSONObject().put("userName", name).put("password", password)
        val data = exchange("/login", body, null).use { relayData(it, 16 * 1024) }
        val verifiedName = data.opt("userName") as? String ?: error("服务返回的账号无效")
        val token = data.opt("sessionToken") as? String ?: error("服务返回的登录凭据无效")
        accounts.save(DanmakuAccount(data.getLong("userId"), verifiedName, data.getLong("expiresAt")), token)
    }

    suspend fun logout(expected: DanmakuAccount) = withContext(Dispatchers.IO) {
        val access = accounts.access()?.takeIf { it.account == expected } ?: return@withContext
        try {
            exchange("/logout", JSONObject(), access.token).close()
        } catch (error: RelayHttpError) {
            if (error.status != 401) throw error
        } finally {
            withContext(NonCancellable) { accounts.clear(access) }
        }
    }

    suspend fun request(path: String, body: JSONObject?): InputStream = withContext(Dispatchers.IO) {
        val access = accounts.access() ?: throw DanmakuLoginRequired()
        try {
            exchange(path, body, access.token)
        } catch (error: RelayHttpError) {
            if (error.status != 401) throw error
            accounts.clear(access)
            throw DanmakuLoginRequired()
        }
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
