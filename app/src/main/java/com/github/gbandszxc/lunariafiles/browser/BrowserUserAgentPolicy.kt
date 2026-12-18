package com.github.gbandszxc.lunariafiles.browser

import android.webkit.WebSettings
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserUserAgent
import java.util.Locale

/**
 * 解析后的 Chromium 引擎版本信息。
 *
 * - [major] 用于 Client Hints 与 UA Reduction 判定；
 * - [fullVersion] 为四段式完整版本号（例如 `134.0.6998.135`），用于 `Sec-CH-UA-Full-Version-List`。
 */
internal data class ChromiumEngineVersion(
    val major: Int,
    val fullVersion: String,
) {
    /** 遵循 Chromium UA Reduction 规范的 `Chrome/<token>` 片段。 */
    val uaChromeToken: String
        get() = if (major >= BrowserUserAgentPolicy.UA_REDUCTION_MAJOR) "$major.0.0.0" else fullVersion
}

/**
 * 单条浏览器品牌与版本描述，对应 `Sec-CH-UA` 与 `Sec-CH-UA-Full-Version-List` 中的一项。
 */
internal data class BrandVersionSpec(
    val brand: String,
    val majorVersion: String,
    val fullVersion: String,
)

/**
 * 浏览器 User-Agent Client Hints 元数据规格（纯 Kotlin，便于 JVM 单元测试）。
 */
internal data class UserAgentMetadataSpec(
    val brands: List<BrandVersionSpec>,
    val fullVersion: String,
    val platform: String,
    val platformVersion: String,
    val architecture: String,
    val bitness: Int,
    val model: String,
    val mobile: Boolean,
    val wow64: Boolean = false,
)

/**
 * 从全新 WebView 默认配置采集到的未篡改基准 Client Hints 快照。
 */
internal data class BaseUserAgentMetadataSnapshot(
    val brands: List<BrandVersionSpec> = emptyList(),
    val platformVersion: String = "",
    val architecture: String = "",
    val bitness: Int = 0,
    val model: String = "",
)

/**
 * 一体化浏览器身份规格，确保传统 `User-Agent` 字符串与 `Sec-CH-UA` 元数据严格一致。
 */
internal data class BrowserIdentitySpec(
    val userAgent: String,
    val metadata: UserAgentMetadataSpec,
)

/**
 * 浏览器 User-Agent 与 User-Agent Client Hints 统一策略：
 * - 动态跟随设备真实 Chromium WebView 内核版本，彻底移除 `; wv`、`Version/4.0` 与 `"Android WebView"` 等标识；
 * - 确保 `User-Agent`、`Sec-CH-UA*` 与 `navigator.userAgentData` 的平台/架构/品牌信号一致，避免跨信号冲突触发风控。
 */
internal object BrowserUserAgentPolicy {
    const val DEFAULT_FALLBACK_MAJOR = 136
    const val UA_REDUCTION_MAJOR = 110

    private const val MIN_VALID_MAJOR = 70
    private const val MAX_VALID_MAJOR = 999
    private const val BRAND_CHROMIUM = "Chromium"
    private const val BRAND_GOOGLE_CHROME = "Google Chrome"

    private val CHROME_UA_REGEX = Regex("""Chrome/(\d+(?:\.\d+){1,3})""")
    private val VERSION_REGEX = Regex("""(\d+(?:\.\d+){1,3})""")
    private val ANDROID_RELEASE_REGEX = Regex("""^\d+(?:\.\d+){0,2}$""")

    private val GREASE_CHARS = charArrayOf(' ', '(', ':', '-', '.', '/', ')', ';', '=', '?', '_')
    private val GREASE_VERSIONS = arrayOf("8", "99", "24")
    private val BRAND_ORDERS = arrayOf(
        intArrayOf(0, 1, 2),
        intArrayOf(0, 2, 1),
        intArrayOf(1, 0, 2),
        intArrayOf(1, 2, 0),
        intArrayOf(2, 0, 1),
        intArrayOf(2, 1, 0),
    )

    private data class ParsedVersion(
        val major: Int,
        val fullVersion: String,
        val nonZeroTailCount: Int,
        val segmentCount: Int,
    )

    fun defaultFallbackEngineVersion(): ChromiumEngineVersion =
        ChromiumEngineVersion(DEFAULT_FALLBACK_MAJOR, "$DEFAULT_FALLBACK_MAJOR.0.0.0")

