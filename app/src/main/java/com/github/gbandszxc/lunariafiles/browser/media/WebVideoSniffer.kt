package com.github.gbandszxc.lunariafiles.browser.media

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * 网页视频嗅探结果分类。
 */
internal enum class SniffedVideoKind(val label: String) {
    HLS("HLS"),
    DASH("DASH"),
    MP4("MP4"),
    STREAM("视频流"),
}

/**
 * 单个网页嗅探到的可播放视频流候选条目。
 */
internal data class SniffedVideoCandidate(
    val url: String,
    val kind: SniffedVideoKind,
    val mimeType: String = "",
    val referer: String = "",
    val userAgent: String = "",
    val titleHint: String = "",
    val detectedAtMs: Long = System.currentTimeMillis(),
    val priority: Int = 0,
)

/**
 * 网页视频流嗅探器（纯 Kotlin 实现，无 Android 框架依赖，线程安全且按标签页隔离）。
 *
 * - 支持网络请求头/MIME/URL 分类与分片过滤（忽略 `.ts`/`.m4s`/`.vtt`/`.srt`/`.key` 等碎块）；
 * - 支持 DOM `<video>`/`<source>` 探测结果的纯 Kotlin JSON 解析与双层引号解包；
 * - 按 `(priority, detectedAtMs)` 降序去重并限制每个标签页最多保留 [maxPerTab] 条候选。
 */
internal class WebVideoSniffer(private val maxPerTab: Int = 24) {
    init {
        require(maxPerTab > 0) { "maxPerTab 必须大于 0" }
    }

    private val tabBuckets = ConcurrentHashMap<String, MutableList<SniffedVideoCandidate>>()

    /** 清空指定标签页已嗅探的全部视频候选。 */
    fun clearTab(tabId: String) {
        if (tabId.isBlank()) return
        tabBuckets.remove(tabId)?.let { list ->
            synchronized(list) { list.clear() }
        }
    }

    /**
     * 检验单条网页网络请求是否为可播放的视频清单或媒体流，匹配时写入 [tabId] 候选列表并返回。
     */
    fun inspectRequest(
        tabId: String,
        requestUrl: String,
        requestHeaders: Map<String, String> = emptyMap(),
        mimeHint: String = "",
        pageUrl: String = "",
        pageTitle: String = "",
        defaultUserAgent: String = "",
    ): SniffedVideoCandidate? {
        if (tabId.isBlank()) return null
        val normalizedUrl = normalizeHttpUrl(requestUrl) ?: return null
        val ext = extractPathExtension(normalizedUrl)
        if (ext in SKIP_EXTENSIONS) return null

        val normalizedMime = normalizeMimeType(mimeHint)
        val classification = classifyRequest(normalizedUrl, ext, normalizedMime) ?: return null

        val candidate = buildCandidate(
            normalizedUrl = normalizedUrl,
            kind = classification.first,
            priority = classification.second,
            mimeType = normalizedMime,
            requestHeaders = requestHeaders,
            pageUrl = pageUrl,
            pageTitle = pageTitle,
            defaultUserAgent = defaultUserAgent,
        )
        return recordCandidate(tabId, candidate)
    }

    /**
     * 解析 DOM `<video>`/`<source>` 探测返回的 JSON 数组（含 WebView `evaluateJavascript` 双重引号包装），
     * 过滤无效协议与分片文件后纳入候选列表。
     */
    fun ingestDomUrls(
        tabId: String,
        rawJsonArray: String,
        pageUrl: String = "",
        pageTitle: String = "",
        defaultUserAgent: String = "",
    ) {
        if (tabId.isBlank() || rawJsonArray.isBlank()) return
        val urls = parseDomUrlArray(rawJsonArray)
        if (urls.isEmpty()) return

        for (rawUrl in urls) {
            val normalizedUrl = normalizeHttpUrl(rawUrl) ?: continue
            val ext = extractPathExtension(normalizedUrl)
            if (ext in SKIP_EXTENSIONS) continue

            val matched = inspectRequest(
                tabId = tabId,
                requestUrl = normalizedUrl,
                pageUrl = pageUrl,
                pageTitle = pageTitle,
                defaultUserAgent = defaultUserAgent,
            )
            if (matched == null) {
                val streamCandidate = buildCandidate(
                    normalizedUrl = normalizedUrl,
                    kind = SniffedVideoKind.STREAM,
                    priority = PRIORITY_DOM_STREAM,
                    mimeType = "",
                    requestHeaders = emptyMap(),
                    pageUrl = pageUrl,
                    pageTitle = pageTitle,
                    defaultUserAgent = defaultUserAgent,
                )
                recordCandidate(tabId, streamCandidate)
            }
        }
    }

