package com.github.gbandszxc.lunariafiles.browser.download

import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * 浏览器文件下载任务状态。
 */
internal enum class BrowserDownloadStatus(val label: String) {
    Queued("等待中"),
    Downloading("下载中"),
    Completed("已完成"),
    Failed("失败"),
    Cancelled("已取消"),
}

/**
 * 浏览器下载任务模型，供主进程下载服务与 `:browser` 进程弹窗共用。
 */
internal data class BrowserDownloadTask(
    val id: String,
    val url: String,
    val fileName: String,
    val mimeType: String,
    val targetSourceKey: String,
    val targetDirectoryPath: String,
    val savedFilePath: String? = null,
    val targetLabel: String = "",
    val totalBytes: Long = -1L,
    val downloadedBytes: Long = 0L,
    val status: BrowserDownloadStatus = BrowserDownloadStatus.Queued,
    val errorMessage: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis(),
) {
    val progressFraction: Float?
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else null

    val isInstallablePackage: Boolean
        get() = status == BrowserDownloadStatus.Completed &&
            !savedFilePath.isNullOrBlank() &&
            fileName.substringAfterLast('.', "").lowercase(Locale.ROOT) in INSTALLABLE_PACKAGE_EXTENSIONS

    private companion object {
        val INSTALLABLE_PACKAGE_EXTENSIONS = setOf("apk", "apks", "apkm", "xapk")
    }
}

/**
 * 纯 Kotlin 下载任务快照编解码器（不依赖 `org.json` / `android.*`，可直接用于纯 JVM 单元测试）。
 */
internal object BrowserDownloadStore {
    private const val HEX_LOWER = "0123456789abcdef"

    /** 将下载任务列表序列化为 JSON 数组字符串。 */
    fun encodeTasks(tasks: List<BrowserDownloadTask>): String {
        if (tasks.isEmpty()) return "[]"
        return buildString(tasks.size * 220) {
            append('[')
            tasks.forEachIndexed { index, task ->
                if (index > 0) append(',')
                append('{')
                append("\"id\":"); appendJsonString(task.id)
                append(",\"url\":"); appendJsonString(task.url)
                append(",\"fileName\":"); appendJsonString(task.fileName)
                append(",\"mimeType\":"); appendJsonString(task.mimeType)
                append(",\"targetSourceKey\":"); appendJsonString(task.targetSourceKey)
                append(",\"targetDirectoryPath\":"); appendJsonString(task.targetDirectoryPath)
                append(",\"savedFilePath\":"); appendNullableJsonString(task.savedFilePath)
                append(",\"targetLabel\":"); appendJsonString(task.targetLabel)
                append(",\"totalBytes\":"); append(task.totalBytes)
                append(",\"downloadedBytes\":"); append(task.downloadedBytes)
                append(",\"status\":"); appendJsonString(task.status.name)
                append(",\"errorMessage\":"); appendNullableJsonString(task.errorMessage)
                append(",\"createdAtMillis\":"); append(task.createdAtMillis)
                append('}')
            }
            append(']')
        }
    }

    /** 解析下载任务列表 JSON；对空白或格式异常输入保持宽容，返回可解析项或空列表。 */
    fun decodeTasks(json: String?): List<BrowserDownloadTask> {
        val raw = json?.trim().orEmpty()
        if (raw.isEmpty()) return emptyList()
        val parsed = JsonParser(raw).parseRootArray() ?: return emptyList()
        return buildList(parsed.size) {
            for (item in parsed) {
                val obj = item as? Map<*, *> ?: continue
                val id = (obj["id"] as? String)?.takeIf { it.isNotEmpty() } ?: continue
                val url = (obj["url"] as? String)?.takeIf { it.isNotEmpty() } ?: continue
                val fileName = (obj["fileName"] as? String)?.takeIf { it.isNotEmpty() } ?: "download"
                val statusName = obj["status"] as? String
                val status = BrowserDownloadStatus.entries.firstOrNull { it.name == statusName }
                    ?: BrowserDownloadStatus.Queued
                add(
                    BrowserDownloadTask(
                        id = id,
                        url = url,
                        fileName = fileName,
                        mimeType = obj["mimeType"] as? String ?: "",
                        targetSourceKey = obj["targetSourceKey"] as? String ?: "local",
                        targetDirectoryPath = obj["targetDirectoryPath"] as? String ?: "",
                        savedFilePath = obj["savedFilePath"] as? String,
                        targetLabel = obj["targetLabel"] as? String ?: "",
                        totalBytes = asLong(obj["totalBytes"], -1L),
                        downloadedBytes = asLong(obj["downloadedBytes"], 0L),
                        status = status,
                        errorMessage = obj["errorMessage"] as? String,
                        createdAtMillis = asLong(obj["createdAtMillis"], 0L),
                    ),
                )
            }
        }
    }

