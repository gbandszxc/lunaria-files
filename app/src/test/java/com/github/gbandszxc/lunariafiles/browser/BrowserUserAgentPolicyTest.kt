package com.github.gbandszxc.lunariafiles.browser

import com.github.gbandszxc.lunariafiles.data.persistence.BrowserUserAgent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BrowserUserAgentPolicyTest {

    @Test
    fun `resolveEngineVersion combines package version and blink ua and prefers blink on mismatch`() {
        val combined = BrowserUserAgentPolicy.resolveEngineVersion(
            webViewPackageVersion = "134.0.6998.135",
            systemDefaultUserAgent = "Mozilla/5.0 (Linux; Android 10; K; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/134.0.0.0 Mobile Safari/537.36",
        )
        assertEquals(134, combined.major)
        assertEquals("134.0.6998.135", combined.fullVersion)
        assertEquals("134.0.0.0", combined.uaChromeToken)

        val mismatched = BrowserUserAgentPolicy.resolveEngineVersion(
            webViewPackageVersion = "133.0.6943.49",
            systemDefaultUserAgent = "Mozilla/5.0 (Linux; Android 14; Pixel) AppleWebKit/537.36 Chrome/134.0.0.0 Safari/537.36",
        )
        assertEquals(134, mismatched.major)
        assertEquals("134.0.0.0", mismatched.fullVersion)

        val legacy = BrowserUserAgentPolicy.resolveEngineVersion(
            webViewPackageVersion = "108.0.5359.128",
            systemDefaultUserAgent = "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36 Chrome/108.0.5359.128 Safari/537.36",
        )
        assertEquals(108, legacy.major)
        assertEquals("108.0.5359.128", legacy.uaChromeToken)

        val fallback = BrowserUserAgentPolicy.resolveEngineVersion(
            webViewPackageVersion = "invalid-version",
            systemDefaultUserAgent = "",
        )
        assertEquals(BrowserUserAgentPolicy.DEFAULT_FALLBACK_MAJOR, fallback.major)
        assertEquals("136.0.0.0", fallback.fullVersion)
    }

    @Test
    fun `buildUserAgent removes webview and synthetic device tokens across all modes`() {
        val modern = ChromiumEngineVersion(major = 135, fullVersion = "135.0.7049.111")
        val desktop = BrowserUserAgentPolicy.buildUserAgent(BrowserUserAgent.Desktop, modern, androidRelease = "14")
        val mobile = BrowserUserAgentPolicy.buildUserAgent(BrowserUserAgent.Mobile, modern, androidRelease = "14")
        val tv = BrowserUserAgentPolicy.buildUserAgent(BrowserUserAgent.Tv, modern, androidRelease = "14")

        listOf(desktop, mobile, tv).forEach { ua ->
            assertFalse(ua.contains("; wv", ignoreCase = true), "Unexpected wv token in $ua")
            assertFalse(ua.contains("wv)", ignoreCase = true), "Unexpected wv token in $ua")
            assertFalse(ua.contains("Version/4.0", ignoreCase = true), "Unexpected Version/4.0 in $ua")
            assertFalse(ua.contains("Android 13; Mobile", ignoreCase = true), "Unexpected fake Android 13 in $ua")
            assertTrue(ua.contains("Chrome/135.0.0.0"), "Expected reduced Chrome token in $ua")
        }

        assertEquals(
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Safari/537.36",
            desktop,
        )
        assertEquals(
            "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Mobile Safari/537.36",
            mobile,
        )
        assertEquals(
            "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Safari/537.36",
            tv,
        )

        val legacy = ChromiumEngineVersion(major = 105, fullVersion = "105.0.5195.136")
        val legacyMobile = BrowserUserAgentPolicy.buildUserAgent(BrowserUserAgent.Mobile, legacy, androidRelease = "11")
        assertTrue(legacyMobile.contains("Android 11; K"))
        assertTrue(legacyMobile.contains("Chrome/105.0.5195.136 Mobile"))
    }

    @Test
    fun `buildUserAgentMetadataSpec replaces Android WebView brand while preserving grease and platform consistency`() {
        val engine = ChromiumEngineVersion(major = 135, fullVersion = "135.0.7049.111")
        val base = BaseUserAgentMetadataSnapshot(
            brands = listOf(
                BrandVersionSpec("Not-A.Brand", "99", "99.0.0.0"),
                BrandVersionSpec("Chromium", "135", "135.0.0.0"),
                BrandVersionSpec("Android WebView", "135", "135.0.0.0"),
            ),
            platformVersion = "14.0.0",
            architecture = "arm",
            bitness = 64,
            model = "TV-Box",
        )

        val desktopMeta = BrowserUserAgentPolicy.buildUserAgentMetadataSpec(BrowserUserAgent.Desktop, engine, base, "14")
        assertEquals(listOf("Not-A.Brand", "Chromium", "Google Chrome"), desktopMeta.brands.map { it.brand })
        assertTrue(desktopMeta.brands.none { it.brand.contains("webview", ignoreCase = true) })
        assertEquals("135.0.7049.111", desktopMeta.brands[1].fullVersion)
        assertEquals("135.0.7049.111", desktopMeta.brands[2].fullVersion)
        assertEquals("Linux", desktopMeta.platform)
        assertEquals("", desktopMeta.platformVersion)
        assertEquals("x86", desktopMeta.architecture)
        assertEquals(64, desktopMeta.bitness)
        assertEquals("", desktopMeta.model)
        assertFalse(desktopMeta.mobile)
        assertFalse(desktopMeta.wow64)

        val mobileMeta = BrowserUserAgentPolicy.buildUserAgentMetadataSpec(BrowserUserAgent.Mobile, engine, base, "14")
        assertEquals("Android", mobileMeta.platform)
        assertEquals("14.0.0", mobileMeta.platformVersion)
        assertEquals("", mobileMeta.architecture)
        assertEquals(0, mobileMeta.bitness)
        assertEquals("TV-Box", mobileMeta.model)
        assertTrue(mobileMeta.mobile)

        val tvMeta = BrowserUserAgentPolicy.buildUserAgentMetadataSpec(BrowserUserAgent.Tv, engine, base, "14")
        assertEquals("Android", tvMeta.platform)
        assertEquals("14.0.0", tvMeta.platformVersion)
        assertEquals("arm", tvMeta.architecture)
        assertEquals(64, tvMeta.bitness)
        assertEquals("TV-Box", tvMeta.model)
        assertFalse(tvMeta.mobile)
    }

    @Test
    fun `empty base brands fall back to valid deterministic 3-brand chromium grease list`() {
        for (major in listOf(130, 135, 136, 140)) {
            val engine = ChromiumEngineVersion(major = major, fullVersion = "$major.0.1000.50")
            val spec = BrowserUserAgentPolicy.buildUserAgentMetadataSpec(
                mode = BrowserUserAgent.Mobile,
                engineVersion = engine,
                base = BaseUserAgentMetadataSnapshot(),
                androidRelease = "14",
            )
            assertEquals(3, spec.brands.size)
            assertTrue(spec.brands.any { it.brand == "Chromium" && it.majorVersion == major.toString() })
            assertTrue(spec.brands.any { it.brand == "Google Chrome" && it.fullVersion == "$major.0.1000.50" })
            assertTrue(spec.brands.any { it.brand.startsWith("Not") && it.brand.endsWith("Brand") })
            assertTrue(spec.brands.none { it.brand.contains("webview", ignoreCase = true) })
            spec.brands.forEach { entry ->
                assertTrue(entry.brand.isNotBlank())
                assertTrue(entry.majorVersion.isNotBlank())
                assertTrue(entry.fullVersion.isNotBlank())
            }
            assertEquals("14.0.0", spec.platformVersion)
        }
    }
}
