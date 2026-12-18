package com.github.gbandszxc.lunariafiles.browser

import android.content.Context
import android.webkit.WebResourceResponse
import com.github.gbandszxc.lunariafiles.R
import java.io.ByteArrayInputStream
import java.util.Locale

/**
 * 弹窗或外部协议跳转拦截提示事件。
 */
internal data class BlockedPopupNotice(
    val url: String,
    val timestampMs: Long = System.currentTimeMillis(),
)

/**
 * `WebChromeClient.onCreateWindow` 弹窗请求的裁决结果。
 */
internal enum class PopupDecision {
    AllowCurrentTab,
    AllowNewTab,
    BlockWithNotice,
}

/**
 * 提取 URL 规范化小写协议名（如 `http`、`https`、`intent`）；无协议或非法格式返回空串。
 */
internal fun extractScheme(url: String): String {
    val trimmed = url.trim()
    val colonIdx = trimmed.indexOf(':')
    if (colonIdx <= 0) return ""
    for (i in 0 until colonIdx) {
        val c = trimmed[i]
        val valid = if (i == 0) {
            c.isLetter()
        } else {
            c.isLetterOrDigit() || c == '+' || c == '-' || c == '.'
        }
        if (!valid) return ""
    }
    return trimmed.substring(0, colonIdx).lowercase(Locale.ROOT)
}

/**
 * 纯字符串解析提取 URL 规范化小写主机名，不依赖 `android.net.Uri`，可在纯 JVM 单元测试中直接运行。
 */
internal fun extractDomainHost(url: String): String {
    val trimmed = url.trim()
    if (trimmed.isEmpty()) return ""
    val authorityStart = if (trimmed.startsWith("//")) {
        2
    } else {
        val scheme = extractScheme(trimmed)
        if (scheme.isEmpty()) return ""
        val prefix = "$scheme://"
        if (!trimmed.startsWith(prefix, ignoreCase = true)) return ""
        prefix.length
    }

    var authorityEnd = trimmed.length
    for (i in authorityStart until trimmed.length) {
        val c = trimmed[i]
        if (c == '/' || c == '?' || c == '#') {
            authorityEnd = i
            break
        }
    }
    val authority = trimmed.substring(authorityStart, authorityEnd)
    if (authority.isEmpty()) return ""

    val hostPort = authority.substringAfterLast('@')
    if (hostPort.isEmpty()) return ""

    val rawHost = if (hostPort.startsWith('[')) {
        val closeBracket = hostPort.indexOf(']')
        if (closeBracket <= 1) return ""
        hostPort.substring(1, closeBracket)
    } else {
        hostPort.substringBefore(':')
    }
    return rawHost.trim().trim('.').lowercase(Locale.ROOT)
}

/**
 * 基于域名后缀哈希查表的轻量级网络层广告拦截与弹窗/外链协议守卫。
 *
 * - 域名匹配采用 DNS 标签逐级后缀查找，按标签段数逐级哈希匹配（每级 O(1)），杜绝局部子串误杀；
 * - 仅评估 `http`/`https` 请求，自动豁免 `127.0.0.1`/`localhost` 本地 HTML 代理及同主机第一方请求；
 * - 同步提供 `window.open` 弹窗策略与危险外部协议（`intent://`、`market://`、`tel:`、`sms:` 等）拦截能力。
 */