    /**
     * 综合系统 WebView 包版本号与默认 UA 中的 `Chrome/<ver>` 解析真实 Blink 引擎版本。
     *
     * 主版本一致时优先采用完整度更高的四段版本；主版本不一致时优先信任默认 UA 中的 Blink 实际版本。
     */
    fun resolveEngineVersion(
        webViewPackageVersion: String?,
        systemDefaultUserAgent: String?,
    ): ChromiumEngineVersion {
        val uaCandidate = systemDefaultUserAgent
            ?.let { CHROME_UA_REGEX.find(it)?.groupValues?.getOrNull(1) }
            ?.let(::parseVersionCandidate)
        val pkgCandidate = webViewPackageVersion
            ?.let { raw ->
                VERSION_REGEX.findAll(raw)
                    .mapNotNull { parseVersionCandidate(it.groupValues[1]) }
                    .firstOrNull()
            }

        val chosen = when {
            uaCandidate != null && pkgCandidate != null -> {
                if (uaCandidate.major == pkgCandidate.major) {
                    pickHigherSpecificity(pkgCandidate, uaCandidate)
                } else {
                    uaCandidate
                }
            }
            uaCandidate != null -> uaCandidate
            pkgCandidate != null -> pkgCandidate
            else -> null
        }

        return if (chosen != null) {
            ChromiumEngineVersion(major = chosen.major, fullVersion = chosen.fullVersion)
        } else {
            defaultFallbackEngineVersion()
        }
    }

    /**
     * 按模式生成不含 WebView 痕迹的标准 Chrome `User-Agent` 字符串。
     */
    fun buildUserAgent(
        mode: BrowserUserAgent,
        engineVersion: ChromiumEngineVersion,
        androidRelease: String = "10",
    ): String {
        val chromeToken = engineVersion.uaChromeToken
        val androidVer = if (engineVersion.major >= UA_REDUCTION_MAJOR) {
            "10"
        } else {
            sanitizeAndroidRelease(androidRelease)
        }
        return when (mode) {
            BrowserUserAgent.Desktop ->
                "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chromeToken Safari/537.36"
            BrowserUserAgent.Mobile ->
                "Mozilla/5.0 (Linux; Android $androidVer; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chromeToken Mobile Safari/537.36"
            BrowserUserAgent.Tv ->
                "Mozilla/5.0 (Linux; Android $androidVer; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chromeToken Safari/537.36"
        }
    }

    /**
     * 构建与 [buildUserAgent] 对齐的 `Sec-CH-UA` Client Hints 元数据规格。
     */
    fun buildUserAgentMetadataSpec(
        mode: BrowserUserAgent,
        engineVersion: ChromiumEngineVersion,
        base: BaseUserAgentMetadataSnapshot = BaseUserAgentMetadataSnapshot(),
        androidRelease: String = "10",
    ): UserAgentMetadataSpec {
        val brands = normalizeBrands(base.brands, engineVersion)
        val normalizedPlatformVersion = base.platformVersion.trim().ifBlank {
            normalizeAndroidPlatformVersion(androidRelease)
        }
        val cleanModel = base.model.trim()
        val cleanArch = base.architecture.trim()
        val safeBitness = base.bitness.takeIf { it == 0 || it == 32 || it == 64 } ?: 0

        return when (mode) {
            BrowserUserAgent.Desktop -> UserAgentMetadataSpec(
                brands = brands,
                fullVersion = engineVersion.fullVersion,
                platform = "Linux",
                platformVersion = "",
                architecture = "x86",
                bitness = 64,
                model = "",
                mobile = false,
                wow64 = false,
            )
            BrowserUserAgent.Mobile -> UserAgentMetadataSpec(
                brands = brands,
                fullVersion = engineVersion.fullVersion,
                platform = "Android",
                platformVersion = normalizedPlatformVersion,
                architecture = "",
                bitness = 0,
                model = cleanModel,
                mobile = true,
                wow64 = false,
            )
            BrowserUserAgent.Tv -> UserAgentMetadataSpec(
                brands = brands,
                fullVersion = engineVersion.fullVersion,
                platform = "Android",
                platformVersion = normalizedPlatformVersion,
                architecture = cleanArch,
                bitness = safeBitness,
                model = cleanModel,
                mobile = false,
                wow64 = false,
            )
        }
    }

    fun resolveIdentity(
        mode: BrowserUserAgent,
        engineVersion: ChromiumEngineVersion,
        base: BaseUserAgentMetadataSnapshot = BaseUserAgentMetadataSnapshot(),
        androidRelease: String = "10",
    ): BrowserIdentitySpec = BrowserIdentitySpec(
        userAgent = buildUserAgent(mode = mode, engineVersion = engineVersion, androidRelease = androidRelease),
        metadata = buildUserAgentMetadataSpec(
            mode = mode,
            engineVersion = engineVersion,
            base = base,
            androidRelease = androidRelease,
        ),
    )

