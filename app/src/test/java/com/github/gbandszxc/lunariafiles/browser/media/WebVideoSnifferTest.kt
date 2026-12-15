package com.github.gbandszxc.lunariafiles.browser.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebVideoSnifferTest {

    @Test
    fun `m3u8 master playlist outranks regular m3u8 while ts m4s vtt srt key chunks are ignored`() {
        val sniffer = WebVideoSniffer()
        val tabId = "tab-1"

        // 分片与字幕/密钥即使携带 video/* MIME 也必须被过滤
        assertNull(
            sniffer.inspectRequest(
                tabId = tabId,
                requestUrl = "https://cdn.example.com/hls/seg_001.ts?token=abc",
                mimeHint = "video/mp2t",
            ),
        )
        assertNull(
            sniffer.inspectRequest(
                tabId = tabId,
                requestUrl = "https://cdn.example.com/dash/chunk-001.m4s",
                mimeHint = "video/mp4",
            ),
        )
        assertNull(sniffer.inspectRequest(tabId, "https://cdn.example.com/subtitles/zh.vtt"))
        assertNull(sniffer.inspectRequest(tabId, "https://cdn.example.com/subtitles/en.srt"))
        assertNull(sniffer.inspectRequest(tabId, "https://cdn.example.com/hls/enc.key"))

        val variant = assertNotNull(
            sniffer.inspectRequest(
                tabId = tabId,
                requestUrl = "https://cdn.example.com/hls/1080p.m3u8?auth=1",
            ),
        )
        val master = assertNotNull(
            sniffer.inspectRequest(
                tabId = tabId,
                requestUrl = "https://cdn.example.com/hls/master.m3u8?auth=1",
            ),
        )
        val index = assertNotNull(
            sniffer.inspectRequest(
                tabId = tabId,
                requestUrl = "https://cdn.example.com/hls/index.m3u8",
            ),
        )
        val mimeOnlyHls = assertNotNull(
            sniffer.inspectRequest(
                tabId = tabId,
                requestUrl = "https://cdn.example.com/live/playlist?stream=hd",
                mimeHint = "Application/Vnd.Apple.MpegURL; charset=utf-8",
            ),
        )

        assertEquals(SniffedVideoKind.HLS, variant.kind)
        assertEquals(100, variant.priority)
        assertEquals(110, master.priority)
        assertEquals(110, index.priority)
        assertEquals(SniffedVideoKind.HLS, mimeOnlyHls.kind)
        assertEquals(110, mimeOnlyHls.priority)

        val candidates = sniffer.candidatesFor(tabId)
        assertEquals(4, candidates.size)
        assertEquals(110, candidates.first().priority)
        assertEquals(variant.url, candidates.last().url)
    }

    @Test
    fun `dash mpd and mp4 with query string and fragment classify accurately and sort by priority`() {
        val sniffer = WebVideoSniffer()
        val tabId = "tab-classify"

        val webm = assertNotNull(
            sniffer.inspectRequest(
                tabId = tabId,
                requestUrl = "https://cdn.example.com/clip.webm?dl=1",
            ),
        )
        val mp4 = assertNotNull(
            sniffer.inspectRequest(
                tabId = tabId,
                requestUrl = "https://cdn.example.com/movie/1080p.mp4?next=chunk.ts&v=2#t=15.ts",
            ),
        )
        val dash = assertNotNull(
            sniffer.inspectRequest(
                tabId = tabId,
                requestUrl = "https://cdn.example.com/stream/manifest.mpd?token=xyz",
            ),
        )
        val mimeDash = assertNotNull(
            sniffer.inspectRequest(
                tabId = tabId,
                requestUrl = "https://cdn.example.com/api/manifest?id=9",
                mimeHint = "application/dash+xml",
            ),
        )

        assertEquals(SniffedVideoKind.STREAM, webm.kind)
        assertEquals(SniffedVideoKind.MP4, mp4.kind)
        assertEquals(80, mp4.priority)
        assertEquals(SniffedVideoKind.DASH, dash.kind)
        assertEquals(95, dash.priority)
        assertEquals(SniffedVideoKind.DASH, mimeDash.kind)
        assertEquals(95, mimeDash.priority)

        val ordered = sniffer.candidatesFor(tabId)
        assertEquals(listOf(95, 95, 80, 75), ordered.map { it.priority })
    }

    @Test
    fun `header preservation deduplication per tab isolation clearTab and maxPerTab cap`() {
        val sniffer = WebVideoSniffer(maxPerTab = 2)
        val tabA = "tab-a"
        val tabB = "tab-b"

        // 首次未带 Referer/UA/标题
        val initial = assertNotNull(
            sniffer.inspectRequest(
                tabId = tabA,
                requestUrl = "https://cdn.example.com/video/ep1.mp4",
            ),
        )
        assertEquals("", initial.referer)
        assertEquals("", initial.userAgent)
        assertEquals("", initial.titleHint)

        // 同一 URL 补充大小写不敏感请求头与标题，应原地合并而非新增重复项
        val merged = assertNotNull(
            sniffer.inspectRequest(
                tabId = tabA,
                requestUrl = "HTTPS://cdn.example.com/video/ep1.mp4",
                requestHeaders = mapOf(
                    "referer" to "https://player.example.com/watch/1",
                    "user-agent" to "LunariaTV/1.0",
                ),
                pageTitle = "第一集 HD",
            ),
        )
        assertEquals("https://cdn.example.com/video/ep1.mp4", merged.url)
        assertEquals("https://player.example.com/watch/1", merged.referer)
        assertEquals("LunariaTV/1.0", merged.userAgent)
        assertEquals("第一集 HD", merged.titleHint)
        assertEquals(1, sniffer.countFor(tabA))

        // 验证缺省回退 pageUrl 与 defaultUserAgent
        val fallbackHeaders = assertNotNull(
            sniffer.inspectRequest(
                tabId = tabA,
                requestUrl = "https://cdn.example.com/video/ep1.mkv",
                pageUrl = "https://site.example.com/detail",
                pageTitle = "备用源",
                defaultUserAgent = "DefaultTVAgent/2.0",
            ),
        )
        assertEquals("https://site.example.com/detail", fallbackHeaders.referer)
        assertEquals("DefaultTVAgent/2.0", fallbackHeaders.userAgent)

        // 加入更高优先级 HLS，超过 maxPerTab=2 后淘汰最低优先级的 mkv
        sniffer.inspectRequest(
            tabId = tabA,
            requestUrl = "https://cdn.example.com/video/master.m3u8",
        )
        val capped = sniffer.candidatesFor(tabA)
        assertEquals(2, capped.size)
        assertEquals(
            listOf("https://cdn.example.com/video/master.m3u8", "https://cdn.example.com/video/ep1.mp4"),
            capped.map { it.url },
        )

        // 验证多标签页隔离与 clearTab
        sniffer.inspectRequest(tabId = tabB, requestUrl = "https://cdn.example.com/other.mp4")
        assertEquals(1, sniffer.countFor(tabB))
        assertEquals(2, sniffer.countFor(tabA))

        sniffer.clearTab(tabA)
        assertEquals(0, sniffer.countFor(tabA))
        assertTrue(sniffer.candidatesFor(tabA).isEmpty())
        assertEquals(1, sniffer.countFor(tabB))
    }

    @Test
    fun `ingestDomUrls skips blob data invalid urls and keeps mp4 m3u8 and extensionless streams`() {
        val sniffer = WebVideoSniffer()
        val tabId = "tab-dom"

        // 先存在一个经网络层识别为 HLS 的无后缀地址，DOM 再次返回同一地址时不得降级为 STREAM
        sniffer.inspectRequest(
            tabId = tabId,
            requestUrl = "https://cdn.example.com/api/play?id=42",
            mimeHint = "application/vnd.apple.mpegurl",
        )

        // 模拟 WebView evaluateJavascript 返回双重引号转义的 JSON 字符串
        val doublyQuotedPayload =
            "\"[\\\"blob:https://example.com/550e8400\\\",\\\"data:video/mp4;base64,AAAA\\\"," +
                "\\\"javascript:void(0)\\\",\\\"not a valid url\\\",\\\"https://cdn.example.com/part1.ts\\\"," +
                "\\\"https://cdn.example.com/movie.mp4?token=ok\\\"," +
                "\\\"https://cdn.example.com/hls/playlist.m3u8\\\"," +
                "\\\"https://cdn.example.com/stream/video?id=1\\\"," +
                "\\\"https://cdn.example.com/api/play?id=42\\\"]\""

        sniffer.ingestDomUrls(
            tabId = tabId,
            rawJsonArray = doublyQuotedPayload,
            pageUrl = "https://example.com/watch",
            pageTitle = "剧场版",
            defaultUserAgent = "TVBrowser/1.0",
        )

        val candidates = sniffer.candidatesFor(tabId)
        assertEquals(4, candidates.size)

        val byUrl = candidates.associateBy { it.url }
        assertEquals(SniffedVideoKind.HLS, byUrl["https://cdn.example.com/hls/playlist.m3u8"]?.kind)
        assertEquals(110, byUrl["https://cdn.example.com/hls/playlist.m3u8"]?.priority)
        assertEquals(SniffedVideoKind.HLS, byUrl["https://cdn.example.com/api/play?id=42"]?.kind)
        assertEquals(SniffedVideoKind.MP4, byUrl["https://cdn.example.com/movie.mp4?token=ok"]?.kind)

        val extensionless = assertNotNull(byUrl["https://cdn.example.com/stream/video?id=1"])
        assertEquals(SniffedVideoKind.STREAM, extensionless.kind)
        assertEquals(70, extensionless.priority)
        assertEquals("https://example.com/watch", extensionless.referer)
        assertEquals("TVBrowser/1.0", extensionless.userAgent)
        assertEquals("剧场版", extensionless.titleHint)
    }

    @Test
    fun `encodeCandidatesJson and decodeCandidatesJson round trip special characters cleanly`() {
        val sniffer = WebVideoSniffer()
        val original = listOf(
            SniffedVideoCandidate(
                url = """https://cdn.example.com/play?a=1&b=2&tag="hd"&path=\main""",
                kind = SniffedVideoKind.HLS,
                mimeType = "application/vnd.apple.mpegurl",
                referer = """https://site.example.com/watch?q="hello"&x=1\2""",
                userAgent = """Mozilla/5.0 (Linux; TV "4K"\Test)""",
                titleHint = "第1集 \"银扇草\"\n路径\\测试?a=1&b=2",
                detectedAtMs = 1_765_432_100_123L,
                priority = 110,
            ),
            SniffedVideoCandidate(
                url = "https://cdn.example.com/fallback.mp4?a=1&b=2",
                kind = SniffedVideoKind.MP4,
                mimeType = "video/mp4",
                referer = "",
                userAgent = "",
                titleHint = "",
                detectedAtMs = 1_765_432_000_000L,
                priority = 80,
            ),
        )

        val json = sniffer.encodeCandidatesJson(original)
        val decoded = sniffer.decodeCandidatesJson(json)
        assertEquals(original, decoded)

        assertTrue(sniffer.decodeCandidatesJson(null).isEmpty())
        assertTrue(sniffer.decodeCandidatesJson("").isEmpty())
        assertTrue(sniffer.decodeCandidatesJson("{not valid json").isEmpty())
        assertTrue(sniffer.decodeCandidatesJson("[]").isEmpty())
    }

    @Test
    fun `js probe and fullscreen video control scripts target expected selectors and actions`() {
        val sniffer = WebVideoSniffer()
        val probeJs = sniffer.probeVideoElementsJs()
        assertTrue(probeJs.contains("querySelectorAll('video, source')"))
        assertTrue(probeJs.contains("currentSrc"))
        assertTrue(probeJs.contains("JSON.stringify"))

        val seekJs = sniffer.fullscreenVideoControlJs("seek", -10)
        assertTrue(seekJs.contains("fullscreenElement"))
        assertTrue(seekJs.contains("currentTime"))
        assertTrue(seekJs.contains("-10"))

        val toggleJs = sniffer.fullscreenVideoControlJs("toggle")
        assertTrue(toggleJs.contains("v.paused"))
        assertTrue(toggleJs.contains("v.play()"))
        assertTrue(toggleJs.contains("v.pause()"))

        val playJs = sniffer.fullscreenVideoControlJs("play")
        assertTrue(playJs.contains("v.play()"))

        val pauseJs = sniffer.fullscreenVideoControlJs("pause")
        assertTrue(pauseJs.contains("v.pause()"))

        val exitJs = sniffer.exitFullscreenJs()
        assertTrue(exitJs.contains("exitFullscreen"))
        assertTrue(exitJs.contains("webkitExitFullscreen"))

        val clearHoverJs = sniffer.clearFullscreenHoverJs()
        assertTrue(clearHoverJs.contains("activeElement"))
        assertTrue(clearHoverJs.contains("mouseleave"))
        assertTrue(clearHoverJs.contains("mouseout"))
        assertFalse(clearHoverJs.contains("mousemove"))
    }
}
