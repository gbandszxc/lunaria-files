package com.github.gbandszxc.lunariafiles.browser.companion

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * 局域网手机协作服务端的工作模式。
 */
internal enum class CompanionMode(val wireValue: String) {
    Full("full"),
    WebViewUploadOnly("upload_only"),
}

/**
 * 本机可被局域网手机访问的 IPv4 网络接口条目。
 */
internal data class CompanionInterfaceAddress(
    val displayName: String,
    val ip: String,
)

/**
 * TV 端实时同步给已配对手机的浏览与焦点输入状态。
 */
internal data class CompanionTvState(
    val mode: CompanionMode = CompanionMode.Full,
    val title: String = "",
    val url: String = "",
    val editableFocused: Boolean = false,
    val editableLabel: String = "",
    val editableValue: String = "",
)

/**
 * 局域网手机协作服务端运行状态快照。
 */
internal data class CompanionServerSnapshot(
    val running: Boolean = false,
    val port: Int = 0,
    val sessionToken: String = "",
    val pinCode: String = "",
    val addresses: List<CompanionInterfaceAddress> = emptyList(),
    val connectedClients: Int = 0,
    val uploadFileName: String? = null,
    val uploadProgressPercent: Int? = null,
    val errorMessage: String? = null,
) {
    fun pairUrlFor(ip: String): String =
        if (running && port > 0 && ip.isNotBlank() && sessionToken.isNotBlank()) {
            "http://$ip:$port/pair?t=$sessionToken"
        } else {
            ""
        }

    fun baseUrlFor(ip: String): String =
        if (running && port > 0 && ip.isNotBlank()) "http://$ip:$port" else ""
}

/**
 * 手机端通过局域网协作服务下发到 TV 端的控制与上传指令。
 */
internal sealed interface CompanionCommand {
    data class OpenUrl(val url: String, val newTab: Boolean = false) : CompanionCommand
    data class InputText(val text: String, val submit: Boolean = false) : CompanionCommand
    data class TouchpadMove(val dx: Float, val dy: Float) : CompanionCommand
    data object TouchpadClick : CompanionCommand
    data class TouchpadScroll(val dx: Float, val dy: Float) : CompanionCommand
    data class RemoteKey(val key: String) : CompanionCommand
    data class UploadedPackage(val file: File, val fileName: String, val sizeBytes: Long) : CompanionCommand
}

private val VIRTUAL_TUNNEL_PREFIXES = listOf(
    "tun", "tap", "docker", "veth", "br-", "virbr", "wg", "utun", "tailscale", "zt",
)
private val SECONDARY_IFACE_PREFIXES = listOf(
    "p2p", "vmnet", "vboxnet", "rmnet", "ccmni",
)

/**
 * 枚举本机可用的局域网 IPv4 地址并按物理 Wi-Fi / 有线网卡优先排序。
 *
 * 过滤回环、未启用、链路本地及多播地址，将 `tun*`/`tap*`/`docker*`/`veth*` 等虚拟接口降权至末尾。
 */
internal fun enumerateLanIpv4Addresses(): List<CompanionInterfaceAddress> {
    data class RankedAddress(
        val virtualRank: Int,
        val rfc1918Rank: Int,
        val ifaceRank: Int,
        val rawName: String,
        val ip: String,
        val entry: CompanionInterfaceAddress,
    )

    val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull()
        ?: return emptyList()

    val candidates = mutableListOf<RankedAddress>()
    for (iface in Collections.list(interfaces)) {
        val usable = runCatching { iface.isUp && !iface.isLoopback }.getOrDefault(false)
        if (!usable) continue

        val rawName = iface.name?.takeIf { it.isNotBlank() } ?: continue
        val lowerName = rawName.lowercase(Locale.ROOT)
        val isIfaceVirtual = runCatching { iface.isVirtual }.getOrDefault(false)
        val virtualRank = when {
            VIRTUAL_TUNNEL_PREFIXES.any { lowerName.startsWith(it) } -> 2
            isIfaceVirtual || SECONDARY_IFACE_PREFIXES.any { lowerName.startsWith(it) } -> 1
            else -> 0
        }
        val ifaceRank = when {
            lowerName.startsWith("wlan") || lowerName.startsWith("wifi") -> 0
            lowerName.startsWith("eth") || lowerName.startsWith("en") -> 1
            else -> 2
        }
        val label = if (lowerName == "wlan0" || lowerName == "wifi0") "WLAN" else rawName

        val addrs = runCatching { Collections.list(iface.inetAddresses) }.getOrDefault(emptyList())
        for (addr in addrs) {
            val ipv4 = addr as? Inet4Address ?: continue
            if (ipv4.isLoopbackAddress || ipv4.isLinkLocalAddress || ipv4.isMulticastAddress || ipv4.isAnyLocalAddress) {
                continue
            }
            val ip = ipv4.hostAddress?.takeIf { it.isNotBlank() } ?: continue
            val rfc1918Rank = if (ipv4.isSiteLocalAddress) 0 else 1
            candidates += RankedAddress(
                virtualRank = virtualRank,
                rfc1918Rank = rfc1918Rank,
                ifaceRank = ifaceRank,
                rawName = rawName,
                ip = ip,
                entry = CompanionInterfaceAddress(
                    displayName = "$label ($ip)",
                    ip = ip,
                ),
            )
        }
    }

    candidates.sortWith(
        compareBy<RankedAddress>(
            { it.virtualRank },
            { it.rfc1918Rank },
            { it.ifaceRank },
            { it.rawName },
            { it.ip },
        ),
    )

    val seenIps = HashSet<String>(candidates.size)
    val result = ArrayList<CompanionInterfaceAddress>(candidates.size)
    for (candidate in candidates) {
        if (seenIps.add(candidate.ip)) {
            result += candidate.entry
        }
    }
    return result
}

/**
 * 纯 JVM/stdlib 实现的局域网手机协作内置 HTTP 与 RFC 6455 WebSocket 服务端。
 *
 * 负责承载配对网页、PIN/令牌鉴权、流式安装包上传，以及低延迟触摸板/遥控/文本输入双向通信。
 */
