package com.github.gbandszxc.lunariafiles.browser

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AdBlockEngineTest {

    private val engine = AdBlockEngine.fromLines(
        sequenceOf(
            "# Sample rules",
            "doubleclick.net",
            "  POS.BAIDU.COM. # inline comment",
            "popads.net",
            "",
            "127.0.0.1",
            "localhost",
        ),
    )

    @Test
    fun `exact domain and subdomain matching blocks exact and child hosts`() {
        assertTrue(engine.isBlockedHost("doubleclick.net"))
        assertTrue(engine.isBlockedHost("ads.doubleclick.net"))
        assertTrue(engine.isBlockedHost("g.pagead.doubleclick.net"))
        assertTrue(engine.isBlockedHost("ADS.DOUBLECLICK.NET."))
        assertTrue(engine.isBlockedHost("pos.baidu.com"))
        assertTrue(engine.isBlockedHost("sub.pos.baidu.com"))
    }

    @Test
    fun `partial suffix string never causes false positives`() {
        assertFalse(engine.isBlockedHost("notdoubleclick.net"))
        assertFalse(engine.isBlockedHost("mydoubleclick.net"))
        assertFalse(engine.isBlockedHost("doubleclick.net.example.com"))
        assertFalse(engine.isBlockedHost("baidu.com"))
        assertFalse(engine.isBlockedHost("www.baidu.com"))
    }

    @Test
    fun `first party host and localhost or loopback proxy are exempted`() {
        // First-party host exemption even when host itself is in blocklist
        assertFalse(
            engine.shouldBlockRequest(
                requestUrl = "https://doubleclick.net/assets/app.js",
                pageUrl = "https://doubleclick.net/index.html",
                adBlockEnabled = true,
            ),
        )
        // Subdomain ad host on third-party/parent site IS blocked when parent is not blocked
        assertTrue(
            engine.shouldBlockRequest(
                requestUrl = "https://pos.baidu.com/s?id=123|456",
                pageUrl = "https://www.baidu.com/s?wd=tv",
                adBlockEnabled = true,
            ),
        )
        // Loopback local HTML proxy must never be blocked
        assertFalse(
            engine.shouldBlockRequest(
                requestUrl = "http://127.0.0.1:45678/abc123/index.html",
                pageUrl = "http://127.0.0.1:45678/abc123/index.html",
                adBlockEnabled = true,
            ),
        )
        assertFalse(
            engine.shouldBlockRequest(
                requestUrl = "http://localhost:8080/script.js",
                pageUrl = "https://example.com/",
                adBlockEnabled = true,
            ),
        )
        // Non-http/https schemes are never blocked by network request filter
        assertFalse(
            engine.shouldBlockRequest(
                requestUrl = "blob:https://doubleclick.net/1234",
                pageUrl = "https://example.com/",
                adBlockEnabled = true,
            ),
        )
        assertFalse(
            engine.shouldBlockRequest(
                requestUrl = "data:text/javascript,void(0)",
                pageUrl = "https://example.com/",
                adBlockEnabled = true,
            ),
        )
    }

    @Test
    fun `third party unambiguous ad sdk path is blocked without affecting normal cdn assets`() {
        assertTrue(
            engine.shouldBlockRequest(
                requestUrl = "https://proxy.example.org/pagead/js/adsbygoogle.js?client=ca-pub-1",
                pageUrl = "https://news.example.com/article",
                adBlockEnabled = true,
            ),
        )
        assertFalse(
            engine.shouldBlockRequest(
                requestUrl = "https://cdn.example.org/static/banner.js",
                pageUrl = "https://news.example.com/article",
                adBlockEnabled = true,
            ),
        )
    }

    @Test
    fun `adBlockEnabled false disables request blocking`() {
        assertFalse(
            engine.shouldBlockRequest(
                requestUrl = "https://ads.doubleclick.net/pagead/view.js",
                pageUrl = "https://example.com/",
                adBlockEnabled = false,
            ),
        )
    }

    @Test
    fun `essential captcha and verification hosts are never blocked even under broad rules`() {
        val broadEngine = AdBlockEngine.fromLines(
            sequenceOf(
                "cloudflare.com",
                "recaptcha.net",
                "hcaptcha.com",
                "qq.com",
                "snssdk.com",
                "aliyun.com",
            ),
        )
        val verificationUrls = listOf(
            "https://challenges.cloudflare.com/turnstile/v0/api.js",
            "https://www.recaptcha.net/recaptcha/api.js",
            "https://js.hcaptcha.com/1/api.js",
            "https://t.captcha.qq.com/TCaptcha.js",
            "https://verify.snssdk.com/captcha/get",
            "https://cf.aliyun.com/nocaptcha/initialize.jsonp",
        )
        verificationUrls.forEach { url ->
            assertFalse(
                broadEngine.shouldBlockRequest(
                    requestUrl = url,
                    pageUrl = "https://example.com/",
                    adBlockEnabled = true,
                ),
                "Verification host was unexpectedly blocked: $url",
            )
        }
        assertTrue(
            broadEngine.shouldBlockRequest(
                requestUrl = "https://log.snssdk.com/track",
                pageUrl = "https://example.com/",
                adBlockEnabled = true,
            ),
        )
    }

    @Test
    fun `isDangerousExternalScheme and evaluateWindowOpen guard external apps and popups`() {
        assertTrue(engine.isDangerousExternalScheme("intent://scan/#Intent;scheme=zxing;end"))
        assertTrue(engine.isDangerousExternalScheme("  MARKET://details?id=com.example "))
        assertTrue(engine.isDangerousExternalScheme("tel:10086"))
        assertTrue(engine.isDangerousExternalScheme("sms:10086"))
        assertTrue(engine.isDangerousExternalScheme("weixin://dl/business/"))

        assertFalse(engine.isDangerousExternalScheme("https://example.com/watch"))
        assertFalse(engine.isDangerousExternalScheme("http://127.0.0.1:8080/index.html"))
        assertFalse(engine.isDangerousExternalScheme("about:blank"))
        assertFalse(engine.isDangerousExternalScheme("data:text/html,<h1>ok</h1>"))
        assertFalse(engine.isDangerousExternalScheme("blob:https://example.com/abc"))
        assertFalse(engine.isDangerousExternalScheme("/relative/path"))

        assertEquals(
            PopupDecision.BlockWithNotice,
            engine.evaluateWindowOpen(
                targetUrl = "intent://open/#Intent;package=com.bad;end",
                isUserGesture = true,
                adBlockEnabled = true,
            ),
        )
        assertEquals(
            PopupDecision.BlockWithNotice,
            engine.evaluateWindowOpen(
                targetUrl = "intent://open/#Intent;package=com.bad;end",
                isUserGesture = true,
                adBlockEnabled = false,
            ),
        )
        assertEquals(
            PopupDecision.AllowNewTab,
            engine.evaluateWindowOpen(
                targetUrl = "https://example.com/detail",
                isUserGesture = true,
                adBlockEnabled = true,
            ),
        )
        assertEquals(
            PopupDecision.BlockWithNotice,
            engine.evaluateWindowOpen(
                targetUrl = "https://example.com/popup",
                isUserGesture = false,
                adBlockEnabled = true,
            ),
        )
        assertEquals(
            PopupDecision.BlockWithNotice,
            engine.evaluateWindowOpen(
                targetUrl = null,
                isUserGesture = false,
                adBlockEnabled = true,
            ),
        )
        assertEquals(
            PopupDecision.AllowNewTab,
            engine.evaluateWindowOpen(
                targetUrl = null,
                isUserGesture = true,
                adBlockEnabled = true,
            ),
        )
        assertEquals(
            PopupDecision.BlockWithNotice,
            engine.evaluateWindowOpen(
                targetUrl = "https://serve.popads.net/c?a=1",
                isUserGesture = true,
                adBlockEnabled = true,
            ),
        )
        assertEquals(
            PopupDecision.AllowNewTab,
            engine.evaluateWindowOpen(
                targetUrl = "https://serve.popads.net/c?a=1",
                isUserGesture = true,
                adBlockEnabled = false,
            ),
        )
    }

    @Test
    fun `extractDomainHost parses hosts safely on pure JVM`() {
        assertEquals("ads.doubleclick.net", extractDomainHost("HTTPS://user:pass@Ads.DoubleClick.NET:443/ad?q=a|b#top"))
        assertEquals("127.0.0.1", extractDomainHost("http://127.0.0.1:45678/token/index.html"))
        assertEquals("::1", extractDomainHost("http://[::1]:8080/test"))
        assertEquals("", extractDomainHost("blob:https://example.com/uuid"))
        assertEquals("", extractDomainHost("javascript:void(0)"))
    }

    @Test
    fun `curated adblock raw list has expected size and zero CDN or video false positives`() {
        val rawFile = listOf(
            File("src/main/res/raw/adblock_domains.txt"),
            File("app/src/main/res/raw/adblock_domains.txt"),
        ).first { it.isFile }
        val curated = rawFile.bufferedReader(Charsets.UTF_8).use { AdBlockEngine.fromLines(it.lineSequence()) }

        assertTrue(curated.domainCount in 150..300, "Unexpected rule count: ${curated.domainCount}")
        assertTrue(curated.isBlockedHost("ads.doubleclick.net"))
        assertTrue(curated.isBlockedHost("pos.baidu.com"))
        assertTrue(curated.isBlockedHost("s1.cnzz.com"))
        assertTrue(curated.isBlockedHost("go.popads.net"))

        val safeHosts = listOf(
            "cdn.jsdelivr.net",
            "d1234.cloudfront.net",
            "cdnjs.cloudflare.com",
            "r1---sn-abcd.googlevideo.com",
            "www.youtube.com",
            "i.ytimg.com",
            "upos-sz-mirrorcos.bilivideo.com",
            "i0.hdslb.com",
            "www.bilibili.com",
            "img.alicdn.com",
            "v.qq.com",
            "www.baidu.com",
            "github.com",
        )
        safeHosts.forEach { host ->
            assertFalse(curated.isBlockedHost(host), "False positive on safe host: $host")
        }
    }
}