    /** 返回指定标签页当前按优先级和检测时间降序排列的候选快照。 */
    fun candidatesFor(tabId: String): List<SniffedVideoCandidate> {
        if (tabId.isBlank()) return emptyList()
        val list = tabBuckets[tabId] ?: return emptyList()
        return synchronized(list) { list.toList() }
    }

    /** 返回指定标签页当前已收集的视频候选数量。 */
    fun countFor(tabId: String): Int {
        if (tabId.isBlank()) return 0
        val list = tabBuckets[tabId] ?: return 0
        return synchronized(list) { list.size }
    }

    /** 使用纯 Kotlin JSON 序列化候选列表（安全转义特殊字符，不依赖 `org.json`）。 */
    fun encodeCandidatesJson(candidates: List<SniffedVideoCandidate>): String =
        Companion.encodeCandidatesJson(candidates)

    /** 使用纯 Kotlin JSON 反序列化候选列表（不依赖 `org.json`，格式非法时安全返回空列表）。 */
    fun decodeCandidatesJson(json: String?): List<SniffedVideoCandidate> =
        Companion.decodeCandidatesJson(json)

    /** 生成扫描页面 `<video>` 与 `<source>` 元素 `currentSrc || src` 的安全 IIFE 脚本。 */
    fun probeVideoElementsJs(): String = PROBE_VIDEO_ELEMENTS_JS

    /**
     * 生成操控当前全屏或正在播放的 `<video>` 元素的安全 JS 脚本。
     *
     * 支持 `action = "seek"`（按 [deltaSec] 调整进度）、`"toggle"`（切换播放/暂停）、`"play"` 与 `"pause"`。
     */
    fun fullscreenVideoControlJs(action: String, deltaSec: Int = 10): String =
        when (action) {
            "seek" -> buildFullscreenVideoJs(
                "v.currentTime = Math.max(0, Math.min(v.duration || Infinity, (v.currentTime || 0) + ($deltaSec))); true;",
            )
            "toggle" -> buildFullscreenVideoJs(
                "if (v.paused) { var p = v.play(); if (p && typeof p.catch === 'function') p.catch(function(){}); } else { v.pause(); } true;",
            )
            "play" -> buildFullscreenVideoJs(
                "var p = v.play(); if (p && typeof p.catch === 'function') p.catch(function(){}); true;",
            )
            "pause" -> buildFullscreenVideoJs(
                "v.pause(); true;",
            )
            else -> "(function(){ return false; })();"
        }

    fun exitFullscreenJs(): String = Companion.exitFullscreenJs()

    fun clearFullscreenHoverJs(): String = Companion.clearFullscreenHoverJs()

    private fun buildCandidate(
        normalizedUrl: String,
        kind: SniffedVideoKind,
        priority: Int,
        mimeType: String,
        requestHeaders: Map<String, String>,
        pageUrl: String,
        pageTitle: String,
        defaultUserAgent: String,
    ): SniffedVideoCandidate {
        val referer = findHeader(requestHeaders, "Referer")
            .ifBlank { normalizeHttpUrl(pageUrl).orEmpty() }
        val userAgent = findHeader(requestHeaders, "User-Agent")
            .ifBlank { defaultUserAgent.trim() }
        return SniffedVideoCandidate(
            url = normalizedUrl,
            kind = kind,
            mimeType = mimeType,
            referer = referer,
            userAgent = userAgent,
            titleHint = pageTitle.trim(),
            priority = priority,
        )
    }

    private fun recordCandidate(tabId: String, incoming: SniffedVideoCandidate): SniffedVideoCandidate {
        var result = incoming
        tabBuckets.compute(tabId) { _, existing ->
            val list = existing ?: mutableListOf()
            synchronized(list) {
                val index = list.indexOfFirst { it.url == incoming.url }
                if (index >= 0) {
                    val merged = mergeCandidates(list[index], incoming)
                    list[index] = merged
                    result = merged
                } else {
                    list.add(incoming)
                }
                list.sortWith(CANDIDATE_COMPARATOR)
                if (list.size > maxPerTab) {
                    list.subList(maxPerTab, list.size).clear()
                }
            }
            list
        }
        return result
    }