    private fun asLong(value: Any?, default: Long): Long = when (value) {
        is Long -> value
        is Int -> value.toLong()
        is Number -> value.toLong()
        is String -> value.toLongOrNull() ?: default
        else -> default
    }

    private fun StringBuilder.appendNullableJsonString(value: String?) {
        if (value == null) append("null") else appendJsonString(value)
    }

    private fun StringBuilder.appendJsonString(value: String) {
        append('"')
        for (ch in value) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) {
                    append("\\u")
                    append(HEX_LOWER[(ch.code ushr 12) and 0x0F])
                    append(HEX_LOWER[(ch.code ushr 8) and 0x0F])
                    append(HEX_LOWER[(ch.code ushr 4) and 0x0F])
                    append(HEX_LOWER[ch.code and 0x0F])
                } else {
                    append(ch)
                }
            }
        }
        append('"')
    }

    private class JsonParser(private val src: String) {
        private var pos = 0

        fun parseRootArray(): List<Any?>? {
            skipWhitespace()
            if (pos >= src.length || src[pos] != '[') return null
            val array = try {
                parseArray()
            } catch (_: IllegalArgumentException) {
                return null
            } ?: return null
            skipWhitespace()
            return if (pos == src.length) array else null
        }

        private fun parseValue(): Any? {
            skipWhitespace()
            if (pos >= src.length) throw IllegalArgumentException("Unexpected end of JSON")
            return when (src[pos]) {
                '{' -> parseObject() ?: throw IllegalArgumentException("Invalid object")
                '[' -> parseArray() ?: throw IllegalArgumentException("Invalid array")
                '"' -> parseString() ?: throw IllegalArgumentException("Invalid string")
                't' -> expectLiteral("true", true)
                'f' -> expectLiteral("false", false)
                'n' -> expectLiteral("null", null)
                '-', in '0'..'9' -> parseNumber() ?: throw IllegalArgumentException("Invalid number")
                else -> throw IllegalArgumentException("Unexpected token")
            }
        }

        private fun parseObject(): Map<String, Any?>? {
            if (src[pos] != '{') return null
            pos++
            skipWhitespace()
            val map = LinkedHashMap<String, Any?>()
            if (pos < src.length && src[pos] == '}') {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                if (pos >= src.length || src[pos] != '"') return null
                val key = parseString() ?: return null
                skipWhitespace()
                if (pos >= src.length || src[pos] != ':') return null
                pos++
                map[key] = parseValue()
                skipWhitespace()
                if (pos >= src.length) return null
                when (src[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> return null
                }
            }
        }

        private fun parseArray(): List<Any?>? {
            if (src[pos] != '[') return null
            pos++
            skipWhitespace()
            val list = ArrayList<Any?>()
            if (pos < src.length && src[pos] == ']') {
                pos++
                return list
            }
            while (true) {
                list += parseValue()
                skipWhitespace()
                if (pos >= src.length) return null
                when (src[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> return null
                }
            }
        }

        private fun parseString(): String? {
            if (pos >= src.length || src[pos] != '"') return null
            pos++
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when {
                    ch == '"' -> return sb.toString()
                    ch == '\\' -> {
                        if (pos >= src.length) return null
                        when (val esc = src[pos++]) {
                            '"', '\\', '/' -> sb.append(esc)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) return null
                                var code = 0
                                for (k in 0 until 4) {
                                    val digit = hexValue(src[pos + k])
                                    if (digit < 0) return null
                                    code = (code shl 4) or digit
                                }
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> return null
                        }
                    }
                    ch.code < 0x20 -> return null
                    else -> sb.append(ch)
                }
            }
            return null
        }

        private fun expectLiteral(literal: String, value: Any?): Any? {
            if (!src.startsWith(literal, pos)) throw IllegalArgumentException("Bad literal")
            pos += literal.length
            return value
        }

        private fun parseNumber(): Number? {
            val start = pos
            if (src[pos] == '-') pos++
            if (pos >= src.length) return null
            if (src[pos] == '0') {
                pos++
            } else if (src[pos] in '1'..'9') {
                while (pos < src.length && src[pos] in '0'..'9') pos++
            } else {
                return null
            }
            var isFloating = false
            if (pos < src.length && src[pos] == '.') {
                isFloating = true
                pos++
                if (pos >= src.length || src[pos] !in '0'..'9') return null
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                isFloating = true
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                if (pos >= src.length || src[pos] !in '0'..'9') return null
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            val token = src.substring(start, pos)
            return if (!isFloating) {
                token.toLongOrNull() ?: token.toDoubleOrNull()?.takeIf { it.isFinite() }
            } else {
                token.toDoubleOrNull()?.takeIf { it.isFinite() }
            }
        }

        private fun skipWhitespace() {
            while (pos < src.length) {
                val ch = src[pos]
                if (ch != ' ' && ch != '\t' && ch != '\n' && ch != '\r') break
                pos++
            }
        }
    }
}