internal class AdBlockEngine(
    private val domains: Set<String>,
) {
    /** 当前已加载的拦截域名总数。 */
    val domainCount: Int
        get() = domains.size

    /**
     * 判断给定主机名或其父级域名是否命中拦截列表。
     */
    fun isBlockedHost(host: String): Boolean = matchesHostSet(host, domains)

    private fun matchesHostSet(host: String, hostSet: Set<String>): Boolean {
        val normalized = host.trim().trim('.').lowercase(Locale.ROOT)
        if (normalized.isEmpty() || hostSet.isEmpty()) return false
        var start = 0
        while (true) {
            val candidate = if (start == 0) normalized else normalized.substring(start)
            if (candidate in hostSet) return true
            val dotIndex = normalized.indexOf('.', start)
            if (dotIndex < 0 || dotIndex >= normalized.lastIndex) return false
            start = dotIndex + 1
        }
    }

    /**
     * 在 `shouldInterceptRequest` 中判断网络请求是否应被拦截。
     */
    fun shouldBlockRequest(
        requestUrl: String,
        pageUrl: String?,
        adBlockEnabled: Boolean,
    ): Boolean {
        if (!adBlockEnabled) return false
        val scheme = extractScheme(requestUrl)
        if (scheme != "http" && scheme != "https") return false

        val requestHost = extractDomainHost(requestUrl)
        if (requestHost.isEmpty() || isLoopbackHost(requestHost)) return false

        val pageHost = pageUrl?.let(::extractDomainHost).orEmpty()
        if (pageHost.isNotEmpty() && requestHost == pageHost) return false

        // 放行主流人机验证与风控挑战宿主，避免误杀验证资源导致循环挑战。
        if (matchesHostSet(requestHost, ESSENTIAL_VERIFICATION_HOSTS)) return false

        if (isBlockedHost(requestHost)) return true

        // 仅在确认为第三方请求时匹配极少数高置信度广告脚本路径，杜绝第一方与 CDN 误杀
        if (pageHost.isNotEmpty() && isThirdPartyHost(requestHost, pageHost)) {
            val path = extractNormalizedPath(requestUrl)
            if (KNOWN_THIRD_PARTY_AD_PATHS.any { path == it || path.startsWith("$it/") }) {
                return true
            }
        }
        return false
    }

    /**
     * 构造静默丢弃广告子资源的空响应（HTTP 204 No Content）。
     */
    fun emptyBlockedResponse(): WebResourceResponse = WebResourceResponse(
        "text/plain",
        "utf-8",
        204,
        "No Content",
        emptyMap(),
        ByteArrayInputStream(ByteArray(0)),
    )

    /**
     * 判断 URL 是否属于可能拉起外部应用的非标准网页协议（如 `intent://`、`market://`、`tel:`、`sms:` 等）。
     */
    fun isDangerousExternalScheme(url: String): Boolean {
        val scheme = extractScheme(url)
        if (scheme.isEmpty()) return false
        return scheme !in SAFE_WEB_SCHEMES
    }

    /**
     * 评估 `window.open` / `target="_blank"` 弹窗请求，决定拦截提示或放行新标签。
     */
    fun evaluateWindowOpen(
        targetUrl: String?,
        isUserGesture: Boolean,
        adBlockEnabled: Boolean,
    ): PopupDecision {
        val cleanUrl = targetUrl?.trim().orEmpty()
        if (cleanUrl.isNotEmpty() && isDangerousExternalScheme(cleanUrl)) {
            return PopupDecision.BlockWithNotice
        }
        if (adBlockEnabled) {
            if (!isUserGesture) return PopupDecision.BlockWithNotice
            if (cleanUrl.isNotEmpty()) {
                val scheme = extractScheme(cleanUrl)
                if (scheme == "http" || scheme == "https") {
                    val targetHost = extractDomainHost(cleanUrl)
                    if (targetHost.isNotEmpty() &&
                        !isLoopbackHost(targetHost) &&
                        !matchesHostSet(targetHost, ESSENTIAL_VERIFICATION_HOSTS) &&
                        isBlockedHost(targetHost)
                    ) {
                        return PopupDecision.BlockWithNotice
                    }
                }
            }
        }
        return PopupDecision.AllowNewTab
    }

    private fun isLoopbackHost(host: String): Boolean =
        host == "localhost" ||
            host.endsWith(".localhost") ||
            host == "127.0.0.1" ||
            host == "::1" ||
            host == "0:0:0:0:0:0:0:1"

    private fun isThirdPartyHost(requestHost: String, pageHost: String): Boolean =
        requestHost != pageHost &&
            !requestHost.endsWith(".$pageHost") &&
            !pageHost.endsWith(".$requestHost")

    private fun extractNormalizedPath(url: String): String {
        val trimmed = url.trim()
        val schemeEnd = trimmed.indexOf("://")
        val afterScheme = if (schemeEnd >= 0) schemeEnd + 3 else return ""
        val slashIdx = trimmed.indexOf('/', startIndex = afterScheme)
        if (slashIdx < 0) return ""
        var end = trimmed.length
        for (i in slashIdx until trimmed.length) {
            val c = trimmed[i]
            if (c == '?' || c == '#') {
                end = i
                break
            }
        }
        return trimmed.substring(slashIdx, end).lowercase(Locale.ROOT)
    }

    companion object {
        private val SAFE_WEB_SCHEMES = setOf("http", "https", "about", "data", "blob")
        private val ESSENTIAL_VERIFICATION_HOSTS = setOf(
            "challenges.cloudflare.com",
            "recaptcha.net",
            "hcaptcha.com",
            "geetest.com",
            "arkoselabs.com",
            "funcaptcha.com",
            "captcha.qq.com",
            "turing.captcha.qcloud.com",
            "t.captcha.qq.com",
            "cf.aliyun.com",
            "captcha.gtimg.com",
            "verify.snssdk.com",
        )
        private val KNOWN_THIRD_PARTY_AD_PATHS = listOf(
            "/pagead/js/adsbygoogle.js",
            "/pagead/show_ads.js",
            "/gampad/ads",
        )

        @Volatile
        private var cachedInstance: AdBlockEngine? = null

        /**
         * 从 `res/raw/adblock_domains.txt` 读取并解析拦截规则，线程安全地缓存单例实例。
         */
        fun load(context: Context): AdBlockEngine {
            cachedInstance?.let { return it }
            return synchronized(this) {
                cachedInstance?.let { return@synchronized it }
                val res = (context.applicationContext ?: context).resources
                val engine = runCatching {
                    res.openRawResource(R.raw.adblock_domains)
                        .bufferedReader(Charsets.UTF_8)
                        .use { reader -> fromLines(reader.lineSequence()) }
                }.getOrElse { AdBlockEngine(emptySet()) }
                cachedInstance = engine
                engine
            }
        }

        /**
         * 从纯文本行序列构建 `AdBlockEngine`（跳过空行与 `#` 注释），支持纯 JVM 单元测试。
         */
        fun fromLines(lines: Sequence<String>): AdBlockEngine {
            val set = HashSet<String>(512)
            for (rawLine in lines) {
                val cleaned = rawLine
                    .substringBefore('#')
                    .trim()
                    .trim('.')
                    .lowercase(Locale.ROOT)
                if (cleaned.isNotEmpty() && '.' in cleaned && !cleaned.any(Char::isWhitespace)) {
                    set.add(cleaned)
                }
            }
            return AdBlockEngine(set)
        }
    }
}