    internal fun normalizeBrands(
        baseBrands: List<BrandVersionSpec>,
        engineVersion: ChromiumEngineVersion,
    ): List<BrandVersionSpec> {
        val majorStr = engineVersion.major.toString()
        if (baseBrands.isEmpty()) {
            return generateFallbackBrands(engineVersion.major, engineVersion.fullVersion)
        }

        val deduped = ArrayList<BrandVersionSpec>(baseBrands.size.coerceAtLeast(3))
        val seenKeys = HashSet<String>()

        for (raw in baseBrands) {
            val trimmedBrand = raw.brand.trim()
            if (trimmedBrand.isEmpty()) continue

            val mapped = when {
                trimmedBrand.contains("webview", ignoreCase = true) -> BrandVersionSpec(
                    brand = BRAND_GOOGLE_CHROME,
                    majorVersion = majorStr,
                    fullVersion = engineVersion.fullVersion,
                )
                trimmedBrand.equals(BRAND_CHROMIUM, ignoreCase = true) -> BrandVersionSpec(
                    brand = BRAND_CHROMIUM,
                    majorVersion = majorStr,
                    fullVersion = engineVersion.fullVersion,
                )
                trimmedBrand.equals(BRAND_GOOGLE_CHROME, ignoreCase = true) -> BrandVersionSpec(
                    brand = BRAND_GOOGLE_CHROME,
                    majorVersion = majorStr,
                    fullVersion = engineVersion.fullVersion,
                )
                else -> {
                    val safeMajor = raw.majorVersion.trim().ifBlank { "99" }
                    val safeFull = raw.fullVersion.trim().ifBlank { "$safeMajor.0.0.0" }
                    BrandVersionSpec(
                        brand = trimmedBrand,
                        majorVersion = safeMajor,
                        fullVersion = safeFull,
                    )
                }
            }

            val key = mapped.brand.lowercase(Locale.ROOT)
            if (seenKeys.add(key)) {
                deduped.add(mapped)
            }
        }

        if (deduped.isEmpty()) {
            return generateFallbackBrands(engineVersion.major, engineVersion.fullVersion)
        }

        val chromiumKey = BRAND_CHROMIUM.lowercase(Locale.ROOT)
        val chromeKey = BRAND_GOOGLE_CHROME.lowercase(Locale.ROOT)
        if (seenKeys.add(chromiumKey)) {
            deduped.add(
                BrandVersionSpec(
                    brand = BRAND_CHROMIUM,
                    majorVersion = majorStr,
                    fullVersion = engineVersion.fullVersion,
                ),
            )
        }
        if (seenKeys.add(chromeKey)) {
            deduped.add(
                BrandVersionSpec(
                    brand = BRAND_GOOGLE_CHROME,
                    majorVersion = majorStr,
                    fullVersion = engineVersion.fullVersion,
                ),
            )
        }
        val hasGrease = deduped.any { item ->
            val key = item.brand.lowercase(Locale.ROOT)
            key != chromiumKey && key != chromeKey
        }
        if (!hasGrease) {
            deduped.add(0, generateGreaseBrand(engineVersion.major))
        }

        return deduped
    }

    private fun generateFallbackBrands(major: Int, fullVersion: String): List<BrandVersionSpec> {
        val majorStr = major.toString()
        val baseList = arrayOf(
            generateGreaseBrand(major),
            BrandVersionSpec(BRAND_CHROMIUM, majorStr, fullVersion),
            BrandVersionSpec(BRAND_GOOGLE_CHROME, majorStr, fullVersion),
        )
        val order = BRAND_ORDERS[major % BRAND_ORDERS.size]
        return listOf(baseList[order[0]], baseList[order[1]], baseList[order[2]])
    }

    private fun generateGreaseBrand(major: Int): BrandVersionSpec {
        val c1 = GREASE_CHARS[major % GREASE_CHARS.size]
        val c2 = GREASE_CHARS[(major + 1) % GREASE_CHARS.size]
        val greaseVer = GREASE_VERSIONS[major % GREASE_VERSIONS.size]
        return BrandVersionSpec(
            brand = "Not${c1}A${c2}Brand",
            majorVersion = greaseVer,
            fullVersion = "$greaseVer.0.0.0",
        )
    }