    private fun mergeCandidates(
        existing: SniffedVideoCandidate,
        incoming: SniffedVideoCandidate,
    ): SniffedVideoCandidate {
        val upgradeClassification = incoming.priority > existing.priority ||
            (existing.kind == SniffedVideoKind.STREAM && incoming.kind != SniffedVideoKind.STREAM)
        val kind = if (upgradeClassification) incoming.kind else existing.kind
        val priority = maxOf(existing.priority, incoming.priority)
        val mimeType = if (upgradeClassification && incoming.mimeType.isNotBlank()) {
            incoming.mimeType
        } else {
            existing.mimeType.ifBlank { incoming.mimeType }
        }
        val referer = existing.referer.ifBlank { incoming.referer }
        val userAgent = existing.userAgent.ifBlank { incoming.userAgent }
        val titleHint = existing.titleHint.ifBlank { incoming.titleHint }
        val detectedAtMs = maxOf(existing.detectedAtMs, incoming.detectedAtMs)
        return existing.copy(
            kind = kind,
            mimeType = mimeType,
            referer = referer,
            userAgent = userAgent,
            titleHint = titleHint,
            detectedAtMs = detectedAtMs,
            priority = priority,
        )
    }

    companion object {
        private const val PRIORITY_HLS_MASTER = 110
        private const val PRIORITY_HLS = 100
        private const val PRIORITY_DASH = 95
        private const val PRIORITY_MP4 = 80
        private const val PRIORITY_REQUEST_STREAM = 75
        private const val PRIORITY_DOM_STREAM = 70

        private val HLS_MIME_TYPES = setOf(
            "application/vnd.apple.mpegurl",
            "application/x-mpegurl",
            "audio/mpegurl",
            "audio/x-mpegurl",
        )

        private val MP4_MIME_TYPES = setOf(
            "video/mp4",
            "video/x-m4v",
        )

        private val STREAM_EXTENSIONS = setOf(
            "mkv", "webm", "flv", "mov", "m2ts", "3gp", "avi", "ogv",
        )

        private val SKIP_EXTENSIONS = setOf(
            "ts", "m4s", "m4f", "cmfv", "cmfa", "vtt", "srt", "ass", "ssa", "key",
            "png", "jpg", "jpeg", "gif", "webp", "svg", "ico", "bmp",
            "css", "js", "mjs", "map", "json", "woff", "woff2", "ttf", "otf", "eot",
            "mp3", "aac", "m4a", "ogg", "flac", "wav",
        )

        private val CANDIDATE_COMPARATOR =
            compareByDescending<SniffedVideoCandidate> { it.priority }
                .thenByDescending { it.detectedAtMs }

        private const val PROBE_VIDEO_ELEMENTS_JS =
            "(function(){try{" +
                "var seen=Object.create(null);var urls=[];" +
                "var nodes=document.querySelectorAll('video, source');" +
                "for(var i=0;i<nodes.length;i++){" +
                "var el=nodes[i];" +
                "var raw=el.currentSrc||el.src||(el.getAttribute&&el.getAttribute('src'))||'';" +
                "raw=String(raw).trim();if(!raw)continue;" +
                "var resolved='';try{resolved=new URL(raw,location.href).href;}catch(_){continue;}" +
                "if(!/^https?:\\/\\//i.test(resolved))continue;" +
                "if(!seen[resolved]){seen[resolved]=true;urls.push(resolved);}" +
                "}" +
                "return JSON.stringify(urls);" +
                "}catch(_){return '[]';}})();"

        private fun buildFullscreenVideoJs(body: String): String =
            "(function(){try{" +
                "var fs=document.fullscreenElement||document.webkitFullscreenElement;" +
                "var v=null;" +
                "if(fs){" +
                "v=(fs.tagName&&fs.tagName.toLowerCase()==='video')?fs:(fs.querySelector?fs.querySelector('video'):null);" +
                "if(!v&&fs.shadowRoot&&fs.shadowRoot.querySelector){v=fs.shadowRoot.querySelector('video');}" +
                "}" +
                "if(!v){" +
                "var list=document.querySelectorAll('video');" +
                "for(var i=0;i<list.length;i++){if(!list[i].paused&&!list[i].ended){v=list[i];break;}}" +
                "if(!v&&list.length>0)v=list[0];" +
                "}" +
                "if(!v)return false;" +
                body +
                "}catch(_){return false;}})();"

        fun exitFullscreenJs(): String =
            "(function(){try{" +
                "if(document.fullscreenElement&&document.exitFullscreen){document.exitFullscreen();return true;}" +
                "if(document.webkitFullscreenElement&&document.webkitExitFullscreen){document.webkitExitFullscreen();return true;}" +
                "}catch(_){}return false;})();"

        fun clearFullscreenHoverJs(): String =
            "(function(){try{" +
                "var ae=document.activeElement;" +
                "if(ae&&ae!==document.body&&ae!==document.documentElement){" +
                "var tag=(ae.tagName||'').toLowerCase();" +
                "if(tag!=='input'&&tag!=='textarea'&&!ae.isContentEditable&&typeof ae.blur==='function'){ae.blur();}" +
                "}" +
                "var fs=document.fullscreenElement||document.webkitFullscreenElement;" +
                "if(fs){" +
                "var targets=fs.querySelectorAll(':hover');" +
                "for(var i=targets.length-1;i>=0;i--){" +
                "try{targets[i].dispatchEvent(new MouseEvent('mouseout',{bubbles:true}));}catch(_){}" +
                "try{targets[i].dispatchEvent(new MouseEvent('mouseleave',{bubbles:false}));}catch(_){}" +
                "}" +
                "try{fs.dispatchEvent(new MouseEvent('mouseleave',{bubbles:false}));}catch(_){}" +
                "}" +
                "return true;" +
                "}catch(_){return false;}})();"

        /** 按 [url] 或常见 MIME 推断视频流类别。 */
        internal fun classifyUrlKind(url: String, mimeHint: String = ""): SniffedVideoKind {
            val normalizedUrl = normalizeHttpUrl(url) ?: return SniffedVideoKind.STREAM
            val ext = extractPathExtension(normalizedUrl)
            val mime = normalizeMimeType(mimeHint)
            return classifyRequest(normalizedUrl, ext, mime)?.first ?: SniffedVideoKind.STREAM
        }

        /** 使用纯 Kotlin JSON 序列化候选列表。 */
        fun encodeCandidatesJson(candidates: List<SniffedVideoCandidate>): String {
            if (candidates.isEmpty()) return "[]"
            val sb = StringBuilder(candidates.size * 128)
            sb.append('[')
            candidates.forEachIndexed { index, item ->
                if (index > 0) sb.append(',')
                sb.append('{')
                appendJsonField(sb, "url", item.url, first = true)
                appendJsonField(sb, "kind", item.kind.name)
                appendJsonField(sb, "mimeType", item.mimeType)
                appendJsonField(sb, "referer", item.referer)
                appendJsonField(sb, "userAgent", item.userAgent)
                appendJsonField(sb, "titleHint", item.titleHint)
                sb.append(",\"detectedAtMs\":").append(item.detectedAtMs)
                sb.append(",\"priority\":").append(item.priority)
                sb.append('}')
            }
            sb.append(']')
            return sb.toString()
        }

        /** 使用纯 Kotlin JSON 反序列化候选列表。 */
        fun decodeCandidatesJson(json: String?): List<SniffedVideoCandidate> {
            if (json.isNullOrBlank()) return emptyList()
            val parsed = parseJsonSafe(json) as? List<*> ?: return emptyList()
            if (parsed.isEmpty()) return emptyList()

            val result = ArrayList<SniffedVideoCandidate>(parsed.size)
            for (entry in parsed) {
                val obj = entry as? Map<*, *> ?: continue
                val url = (obj["url"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                val kindName = (obj["kind"] as? String)?.trim().orEmpty()
                val kind = SniffedVideoKind.entries.firstOrNull { it.name == kindName } ?: SniffedVideoKind.STREAM
                val mimeType = (obj["mimeType"] as? String).orEmpty()
                val referer = (obj["referer"] as? String).orEmpty()
                val userAgent = (obj["userAgent"] as? String).orEmpty()
                val titleHint = (obj["titleHint"] as? String).orEmpty()
                val detectedAtMs = (obj["detectedAtMs"] as? Number)?.toLong() ?: 0L
                val priority = (obj["priority"] as? Number)?.toInt() ?: 0
                result.add(
                    SniffedVideoCandidate(
                        url = url,
                        kind = kind,
                        mimeType = mimeType,
                        referer = referer,
                        userAgent = userAgent,
                        titleHint = titleHint,
                        detectedAtMs = detectedAtMs,
                        priority = priority,
                    ),
                )
            }
            return result
        }

        private fun classifyRequest(
            normalizedUrl: String,
            ext: String,
            normalizedMime: String,
        ): Pair<SniffedVideoKind, Int>? {
            if (ext == "m3u8" || normalizedMime in HLS_MIME_TYPES) {
                val lowerUrl = normalizedUrl.lowercase(Locale.ROOT)
                val isMaster = "master" in lowerUrl || "playlist" in lowerUrl || "index" in lowerUrl
                val priority = if (isMaster) PRIORITY_HLS_MASTER else PRIORITY_HLS
                return SniffedVideoKind.HLS to priority
            }
            if (ext == "mpd" || normalizedMime == "application/dash+xml") {
                return SniffedVideoKind.DASH to PRIORITY_DASH
            }
            if (ext == "mp4" || ext == "m4v" || normalizedMime in MP4_MIME_TYPES) {
                return SniffedVideoKind.MP4 to PRIORITY_MP4
            }
            if (ext in STREAM_EXTENSIONS || normalizedMime.startsWith("video/")) {
                return SniffedVideoKind.STREAM to PRIORITY_REQUEST_STREAM
            }
            return null
        }

        private fun normalizeHttpUrl(rawUrl: String): String? {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) return null
            val normalized = when {
                trimmed.startsWith("http://", ignoreCase = true) -> "http://" + trimmed.substring(7)
                trimmed.startsWith("https://", ignoreCase = true) -> "https://" + trimmed.substring(8)
                else -> return null
            }
            if (normalized.any { it.isWhitespace() || it.code < 0x20 }) return null
            val afterScheme = normalized.substringAfter("://")
            val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
            if (authority.isBlank()) return null
            return normalized
        }

        private fun extractPathExtension(normalizedUrl: String): String {
            val withoutFragment = normalizedUrl.substringBefore('#')
            val withoutQuery = withoutFragment.substringBefore('?')
            val afterScheme = withoutQuery.substringAfter("://", "")
            val slashIdx = afterScheme.indexOf('/')
            if (slashIdx < 0) return ""
            val lastSegment = afterScheme.substring(slashIdx + 1).substringAfterLast('/')
            if (lastSegment.isBlank() || '.' !in lastSegment) return ""
            return lastSegment.substringAfterLast('.', "").lowercase(Locale.ROOT)
        }

        private fun normalizeMimeType(mimeHint: String): String =
            mimeHint.substringBefore(';').trim().lowercase(Locale.ROOT)

        private fun findHeader(headers: Map<String, String>, name: String): String {
            if (headers.isEmpty()) return ""
            for ((key, value) in headers) {
                if (key.equals(name, ignoreCase = true)) {
                    return value.trim()
                }
            }
            return ""
        }

        private fun parseDomUrlArray(rawJsonArray: String): List<String> {
            var current: Any? = parseJsonSafe(rawJsonArray)
            // evaluateJavascript 对返回字符串的 JS 表达式会再包裹一层 JSON 引号，解包最多两次。
            for (attempt in 0 until 2) {
                if (current is String) {
                    current = parseJsonSafe(current)
                } else {
                    break
                }
            }
            val list = current as? List<*> ?: return emptyList()
            if (list.isEmpty()) return emptyList()
            val urls = ArrayList<String>(list.size)
            for (item in list) {
                val text = (item as? String)?.trim()
                if (!text.isNullOrEmpty()) urls.add(text)
            }
            return urls
        }

        private fun appendJsonField(
            sb: StringBuilder,
            key: String,
            value: String,
            first: Boolean = false,
        ) {
            if (!first) sb.append(',')
            appendJsonString(sb, key)
            sb.append(':')
            appendJsonString(sb, value)
        }

        private fun appendJsonString(sb: StringBuilder, text: String) {
            sb.append('"')
            for (ch in text) {
                when (ch) {
                    '"' -> sb.append("\\\"")
                    '\\' -> sb.append("\\\\")
                    '\b' -> sb.append("\\b")
                    '\u000C' -> sb.append("\\f")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    '\t' -> sb.append("\\t")
                    else -> {
                        if (ch.code < 0x20) {
                            sb.append("\\u")
                            val hex = ch.code.toString(16).padStart(4, '0')
                            sb.append(hex)
                        } else {
                            sb.append(ch)
                        }
                    }
                }
            }
            sb.append('"')
        }

        private fun parseJsonSafe(text: String): Any? =
            runCatching { PureJsonReader(text).parseRoot() }.getOrNull()
    }
}

/**
 * 极简 RFC 8259 纯 Kotlin JSON 解析器，确保在无 `org.json` 的 JVM 单元测试环境可靠运行。
 */
private class PureJsonReader(private val input: String) {
    private var index = 0