/**
 * 纯 Kotlin 下载文件命名与去重工具（不依赖 `android.*`）。
 */
internal object BrowserDownloadNaming {
    private const val DEFAULT_FILE_NAME = "download"
    private const val MAX_FILE_NAME_CHARS = 120
    private const val ILLEGAL_FILE_CHARS = "<>:\"/\\|?*"

    private val MIME_TO_EXTENSION = mapOf(
        "application/vnd.android.package-archive" to "apk",
        "application/x-android-package-archive" to "apk",
        "application/pdf" to "pdf",
        "application/zip" to "zip",
        "application/x-zip-compressed" to "zip",
        "application/x-rar-compressed" to "rar",
        "application/vnd.rar" to "rar",
        "application/x-7z-compressed" to "7z",
        "application/gzip" to "gz",
        "application/x-gzip" to "gz",
        "application/x-tar" to "tar",
        "application/json" to "json",
        "application/xml" to "xml",
        "text/xml" to "xml",
        "application/epub+zip" to "epub",
        "text/html" to "html",
        "application/xhtml+xml" to "html",
        "text/plain" to "txt",
        "text/csv" to "csv",
        "text/markdown" to "md",
        "video/mp4" to "mp4",
        "video/x-matroska" to "mkv",
        "video/webm" to "webm",
        "video/quicktime" to "mov",
        "video/x-msvideo" to "avi",
        "video/mp2t" to "ts",
        "audio/mpeg" to "mp3",
        "audio/mp4" to "m4a",
        "audio/aac" to "aac",
        "audio/flac" to "flac",
        "audio/x-flac" to "flac",
        "audio/ogg" to "ogg",
        "audio/wav" to "wav",
        "audio/x-wav" to "wav",
        "image/jpeg" to "jpg",
        "image/png" to "png",
        "image/gif" to "gif",
        "image/webp" to "webp",
        "image/avif" to "avif",
        "image/svg+xml" to "svg",
        "image/bmp" to "bmp",
    )

    /**
     * 按 `Content-Disposition`（优先 RFC 5987 `filename*`）、URL 路径末段与 `mimeType` 推断安全文件名。
     */
    fun suggestFileName(
        url: String,
        contentDisposition: String?,
        mimeType: String?,
    ): String {
        val fromHeader = extractContentDispositionFileName(contentDisposition)
            ?.let(::sanitizeCandidateOrNull)
        val fromUrl = if (fromHeader == null) {
            extractUrlPathFileName(url)?.let(::sanitizeCandidateOrNull)
        } else {
            null
        }
        val base = fromHeader ?: fromUrl ?: DEFAULT_FILE_NAME
        return appendInferredExtensionIfMissing(base, mimeType)
    }

