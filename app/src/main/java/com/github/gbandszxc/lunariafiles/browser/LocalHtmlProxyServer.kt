package com.github.gbandszxc.lunariafiles.browser

import com.github.gbandszxc.lunariafiles.data.FileSource
import com.hierynomus.mserref.NtStatus
import com.hierynomus.mssmb2.SMBApiException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.file.NoSuchFileException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 本地或 SMB HTML 文件经主进程环回代理暴露给 `:browser` 进程的只读会话描述。
 */
data class LocalHtmlSession(
    val token: String,
    val entryUrl: String,
    val port: Int,
    val sourceKey: String,
    val filePath: String,
    val fileName: String,
)

/**
 * 主进程内的本地与 SMB 只读沙箱环回 HTTP 代理引擎。
 *
 * 仅绑定 `127.0.0.1` 随机端口并按会话令牌鉴权，严格将请求路径限制在入口 HTML 所在目录及其子目录内，
 * 使运行在独立 `:browser` 进程中的 WebView 无需接触本地文件权限或 SMB 凭据即可加载相对静态资源。
 */
internal class LocalHtmlProxyEngine(
    private val maxSessions: Int = 8,
    private val sessionTtlMs: Long = 6 * 3_600_000L,
    private val clockMs: () -> Long = System::currentTimeMillis,
) : Closeable {
    init {
        require(maxSessions > 0) { "maxSessions 必须大于 0" }
        require(sessionTtlMs > 0L) { "sessionTtlMs 必须大于 0" }
    }

    private data class SessionEntry(
        val token: String,
        val tokenBytes: ByteArray,
        val source: FileSource,
        val rootDir: String,
        val fileName: String,
        val createdAtMs: Long,
    )

    private val lock = Any()
    private val random = SecureRandom()
    private val sessions = LinkedHashMap<String, SessionEntry>(16, 0.75f, true)
    private val activeClients = Collections.newSetFromMap(ConcurrentHashMap<Socket, Boolean>())

    private var serverSocket: ServerSocket? = null
    private var acceptScope: CoroutineScope? = null
    private var requestExecutor: ExecutorService? = null

    /**
     * 为指定 [source] 下的入口 HTML 文件 [filePath] 注册只读代理会话，并在需要时懒启动环回监听。
     */
    fun registerSession(source: FileSource, filePath: String): LocalHtmlSession {
        val normalizedFilePath = normalizeEntryFilePath(filePath)
        val rootDir = normalizedFilePath.substringBeforeLast('/', "")
        val fileName = normalizedFilePath.substringAfterLast('/')

        synchronized(lock) {
            val socket = ensureStartedLocked()
            val now = clockMs()
            evictExpiredLocked(now)
            while (sessions.size >= maxSessions) {
                removeEldestLocked()
            }
            val token = generateUniqueTokenLocked()
            sessions[token] = SessionEntry(
                token = token,
                tokenBytes = token.toByteArray(Charsets.US_ASCII),
                source = source,
                rootDir = rootDir,
                fileName = fileName,
                createdAtMs = now,
            )
            val port = socket.localPort
            val entryUrl = "http://127.0.0.1:$port/$token/${encodeUrlSegment(fileName)}"
            return LocalHtmlSession(
                token = token,
                entryUrl = entryUrl,
                port = port,
                sourceKey = source.key,
                filePath = normalizedFilePath,
                fileName = fileName,
            )
        }
    }

    /**
     * 关闭监听套接字、取消后台调度并清理全部已注册会话。
     */
    override fun close() {
        val socketToClose: ServerSocket?
        val scopeToCancel: CoroutineScope?
        val executorToStop: ExecutorService?
        synchronized(lock) {
            sessions.clear()
            socketToClose = serverSocket
            serverSocket = null
            scopeToCancel = acceptScope
            acceptScope = null
            executorToStop = requestExecutor
            requestExecutor = null
        }
        runCatching { socketToClose?.close() }
        scopeToCancel?.cancel()
        activeClients.toList().forEach { client -> runCatching { client.close() } }
        activeClients.clear()
        executorToStop?.shutdownNow()
    }

    private fun ensureStartedLocked(): ServerSocket {
        val existing = serverSocket
        if (existing != null && !existing.isClosed) return existing

        val socket = ServerSocket(0, LISTEN_BACKLOG, InetAddress.getByName(LOOPBACK_HOST))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val executor = createRequestExecutor()
        serverSocket = socket
        acceptScope = scope
        requestExecutor = executor
        scope.launch {
            acceptLoop(socket, scope, executor)
        }
        return socket
    }

    private fun acceptLoop(server: ServerSocket, scope: CoroutineScope, executor: ExecutorService) {
        while (scope.isActive && !server.isClosed) {
            val client = try {
                server.accept()
            } catch (_: SocketException) {
                break
            } catch (_: IOException) {
                if (server.isClosed || !scope.isActive) break
                continue
            }
            try {
                executor.execute { handleClient(client) }
            } catch (_: Throwable) {
                runCatching { client.close() }
            }
        }
    }

    private fun handleClient(client: Socket) {
        activeClients.add(client)
        try {
            client.use { socket ->
                socket.soTimeout = SOCKET_TIMEOUT_MS
                val input = BufferedInputStream(socket.getInputStream(), IO_BUFFER_BYTES)
                val output = BufferedOutputStream(socket.getOutputStream(), IO_BUFFER_BYTES)
                handleHttpRequest(input, output)
                output.flush()
            }
        } catch (_: Throwable) {
            // 客户端断开、超时或引擎关闭时静默收尾，防止后台工作线程崩溃。
        } finally {
            activeClients.remove(client)
        }
    }

    private fun handleHttpRequest(input: InputStream, output: OutputStream) {
        val requestLine = when (val result = readHeaderLine(input, MAX_HEADER_LINE_BYTES)) {
            HeaderLineResult.Eof -> return
            HeaderLineResult.TooLong, HeaderLineResult.Unterminated -> {
                writeError(output, 400, "Bad Request")
                return
            }
            is HeaderLineResult.Line -> result.text
        }
        if (!drainHeaders(input)) {
            writeError(output, 400, "Bad Request")
            return
        }

        val parsed = parseRequestLine(requestLine)
        if (parsed == null) {
            writeError(output, 400, "Bad Request")
            return
        }
        val (method, rawTarget) = parsed
        val isHead = method == "HEAD"
        if (method != "GET" && !isHead) {
            writeError(output, 405, "Method Not Allowed", isHead = false, allowHeader = "GET, HEAD")
            return
        }
        if (!rawTarget.startsWith('/')) {
            writeError(output, 400, "Bad Request", isHead = isHead)
            return
        }

        val rawPath = stripQueryAndFragment(rawTarget)
        val secondSlash = rawPath.indexOf('/', 1)
        val token: String
        val rawRelPath: String?
        if (secondSlash < 0) {
            token = rawPath.substring(1)
            rawRelPath = null
        } else {
            token = rawPath.substring(1, secondSlash)
            rawRelPath = rawPath.substring(secondSlash + 1)
        }

        val session = lookupSession(token)
        if (session == null) {
            writeError(output, 403, "Forbidden", isHead = isHead)
            return
        }

        val relPath = if (rawRelPath.isNullOrEmpty()) {
            session.fileName
        } else {
            if (containsForbiddenEncodedSequence(rawRelPath)) {
                writeError(output, 403, "Forbidden", isHead = isHead)
                return
            }
            val decoded = decodePercentUtf8(rawRelPath)
            if (decoded == null) {
                writeError(output, 400, "Bad Request", isHead = isHead)
                return
            }
            val sanitized = sanitizeRelativePath(decoded)
            if (sanitized == null) {
                writeError(output, 403, "Forbidden", isHead = isHead)
                return
            }
            sanitized
        }

        val targetPath = if (session.rootDir.isEmpty()) relPath else "${session.rootDir}/$relPath"
        if (session.rootDir.isNotEmpty() && !targetPath.startsWith("${session.rootDir}/")) {
            writeError(output, 403, "Forbidden", isHead = isHead)
            return
        }

        val contentType = contentTypeForPath(targetPath)
        var headersWritten = false
        try {
            runBlocking(Dispatchers.IO) {
                session.source.openStream(targetPath).use { inputStream ->
                    if (isHead) {
                        writeSuccessHeaders(output, contentType, contentLength = null)
                        headersWritten = true
                        return@use
                    }

                    // 在发送 200 响应头之前先预读首块数据：若在首读阶段发生流异常或误判，仍可返回规范错误状态码；
                    // 若整文件不超过首块上限，则直接携带精确 Content-Length 发送。
                    val initialBuf = ByteArray(INITIAL_PROBE_BUFFER_BYTES)
                    var initialLen = 0
                    var reachedEof = false
                    while (initialLen < initialBuf.size) {
                        val read = inputStream.read(initialBuf, initialLen, initialBuf.size - initialLen)
                        if (read < 0) {
                            reachedEof = true
                            break
                        }
                        if (read > 0) {
                            initialLen += read
                        }
                    }

                    val contentLength = if (reachedEof) initialLen.toLong() else null
                    writeSuccessHeaders(output, contentType, contentLength = contentLength)
                    headersWritten = true
                    if (initialLen > 0) {
                        output.write(initialBuf, 0, initialLen)
                    }
                    if (!reachedEof) {
                        val buffer = ByteArray(STREAM_BUFFER_BYTES)
                        while (true) {
                            val count = inputStream.read(buffer)
                            if (count < 0) break
                            if (count > 0) output.write(buffer, 0, count)
                        }
                    }
                    output.flush()
                }
            }
        } catch (error: Throwable) {
            if (error is CancellationException && headersWritten) throw error
            if (!headersWritten) {
                val (status, reason) = mapOpenStreamError(error)
                writeError(output, status, reason, isHead = isHead)
                return
            }
            throw error
        }
    }

    private fun lookupSession(token: String): SessionEntry? {
        if (token.isEmpty()) return null
        val tokenBytes = token.toByteArray(Charsets.US_ASCII)
        synchronized(lock) {
            val now = clockMs()
            val entry = sessions[token] ?: return null
            if (!MessageDigest.isEqual(entry.tokenBytes, tokenBytes) || isExpired(entry, now)) {
                sessions.remove(token)
                return null
            }
            return entry
        }
    }

    private fun generateUniqueTokenLocked(): String {
        val bytes = ByteArray(TOKEN_BYTES)
        while (true) {
            random.nextBytes(bytes)
            val candidate = buildString(TOKEN_BYTES * 2) {
                for (byte in bytes) {
                    val v = byte.toInt() and 0xFF
                    append(HEX_LOWER[v ushr 4])
                    append(HEX_LOWER[v and 0x0F])
                }
            }
            if (!sessions.containsKey(candidate)) return candidate
        }
    }

    private fun evictExpiredLocked(now: Long) {
        val iterator = sessions.entries.iterator()
        while (iterator.hasNext()) {
            val (_, entry) = iterator.next()
            if (isExpired(entry, now)) iterator.remove()
        }
    }

    private fun removeEldestLocked() {
        val iterator = sessions.entries.iterator()
        if (iterator.hasNext()) {
            iterator.next()
            iterator.remove()
        }
    }

    private fun isExpired(entry: SessionEntry, now: Long): Boolean =
        now - entry.createdAtMs >= sessionTtlMs

    private fun drainHeaders(input: InputStream): Boolean {
        var count = 0
        var totalBytes = 0
        while (true) {
            val line = when (val result = readHeaderLine(input, MAX_HEADER_LINE_BYTES)) {
                is HeaderLineResult.Line -> result.text
                HeaderLineResult.Eof,
                HeaderLineResult.TooLong,
                HeaderLineResult.Unterminated -> return false
            }
            if (line.isEmpty()) return true
            count++
            totalBytes += line.length
            if (count > MAX_HEADER_COUNT || totalBytes > MAX_TOTAL_HEADER_BYTES) return false
        }
    }

    private sealed interface HeaderLineResult {
        data object Eof : HeaderLineResult
        data object TooLong : HeaderLineResult
        data object Unterminated : HeaderLineResult
        data class Line(val text: String) : HeaderLineResult
    }

    private fun readHeaderLine(input: InputStream, maxLength: Int): HeaderLineResult {
        val buffer = ByteArray(maxLength)
        var length = 0
        while (true) {
            val b = input.read()
            if (b < 0) {
                return if (length == 0) HeaderLineResult.Eof else HeaderLineResult.Unterminated
            }
            if (b == '\n'.code) {
                val end = if (length > 0 && buffer[length - 1] == '\r'.code.toByte()) length - 1 else length
                return HeaderLineResult.Line(String(buffer, 0, end, Charsets.ISO_8859_1))
            }
            if (length >= maxLength) return HeaderLineResult.TooLong
            buffer[length++] = b.toByte()
        }
    }

    private fun parseRequestLine(line: String): Pair<String, String>? {
        val firstSpace = line.indexOf(' ')
        if (firstSpace <= 0) return null
        val secondSpace = line.indexOf(' ', firstSpace + 1)
        if (secondSpace <= firstSpace + 1 || line.indexOf(' ', secondSpace + 1) >= 0) return null
        val method = line.substring(0, firstSpace)
        val target = line.substring(firstSpace + 1, secondSpace)
        val version = line.substring(secondSpace + 1)
        if (!version.startsWith("HTTP/1.")) return null
        return method to target
    }

    private fun stripQueryAndFragment(target: String): String {
        val queryIdx = target.indexOf('?')
        val fragIdx = target.indexOf('#')
        val cutIdx = when {
            queryIdx >= 0 && fragIdx >= 0 -> minOf(queryIdx, fragIdx)
            queryIdx >= 0 -> queryIdx
            fragIdx >= 0 -> fragIdx
            else -> target.length
        }
        return target.substring(0, cutIdx)
    }

    private fun containsForbiddenEncodedSequence(rawRelPath: String): Boolean =
        rawRelPath.contains("%2e", ignoreCase = true) ||
            rawRelPath.contains("%2f", ignoreCase = true) ||
            rawRelPath.contains("%5c", ignoreCase = true) ||
            rawRelPath.contains("%00", ignoreCase = true)

    private fun sanitizeRelativePath(decoded: String): String? {
        if (decoded.isEmpty() ||
            decoded.contains('\u0000') ||
            decoded.contains('\\') ||
            decoded.startsWith('/') ||
            decoded.endsWith('/')
        ) {
            return null
        }
        val segments = decoded.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." }) return null
        return decoded
    }

    private fun mapOpenStreamError(error: Throwable): Pair<Int, String> = when (error) {
        is NoSuchFileException, is FileNotFoundException -> 404 to "Not Found"
        is SecurityException, is IllegalArgumentException -> 403 to "Forbidden"
        else -> {
            val smbStatus = ((error as? SMBApiException) ?: (error.cause as? SMBApiException))?.status
            when (smbStatus) {
                NtStatus.STATUS_NO_SUCH_FILE,
                NtStatus.STATUS_OBJECT_NAME_NOT_FOUND,
                NtStatus.STATUS_OBJECT_PATH_NOT_FOUND,
                NtStatus.STATUS_NOT_A_DIRECTORY,
                NtStatus.STATUS_FILE_IS_A_DIRECTORY -> 404 to "Not Found"
                NtStatus.STATUS_ACCESS_DENIED,
                NtStatus.STATUS_LOGON_FAILURE -> 403 to "Forbidden"
                else -> 500 to "Internal Server Error"
            }
        }
    }

    private fun writeSuccessHeaders(
        output: OutputStream,
        contentType: String,
        contentLength: Long? = null,
    ) {
        val headers = buildString(224) {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            if (contentLength != null) {
                append("Content-Length: ").append(contentLength).append("\r\n")
            }
            append("X-Content-Type-Options: nosniff\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n")
            append("\r\n")
        }
        output.write(headers.toByteArray(Charsets.US_ASCII))
    }

    private fun writeError(
        output: OutputStream,
        status: Int,
        reason: String,
        isHead: Boolean = false,
        allowHeader: String? = null,
    ) {
        val body = "$status $reason".toByteArray(Charsets.UTF_8)
        val headers = buildString(256) {
            append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
            append("Content-Type: text/plain; charset=utf-8\r\n")
            append("Content-Length: ").append(body.size).append("\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("Cache-Control: no-store\r\n")
            if (allowHeader != null) {
                append("Allow: ").append(allowHeader).append("\r\n")
            }
            append("Connection: close\r\n")
            append("\r\n")
        }
        output.write(headers.toByteArray(Charsets.US_ASCII))
        if (!isHead) {
            output.write(body)
        }
    }

    private fun createRequestExecutor(): ExecutorService {
        val seq = AtomicInteger(1)
        val factory = ThreadFactory { runnable ->
            Thread(runnable, "lunaria-html-proxy-${seq.getAndIncrement()}").apply {
                isDaemon = true
            }
        }
        return ThreadPoolExecutor(
            16,
            32,
            30L,
            TimeUnit.SECONDS,
            LinkedBlockingQueue(),
            factory,
        ).apply {
            allowCoreThreadTimeOut(true)
        }
    }

    companion object {
        private const val LOOPBACK_HOST = "127.0.0.1"
        private const val LISTEN_BACKLOG = 32
        private const val TOKEN_BYTES = 16
        private const val SOCKET_TIMEOUT_MS = 10_000
        private const val MAX_HEADER_LINE_BYTES = 8 * 1024
        private const val MAX_HEADER_COUNT = 128
        private const val MAX_TOTAL_HEADER_BYTES = 64 * 1024
        private const val INITIAL_PROBE_BUFFER_BYTES = 64 * 1024
        private const val STREAM_BUFFER_BYTES = 16 * 1024
        private const val IO_BUFFER_BYTES = 16 * 1024
        private const val HEX_LOWER = "0123456789abcdef"
        private const val HEX_UPPER = "0123456789ABCDEF"

        private val MIME_TYPES = mapOf(
            "html" to "text/html; charset=utf-8",
            "htm" to "text/html; charset=utf-8",
            "xhtml" to "text/html; charset=utf-8",
            "css" to "text/css; charset=utf-8",
            "js" to "application/javascript; charset=utf-8",
            "mjs" to "application/javascript; charset=utf-8",
            "json" to "application/json; charset=utf-8",
            "map" to "application/json; charset=utf-8",
            "svg" to "image/svg+xml",
            "png" to "image/png",
            "jpg" to "image/jpeg",
            "jpeg" to "image/jpeg",
            "jfif" to "image/jpeg",
            "gif" to "image/gif",
            "webp" to "image/webp",
            "ico" to "image/x-icon",
            "woff2" to "font/woff2",
            "woff" to "font/woff",
            "ttf" to "font/ttf",
            "otf" to "font/otf",
            "mp4" to "video/mp4",
            "webm" to "video/webm",
            "mp3" to "audio/mpeg",
            "wav" to "audio/wav",
            "txt" to "text/plain; charset=utf-8",
            "md" to "text/plain; charset=utf-8",
        )

        private fun normalizeEntryFilePath(filePath: String): String {
            val slashPath = filePath.replace('\\', '/')
            require(!slashPath.contains('\u0000') && !slashPath.endsWith('/')) {
                "HTML 入口路径无效：$filePath"
            }
            val segments = slashPath.split('/').filter { it.isNotEmpty() }
            require(segments.isNotEmpty() && segments.none { it == "." || it == ".." }) {
                "HTML 入口路径无效：$filePath"
            }
            return segments.joinToString("/")
        }

        internal fun encodeUrlSegment(segment: String): String {
            val utf8 = segment.toByteArray(Charsets.UTF_8)
            return buildString(utf8.size) {
                for (rawByte in utf8) {
                    val v = rawByte.toInt() and 0xFF
                    if (isUnreservedByte(v)) {
                        append(v.toChar())
                    } else {
                        append('%')
                        append(HEX_UPPER[v ushr 4])
                        append(HEX_UPPER[v and 0x0F])
                    }
                }
            }
        }

        internal fun decodePercentUtf8(encoded: String): String? {
            val raw = ByteArray(encoded.length * 3)
            var outLen = 0
            var i = 0
            while (i < encoded.length) {
                val ch = encoded[i]
                if (ch == '%') {
                    if (i + 2 >= encoded.length) return null
                    val hi = hexDigit(encoded[i + 1])
                    val lo = hexDigit(encoded[i + 2])
                    if (hi < 0 || lo < 0) return null
                    raw[outLen++] = ((hi shl 4) or lo).toByte()
                    i += 3
                } else if (ch.code <= 0x7F) {
                    // URL 路径中的 '+' 必须保留为字面加号，不能当成表单空格。
                    raw[outLen++] = ch.code.toByte()
                    i++
                } else {
                    val utf8 = ch.toString().toByteArray(Charsets.UTF_8)
                    utf8.copyInto(raw, outLen)
                    outLen += utf8.size
                    i++
                }
            }
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            return try {
                decoder.decode(ByteBuffer.wrap(raw, 0, outLen)).toString()
            } catch (_: CharacterCodingException) {
                null
            }
        }

        internal fun contentTypeForPath(path: String): String {
            val fileName = path.substringAfterLast('/')
            val dotIdx = fileName.lastIndexOf('.')
            if (dotIdx <= 0 || dotIdx == fileName.lastIndex) return "application/octet-stream"
            val ext = fileName.substring(dotIdx + 1).lowercase(Locale.ROOT)
            return MIME_TYPES[ext] ?: "application/octet-stream"
        }

        private fun isUnreservedByte(b: Int): Boolean =
            (b in 'A'.code..'Z'.code) ||
                (b in 'a'.code..'z'.code) ||
                (b in '0'.code..'9'.code) ||
                b == '-'.code ||
                b == '.'.code ||
                b == '_'.code ||
                b == '~'.code

        private fun hexDigit(ch: Char): Int = when (ch) {
            in '0'..'9' -> ch - '0'
            in 'a'..'f' -> ch - 'a' + 10
            in 'A'..'F' -> ch - 'A' + 10
            else -> -1
        }
    }
}

/**
 * 全局共享的本地与 SMB 只读沙箱环回 HTML 代理服务单例。
 */
internal object LocalHtmlProxyServer {
    private val engine = LocalHtmlProxyEngine()

    /**
     * 为指定文件来源和 HTML 文件路径创建或复用代理会话。
     */
    fun registerSession(source: FileSource, filePath: String): LocalHtmlSession =
        engine.registerSession(source, filePath)

    /**
     * 停止底层代理监听并清理活跃会话。
     */
    fun close() = engine.close()
}