    fun parseRoot(): Any? {
        skipWhitespace()
        if (index >= input.length) return null
        val value = parseValue()
        skipWhitespace()
        if (index != input.length) error("JSON 存在尾随非法字符")
        return value
    }

    private fun parseValue(): Any? {
        skipWhitespace()
        if (index >= input.length) error("意外的输入结束")
        return when (val ch = input[index]) {
            '"' -> parseString()
            '[' -> parseArray()
            '{' -> parseObject()
            't', 'f' -> parseBoolean()
            'n' -> parseNull()
            '-', in '0'..'9' -> parseNumber()
            else -> error("非法 JSON 字符: $ch")
        }
    }

    private fun parseObject(): Map<String, Any?> {
        expect('{')
        skipWhitespace()
        val map = LinkedHashMap<String, Any?>()
        if (peek() == '}') {
            index++
            return map
        }
        while (true) {
            skipWhitespace()
            val key = parseString()
            skipWhitespace()
            expect(':')
            val value = parseValue()
            map[key] = value
            skipWhitespace()
            when (peek()) {
                ',' -> index++
                '}' -> {
                    index++
                    return map
                }
                else -> error("JSON 对象缺少 ',' 或 '}'")
            }
        }
    }

    private fun parseArray(): List<Any?> {
        expect('[')
        skipWhitespace()
        val list = ArrayList<Any?>()
        if (peek() == ']') {
            index++
            return list
        }
        while (true) {
            list.add(parseValue())
            skipWhitespace()
            when (peek()) {
                ',' -> index++
                ']' -> {
                    index++
                    return list
                }
                else -> error("JSON 数组缺少 ',' 或 ']'")
            }
        }
    }

