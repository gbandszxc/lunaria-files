package com.github.gbandszxc.lunariafiles.browser

import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileSource
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.hierynomus.mserref.NtStatus
import com.hierynomus.mssmb2.SMB2MessageCommandCode.SMB2_READ
import com.hierynomus.mssmb2.SMBApiException
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URI
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LocalHtmlProxyServerTest {
    private val tempRoot = createTempDirectory("lunaria-html-proxy-").toFile()

    @AfterTest
    fun tearDown() {
        LocalHtmlProxyServer.close()
        tempRoot.deleteRecursively()
    }

    @Test
    fun `single html and relative assets with query string serve exact bytes and content types`() {
        val siteDir = File(tempRoot, "site").apply { mkdirs() }
        val subDir = File(siteDir, "sub").apply { mkdirs() }
        val htmlBytes = """
            <!doctype html>
            <html>
            <head>
              <link rel="stylesheet" href="./style.css">
              <script src="./app.js?v=123"></script>
            </head>
            <body><img src="./sub/img.png"></body>
            </html>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val cssBytes = "body { color: #e2e8f0; }\n".toByteArray(Charsets.UTF_8)
        val jsBytes = "console.log('lunaria');\n".toByteArray(Charsets.UTF_8)
        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x01, 0x02, 0x7F)
        val extraAssets = mapOf(
            "page.xhtml" to ("<html/>".toByteArray() to "text/html; charset=utf-8"),
            "mod.mjs" to ("export default 1;".toByteArray() to "application/javascript; charset=utf-8"),
            "data.json" to ("{}".toByteArray() to "application/json; charset=utf-8"),
            "app.js.map" to ("{}".toByteArray() to "application/json; charset=utf-8"),
            "icon.svg" to ("<svg/>".toByteArray() to "image/svg+xml"),
            "photo.jfif" to (byteArrayOf(1, 2, 3) to "image/jpeg"),
            "anim.webp" to (byteArrayOf(4, 5, 6) to "image/webp"),
            "fav.ico" to (byteArrayOf(7, 8) to "image/x-icon"),
            "font.woff2" to (byteArrayOf(9, 10) to "font/woff2"),
            "font.otf" to (byteArrayOf(11, 12) to "font/otf"),
            "clip.webm" to (byteArrayOf(13, 14) to "video/webm"),
            "sound.wav" to (byteArrayOf(15, 16) to "audio/wav"),
            "notes.md" to ("# Hi".toByteArray() to "text/plain; charset=utf-8"),
            "raw.bin" to (byteArrayOf(17, 18) to "application/octet-stream"),
        )

        File(siteDir, "index.html").writeBytes(htmlBytes)
        File(siteDir, "style.css").writeBytes(cssBytes)
        File(siteDir, "app.js").writeBytes(jsBytes)
        File(subDir, "img.png").writeBytes(pngBytes)
        extraAssets.forEach { (name, pair) -> File(siteDir, name).writeBytes(pair.first) }

        val source = LocalFileSource(tempRoot)
        LocalHtmlProxyEngine().use { engine ->
            val session = engine.registerSession(source, "site/index.html")
            assertTrue(Regex("^[0-9a-f]{32}$").matches(session.token))
            assertEquals("local", session.sourceKey)
            assertEquals("site/index.html", session.filePath)
            assertEquals("index.html", session.fileName)
            assertEquals("http://127.0.0.1:${session.port}/${session.token}/index.html", session.entryUrl)

            val entryResp = httpGet(session.entryUrl)
            assertEquals(200, entryResp.status)
            assertEquals("text/html; charset=utf-8", entryResp.header("Content-Type"))
            assertEquals("nosniff", entryResp.header("X-Content-Type-Options"))
            assertEquals("no-store", entryResp.header("Cache-Control"))
            assertContentEquals(htmlBytes, entryResp.body)

            val baseUri = URI(session.entryUrl)
            val cssResp = httpGet(baseUri.resolve("./style.css").toString())
            assertEquals(200, cssResp.status)
            assertEquals("text/css; charset=utf-8", cssResp.header("Content-Type"))
            assertContentEquals(cssBytes, cssResp.body)

            val jsResp = httpGet(baseUri.resolve("./app.js?v=123").toString())
            assertEquals(200, jsResp.status)
            assertEquals("application/javascript; charset=utf-8", jsResp.header("Content-Type"))
            assertContentEquals(jsBytes, jsResp.body)

            val pngResp = httpGet(baseUri.resolve("./sub/img.png").toString())
            assertEquals(200, pngResp.status)
            assertEquals("image/png", pngResp.header("Content-Type"))
            assertContentEquals(pngBytes, pngResp.body)

            val bareTokenResp = httpGet("http://127.0.0.1:${session.port}/${session.token}")
            assertEquals(200, bareTokenResp.status)
            assertContentEquals(htmlBytes, bareTokenResp.body)

            val trailingSlashResp = httpGet("http://127.0.0.1:${session.port}/${session.token}/")
            assertEquals(200, trailingSlashResp.status)
            assertContentEquals(htmlBytes, trailingSlashResp.body)

            extraAssets.forEach { (name, pair) ->
                val resp = httpGet(baseUri.resolve(name).toString())
                assertEquals(200, resp.status, "Failed for $name")
                assertEquals(pair.second, resp.header("Content-Type"), "Wrong MIME for $name")
                assertContentEquals(pair.first, resp.body, "Wrong body for $name")
            }
        }
    }

    @Test
    fun `spaces plus signs and unicode filenames in html and css work cleanly`() {
        val dir = File(tempRoot, "目录 1").apply { mkdirs() }
        val htmlBytes = "<link rel=\"stylesheet\" href=\"./样式 表+2.css\">".toByteArray(Charsets.UTF_8)
        val cssBytes = "/* 字体 */ body { font-size: 18px; }".toByteArray(Charsets.UTF_8)
        val plusBytes = "literal-plus".toByteArray(Charsets.UTF_8)
        val spaceBytes = "literal-space".toByteArray(Charsets.UTF_8)

        File(dir, "测试 页面+1.html").writeBytes(htmlBytes)
        File(dir, "样式 表+2.css").writeBytes(cssBytes)
        File(dir, "a+b.txt").writeBytes(plusBytes)
        File(dir, "a b.txt").writeBytes(spaceBytes)

        val source = LocalFileSource(tempRoot)
        LocalHtmlProxyEngine().use { engine ->
            val session = engine.registerSession(source, "目录 1/测试 页面+1.html")
            assertTrue(session.entryUrl.endsWith("/${session.token}/%E6%B5%8B%E8%AF%95%20%E9%A1%B5%E9%9D%A2%2B1.html"))

            val htmlResp = httpGet(session.entryUrl)
            assertEquals(200, htmlResp.status)
            assertContentEquals(htmlBytes, htmlResp.body)

            val cssUrl = "http://127.0.0.1:${session.port}/${session.token}/%E6%A0%B7%E5%BC%8F%20%E8%A1%A8%2B2.css"
            val cssResp = httpGet(cssUrl)
            assertEquals(200, cssResp.status)
            assertEquals("text/css; charset=utf-8", cssResp.header("Content-Type"))
            assertContentEquals(cssBytes, cssResp.body)

            // '+' in URL path must remain '+' and NOT be decoded as space.
            val plusResp = rawHttpRequest(session.port, "GET /${session.token}/a+b.txt HTTP/1.1")
            assertEquals(200, plusResp.status)
            assertEquals("text/plain; charset=utf-8", plusResp.header("Content-Type"))
            assertContentEquals(plusBytes, plusResp.body)

            val spaceResp = rawHttpRequest(session.port, "GET /${session.token}/a%20b.txt HTTP/1.1")
            assertEquals(200, spaceResp.status)
            assertContentEquals(spaceBytes, spaceResp.body)
        }
    }

    @Test
    fun `path traversal and invalid percent escapes are rejected and never reach secret file`() {
        File(tempRoot, "secret.txt").writeText("TOP_SECRET")
        val siteDir = File(tempRoot, "site").apply { mkdirs() }
        File(siteDir, "index.html").writeText("ok")
        File(siteDir, "style.css").writeText("body{}")
        File(siteDir, "sub").mkdirs()

        val openedPaths = mutableListOf<String>()
        val delegate = LocalFileSource(tempRoot)
        val recordingSource = object : FileSource by delegate {
            override suspend fun openStream(path: String): InputStream {
                openedPaths += path
                return delegate.openStream(path)
            }
        }

        LocalHtmlProxyEngine().use { engine ->
            val session = engine.registerSession(recordingSource, "site/index.html")
            val traversalTargets = listOf(
                "/${session.token}/../secret.txt",
                "/${session.token}/%2e%2e/secret.txt",
                "/${session.token}/%2E%2E/secret.txt",
                "/${session.token}/sub/../../secret.txt",
                "/${session.token}/..%5csecret.txt",
                "/${session.token}/..%2fsecret.txt",
                "/${session.token}/./style.css",
                "/${session.token}/%2e/style.css",
                "/${session.token}//style.css",
                "/${session.token}/sub/file%00.txt",
            )
            for (target in traversalTargets) {
                val resp = rawHttpRequest(session.port, "GET $target HTTP/1.1")
                assertTrue(resp.status in listOf(403, 404), "Expected 403/404 for $target but got ${resp.status}")
            }

            val badEscape1 = rawHttpRequest(session.port, "GET /${session.token}/%ZZ HTTP/1.1")
            assertEquals(400, badEscape1.status)
            val badEscape2 = rawHttpRequest(session.port, "GET /${session.token}/%2 HTTP/1.1")
            assertEquals(400, badEscape2.status)

            assertTrue(openedPaths.none { it.contains("secret.txt") }, "Traversal leaked path: $openedPaths")
        }
    }

    @Test
    fun `wrong token returns 403 post returns 405 and head returns 200 with empty body`() {
        val siteDir = File(tempRoot, "site").apply { mkdirs() }
        File(siteDir, "index.html").writeText("<html>hello</html>")
        val source = LocalFileSource(tempRoot)

        LocalHtmlProxyEngine().use { engine ->
            val session = engine.registerSession(source, "site/index.html")

            assertEquals(403, rawHttpRequest(session.port, "GET /00000000000000000000000000000000/index.html HTTP/1.1").status)
            assertEquals(403, rawHttpRequest(session.port, "GET / HTTP/1.1").status)

            val postResp = rawHttpRequest(session.port, "POST /${session.token}/index.html HTTP/1.1")
            assertEquals(405, postResp.status)
            assertEquals("GET, HEAD", postResp.header("Allow"))

            val headResp = rawHttpRequest(session.port, "HEAD /${session.token}/index.html HTTP/1.1")
            assertEquals(200, headResp.status)
            assertEquals("text/html; charset=utf-8", headResp.header("Content-Type"))
            assertEquals(0, headResp.body.size)

            val headMissing = rawHttpRequest(session.port, "HEAD /${session.token}/missing.css HTTP/1.1")
            assertEquals(404, headMissing.status)
            assertEquals(0, headMissing.body.size)
        }
    }

    @Test
    fun `custom fake smb source streams multi-chunk content and maps smb failures`() {
        val largePayload = ByteArray(100 * 1024) { idx -> (idx * 31 + 7).toByte() }
        val htmlPayload = "<h1>SMB</h1>".toByteArray(Charsets.UTF_8)
        val fakeSmb = object : FileSource {
            override val key = "smb:nas"
            override val kind = SourceKind.Smb
            override val title = "NAS"

            override suspend fun list(path: String): List<FileItem> = emptyList()
            override suspend fun readRange(path: String, offset: Long, maxBytes: Int): ByteArray = ByteArray(0)
            override suspend fun copyTo(path: String, target: File) = Unit

            override suspend fun openStream(path: String): InputStream = when (path) {
                "share/docs/guide.html" -> ByteArrayInputStream(htmlPayload)
                "share/docs/large.bin" -> ByteArrayInputStream(largePayload)
                "share/docs/missing.css" -> throw IllegalStateException(
                    "SMB 访问失败",
                    SMBApiException(NtStatus.STATUS_OBJECT_NAME_NOT_FOUND.value, SMB2_READ, null),
                )
                "share/docs/denied.txt" -> throw IllegalStateException(
                    "SMB 访问失败",
                    SMBApiException(NtStatus.STATUS_ACCESS_DENIED.value, SMB2_READ, null),
                )
                "share/docs/broken.txt" -> throw IOException("network reset")
                else -> throw FileNotFoundException(path)
            }
        }

        LocalHtmlProxyEngine().use { engine ->
            val session = engine.registerSession(fakeSmb, "share/docs/guide.html")
            val base = URI(session.entryUrl)

            val htmlResp = httpGet(session.entryUrl)
            assertEquals(200, htmlResp.status)
            assertContentEquals(htmlPayload, htmlResp.body)

            val largeResp = httpGet(base.resolve("./large.bin").toString())
            assertEquals(200, largeResp.status)
            assertEquals("application/octet-stream", largeResp.header("Content-Type"))
            assertContentEquals(largePayload, largeResp.body)

            assertEquals(404, httpGet(base.resolve("./missing.css").toString()).status)
            assertEquals(403, httpGet(base.resolve("./denied.txt").toString()).status)
            assertEquals(500, httpGet(base.resolve("./broken.txt").toString()).status)
        }
    }

    @Test
    fun `lru session eviction evicts least recently used session and ttl evicts expired sessions`() {
        listOf("a", "b", "c").forEach { dirName ->
            File(tempRoot, dirName).apply { mkdirs() }.let { dir ->
                File(dir, "index.html").writeText("page-$dirName")
            }
        }
        val source = LocalFileSource(tempRoot)

        var fakeNowMs = 10_000L
        LocalHtmlProxyEngine(maxSessions = 2, sessionTtlMs = 5_000L, clockMs = { fakeNowMs }).use { engine ->
            val s1 = engine.registerSession(source, "a/index.html")
            val s2 = engine.registerSession(source, "b/index.html")

            // Access s1 so s2 becomes least recently used.
            assertEquals(200, httpGet(s1.entryUrl).status)

            val s3 = engine.registerSession(source, "c/index.html")
            assertEquals(403, httpGet(s2.entryUrl).status)
            assertEquals(200, httpGet(s1.entryUrl).status)
            assertEquals(200, httpGet(s3.entryUrl).status)

            // Advance clock past TTL.
            fakeNowMs = 14_999L
            assertEquals(200, httpGet(s3.entryUrl).status)
            fakeNowMs = 15_000L
            assertEquals(403, httpGet(s3.entryUrl).status)
        }
    }

    @Test
    fun `active job capturing stream like SmbInputStream serves small html with Content-Length, streams large payloads, and maps first-read errors`() {
        val sampleHtmlBytes = """
            <!DOCTYPE html>
            <html lang="zh-CN">
            <head><meta charset="utf-8"><title>无题（请勿按下）</title>
            <style>.grain{background-image:url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='160' height='160'%3E%3C/svg%3E");}</style>
            </head>
            <body><button>请勿按下</button><script>console.log('ok');</script></body>
            </html>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val largePayload = ByteArray(100 * 1024) { idx -> (idx * 17 + 3).toByte() }

        class JobCheckedStream(
            private val data: ByteArray,
            private val job: Job?,
            private val failOnFirstRead: Boolean = false,
        ) : InputStream() {
            private var pos = 0

            override fun read(): Int {
                val single = ByteArray(1)
                val count = read(single, 0, 1)
                return if (count <= 0) -1 else single[0].toInt() and 0xFF
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                job?.ensureActive()
                if (failOnFirstRead) throw IOException("simulated first read failure")
                if (pos >= data.size) return -1
                val toRead = minOf(len, 4096, data.size - pos)
                data.copyInto(b, off, pos, pos + toRead)
                pos += toRead
                return toRead
            }
        }

        val jobCheckedSource = object : FileSource {
            override val key = "smb:job-check"
            override val kind = SourceKind.Smb
            override val title = "JobCheckNAS"

            override suspend fun list(path: String): List<FileItem> = emptyList()
            override suspend fun readRange(path: String, offset: Long, maxBytes: Int): ByteArray = ByteArray(0)
            override suspend fun copyTo(path: String, target: File) = Unit

            override suspend fun openStream(path: String): InputStream {
                val job = currentCoroutineContext()[Job]
                return when (path) {
                    "!Temp/index.html" -> JobCheckedStream(sampleHtmlBytes, job)
                    "!Temp/large.bin" -> JobCheckedStream(largePayload, job)
                    "!Temp/broken-read.html" -> JobCheckedStream(ByteArray(0), job, failOnFirstRead = true)
                    else -> throw FileNotFoundException(path)
                }
            }
        }

        LocalHtmlProxyEngine().use { engine ->
            val session = engine.registerSession(jobCheckedSource, "!Temp/index.html")
            val base = URI(session.entryUrl)

            val htmlResp = httpGet(session.entryUrl)
            assertEquals(200, htmlResp.status)
            assertEquals("text/html; charset=utf-8", htmlResp.header("Content-Type"))
            assertEquals(sampleHtmlBytes.size.toString(), htmlResp.header("Content-Length"))
            assertContentEquals(sampleHtmlBytes, htmlResp.body)

            val largeResp = httpGet(base.resolve("./large.bin").toString())
            assertEquals(200, largeResp.status)
            assertEquals(null, largeResp.header("Content-Length"))
            assertContentEquals(largePayload, largeResp.body)

            val brokenResp = httpGet(base.resolve("./broken-read.html").toString())
            assertEquals(500, brokenResp.status)
        }
    }

    @Test
    fun `singleton server registers and serves session`() {
        val dir = File(tempRoot, "singleton").apply { mkdirs() }
        val payload = "<html>singleton</html>".toByteArray(Charsets.UTF_8)
        File(dir, "index.html").writeBytes(payload)

        val session = LocalHtmlProxyServer.registerSession(LocalFileSource(tempRoot), "singleton/index.html")
        val resp = httpGet(session.entryUrl)
        assertEquals(200, resp.status)
        assertContentEquals(payload, resp.body)
    }

    private data class HttpResponseData(
        val status: Int,
        val headers: Map<String, String>,
        val body: ByteArray,
    ) {
        fun header(name: String): String? =
            headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
    }

    private fun httpGet(url: String): HttpResponseData {
        val connection = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5_000
            readTimeout = 5_000
        }
        return try {
            val status = connection.responseCode
            val headers = connection.headerFields
                .filterKeys { it != null }
                .mapValues { (_, values) -> values.joinToString(", ") }
            val stream = if (status in 200..399) connection.inputStream else connection.errorStream
            val body = stream?.use { it.readBytes() } ?: ByteArray(0)
            HttpResponseData(status, headers, body)
        } finally {
            connection.disconnect()
        }
    }

    private fun rawHttpRequest(port: Int, requestLine: String): HttpResponseData {
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 5_000
            val out = socket.getOutputStream()
            out.write("$requestLine\r\nHost: 127.0.0.1:$port\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
            out.flush()

            val rawBytes = socket.getInputStream().readBytes()
            val separatorIndex = findHeaderEnd(rawBytes)
            assertTrue(separatorIndex >= 0, "Missing HTTP header separator in response")
            val headerText = String(rawBytes, 0, separatorIndex, Charsets.ISO_8859_1)
            val lines = headerText.split("\r\n")
            val status = lines.first().split(' ')[1].toInt()
            val headers = linkedMapOf<String, String>()
            for (line in lines.drop(1)) {
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim()] = line.substring(colon + 1).trim()
                }
            }
            val body = rawBytes.copyOfRange(separatorIndex + 4, rawBytes.size)
            return HttpResponseData(status, headers, body)
        }
    }

    private fun findHeaderEnd(bytes: ByteArray): Int {
        for (i in 0..bytes.size - 4) {
            if (bytes[i] == '\r'.code.toByte() &&
                bytes[i + 1] == '\n'.code.toByte() &&
                bytes[i + 2] == '\r'.code.toByte() &&
                bytes[i + 3] == '\n'.code.toByte()
            ) {
                return i
            }
        }
        return -1
    }
}
