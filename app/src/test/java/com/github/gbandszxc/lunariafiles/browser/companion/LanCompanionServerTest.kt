package com.github.gbandszxc.lunariafiles.browser.companion

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.security.MessageDigest
import java.util.Base64
import kotlin.io.path.createTempDirectory
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LanCompanionServerTest {
    private val tempRoot = createTempDirectory("lunaria-companion-test-").toFile()
    private val servers = mutableListOf<LanCompanionServer>()

    @AfterTest
    fun tearDown() {
        servers.forEach { runCatching { it.stop() } }
        servers.clear()
        tempRoot.deleteRecursively()
    }

    private fun newServer(
        html: ByteArray = "<!doctype html><html><body>Lunaria Companion</body></html>".toByteArray(Charsets.UTF_8),
        modeProvider: () -> CompanionMode = { CompanionMode.Full },
        tvStateProvider: () -> CompanionTvState = {
            CompanionTvState(
                mode = modeProvider(),
                title = "测试页面",
                url = "https://example.com/watch",
                editableFocused = true,
                editableLabel = "搜索框",
                editableValue = "hello",
            )
        },
        maxUploadBytes: Long = 1024L * 1024L,
    ): LanCompanionServer {
        val uploadDir = File(tempRoot, "uploads-${servers.size}").apply { mkdirs() }
        return LanCompanionServer(
            uploadDir = uploadDir,
            companionHtmlProvider = { html },
            modeProvider = modeProvider,
            tvStateProvider = tvStateProvider,
            maxUploadBytes = maxUploadBytes,
        ).also { servers += it }
    }

    @Test
    fun `unauthenticated endpoints all return 401`() {
        val server = newServer()
        val snap = server.start(preferredHost = "127.0.0.1")
        assertTrue(snap.running)
        assertTrue(snap.port > 0)
        assertTrue(Regex("^[0-9a-f]{32}$").matches(snap.sessionToken))
        assertTrue(Regex("^[0-9]{6}$").matches(snap.pinCode))

        val pairWrongToken = httpRequest("GET", "http://127.0.0.1:${snap.port}/pair?t=wrong")
        assertEquals(401, pairWrongToken.status)

        val wrongPin = if (snap.pinCode == "000000") "999999" else "000000"
        val apiPairWrongPin = httpRequest(
            method = "POST",
            url = "http://127.0.0.1:${snap.port}/api/pair",
            body = """{"pin":"$wrongPin"}""".toByteArray(Charsets.UTF_8),
            contentType = "application/json",
        )
        assertEquals(401, apiPairWrongPin.status)

        val stateMissingToken = httpRequest("GET", "http://127.0.0.1:${snap.port}/api/state")
        assertEquals(401, stateMissingToken.status)

        val stateWrongToken = httpRequest(
            method = "GET",
            url = "http://127.0.0.1:${snap.port}/api/state",
            headers = mapOf("X-Companion-Token" to "bad-token"),
        )
        assertEquals(401, stateWrongToken.status)

        val uploadNoToken = httpRequest(
            method = "POST",
            url = "http://127.0.0.1:${snap.port}/api/upload?name=app.apk",
            body = byteArrayOf(1, 2, 3),
        )
        assertEquals(401, uploadNoToken.status)

        val wsNoToken = rawHttpRequest(
            snap.port,
            "GET /ws HTTP/1.1\r\nHost: 127.0.0.1\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n\r\n",
        )
        assertEquals(401, wsNoToken.status)

        val wsWrongToken = rawHttpRequest(
            snap.port,
            "GET /ws?t=wrong HTTP/1.1\r\nHost: 127.0.0.1\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n\r\n",
        )
        assertEquals(401, wsWrongToken.status)
    }

    @Test
    fun `root pair and state endpoints enforce auth and return expected payloads`() {
        val html = "<!doctype html><html><body>Companion UI</body></html>".toByteArray(Charsets.UTF_8)
        val server = newServer(
            html = html,
            modeProvider = { CompanionMode.WebViewUploadOnly },
            tvStateProvider = {
                CompanionTvState(
                    mode = CompanionMode.WebViewUploadOnly,
                    title = "本地 HTML",
                    url = "http://127.0.0.1:9999/book.html",
                    editableFocused = false,
                    editableLabel = "",
                    editableValue = "",
                )
            },
        )
        val snap = server.start(preferredHost = "127.0.0.1")
        assertEquals("http://127.0.0.1:${snap.port}/pair?t=${snap.sessionToken}", snap.pairUrlFor("127.0.0.1"))
        assertEquals("http://127.0.0.1:${snap.port}", snap.baseUrlFor("127.0.0.1"))

        val rootResp = httpRequest("GET", "http://127.0.0.1:${snap.port}/")
        assertEquals(200, rootResp.status)
        assertEquals("text/html; charset=utf-8", rootResp.header("Content-Type"))
        assertEquals("no-store", rootResp.header("Cache-Control"))
        assertContentEquals(html, rootResp.body)
        val rootBodyText = rootResp.body.toString(Charsets.UTF_8)
        assertFalse(rootBodyText.contains(snap.sessionToken))
        assertFalse(rootBodyText.contains(snap.pinCode))

        val pairPageResp = httpRequest("GET", snap.pairUrlFor("127.0.0.1"))
        assertEquals(200, pairPageResp.status)
        assertContentEquals(html, pairPageResp.body)

        // 同时验证 headers 与 body 同一 TCP 包到达时，POST /api/pair 不会丢失 body 首字节。
        val pairBody = """{"pin":"${snap.pinCode}"}"""
        val rawPairResp = rawHttpRequest(
            snap.port,
            "POST /api/pair HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Type: application/json\r\nContent-Length: ${pairBody.toByteArray(Charsets.UTF_8).size}\r\nConnection: close\r\n\r\n$pairBody",
        )
        assertEquals(200, rawPairResp.status)
        val pairJson = rawPairResp.body.toString(Charsets.UTF_8)
        assertTrue(pairJson.contains(""""token":"${snap.sessionToken}""""), pairJson)
        assertTrue(pairJson.contains(""""mode":"upload_only""""), pairJson)
        assertTrue(pairJson.contains(""""title":"本地 HTML""""), pairJson)

        val stateResp = httpRequest(
            method = "GET",
            url = "http://127.0.0.1:${snap.port}/api/state",
            headers = mapOf("X-Companion-Token" to snap.sessionToken),
        )
        assertEquals(200, stateResp.status)
        val stateJson = stateResp.body.toString(Charsets.UTF_8)
        assertTrue(stateJson.contains(""""mode":"upload_only""""), stateJson)
        assertTrue(stateJson.contains(""""url":"http://127.0.0.1:9999/book.html""""), stateJson)

        val unknownResp = httpRequest("GET", "http://127.0.0.1:${snap.port}/not-found")
        assertEquals(404, unknownResp.status)
    }

    @Test
    fun `raw tcp rfc6455 websocket handles handshake state broadcast extended frames ping pong and commands`() = runBlocking {
        val server = newServer(
            tvStateProvider = {
                CompanionTvState(
                    mode = CompanionMode.Full,
                    title = "初始标题",
                    url = "https://lunaria.test/",
                    editableFocused = true,
                    editableLabel = "地址栏",
                    editableValue = "https://lunaria.test/",
                )
            },
        )
        val snap = server.start(preferredHost = "127.0.0.1")

        // 先验证缺少 Sec-WebSocket-Key 时返回 400。
        val missingKeyResp = rawHttpRequest(
            snap.port,
            "GET /ws?t=${snap.sessionToken} HTTP/1.1\r\nHost: 127.0.0.1\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n\r\n",
        )
        assertEquals(400, missingKeyResp.status)

        val collectedCommands = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(5_000) {
                server.commands.take(7).toList()
            }
        }

        val wsKeyBytes = ByteArray(16).also { Random.Default.nextBytes(it) }
        val wsKey = Base64.getEncoder().encodeToString(wsKeyBytes)
        val expectedAccept = Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-1")
                .digest((wsKey + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.US_ASCII)),
        )

        Socket().use { socket ->
            socket.soTimeout = 5_000
            socket.connect(InetSocketAddress("127.0.0.1", snap.port), 3_000)
            val input = socket.getInputStream()
            val output = socket.getOutputStream()

            val upgradeReq = buildString {
                append("GET /ws?t=${snap.sessionToken} HTTP/1.1\r\n")
                append("Host: 127.0.0.1:${snap.port}\r\n")
                append("Upgrade: websocket\r\n")
                append("Connection: Upgrade\r\n")
                append("Sec-WebSocket-Key: $wsKey\r\n")
                append("Sec-WebSocket-Version: 13\r\n")
                append("\r\n")
            }
            output.write(upgradeReq.toByteArray(Charsets.US_ASCII))
            output.flush()

            val handshakeResp = readHttpHeadersFromSocket(input)
            assertTrue(handshakeResp.startsWith("HTTP/1.1 101 Switching Protocols"), handshakeResp)
            assertTrue(handshakeResp.contains("Sec-WebSocket-Accept: $expectedAccept"), handshakeResp)

            // 1. 收到服务端主动推送的初始 tv_state 文本帧（无掩码 0x81）。
            val initialFrame = readWsFrame(input)
            assertTrue(initialFrame.fin)
            assertFalse(initialFrame.masked)
            assertEquals(0x1, initialFrame.opcode)
            val initialText = initialFrame.payload.toString(Charsets.UTF_8)
            assertTrue(initialText.contains(""""type":"tv_state""""), initialText)
            assertTrue(initialText.contains(""""title":"初始标题""""), initialText)
            assertTrue(awaitCondition { server.snapshot.value.connectedClients == 1 })

            // 2. 服务端 broadcastTvState 广播更新。
            server.broadcastTvState(
                CompanionTvState(
                    mode = CompanionMode.Full,
                    title = "新页面",
                    url = "https://lunaria.test/next",
                    editableFocused = false,
                ),
            )
            val broadcastFrame = readWsFrame(input)
            assertEquals(0x1, broadcastFrame.opcode)
            assertFalse(broadcastFrame.masked)
            val broadcastText = broadcastFrame.payload.toString(Charsets.UTF_8)
            assertTrue(broadcastText.contains(""""title":"新页面""""), broadcastText)
            assertTrue(broadcastText.contains(""""url":"https://lunaria.test/next""""), broadcastText)

            // 3. 发送 RFC 6455 控制帧 ping (0x9)，验证服务端返回相同载荷的 pong (0xA)。
            val pingPayload = byteArrayOf(0x12, 0x34, 0x56, 0x78)
            writeMaskedWsFrame(output, opcode = 0x9, fin = true, payload = pingPayload)
            val pongControlFrame = readWsFrame(input)
            assertEquals(0xA, pongControlFrame.opcode)
            assertContentEquals(pingPayload, pongControlFrame.payload)

            // 4. 发送应用层 JSON ping，验证服务端返回 {"type":"pong"}。
            writeMaskedTextFrame(output, """{"type":"ping"}""")
            val appPongFrame = readWsFrame(input)
            assertEquals(0x1, appPongFrame.opcode)
            assertEquals("""{"type":"pong"}""", appPongFrame.payload.toString(Charsets.UTF_8))

            // 5. 发送各类控制指令：open_url, input_text, touchpad_move, remote_key, touchpad_click, touchpad_scroll。
            writeMaskedTextFrame(output, """{"type":"open_url","url":"https://example.org/a","newTab":true}""")
            writeMaskedTextFrame(output, """{"type":"input_text","text":"短文本","submit":false}""")
            writeMaskedTextFrame(output, """{"type":"touchpad_move","dx":12.5,"dy":-7.25}""")
            writeMaskedTextFrame(output, """{"type":"remote_key","key":"BACK"}""")
            writeMaskedTextFrame(output, """{"type":"touchpad_click"}""")
            writeMaskedTextFrame(output, """{"type":"touchpad_scroll","dx":0,"dy":180.5}""")

            // 6. 发送超过 125 字节的 126-扩展长度掩码文本帧（分片发送：FIN=0 + FIN=1 continuation）。
            val longInput = "A".repeat(180)
            val longJsonBytes = """{"type":"input_text","text":"$longInput","submit":true}""".toByteArray(Charsets.UTF_8)
            assertTrue(longJsonBytes.size > 125)
            val splitAt = 130
            writeMaskedWsFrame(output, opcode = 0x1, fin = false, payload = longJsonBytes.copyOfRange(0, splitAt))
            writeMaskedWsFrame(output, opcode = 0x0, fin = true, payload = longJsonBytes.copyOfRange(splitAt, longJsonBytes.size))

            val cmds = collectedCommands.await()
            assertEquals(
                listOf(
                    CompanionCommand.OpenUrl("https://example.org/a", newTab = true),
                    CompanionCommand.InputText("短文本", submit = false),
                    CompanionCommand.TouchpadMove(12.5f, -7.25f),
                    CompanionCommand.RemoteKey("BACK"),
                    CompanionCommand.TouchpadClick,
                    CompanionCommand.TouchpadScroll(0f, 180.5f),
                    CompanionCommand.InputText(longInput, submit = true),
                ),
                cmds,
            )

            // 7. 发送客户端 Close 帧 (0x8)，验证服务端回复 Close 帧并回收连接计数。
            writeMaskedWsFrame(output, opcode = 0x8, fin = true, payload = byteArrayOf(0x03, 0xE8.toByte()))
            val closeReply = readWsFrame(input)
            assertEquals(0x8, closeReply.opcode)
        }

        assertTrue(awaitCondition { server.snapshot.value.connectedClients == 0 })
    }

    @Test
    fun `streaming upload writes exact apk bytes and rejects invalid extension or oversized body`() = runBlocking {
        val maxBytes = 64 * 1024L
        val server = newServer(maxUploadBytes = maxBytes)
        val snap = server.start(preferredHost = "127.0.0.1")

        // 1. 拒绝非安装包扩展名（返回 400）。
        val badExtResp = httpRequest(
            method = "POST",
            url = "http://127.0.0.1:${snap.port}/api/upload?t=${snap.sessionToken}&name=notes.txt",
            body = "hello".toByteArray(Charsets.UTF_8),
        )
        assertEquals(400, badExtResp.status)

        // 2. 拒绝超过 maxUploadBytes 的请求（返回 413）。
        val oversizedResp = rawHttpRequest(
            snap.port,
            "POST /api/upload?t=${snap.sessionToken}&name=huge.apk HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Length: ${maxBytes + 1}\r\nConnection: close\r\n\r\n",
        )
        assertEquals(413, oversizedResp.status)

        // 3. 拒绝缺少 Content-Length 的请求（返回 411）。
        val noLengthResp = rawHttpRequest(
            snap.port,
            "POST /api/upload?t=${snap.sessionToken}&name=nolength.apk HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n",
        )
        assertEquals(411, noLengthResp.status)

        // 4. 分块流式上传 APK（首块随 HTTP 头同包送达，其余分多块写出），校验逐字节一致及 UploadedPackage 事件。
        val payload = ByteArray(48 * 1024 + 137) { idx -> ((idx * 31 + 7) and 0xFF).toByte() }
        val uploadedCmdDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(5_000) {
                server.commands.take(1).toList().single()
            }
        }

        val uploadRespText = Socket().use { socket ->
            socket.soTimeout = 5_000
            socket.connect(InetSocketAddress("127.0.0.1", snap.port), 3_000)
            val output = socket.getOutputStream()
            val headers = buildString {
                append("POST /api/upload?t=${snap.sessionToken}&name=..%2F..%2Flunaria%20tv.apk HTTP/1.1\r\n")
                append("Host: 127.0.0.1:${snap.port}\r\n")
                append("Content-Length: ${payload.size}\r\n")
                append("Connection: close\r\n")
                append("\r\n")
            }.toByteArray(Charsets.US_ASCII)

            val firstChunkLen = 256
            output.write(headers + payload.copyOfRange(0, firstChunkLen))
            output.flush()

            var offset = firstChunkLen
            while (offset < payload.size) {
                val end = minOf(offset + 4096, payload.size)
                output.write(payload, offset, end - offset)
                output.flush()
                offset = end
            }

            val rawReply = socket.getInputStream().readBytes()
            val replyText = rawReply.toString(Charsets.UTF_8)
            assertTrue(replyText.startsWith("HTTP/1.1 200 OK"), replyText)
            replyText.substringAfter("\r\n\r\n")
        }

        assertTrue(uploadRespText.contains(""""ok":true"""), uploadRespText)
        assertTrue(uploadRespText.contains(""""fileName":"lunaria tv.apk""""), uploadRespText)
        assertTrue(uploadRespText.contains(""""sizeBytes":${payload.size}"""), uploadRespText)

        val cmd = uploadedCmdDeferred.await() as CompanionCommand.UploadedPackage
        assertEquals("lunaria tv.apk", cmd.fileName)
        assertEquals(payload.size.toLong(), cmd.sizeBytes)
        assertTrue(cmd.file.exists())
        assertContentEquals(payload, cmd.file.readBytes())

        // 上传结束后快照应清理活跃上传进度。
        assertTrue(awaitCondition {
            server.snapshot.value.uploadFileName == null && server.snapshot.value.uploadProgressPercent == null
        })

        // 5. 上传流提前截断时应返回 400 且清理半成品临时文件。
        val uploadDir = cmd.file.parentFile!!
        val filesBefore = uploadDir.listFiles()?.size ?: 0
        Socket().use { socket ->
            socket.soTimeout = 3_000
            socket.connect(InetSocketAddress("127.0.0.1", snap.port), 3_000)
            val truncatedHeaders = buildString {
                append("POST /api/upload?t=${snap.sessionToken}&name=broken.xapk HTTP/1.1\r\n")
                append("Host: 127.0.0.1:${snap.port}\r\n")
                append("Content-Length: 4096\r\n")
                append("Connection: close\r\n")
                append("\r\n")
            }.toByteArray(Charsets.US_ASCII)
            socket.getOutputStream().apply {
                write(truncatedHeaders + byteArrayOf(1, 2, 3, 4))
                flush()
            }
            socket.shutdownOutput()
            val reply = socket.getInputStream().readBytes().toString(Charsets.ISO_8859_1)
            assertTrue(
                reply.startsWith("HTTP/1.1 400"),
                "期望 400 响应，实际=[$reply], filesAfter=${uploadDir.listFiles()?.map { it.name }}",
            )
        }
        assertEquals(filesBefore, uploadDir.listFiles()?.size ?: 0)
    }

    @Test
    fun `pipelined websocket frame after upgrade and oversized headers 431 behave correctly`() = runBlocking {
        val server = newServer()
        val snap = server.start(preferredHost = "127.0.0.1")

        // 超过 32 KiB 的请求头应返回 431。
        val hugeHeaderValue = "X".repeat(33 * 1024)
        val oversizedHeaderResp = rawHttpRequest(
            snap.port,
            "GET / HTTP/1.1\r\nHost: 127.0.0.1\r\nX-Pad: $hugeHeaderValue\r\n\r\n",
        )
        assertEquals(431, oversizedHeaderResp.status)

        // 验证 Upgrade 头与首帧 WebSocket 数据在同一 TCP 报文到达时不会丢失首字节，同时验证 127 (64-bit) 帧长度。
        val cmdsDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(5_000) {
                server.commands.take(2).toList()
            }
        }
        val wsKey = Base64.getEncoder().encodeToString(ByteArray(16) { it.toByte() })
        val upgradeBytes = buildString {
            append("GET /ws HTTP/1.1\r\n")
            append("Host: 127.0.0.1:${snap.port}\r\n")
            append("X-Companion-Token: ${snap.sessionToken}\r\n")
            append("Upgrade: websocket\r\n")
            append("Connection: Upgrade\r\n")
            append("Sec-WebSocket-Key: $wsKey\r\n")
            append("Sec-WebSocket-Version: 13\r\n")
            append("\r\n")
        }.toByteArray(Charsets.US_ASCII)
        val immediateFrame = encodeMaskedWsFrameBytes(
            opcode = 0x1,
            fin = true,
            payload = """{"type":"open_url","url":"https://pipelined.test/"}""".toByteArray(Charsets.UTF_8),
        )

        Socket().use { socket ->
            socket.soTimeout = 5_000
            socket.connect(InetSocketAddress("127.0.0.1", snap.port), 3_000)
            val output = socket.getOutputStream()
            val input = socket.getInputStream()

            output.write(upgradeBytes + immediateFrame)
            output.flush()

            val handshake = readHttpHeadersFromSocket(input)
            assertTrue(handshake.startsWith("HTTP/1.1 101"), handshake)
            val initialStateFrame = readWsFrame(input)
            assertEquals(0x1, initialStateFrame.opcode)

            // 显式使用 64-bit 扩展长度（len7 = 127）发送命令帧。
            val longKeyPayload = """{"type":"remote_key","key":"HOME"}""".toByteArray(Charsets.UTF_8)
            writeMaskedWsFrame64(output, opcode = 0x1, payload = longKeyPayload)

            val cmds = cmdsDeferred.await()
            assertEquals(
                listOf(
                    CompanionCommand.OpenUrl("https://pipelined.test/", newTab = false),
                    CompanionCommand.RemoteKey("HOME"),
                ),
                cmds,
            )
        }
    }

    @Test
    fun `enumerateLanIpv4Addresses filters loopback and returns valid ipv4 addresses`() {
        val addresses = enumerateLanIpv4Addresses()
        addresses.forEach { entry ->
            assertFalse(entry.ip.startsWith("127."), "不应包含回环地址：${entry.ip}")
            assertFalse(entry.ip.startsWith("169.254."), "不应包含链路本地地址：${entry.ip}")
            assertTrue(entry.displayName.contains(entry.ip), "显示名称应包含 IP：${entry.displayName}")
        }
    }

    @Test
    fun `start is idempotent and stop resets snapshot`() {
        val server = newServer()
        val first = server.start(preferredHost = "127.0.0.1")
        val second = server.start(preferredHost = "127.0.0.1")
        assertEquals(first, second)
        assertNotEquals(0, first.port)

        server.stop()
        val stopped = server.snapshot.value
        assertFalse(stopped.running)
        assertEquals(0, stopped.port)
        assertEquals("", stopped.sessionToken)
        assertEquals("", stopped.pinCode)
        assertEquals(0, stopped.connectedClients)
        assertNull(stopped.uploadFileName)
    }

    private data class HttpTestResponse(
        val status: Int,
        val headers: Map<String, String>,
        val body: ByteArray,
    ) {
        fun header(name: String): String? = headers[name.lowercase()]
    }

    private fun httpRequest(
        method: String,
        url: String,
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
        contentType: String? = null,
    ): HttpTestResponse {
        val conn = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 3_000
            readTimeout = 3_000
            instanceFollowRedirects = false
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            if (contentType != null) {
                setRequestProperty("Content-Type", contentType)
            }
            if (body != null) {
                doOutput = true
                setFixedLengthStreamingMode(body.size)
            }
        }
        try {
            if (body != null) {
                conn.outputStream.use { it.write(body) }
            }
            val status = conn.responseCode
            val stream = if (status in 200..399) conn.inputStream else conn.errorStream
            val respBody = stream?.use { it.readBytes() } ?: ByteArray(0)
            val respHeaders = LinkedHashMap<String, String>()
            conn.headerFields.forEach { (k, v) ->
                if (k != null && v.isNotEmpty()) {
                    respHeaders[k.lowercase()] = v.last()
                }
            }
            return HttpTestResponse(status, respHeaders, respBody)
        } finally {
            conn.disconnect()
        }
    }

    private fun rawHttpRequest(port: Int, rawRequest: String): HttpTestResponse {
        Socket().use { socket ->
            socket.soTimeout = 3_000
            socket.connect(InetSocketAddress("127.0.0.1", port), 3_000)
            socket.getOutputStream().apply {
                write(rawRequest.toByteArray(Charsets.UTF_8))
                flush()
            }
            val bytes = socket.getInputStream().readBytes()
            val text = bytes.toString(Charsets.ISO_8859_1)
            val splitIdx = text.indexOf("\r\n\r\n")
            val headText = if (splitIdx >= 0) text.substring(0, splitIdx) else text
            val bodyBytes = if (splitIdx >= 0) bytes.copyOfRange(splitIdx + 4, bytes.size) else ByteArray(0)
            val lines = headText.split("\r\n")
            val status = lines.firstOrNull()?.split(' ')?.getOrNull(1)?.toIntOrNull() ?: -1
            val respHeaders = LinkedHashMap<String, String>()
            for (i in 1 until lines.size) {
                val colon = lines[i].indexOf(':')
                if (colon > 0) {
                    respHeaders[lines[i].substring(0, colon).trim().lowercase()] =
                        lines[i].substring(colon + 1).trim()
                }
            }
            return HttpTestResponse(status, respHeaders, bodyBytes)
        }
    }

    private fun readHttpHeadersFromSocket(input: InputStream): String {
        val out = ByteArrayOutputStream()
        var matched = 0
        while (true) {
            val b = input.read()
            if (b < 0) throw EOFException("等待 HTTP 响应头时连接提前关闭")
            out.write(b)
            matched = when {
                (matched == 0 || matched == 2) && b == '\r'.code -> matched + 1
                (matched == 1 || matched == 3) && b == '\n'.code -> matched + 1
                b == '\r'.code -> 1
                else -> 0
            }
            if (matched == 4) break
        }
        return out.toByteArray().toString(Charsets.ISO_8859_1)
    }

    private data class WsFrame(
        val fin: Boolean,
        val opcode: Int,
        val masked: Boolean,
        val payload: ByteArray,
    )

    private fun readWsFrame(input: InputStream): WsFrame {
        val b0 = input.read()
        val b1 = input.read()
        if (b0 < 0 || b1 < 0) throw EOFException("WebSocket 帧头不完整")
        val fin = (b0 and 0x80) != 0
        val opcode = b0 and 0x0F
        val masked = (b1 and 0x80) != 0
        val len7 = b1 and 0x7F
        val len = when (len7) {
            in 0..125 -> len7
            126 -> ((readByte(input) shl 8) or readByte(input))
            else -> {
                var acc = 0L
                repeat(8) { acc = (acc shl 8) or readByte(input).toLong() }
                acc.toInt()
            }
        }
        val maskKey = if (masked) ByteArray(4) { readByte(input).toByte() } else null
        val payload = ByteArray(len)
        var off = 0
        while (off < len) {
            val n = input.read(payload, off, len - off)
            if (n < 0) throw EOFException("WebSocket 帧载荷不完整")
            off += n
        }
        if (maskKey != null) {
            for (i in payload.indices) {
                payload[i] = (payload[i].toInt() xor (maskKey[i and 3].toInt() and 0xFF)).toByte()
            }
        }
        return WsFrame(fin, opcode, masked, payload)
    }

    private fun writeMaskedTextFrame(output: OutputStream, text: String) {
        writeMaskedWsFrame(output, opcode = 0x1, fin = true, payload = text.toByteArray(Charsets.UTF_8))
    }

    private fun writeMaskedWsFrame(output: OutputStream, opcode: Int, fin: Boolean, payload: ByteArray) {
        output.write(encodeMaskedWsFrameBytes(opcode, fin, payload))
        output.flush()
    }

    private fun encodeMaskedWsFrameBytes(opcode: Int, fin: Boolean, payload: ByteArray): ByteArray {
        val maskKey = Random.Default.nextBytes(4)
        val out = ByteArrayOutputStream(payload.size + 14)
        out.write((if (fin) 0x80 else 0x00) or (opcode and 0x0F))
        val len = payload.size
        when {
            len <= 125 -> out.write(0x80 or len)
            len <= 0xFFFF -> {
                out.write(0x80 or 126)
                out.write((len ushr 8) and 0xFF)
                out.write(len and 0xFF)
            }
            else -> {
                out.write(0x80 or 127)
                val len64 = len.toLong()
                for (i in 0 until 8) {
                    out.write(((len64 ushr ((7 - i) * 8)) and 0xFFL).toInt())
                }
            }
        }
        out.write(maskKey)
        for (i in payload.indices) {
            out.write((payload[i].toInt() xor (maskKey[i and 3].toInt() and 0xFF)) and 0xFF)
        }
        return out.toByteArray()
    }

    private fun writeMaskedWsFrame64(output: OutputStream, opcode: Int, payload: ByteArray) {
        val maskKey = Random.Default.nextBytes(4)
        val out = ByteArrayOutputStream(payload.size + 14)
        out.write(0x80 or (opcode and 0x0F))
        out.write(0x80 or 127)
        val len64 = payload.size.toLong()
        for (i in 0 until 8) {
            out.write(((len64 ushr ((7 - i) * 8)) and 0xFFL).toInt())
        }
        out.write(maskKey)
        for (i in payload.indices) {
            out.write((payload[i].toInt() xor (maskKey[i and 3].toInt() and 0xFF)) and 0xFF)
        }
        output.write(out.toByteArray())
        output.flush()
    }

    private fun readByte(input: InputStream): Int {
        val b = input.read()
        if (b < 0) throw EOFException("流提前结束")
        return b
    }

    private suspend fun <T> awaitCondition(timeoutMs: Long = 3_000, predicate: () -> T?): T {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val v = predicate()
            if (v != null && v != false) return v
            kotlinx.coroutines.delay(15)
        }
        error("等待条件在 ${timeoutMs}ms 内超时")
    }
}