internal class LanCompanionServer(
    private val uploadDir: File,
    private val companionHtmlProvider: () -> ByteArray,
    private val modeProvider: () -> CompanionMode = { CompanionMode.Full },
    private val tvStateProvider: () -> CompanionTvState = { CompanionTvState() },
    private val maxUploadBytes: Long = DEFAULT_MAX_UPLOAD_BYTES,
) {
    private val lock = Any()
    private val random = SecureRandom()
    private val running = AtomicBoolean(false)
    private val uploadSeq = AtomicInteger(0)
    private val wsSeq = AtomicInteger(0)

    private val _snapshot = MutableStateFlow(CompanionServerSnapshot())
    val snapshot: StateFlow<CompanionServerSnapshot> = _snapshot.asStateFlow()

    private val _commands = MutableSharedFlow<CompanionCommand>(
        replay = 0,
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val commands: SharedFlow<CompanionCommand> = _commands.asSharedFlow()

    private val activeHttpSockets = Collections.newSetFromMap(ConcurrentHashMap<Socket, Boolean>())
    private val wsClients = Collections.newSetFromMap(ConcurrentHashMap<WsClient, Boolean>())

    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var workerExecutor: ExecutorService? = null
    private var broadcastExecutor: ExecutorService? = null

    @Volatile
    private var sessionToken: String = ""

    @Volatile
    private var pinCode: String = ""

    /**
     * 启动局域网监听（幂等）。若已在运行则直接返回当前快照。
     */
    fun start(preferredHost: String? = null): CompanionServerSnapshot {
        synchronized(lock) {
            val existing = serverSocket
            if (running.get() && existing != null && !existing.isClosed) {
                return _snapshot.value
            }

            return try {
                if (!uploadDir.exists()) {
                    uploadDir.mkdirs()
                }
                val socket = ServerSocket(0, LISTEN_BACKLOG, InetAddress.getByName(BIND_ALL_HOST)).apply {
                    soTimeout = ACCEPT_TIMEOUT_MS
                }
                val token = generateSessionToken()
                val pin = generatePinCode()
                val addresses = mergePreferredHost(enumerateLanIpv4Addresses(), preferredHost)
                val executor = createWorkerExecutor()
                val sender = Executors.newSingleThreadExecutor { runnable ->
                    Thread(runnable, "lunaria-companion-broadcast").apply { isDaemon = true }
                }

                sessionToken = token
                pinCode = pin
                serverSocket = socket
                workerExecutor = executor
                broadcastExecutor = sender
                running.set(true)

                val initial = CompanionServerSnapshot(
                    running = true,
                    port = socket.localPort,
                    sessionToken = token,
                    pinCode = pin,
                    addresses = addresses,
                    connectedClients = 0,
                )
                _snapshot.value = initial

                val thread = Thread(
                    { acceptLoop(socket, executor) },
                    "lunaria-companion-accept",
                ).apply {
                    isDaemon = true
                    start()
                }
                acceptThread = thread
                initial
            } catch (error: Throwable) {
                running.set(false)
                val failed = CompanionServerSnapshot(
                    running = false,
                    errorMessage = error.message ?: "启动局域网协作服务失败",
                )
                _snapshot.value = failed
                failed
            }
        }
    }

    /**
     * 停止监听并断开全部活跃 HTTP 与 WebSocket 连接。
     */
    fun stop() {
        val socketToClose: ServerSocket?
        val threadToInterrupt: Thread?
        val executorToStop: ExecutorService?
        val senderToStop: ExecutorService?
        val httpSockets: List<Socket>
        val clients: List<WsClient>
        synchronized(lock) {
            running.set(false)
            socketToClose = serverSocket
            serverSocket = null
            threadToInterrupt = acceptThread
            acceptThread = null
            executorToStop = workerExecutor
            workerExecutor = null
            senderToStop = broadcastExecutor
            broadcastExecutor = null
            sessionToken = ""
            pinCode = ""
            httpSockets = activeHttpSockets.toList()
            activeHttpSockets.clear()
            clients = wsClients.toList()
            wsClients.clear()
            _snapshot.value = CompanionServerSnapshot()
        }

        runCatching { socketToClose?.close() }
        threadToInterrupt?.interrupt()
        clients.forEach { it.closeQuietly() }
        httpSockets.forEach { runCatching { it.close() } }
        senderToStop?.shutdownNow()
        executorToStop?.shutdownNow()
    }

    /**
     * 异步将最新 TV 状态有序广播到所有已连接的手机 WebSocket 客户端（可安全地在主线程调用）。
     */
    fun broadcastTvState(state: CompanionTvState) {
        if (!running.get() || wsClients.isEmpty()) return
        val sender = broadcastExecutor ?: return
        val payload = encodeTvStateMessage(state).toByteArray(Charsets.UTF_8)
        val frame = buildWsFrame(WS_OPCODE_TEXT, payload)
        runCatching {
            sender.execute {
                if (!running.get()) return@execute
                var removedAny = false
                for (client in wsClients.toList()) {
                    try {
                        client.sendRawFrame(frame)
                    } catch (_: IOException) {
                        if (wsClients.remove(client)) {
                            removedAny = true
                        }
                        client.closeQuietly()
                    }
                }
                if (removedAny) {
                    syncConnectedClientCount()
                }
            }
        }
    }

    private fun acceptLoop(server: ServerSocket, executor: ExecutorService) {
        while (running.get() && !server.isClosed) {
            val client = try {
                server.accept()
            } catch (_: SocketTimeoutException) {
                continue
            } catch (_: SocketException) {
                break
            } catch (_: IOException) {
                if (!running.get() || server.isClosed) break
                continue
            }
            try {
                executor.execute { handleConnection(client) }
            } catch (_: Throwable) {
                runCatching { client.close() }
            }
        }
    }

    private fun handleConnection(socket: Socket) {
        activeHttpSockets.add(socket)
        var upgradedToWs = false
        try {
            socket.soTimeout = HTTP_SOCKET_TIMEOUT_MS
            val rawInput = socket.getInputStream()
            val output = socket.getOutputStream()
            val request = readHttpRequestHead(rawInput, output) ?: return

            when (request.path) {
                "/" -> handleRootGet(request, output)
                "/pair" -> handlePairGet(request, output)
                "/api/pair" -> handleApiPairPost(request, output)
                "/api/state" -> handleApiStateGet(request, output)
                "/api/upload" -> handleApiUploadPost(request, output)
                "/ws" -> upgradedToWs = handleWebSocketUpgrade(socket, request, output)
                else -> writeJsonError(output, 404, "Not Found", "not_found", "接口不存在")
            }
        } catch (_: Throwable) {
            // 客户端异常断开、读超时或服务端关闭时静默收尾，避免后台线程崩溃。
        } finally {
            activeHttpSockets.remove(socket)
            if (!upgradedToWs) {
                runCatching { socket.close() }
            }
        }
    }

    private fun handleRootGet(request: HttpRequestHead, output: OutputStream) {
        if (request.method != "GET") {
            writeMethodNotAllowed(output, "GET")
            return
        }
        writeHtmlResponse(output, companionHtmlProvider())
    }

    private fun handlePairGet(request: HttpRequestHead, output: OutputStream) {
        if (request.method != "GET") {
            writeMethodNotAllowed(output, "GET")
            return
        }
        val token = request.queryParams["t"]
        if (!isTokenValid(token)) {
            writeJsonError(output, 401, "Unauthorized", "unauthorized", "配对令牌无效或已过期")
            return
        }
        writeHtmlResponse(output, companionHtmlProvider())
    }

    private fun handleApiPairPost(request: HttpRequestHead, output: OutputStream) {
        if (request.method != "POST") {
            writeMethodNotAllowed(output, "POST")
            return
        }
        val rawContentLength = request.headers["content-length"]
        if (rawContentLength == null) {
            writeJsonError(output, 411, "Length Required", "length_required", "缺少 Content-Length")
            return
        }
        val contentLength = rawContentLength.toLongOrNull()
        if (contentLength == null || contentLength < 0L) {
            writeJsonError(output, 400, "Bad Request", "bad_request", "Content-Length 无效")
            return
        }
        if (contentLength > MAX_PAIR_BODY_BYTES) {
            writeJsonError(output, 413, "Payload Too Large", "payload_too_large", "配对请求体过大")
            return
        }

        val bodyBytes = try {
            readExactBytes(request.bodyStream, contentLength.toInt())
        } catch (_: IOException) {
            writeJsonError(output, 400, "Bad Request", "bad_request", "请求体读取失败")
            return
        }

        val bodyText = decodeUtf8Strict(bodyBytes)
        val json = bodyText?.let(::parseJsonObject)
        if (json == null) {
            writeJsonError(output, 400, "Bad Request", "invalid_json", "配对请求 JSON 无效")
            return
        }

        val pinCandidate = json.optString("pin")
        val tokenCandidate = json.optString("token")
        val authorized = (pinCandidate != null && isPinValid(pinCandidate)) ||
            (tokenCandidate != null && isTokenValid(tokenCandidate))
        if (!authorized) {
            writeJsonError(output, 401, "Unauthorized", "unauthorized", "配对码或令牌无效")
            return
        }

        val currentToken = sessionToken
        if (currentToken.isEmpty()) {
            writeJsonError(output, 503, "Service Unavailable", "stopped", "协作服务未运行")
            return
        }

        val reply = encodePairResponseJson(currentToken, modeProvider(), tvStateProvider())
        writeJsonResponse(output, 200, "OK", reply)
    }

    private fun handleApiStateGet(request: HttpRequestHead, output: OutputStream) {
        if (request.method != "GET") {
            writeMethodNotAllowed(output, "GET")
            return
        }
        if (!isTokenValid(extractRequestToken(request))) {
            writeJsonError(output, 401, "Unauthorized", "unauthorized", "配对令牌无效或已过期")
            return
        }
        val reply = encodeStateResponseJson(modeProvider(), tvStateProvider())
        writeJsonResponse(output, 200, "OK", reply)
    }

    private fun handleApiUploadPost(request: HttpRequestHead, output: OutputStream) {
        if (request.method != "POST") {
            writeMethodNotAllowed(output, "POST")
            return
        }
        if (!isTokenValid(extractRequestToken(request))) {
            writeJsonError(output, 401, "Unauthorized", "unauthorized", "配对令牌无效或已过期")
            return
        }

        val rawContentLength = request.headers["content-length"]
        if (rawContentLength == null) {
            writeJsonError(output, 411, "Length Required", "length_required", "缺少 Content-Length")
            return
        }
        val contentLength = rawContentLength.toLongOrNull()
        if (contentLength == null) {
            writeJsonError(output, 400, "Bad Request", "bad_request", "Content-Length 无效")
            return
        }
        if (contentLength <= 0L) {
            writeJsonError(output, 411, "Length Required", "empty_body", "上传文件不能为空")
            return
        }
        if (contentLength > maxUploadBytes) {
            writeJsonError(output, 413, "Payload Too Large", "payload_too_large", "安装包体积超出限制")
            return
        }

        val safeName = sanitizeUploadFileName(request.queryParams["name"])
        if (safeName == null) {
            writeJsonError(output, 400, "Bad Request", "invalid_filename", "仅支持有效名称的 apk / apks / apkm / xapk 文件")
            return
        }

        if (request.headers["expect"]?.equals("100-continue", ignoreCase = true) == true) {
            output.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.US_ASCII))
            output.flush()
        }

        if (!uploadDir.exists() && !uploadDir.mkdirs()) {
            writeJsonError(output, 500, "Internal Server Error", "storage_error", "无法创建上传目录")
            return
        }

        val now = System.currentTimeMillis()
        var targetFile = File(uploadDir, "${now}_$safeName")
        if (targetFile.exists()) {
            targetFile = File(uploadDir, "${now}_${uploadSeq.incrementAndGet()}_$safeName")
        }

        updateUploadProgress(safeName, 0)
        var completed = false
        try {
            val buffer = ByteArray(UPLOAD_BUFFER_BYTES)
            var remaining = contentLength
            var totalWritten = 0L
            var lastPercent = 0

            FileOutputStream(targetFile).use { fileOut ->
                while (remaining > 0L) {
                    if (!running.get()) {
                        throw IOException("服务端已停止")
                    }
                    val toRead = minOf(remaining, buffer.size.toLong()).toInt()
                    val n = request.bodyStream.read(buffer, 0, toRead)
                    if (n < 0) {
                        throw EOFException("上传数据流提前结束：$totalWritten / $contentLength")
                    }
                    fileOut.write(buffer, 0, n)
                    totalWritten += n
                    remaining -= n
                    val percent = ((totalWritten * 100L) / contentLength).toInt().coerceIn(0, 100)
                    if (percent != lastPercent) {
                        lastPercent = percent
                        updateUploadProgress(safeName, percent)
                    }
                }
                fileOut.flush()
            }

            if (totalWritten != contentLength) {
                throw IOException("上传字节数不匹配：$totalWritten != $contentLength")
            }

            if (lastPercent < 100) {
                updateUploadProgress(safeName, 100)
            }
            completed = true
            _commands.tryEmit(
                CompanionCommand.UploadedPackage(
                    file = targetFile,
                    fileName = safeName,
                    sizeBytes = totalWritten,
                ),
            )
            writeJsonResponse(output, 200, "OK", encodeUploadResponseJson(safeName, totalWritten))
        } catch (error: EOFException) {
            runCatching { targetFile.delete() }
            writeJsonError(output, 400, "Bad Request", "incomplete_upload", error.message ?: "上传数据不完整")
        } catch (error: Throwable) {
            runCatching { targetFile.delete() }
            if (!completed) {
                runCatching {
                    writeJsonError(output, 500, "Internal Server Error", "upload_failed", error.message ?: "上传失败")
                }
            }
        } finally {
            clearUploadProgress(safeName)
        }
    }

    private fun handleWebSocketUpgrade(
        socket: Socket,
        request: HttpRequestHead,
        output: OutputStream,
    ): Boolean {
        if (request.method != "GET") {
            writeMethodNotAllowed(output, "GET")
            return false
        }
        if (!isTokenValid(extractRequestToken(request))) {
            writeJsonError(output, 401, "Unauthorized", "unauthorized", "配对令牌无效或已过期")
            return false
        }
        val upgradeHeader = request.headers["upgrade"]
        if (upgradeHeader != null && !upgradeHeader.equals("websocket", ignoreCase = true)) {
            writeJsonError(output, 400, "Bad Request", "bad_websocket_upgrade", "Upgrade 头无效")
            return false
        }
        val wsKey = request.headers["sec-websocket-key"]?.trim()
        if (wsKey.isNullOrEmpty()) {
            writeJsonError(output, 400, "Bad Request", "missing_ws_key", "缺少 Sec-WebSocket-Key")
            return false
        }
        if (wsClients.size >= MAX_WS_CLIENTS) {
            writeJsonError(output, 503, "Service Unavailable", "too_many_clients", "已达最大手机连接数")
            return false
        }

        val accept = computeWebSocketAccept(wsKey)
        val handshake = buildString(256) {
            append("HTTP/1.1 101 Switching Protocols\r\n")
            append("Upgrade: websocket\r\n")
            append("Connection: Upgrade\r\n")
            append("Sec-WebSocket-Accept: ").append(accept).append("\r\n")
            append("\r\n")
        }
        output.write(handshake.toByteArray(Charsets.US_ASCII))
        output.flush()

        socket.soTimeout = 0
        runCatching { socket.tcpNoDelay = true }

        val client = WsClient(socket, output)
        wsClients.add(client)
        syncConnectedClientCount()

        // 独立守护线程承载长连接读循环，避免占用 HTTP 短连接工作线程池。
        return try {
            Thread(
                { runWebSocketLoop(client, request.bodyStream) },
                "lunaria-companion-ws-${wsSeq.incrementAndGet()}",
            ).apply {
                isDaemon = true
                start()
            }
            true
        } catch (_: Throwable) {
            wsClients.remove(client)
            syncConnectedClientCount()
            false
        }
    }

    private fun runWebSocketLoop(client: WsClient, input: InputStream) {
        try {
            val initialPayload = encodeTvStateMessage(tvStateProvider()).toByteArray(Charsets.UTF_8)
            client.sendRawFrame(buildWsFrame(WS_OPCODE_TEXT, initialPayload))

            var fragmentOpcode = -1
            val fragmentBuffer = ByteArrayOutputStream()

            while (running.get() && !client.isClosed) {
                val b0 = input.read()
                if (b0 < 0) break
                val b1 = input.read()
                if (b1 < 0) break

                val fin = (b0 and 0x80) != 0
                val rsv = b0 and 0x70
                val opcode = b0 and 0x0F
                val masked = (b1 and 0x80) != 0
                val len7 = b1 and 0x7F

                if (rsv != 0) {
                    client.sendCloseQuietly(WS_CLOSE_PROTOCOL_ERROR)
                    break
                }

                val payloadLen = when (len7) {
                    in 0..125 -> len7.toLong()
                    126 -> {
                        val hi = input.read()
                        val lo = input.read()
                        if (hi < 0 || lo < 0) break
                        (((hi and 0xFF) shl 8) or (lo and 0xFF)).toLong()
                    }
                    else -> {
                        val rawLen = try {
                            readLongBigEndian(input)
                        } catch (_: IOException) {
                            break
                        }
                        if (rawLen < 0L) {
                            client.sendCloseQuietly(WS_CLOSE_PROTOCOL_ERROR)
                            break
                        }
                        rawLen
                    }
                }

                val isControl = opcode >= 0x8
                if (isControl) {
                    if (!fin || payloadLen > 125L || opcode !in VALID_CONTROL_OPCODES) {
                        client.sendCloseQuietly(WS_CLOSE_PROTOCOL_ERROR)
                        break
                    }
                } else if (opcode !in VALID_DATA_OPCODES) {
                    client.sendCloseQuietly(WS_CLOSE_PROTOCOL_ERROR)
                    break
                }

                if (payloadLen > MAX_WS_PAYLOAD_BYTES) {
                    client.sendCloseQuietly(WS_CLOSE_TOO_BIG)
                    break
                }

                val maskKey = if (masked) {
                    try {
                        readExactBytes(input, 4)
                    } catch (_: IOException) {
                        break
                    }
                } else {
                    null
                }

                val payload = try {
                    readExactBytes(input, payloadLen.toInt())
                } catch (_: IOException) {
                    break
                }

                if (maskKey != null) {
                    for (i in payload.indices) {
                        payload[i] = (payload[i].toInt() xor (maskKey[i and 3].toInt() and 0xFF)).toByte()
                    }
                }

                when (opcode) {
                    WS_OPCODE_CLOSE -> {
                        val closeBody = if (payload.size >= 2) payload.copyOfRange(0, 2) else EMPTY_BYTES
                        runCatching { client.sendRawFrame(buildWsFrame(WS_OPCODE_CLOSE, closeBody)) }
                        break
                    }
                    WS_OPCODE_PING -> {
                        client.sendRawFrame(buildWsFrame(WS_OPCODE_PONG, payload))
                    }
                    WS_OPCODE_PONG -> Unit
                    WS_OPCODE_TEXT, WS_OPCODE_BINARY -> {
                        if (fragmentOpcode != -1) {
                            client.sendCloseQuietly(WS_CLOSE_PROTOCOL_ERROR)
                            break
                        }
                        if (fin) {
                            if (opcode == WS_OPCODE_TEXT) {
                                handleIncomingTextFrame(client, payload)
                            }
                        } else {
                            fragmentOpcode = opcode
                            fragmentBuffer.reset()
                            fragmentBuffer.write(payload)
                        }
                    }
                    WS_OPCODE_CONTINUATION -> {
                        if (fragmentOpcode == -1) {
                            client.sendCloseQuietly(WS_CLOSE_PROTOCOL_ERROR)
                            break
                        }
                        if (fragmentBuffer.size() + payload.size > MAX_WS_PAYLOAD_BYTES) {
                            client.sendCloseQuietly(WS_CLOSE_TOO_BIG)
                            break
                        }
                        fragmentBuffer.write(payload)
                        if (fin) {
                            val fullPayload = fragmentBuffer.toByteArray()
                            val msgOpcode = fragmentOpcode
                            fragmentOpcode = -1
                            fragmentBuffer.reset()
                            if (msgOpcode == WS_OPCODE_TEXT) {
                                handleIncomingTextFrame(client, fullPayload)
                            }
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            // 连接异常关闭或停服退出时静默收尾。
        } finally {
            wsClients.remove(client)
            syncConnectedClientCount()
            client.closeQuietly()
        }
    }

    private fun handleIncomingTextFrame(client: WsClient, payload: ByteArray) {
        val text = decodeUtf8Strict(payload) ?: return
        val json = parseJsonObject(text) ?: return
        when (json.optString("type")) {
            "ping" -> {
                val pong = """{"type":"pong"}""".toByteArray(Charsets.UTF_8)
                runCatching { client.sendRawFrame(buildWsFrame(WS_OPCODE_TEXT, pong)) }
            }
            "open_url" -> {
                val url = json.optString("url")?.trim()
                if (!url.isNullOrEmpty()) {
                    _commands.tryEmit(CompanionCommand.OpenUrl(url = url, newTab = json.optBoolean("newTab")))
                }
            }
            "input_text" -> {
                val inputText = json.optString("text") ?: return
                _commands.tryEmit(CompanionCommand.InputText(text = inputText, submit = json.optBoolean("submit")))
            }
            "touchpad_move" -> {
                val dx = json.optFiniteFloat("dx") ?: return
                val dy = json.optFiniteFloat("dy") ?: return
                _commands.tryEmit(CompanionCommand.TouchpadMove(dx = dx, dy = dy))
            }
            "touchpad_click" -> {
                _commands.tryEmit(CompanionCommand.TouchpadClick)
            }
            "touchpad_scroll" -> {
                val dx = json.optFiniteFloat("dx", defaultValue = 0f) ?: return
                val dy = json.optFiniteFloat("dy", defaultValue = 0f) ?: return
                _commands.tryEmit(CompanionCommand.TouchpadScroll(dx = dx, dy = dy))
            }
            "remote_key" -> {
                val key = json.optString("key")?.trim()
                if (!key.isNullOrEmpty()) {
                    _commands.tryEmit(CompanionCommand.RemoteKey(key = key))
                }
            }
        }
    }

    private fun extractRequestToken(request: HttpRequestHead): String? =
        if (request.queryParams.containsKey("t")) {
            request.queryParams["t"]
        } else {
            request.headers["x-companion-token"]
        }

    private fun isTokenValid(candidate: String?): Boolean =
        constantTimeEquals(sessionToken, candidate)

    private fun isPinValid(candidate: String?): Boolean =
        constantTimeEquals(pinCode, candidate)

    private fun syncConnectedClientCount() {
        val count = wsClients.size
        _snapshot.update { current ->
            if (!current.running) current else current.copy(connectedClients = count)
        }
    }

    private fun updateUploadProgress(fileName: String, percent: Int) {
        _snapshot.update { current ->
            if (!current.running) current
            else current.copy(uploadFileName = fileName, uploadProgressPercent = percent.coerceIn(0, 100))
        }
    }

    private fun clearUploadProgress(fileName: String) {
        _snapshot.update { current ->
            if (current.uploadFileName == fileName) {
                current.copy(uploadFileName = null, uploadProgressPercent = null)
            } else {
                current
            }
        }
    }

    private fun generateSessionToken(): String {
        val bytes = ByteArray(TOKEN_BYTES)
        random.nextBytes(bytes)
        return buildString(TOKEN_BYTES * 2) {
            for (b in bytes) {
                val v = b.toInt() and 0xFF
                append(HEX_LOWER[v ushr 4])
                append(HEX_LOWER[v and 0x0F])
            }
        }
    }

    private fun generatePinCode(): String =
        String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000))

    private fun createWorkerExecutor(): ExecutorService {
        val seq = AtomicInteger(1)
        val factory = ThreadFactory { runnable ->
            Thread(runnable, "lunaria-companion-worker-${seq.getAndIncrement()}").apply {
                isDaemon = true
            }
        }
        return ThreadPoolExecutor(
            4,
            32,
            30L,
            TimeUnit.SECONDS,
            LinkedBlockingQueue(),
            factory,
        ).apply {
            allowCoreThreadTimeOut(true)
        }
    }

    private class WsClient(
        private val socket: Socket,
        private val output: OutputStream,
    ) {
        private val writeLock = Any()

        val isClosed: Boolean
            get() = socket.isClosed

        fun sendRawFrame(frame: ByteArray) {
            synchronized(writeLock) {
                if (socket.isClosed) throw IOException("WebSocket 已关闭")
                output.write(frame)
                output.flush()
            }
        }

        fun sendCloseQuietly(statusCode: Int) {
            val payload = byteArrayOf(
                ((statusCode ushr 8) and 0xFF).toByte(),
                (statusCode and 0xFF).toByte(),
            )
            runCatching { sendRawFrame(buildWsFrame(WS_OPCODE_CLOSE, payload)) }
        }

        fun closeQuietly() {
            runCatching { socket.close() }
        }
    }

    private class HttpRequestHead(
        val method: String,
        val path: String,
        val queryParams: Map<String, String>,
        val headers: Map<String, String>,
        val bodyStream: InputStream,
    )

    /**
     * 先消费请求头缓冲区中已预读的剩余字节，再无缝续读底层流且不在 EOF 时提前关闭底层 Socket。
     */
    private class PrefixedInputStream(
        private val prefix: ByteArray,
        private var offset: Int,
        private val end: Int,
        private val tail: InputStream,
    ) : InputStream() {
        override fun read(): Int =
            if (offset < end) prefix[offset++].toInt() and 0xFF else tail.read()

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (offset < end) {
                val count = minOf(len, end - offset)
                prefix.copyInto(b, destinationOffset = off, startIndex = offset, endIndex = offset + count)
                offset += count
                return count
            }
            return tail.read(b, off, len)
        }
    }

    /**
     * 轻量纯 Kotlin RFC 8259 JSON 对象解析器，不依赖 Android `org.json` 存根，确保在纯 JVM 单元测试稳定运行。
     */
    private class JsonObjectParser(private val src: String) {
        private var pos = 0

        fun parseRootObject(): Map<String, Any?>? {
            skipWhitespace()
            if (pos >= src.length || src[pos] != '{') return null
            val obj = parseObject() ?: return null
            skipWhitespace()
            return if (pos == src.length) obj else null
        }

        private fun parseValue(): Any? {
            skipWhitespace()
            if (pos >= src.length) throw IllegalArgumentException("EOF")
            return when (src[pos]) {
                '{' -> parseObject() ?: throw IllegalArgumentException("Bad object")
                '[' -> parseArray() ?: throw IllegalArgumentException("Bad array")
                '"' -> parseString() ?: throw IllegalArgumentException("Bad string")
                't' -> expectLiteral("true", true)
                'f' -> expectLiteral("false", false)
                'n' -> expectLiteral("null", null)
                '-', in '0'..'9' -> parseNumber() ?: throw IllegalArgumentException("Bad number")
                else -> throw IllegalArgumentException("Unexpected char")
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
                val value = try {
                    parseValue()
                } catch (_: IllegalArgumentException) {
                    return null
                }
                map[key] = value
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
                val value = try {
                    parseValue()
                } catch (_: IllegalArgumentException) {
                    return null
                }
                list += value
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
                                    val digit = hexDigit(src[pos + k])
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

        private fun expectLiteral(literal: String, result: Any?): Any? {
            if (!src.startsWith(literal, pos)) throw IllegalArgumentException("Bad literal")
            pos += literal.length
            return result
        }

        private fun parseNumber(): Double? {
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
            if (pos < src.length && src[pos] == '.') {
                pos++
                if (pos >= src.length || src[pos] !in '0'..'9') return null
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                if (pos >= src.length || src[pos] !in '0'..'9') return null
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            return src.substring(start, pos).toDoubleOrNull()?.takeIf { it.isFinite() }
        }

        private fun skipWhitespace() {
            while (pos < src.length) {
                val ch = src[pos]
                if (ch != ' ' && ch != '\t' && ch != '\n' && ch != '\r') break
                pos++
            }
        }
    }

    companion object {
        const val DEFAULT_MAX_UPLOAD_BYTES: Long = 1024L * 1024L * 1024L

        private const val BIND_ALL_HOST = "0.0.0.0"
        private const val LISTEN_BACKLOG = 32
        private const val ACCEPT_TIMEOUT_MS = 1_000
        private const val HTTP_SOCKET_TIMEOUT_MS = 30_000
        private const val MAX_HEADER_BYTES = 32 * 1024
        private const val MAX_PAIR_BODY_BYTES = 8 * 1024
        private const val UPLOAD_BUFFER_BYTES = 64 * 1024
        private const val MAX_WS_PAYLOAD_BYTES = 64 * 1024
        private const val MAX_WS_CLIENTS = 16
        private const val TOKEN_BYTES = 16
        private const val WS_MAGIC_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        private const val HEX_LOWER = "0123456789abcdef"

        private const val WS_OPCODE_CONTINUATION = 0x0
        private const val WS_OPCODE_TEXT = 0x1
        private const val WS_OPCODE_BINARY = 0x2
        private const val WS_OPCODE_CLOSE = 0x8
        private const val WS_OPCODE_PING = 0x9
        private const val WS_OPCODE_PONG = 0xA
        private const val WS_CLOSE_PROTOCOL_ERROR = 1002
        private const val WS_CLOSE_TOO_BIG = 1009

        private val VALID_DATA_OPCODES = setOf(WS_OPCODE_CONTINUATION, WS_OPCODE_TEXT, WS_OPCODE_BINARY)
        private val VALID_CONTROL_OPCODES = setOf(WS_OPCODE_CLOSE, WS_OPCODE_PING, WS_OPCODE_PONG)
        private val ALLOWED_UPLOAD_EXTENSIONS = setOf("apk", "apks", "apkm", "xapk")
        private val EMPTY_BYTES = ByteArray(0)

        private fun mergePreferredHost(
            addresses: List<CompanionInterfaceAddress>,
            preferredHost: String?,
        ): List<CompanionInterfaceAddress> {
            val host = preferredHost?.trim()?.takeIf { it.isNotEmpty() } ?: return addresses
            val existingIdx = addresses.indexOfFirst { it.ip == host }
            return if (existingIdx >= 0) {
                buildList(addresses.size) {
                    add(addresses[existingIdx])
                    addresses.forEachIndexed { idx, item -> if (idx != existingIdx) add(item) }
                }
            } else {
                buildList(addresses.size + 1) {
                    add(CompanionInterfaceAddress(displayName = "LAN ($host)", ip = host))
                    addAll(addresses)
                }
            }
        }

        private fun readHttpRequestHead(rawInput: InputStream, output: OutputStream): HttpRequestHead? {
            val buffer = ByteArray(MAX_HEADER_BYTES)
            var totalRead = 0
            var headerEnd = -1

            while (totalRead < buffer.size) {
                val n = rawInput.read(buffer, totalRead, buffer.size - totalRead)
                if (n < 0) break
                val searchStart = maxOf(0, totalRead - 3)
                totalRead += n
                headerEnd = findHeaderTerminator(buffer, searchStart, totalRead)
                if (headerEnd >= 0) break
            }

            if (headerEnd < 0) {
                if (totalRead == 0) return null
                if (totalRead >= MAX_HEADER_BYTES) {
                    writeJsonError(output, 431, "Request Header Fields Too Large", "headers_too_large", "请求头超过 32 KiB 上限")
                } else {
                    writeJsonError(output, 400, "Bad Request", "malformed_http", "HTTP 请求头不完整")
                }
                return null
            }

            val bodyOffset = headerEnd + 4
            val bodyStream: InputStream = if (bodyOffset < totalRead) {
                PrefixedInputStream(buffer, bodyOffset, totalRead, rawInput)
            } else {
                rawInput
            }

            val headerText = String(buffer, 0, headerEnd, Charsets.ISO_8859_1)
            val lines = headerText.split("\r\n")
            val requestLine = lines.firstOrNull().orEmpty()
            val parsedLine = parseRequestLine(requestLine)
            if (parsedLine == null) {
                writeJsonError(output, 400, "Bad Request", "bad_request_line", "HTTP 请求行无效")
                return null
            }

            val headers = LinkedHashMap<String, String>(lines.size)
            for (i in 1 until lines.size) {
                val line = lines[i]
                if (line.isEmpty()) continue
                val colon = line.indexOf(':')
                if (colon <= 0) {
                    writeJsonError(output, 400, "Bad Request", "bad_header", "HTTP 请求头格式无效")
                    return null
                }
                val name = line.substring(0, colon).trim().lowercase(Locale.ROOT)
                val value = line.substring(colon + 1).trim()
                if (name == "content-length" && headers.containsKey(name) && headers[name] != value) {
                    writeJsonError(output, 400, "Bad Request", "conflicting_content_length", "存在冲突的 Content-Length")
                    return null
                }
                headers[name] = value
            }

            val (method, rawTarget) = parsedLine
            val withoutFragment = rawTarget.substringBefore('#')
            val qIdx = withoutFragment.indexOf('?')
            val path = if (qIdx >= 0) withoutFragment.substring(0, qIdx) else withoutFragment
            val queryString = if (qIdx >= 0) withoutFragment.substring(qIdx + 1) else ""
            val queryParams = parseQueryParams(queryString)
            if (queryParams == null) {
                writeJsonError(output, 400, "Bad Request", "bad_query", "URL 查询参数编码无效")
                return null
            }

            return HttpRequestHead(
                method = method,
                path = path,
                queryParams = queryParams,
                headers = headers,
                bodyStream = bodyStream,
            )
        }

        private fun findHeaderTerminator(buffer: ByteArray, start: Int, limit: Int): Int {
            for (i in start..(limit - 4)) {
                if (buffer[i] == '\r'.code.toByte() &&
                    buffer[i + 1] == '\n'.code.toByte() &&
                    buffer[i + 2] == '\r'.code.toByte() &&
                    buffer[i + 3] == '\n'.code.toByte()
                ) {
                    return i
                }
            }
            return -1
        }

        private fun parseRequestLine(line: String): Pair<String, String>? {
            val firstSpace = line.indexOf(' ')
            if (firstSpace <= 0) return null
            val secondSpace = line.indexOf(' ', firstSpace + 1)
            if (secondSpace <= firstSpace + 1 || line.indexOf(' ', secondSpace + 1) >= 0) return null
            val method = line.substring(0, firstSpace)
            val target = line.substring(firstSpace + 1, secondSpace)
            val version = line.substring(secondSpace + 1)
            if (!target.startsWith('/') || !version.startsWith("HTTP/1.")) return null
            return method to target
        }

        private fun parseQueryParams(query: String): Map<String, String>? {
            if (query.isEmpty()) return emptyMap()
            val result = LinkedHashMap<String, String>()
            for (pair in query.split('&')) {
                if (pair.isEmpty()) continue
                val eqIdx = pair.indexOf('=')
                val rawKey = if (eqIdx >= 0) pair.substring(0, eqIdx) else pair
                val rawVal = if (eqIdx >= 0) pair.substring(eqIdx + 1) else ""
                val key = decodePercentUtf8(rawKey) ?: return null
                val value = decodePercentUtf8(rawVal) ?: return null
                result[key] = value
            }
            return result
        }

        private fun decodePercentUtf8(encoded: String): String? {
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
                    raw[outLen++] = ch.code.toByte()
                    i++
                } else {
                    val utf8 = ch.toString().toByteArray(Charsets.UTF_8)
                    utf8.copyInto(raw, outLen)
                    outLen += utf8.size
                    i++
                }
            }
            return decodeUtf8Strict(raw, 0, outLen)
        }

        private fun decodeUtf8Strict(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size): String? {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            return try {
                decoder.decode(ByteBuffer.wrap(bytes, offset, length)).toString()
            } catch (_: CharacterCodingException) {
                null
            }
        }

        private fun hexDigit(ch: Char): Int = when (ch) {
            in '0'..'9' -> ch - '0'
            in 'a'..'f' -> ch - 'a' + 10
            in 'A'..'F' -> ch - 'A' + 10
            else -> -1
        }

        internal fun sanitizeUploadFileName(rawName: String?): String? {
            if (rawName.isNullOrBlank()) return null
            val baseName = rawName.replace('\\', '/').substringAfterLast('/')
            val cleaned = buildString(baseName.length) {
                for (ch in baseName) {
                    if (ch.code < 0x20 || ch.code == 0x7F) continue
                    if (ch in "<>:\"/\\|?*") continue
                    append(ch)
                }
            }.trim()

            if (cleaned.isEmpty() || cleaned == "." || cleaned == ".." || cleaned.startsWith('.')) {
                return null
            }
            val dotIdx = cleaned.lastIndexOf('.')
            if (dotIdx <= 0 || dotIdx == cleaned.lastIndex) return null
            val ext = cleaned.substring(dotIdx + 1).lowercase(Locale.ROOT)
            if (ext !in ALLOWED_UPLOAD_EXTENSIONS) return null

            val maxNameChars = 120
            return if (cleaned.length <= maxNameChars) {
                cleaned
            } else {
                val maxStem = (maxNameChars - 1 - ext.length).coerceAtLeast(1)
                "${cleaned.substring(0, dotIdx).take(maxStem)}.$ext"
            }
        }

        private fun constantTimeEquals(expected: String, actual: String?): Boolean {
            if (actual == null || expected.isEmpty()) return false
            return MessageDigest.isEqual(
                expected.toByteArray(Charsets.UTF_8),
                actual.toByteArray(Charsets.UTF_8),
            )
        }

        private fun computeWebSocketAccept(key: String): String {
            val source = (key + WS_MAGIC_GUID).toByteArray(Charsets.US_ASCII)
            val digest = MessageDigest.getInstance("SHA-1").digest(source)
            return Base64.getEncoder().encodeToString(digest)
        }

        private fun readExactBytes(input: InputStream, count: Int): ByteArray {
            if (count == 0) return EMPTY_BYTES
            val out = ByteArray(count)
            var offset = 0
            while (offset < count) {
                val n = input.read(out, offset, count - offset)
                if (n < 0) throw EOFException("数据流提前结束：$offset / $count")
                offset += n
            }
            return out
        }

        private fun readLongBigEndian(input: InputStream): Long {
            val bytes = readExactBytes(input, 8)
            var result = 0L
            for (b in bytes) {
                result = (result shl 8) or (b.toLong() and 0xFFL)
            }
            return result
        }

        private fun buildWsFrame(opcode: Int, payload: ByteArray): ByteArray {
            val len = payload.size
            val headerSize = when {
                len <= 125 -> 2
                len <= 0xFFFF -> 4
                else -> 10
            }
            val frame = ByteArray(headerSize + len)
            frame[0] = (0x80 or (opcode and 0x0F)).toByte()
            when {
                len <= 125 -> frame[1] = len.toByte()
                len <= 0xFFFF -> {
                    frame[1] = 126.toByte()
                    frame[2] = ((len ushr 8) and 0xFF).toByte()
                    frame[3] = (len and 0xFF).toByte()
                }
                else -> {
                    frame[1] = 127.toByte()
                    val len64 = len.toLong()
                    for (i in 0 until 8) {
                        frame[2 + i] = ((len64 ushr ((7 - i) * 8)) and 0xFFL).toByte()
                    }
                }
            }
            if (len > 0) {
                payload.copyInto(frame, headerSize)
            }
            return frame
        }

        private fun parseJsonObject(raw: String): Map<String, Any?>? =
            JsonObjectParser(raw).parseRootObject()

        private fun Map<String, Any?>.optString(key: String): String? =
            this[key] as? String

        private fun Map<String, Any?>.optBoolean(key: String): Boolean =
            this[key] as? Boolean ?: false

        private fun Map<String, Any?>.optFiniteFloat(key: String, defaultValue: Float? = null): Float? {
            if (!containsKey(key) || this[key] == null) return defaultValue
            val number = this[key] as? Number ?: return null
            val f = number.toDouble().toFloat()
            return if (f.isFinite()) f else null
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

        private fun StringBuilder.appendStateObject(state: CompanionTvState) {
            append("{\"mode\":")
            appendJsonString(state.mode.wireValue)
            append(",\"title\":")
            appendJsonString(state.title)
            append(",\"url\":")
            appendJsonString(state.url)
            append(",\"editableFocused\":")
            append(state.editableFocused)
            append(",\"editableLabel\":")
            appendJsonString(state.editableLabel)
            append(",\"editableValue\":")
            appendJsonString(state.editableValue)
            append('}')
        }

        private fun encodePairResponseJson(
            token: String,
            mode: CompanionMode,
            state: CompanionTvState,
        ): String = buildString(256) {
            append("{\"token\":")
            appendJsonString(token)
            append(",\"mode\":")
            appendJsonString(mode.wireValue)
            append(",\"state\":")
            appendStateObject(state)
            append('}')
        }

        private fun encodeStateResponseJson(
            mode: CompanionMode,
            state: CompanionTvState,
        ): String = buildString(256) {
            append("{\"mode\":")
            appendJsonString(mode.wireValue)
            append(",\"state\":")
            appendStateObject(state)
            append('}')
        }

        private fun encodeUploadResponseJson(fileName: String, sizeBytes: Long): String = buildString(128) {
            append("{\"ok\":true,\"fileName\":")
            appendJsonString(fileName)
            append(",\"sizeBytes\":")
            append(sizeBytes)
            append('}')
        }

        private fun encodeTvStateMessage(state: CompanionTvState): String = buildString(320) {
            append("{\"type\":\"tv_state\",\"mode\":")
            appendJsonString(state.mode.wireValue)
            append(",\"title\":")
            appendJsonString(state.title)
            append(",\"url\":")
            appendJsonString(state.url)
            append(",\"editableFocused\":")
            append(state.editableFocused)
            append(",\"editableLabel\":")
            appendJsonString(state.editableLabel)
            append(",\"editableValue\":")
            appendJsonString(state.editableValue)
            append(",\"state\":")
            appendStateObject(state)
            append('}')
        }

        private fun encodeErrorJson(code: String, message: String): String = buildString(96) {
            append("{\"error\":")
            appendJsonString(code)
            append(",\"message\":")
            appendJsonString(message)
            append('}')
        }

        private fun writeHtmlResponse(output: OutputStream, html: ByteArray) {
            val headers = buildString(192) {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: text/html; charset=utf-8\r\n")
                append("Content-Length: ").append(html.size).append("\r\n")
                append("X-Content-Type-Options: nosniff\r\n")
                append("Cache-Control: no-store\r\n")
                append("Connection: close\r\n")
                append("\r\n")
            }
            output.write(headers.toByteArray(Charsets.US_ASCII))
            output.write(html)
            output.flush()
        }

        private fun writeJsonResponse(output: OutputStream, status: Int, reason: String, json: String) {
            val body = json.toByteArray(Charsets.UTF_8)
            val headers = buildString(192) {
                append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
                append("Content-Type: application/json; charset=utf-8\r\n")
                append("Content-Length: ").append(body.size).append("\r\n")
                append("X-Content-Type-Options: nosniff\r\n")
                append("Cache-Control: no-store\r\n")
                append("Connection: close\r\n")
                append("\r\n")
            }
            output.write(headers.toByteArray(Charsets.US_ASCII))
            output.write(body)
            output.flush()
        }

        private fun writeJsonError(
            output: OutputStream,
            status: Int,
            reason: String,
            code: String,
            message: String,
        ) {
            writeJsonResponse(output, status, reason, encodeErrorJson(code, message))
        }

        private fun writeMethodNotAllowed(output: OutputStream, allow: String) {
            val body = encodeErrorJson("method_not_allowed", "不支持该 HTTP 方法").toByteArray(Charsets.UTF_8)
            val headers = buildString(192) {
                append("HTTP/1.1 405 Method Not Allowed\r\n")
                append("Content-Type: application/json; charset=utf-8\r\n")
                append("Content-Length: ").append(body.size).append("\r\n")
                append("Allow: ").append(allow).append("\r\n")
                append("X-Content-Type-Options: nosniff\r\n")
                append("Cache-Control: no-store\r\n")
                append("Connection: close\r\n")
                append("\r\n")
            }
            output.write(headers.toByteArray(Charsets.US_ASCII))
            output.write(body)
            output.flush()
        }
    }
}