    /** 清洗用户或外部提供的文件名，移除路径前缀、越界片段与非法字符。 */
    fun sanitizeFileName(rawName: String?): String =
        sanitizeCandidateOrNull(rawName) ?: DEFAULT_FILE_NAME

    /** 按大小写不敏感查重，在冲突时依次生成 `name (1).ext`、`name (2).ext`。 */
    fun deduplicateFileName(desiredName: String, existingNames: Set<String>): String {
        val cleanDesired = sanitizeFileName(desiredName)
        if (existingNames.isEmpty()) return cleanDesired
        val existingLower = existingNames.mapTo(HashSet(existingNames.size)) { it.lowercase(Locale.ROOT) }
        if (cleanDesired.lowercase(Locale.ROOT) !in existingLower) return cleanDesired

        val dotIndex = cleanDesired.lastIndexOf('.')
        val (stem, extSuffix) = if (dotIndex > 0 && dotIndex < cleanDesired.lastIndex) {
            cleanDesired.substring(0, dotIndex) to cleanDesired.substring(dotIndex)
        } else {
            cleanDesired to ""
        }
        var index = 1
        while (true) {
            val candidate = "$stem ($index)$extSuffix"
            if (candidate.lowercase(Locale.ROOT) !in existingLower) return candidate
            index++
        }
    }

    private fun appendInferredExtensionIfMissing(name: String, mimeType: String?): String {
        val clean = capLengthPreservingExtension(name)
        if ('.' in clean) return clean
        val normalizedMime = mimeType
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase(Locale.ROOT)
            .orEmpty()
        val ext = MIME_TO_EXTENSION[normalizedMime] ?: return clean
        return capLengthPreservingExtension("$clean.$ext")
    }

    private fun extractContentDispositionFileName(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val params = splitSemicolonParamsOutsideQuotes(header)
        var extendedCandidate: String? = null
        var regularCandidate: String? = null

        for (param in params) {
            val eqIndex = param.indexOf('=')
            if (eqIndex <= 0) continue
            val key = param.substring(0, eqIndex).trim().lowercase(Locale.ROOT)
            val rawValue = param.substring(eqIndex + 1).trim()
            when (key) {
                "filename*" -> if (extendedCandidate == null) {
                    val decoded = decodeRfc5987Value(stripSurroundingQuotes(rawValue))
                    if (!decoded.isNullOrBlank()) extendedCandidate = decoded
                }
                "filename" -> if (regularCandidate == null) {
                    val unquoted = unquoteHeaderValue(rawValue)
                    if (unquoted.isNotBlank()) regularCandidate = unquoted
                }
            }
        }
        return extendedCandidate ?: regularCandidate
    }

    private fun splitSemicolonParamsOutsideQuotes(header: String): List<String> {
        val result = ArrayList<String>()
        val current = StringBuilder()
        var inQuotes = false
        var escaped = false
        for (ch in header) {
            when {
                escaped -> {
                    current.append(ch)
                    escaped = false
                }
                ch == '\\' && inQuotes -> {
                    current.append(ch)
                    escaped = true
                }
                ch == '"' -> {
                    inQuotes = !inQuotes
                    current.append(ch)
                }
                ch == ';' && !inQuotes -> {
                    result += current.toString()
                    current.clear()
                }
                else -> current.append(ch)
            }
        }
        if (current.isNotEmpty()) result += current.toString()
        return result
    }

    private fun stripSurroundingQuotes(raw: String): String =
        if (raw.length >= 2 && raw.first() == '"' && raw.last() == '"') {
            raw.substring(1, raw.length - 1)
        } else {
            raw
        }