    private fun parseString(): String {
        expect('"')
        val sb = StringBuilder()
        while (index < input.length) {
            val ch = input[index++]
            when (ch) {
                '"' -> return sb.toString()
                '\\' -> {
                    if (index >= input.length) error("字符串转义未闭合")
                    when (val esc = input[index++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (index + 4 > input.length) error("Unicode 转义长度不足")
                            val hex = input.substring(index, index + 4)
                            index += 4
                            val code = hex.toIntOrNull(16) ?: error("非法 Unicode 转义: $hex")
                            sb.append(code.toChar())
                        }
                        else -> error("不支持的转义字符: \\$esc")
                    }
                }
                else -> {
                    if (ch.code < 0x20) error("JSON 字符串包含未转义控制字符")
                    sb.append(ch)
                }
            }
        }
        error("JSON 字符串未闭合")
    }

    private fun parseNumber(): Number {
        val start = index
        if (input[index] == '-') index++
        if (index >= input.length || input[index] !in '0'..'9') error("非法数字格式")
        if (input[index] == '0') {
            index++
        } else {
            while (index < input.length && input[index] in '0'..'9') index++
        }
        var isFloating = false
        if (index < input.length && input[index] == '.') {
            isFloating = true
            index++
            if (index >= input.length || input[index] !in '0'..'9') error("小数点后缺少数字")
            while (index < input.length && input[index] in '0'..'9') index++
        }
        if (index < input.length && (input[index] == 'e' || input[index] == 'E')) {
            isFloating = true
            index++
            if (index < input.length && (input[index] == '+' || input[index] == '-')) index++
            if (index >= input.length || input[index] !in '0'..'9') error("指数部分缺少数字")
            while (index < input.length && input[index] in '0'..'9') index++
        }
        val raw = input.substring(start, index)
        return if (isFloating) {
            raw.toDoubleOrNull() ?: error("非法浮点数: $raw")
        } else {
            raw.toLongOrNull() ?: raw.toDoubleOrNull() ?: error("非法整数: $raw")
        }
    }

    private fun parseBoolean(): Boolean =
        if (input.startsWith("true", index)) {
            index += 4
            true
        } else if (input.startsWith("false", index)) {
            index += 5
            false
        } else {
            error("非法布尔字面量")
        }

    private fun parseNull(): Any? {
        if (input.startsWith("null", index)) {
            index += 4
            return null
        }
        error("非法 null 字面量")
    }

    private fun skipWhitespace() {
        while (index < input.length) {
            when (input[index]) {
                ' ', '\t', '\r', '\n' -> index++
                else -> return
            }
        }
    }

    private fun peek(): Char =
        if (index < input.length) input[index] else error("意外的输入结束")

    private fun expect(expected: Char) {
        if (index >= input.length || input[index] != expected) {
            error("期望字符 '$expected'")
        }
        index++
    }
}