    private fun parseVersionCandidate(raw: String): ParsedVersion? {
        val parts = raw.trim().split('.')
        if (parts.size !in 2..4) return null
        val nums = parts.map { it.toIntOrNull() ?: return null }
        if (nums.any { it < 0 }) return null
        val major = nums[0]
        if (major !in MIN_VALID_MAJOR..MAX_VALID_MAJOR) return null
        val padded = IntArray(4) { idx -> nums.getOrElse(idx) { 0 } }
        val full = "${padded[0]}.${padded[1]}.${padded[2]}.${padded[3]}"
        val nonZeroTail = padded.drop(1).count { it != 0 }
        return ParsedVersion(
            major = major,
            fullVersion = full,
            nonZeroTailCount = nonZeroTail,
            segmentCount = parts.size,
        )
    }

    private fun pickHigherSpecificity(primary: ParsedVersion, secondary: ParsedVersion): ParsedVersion =
        when {
            primary.nonZeroTailCount != secondary.nonZeroTailCount ->
                if (primary.nonZeroTailCount > secondary.nonZeroTailCount) primary else secondary
            primary.segmentCount != secondary.segmentCount ->
                if (primary.segmentCount > secondary.segmentCount) primary else secondary
            else -> primary
        }

    private fun sanitizeAndroidRelease(raw: String): String {
        val trimmed = raw.trim()
        return if (ANDROID_RELEASE_REGEX.matches(trimmed)) trimmed else "10"
    }

    private fun normalizeAndroidPlatformVersion(raw: String): String {
        val match = VERSION_REGEX.find(raw.trim())?.groupValues?.getOrNull(1)
            ?: raw.trim().takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
        if (match == null) return "10.0.0"
        val parts = match.split('.').mapNotNull { it.toIntOrNull()?.takeIf { n -> n >= 0 } }
        if (parts.isEmpty()) return "10.0.0"
        val p0 = parts[0]
        val p1 = parts.getOrElse(1) { 0 }
        val p2 = parts.getOrElse(2) { 0 }
        return "$p0.$p1.$p2"
    }
}

/**
 * 从全新 WebView 实例的默认配置采集原生 `UserAgentMetadata` 快照。
 * 必须在调用 `setUserAgentString` 之前执行。
 */
internal fun extractBaseUserAgentMetadata(settings: WebSettings): BaseUserAgentMetadataSnapshot {
    if (!WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
        return BaseUserAgentMetadataSnapshot()
    }
    val raw = runCatching { WebSettingsCompat.getUserAgentMetadata(settings) }.getOrNull()
        ?: return BaseUserAgentMetadataSnapshot()
    val brands = raw.brandVersionList.mapNotNull { item ->
        val brand = item.brand.trim()
        val major = item.majorVersion.trim()
        val full = item.fullVersion.trim()
        if (brand.isEmpty() || major.isEmpty() || full.isEmpty()) {
            null
        } else {
            BrandVersionSpec(brand = brand, majorVersion = major, fullVersion = full)
        }
    }
    return BaseUserAgentMetadataSnapshot(
        brands = brands,
        platformVersion = raw.platformVersion.orEmpty().trim(),
        architecture = raw.architecture.orEmpty().trim(),
        bitness = raw.bitness,
        model = raw.model.orEmpty().trim(),
    )
}

/**
 * 将纯 Kotlin [UserAgentMetadataSpec] 转换为 AndroidX WebKit [UserAgentMetadata] 实例。
 */
internal fun UserAgentMetadataSpec.toWebKitMetadata(): UserAgentMetadata {
    val mappedBrands = brands.mapNotNull { item ->
        val brand = item.brand.trim()
        val major = item.majorVersion.trim()
        val full = item.fullVersion.trim()
        if (brand.isEmpty() || major.isEmpty() || full.isEmpty()) {
            null
        } else {
            UserAgentMetadata.BrandVersion.Builder()
                .setBrand(brand)
                .setMajorVersion(major)
                .setFullVersion(full)
                .build()
        }
    }
    val builder = UserAgentMetadata.Builder()
        .setBrandVersionList(mappedBrands)
        .setMobile(mobile)
        .setBitness(bitness)
        .setWow64(wow64)
        .setPlatformVersion(platformVersion)
        .setArchitecture(architecture)
        .setModel(model)
    if (fullVersion.isNotBlank()) {
        builder.setFullVersion(fullVersion)
    }
    if (platform.isNotBlank()) {
        builder.setPlatform(platform)
    }
    return builder.build()
}