    private fun unquoteHeaderValue(raw: String): String {
        if (raw.length < 2 || raw.first() != '"' || raw.last() != '"') return raw
        val inner = raw.substring(1, raw.length - 1)
        val sb = StringBuilder(inner.length)
        var i = 0
        while (i < inner.length) {
            val ch = inner[i]
            if (ch == '\\' && i + 1 < inner.length) {
                sb.append(inner[i + 1])
                i += 2
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.toString()
    }

    private fun decodeRfc5987Value(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val firstQuote = trimmed.indexOf('\'')
        val secondQuote = if (firstQuote >= 0) trimmed.indexOf('\'', firstQuote + 1) else -1
        return if (firstQuote >= 0 && secondQuote > firstQuote) {
            val charsetName = trimmed.substring(0, firstQuote).trim().ifEmpty { "UTF-8" }
            val encoded = trimmed.substring(secondQuote + 1).trim()
            val charset = runCatching { Charset.forName(charsetName) }.getOrDefault(StandardCharsets.UTF_8)
            percentDecode(encoded, charset)
        } else {
            percentDecode(trimmed, StandardCharsets.UTF_8)
        }
    }

    private fun extractUrlPathFileName(url: String): String? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return null
        val withoutQueryOrFragment = trimmed
            .substringBefore('#')
            .substringBefore('?')
        val schemeEnd = withoutQueryOrFragment.indexOf("://")
        val pathPart = if (schemeEnd >= 0) {
            val afterAuthority = withoutQueryOrFragment.indexOf('/', schemeEnd + 3)
            if (afterAuthority < 0) return null
            withoutQueryOrFragment.substring(afterAuthority)
        } else {
            withoutQueryOrFragment
        }
        val segments = pathPart.split('/')
        for (i in segments.lastIndex downTo 0) {
            val seg = segments[i]
            if (seg.isEmpty() || seg == "." || seg == "..") continue
            val decoded = percentDecode(seg, StandardCharsets.UTF_8)
            if (decoded.isNotBlank()) return decoded
        }
        return null
    }

    private fun percentDecode(raw: String, charset: Charset): String {
        if ('%' !in raw) return raw
        val bytes = ByteArray(raw.length)
        var byteCount = 0
        val out = StringBuilder(raw.length)
        var i = 0
        fun flushBytes() {
            if (byteCount > 0) {
                out.append(String(bytes, 0, byteCount, charset))
                byteCount = 0
            }
        }
        while (i < raw.length) {
            val ch = raw[i]
            if (ch == '%' && i + 2 < raw.length) {
                val hi = hexValue(raw[i + 1])
                val lo = hexValue(raw[i + 2])
                if (hi >= 0 && lo >= 0) {
                    bytes[byteCount++] = ((hi shl 4) or lo).toByte()
                    i += 3
                    continue
                }
            }
            flushBytes()
            out.append(ch)
            i++
        }
        flushBytes()
        return out.toString()
    }

    private fun sanitizeCandidateOrNull(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val lastSegment = raw.replace('\\', '/').substringAfterLast('/')
        var cleaned = buildString(lastSegment.length) {
            for (ch in lastSegment) {
                if (ch.code < 0x20 || ch.code == 0x7F) continue
                if (ch in ILLEGAL_FILE_CHARS) continue
                append(ch)
            }
        }
        while (".." in cleaned) {
            cleaned = cleaned.replace("..", ".")
        }
        cleaned = cleaned.trim { it == '.' || it.isWhitespace() }
        if (cleaned.isEmpty()) return null
        return capLengthPreservingExtension(cleaned)
    }

    private fun capLengthPreservingExtension(name: String): String {
        if (name.length <= MAX_FILE_NAME_CHARS) return name
        val dotIndex = name.lastIndexOf('.')
        if (dotIndex > 0 && dotIndex < name.lastIndex) {
            val ext = name.substring(dotIndex + 1)
            if (ext.length <= 20) {
                val stemLimit = (MAX_FILE_NAME_CHARS - 1 - ext.length).coerceAtLeast(1)
                val stem = name.substring(0, dotIndex).take(stemLimit).trimEnd { it == '.' || it.isWhitespace() }
                if (stem.isNotEmpty()) return "$stem.$ext"
            }
        }
        return name.take(MAX_FILE_NAME_CHARS).trimEnd { it == '.' || it.isWhitespace() }.ifEmpty { DEFAULT_FILE_NAME }
    }
}

private fun hexValue(ch: Char): Int = when (ch) {
    in '0'..'9' -> ch - '0'
    in 'a'..'f' -> ch - 'a' + 10
    in 'A'..'F' -> ch - 'A' + 10
    else -> -1
}
