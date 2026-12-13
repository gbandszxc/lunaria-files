package com.github.gbandszxc.lunariafiles.browser.download

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BrowserDownloadNamingTest {
    @Test
    fun `content disposition prefers rfc5987 utf8 chinese filename and falls back to quoted ascii`() {
        val rfc5987 = BrowserDownloadNaming.suggestFileName(
            url = "https://example.com/download?id=1",
            contentDisposition = "attachment; filename=\"fallback.apk\"; filename*=UTF-8''%E6%B5%8B%E8%AF%95.apk",
            mimeType = "application/vnd.android.package-archive",
        )
        assertEquals("测试.apk", rfc5987)

        val rfc5987WithLangAndPlus = BrowserDownloadNaming.suggestFileName(
            url = "https://example.com/download",
            contentDisposition = "attachment; filename*=utf-8'zh-CN'%E6%96%87%E6%A1%A3%20v2%2Bbeta.pdf",
            mimeType = "application/pdf",
        )
        assertEquals("文档 v2+beta.pdf", rfc5987WithLangAndPlus)

        val quotedAscii = BrowserDownloadNaming.suggestFileName(
            url = "https://example.com/download",
            contentDisposition = "attachment; filename=\"lunaria-tv-release.apk\"",
            mimeType = "application/octet-stream",
        )
        assertEquals("lunaria-tv-release.apk", quotedAscii)

        val unquotedAscii = BrowserDownloadNaming.suggestFileName(
            url = "https://example.com/download",
            contentDisposition = "attachment; filename=notes.txt; size=1024",
            mimeType = "text/plain",
        )
        assertEquals("notes.txt", unquotedAscii)
    }

    @Test
    fun `url path fallback decodes segments ignores query fragment and infers mime extension`() {
        assertEquals(
            "archive.zip",
            BrowserDownloadNaming.suggestFileName(
                url = "https://cdn.example.com/releases/archive.zip?token=xyz#section",
                contentDisposition = null,
                mimeType = "application/zip",
            ),
        )

        assertEquals(
            "download.apk",
            BrowserDownloadNaming.suggestFileName(
                url = "https://cdn.example.com/download?id=42",
                contentDisposition = null,
                mimeType = "application/vnd.android.package-archive",
            ),
        )

        assertEquals(
            "download.pdf",
            BrowserDownloadNaming.suggestFileName(
                url = "https://cdn.example.com/",
                contentDisposition = null,
                mimeType = "application/pdf",
            ),
        )

        assertEquals(
            "说明文档.txt",
            BrowserDownloadNaming.suggestFileName(
                url = "https://cdn.example.com/docs/%E8%AF%B4%E6%98%8E%E6%96%87%E6%A1%A3?dl=1",
                contentDisposition = null,
                mimeType = "text/plain; charset=utf-8",
            ),
        )

        assertEquals(
            "clip.mp4",
            BrowserDownloadNaming.suggestFileName(
                url = "https://cdn.example.com/media/clip",
                contentDisposition = null,
                mimeType = "video/mp4",
            ),
        )
        assertEquals(
            "cover.jpg",
            BrowserDownloadNaming.suggestFileName(
                url = "https://cdn.example.com/media/cover",
                contentDisposition = null,
                mimeType = "image/jpeg",
            ),
        )
        assertEquals(
            "icon.png",
            BrowserDownloadNaming.suggestFileName(
                url = "https://cdn.example.com/media/icon",
                contentDisposition = null,
                mimeType = "image/png",
            ),
        )
        assertEquals(
            "page.html",
            BrowserDownloadNaming.suggestFileName(
                url = "https://cdn.example.com/page",
                contentDisposition = null,
                mimeType = "text/html; charset=utf-8",
            ),
        )
    }

    @Test
    fun `sanitizes path traversal illegal filesystem chars and caps long filenames`() {
        val sanitizedHeader = BrowserDownloadNaming.suggestFileName(
            url = "https://example.com/dl",
            contentDisposition = "attachment; filename=\"../../evil?.apk\"",
            mimeType = "application/vnd.android.package-archive",
        )
        assertEquals("evil.apk", sanitizedHeader)
        assertFalse(".." in sanitizedHeader)

        val sanitizedDirect = BrowserDownloadNaming.sanitizeFileName("..\\..\\sub/..bad<>:\"|?*.pdf")
        assertEquals("bad.pdf", sanitizedDirect)

        assertEquals("download", BrowserDownloadNaming.sanitizeFileName(" ... "))
        assertEquals("download", BrowserDownloadNaming.sanitizeFileName("../../"))

        val longName = "${"a".repeat(160)}.xapk"
        val capped = BrowserDownloadNaming.sanitizeFileName(longName)
        assertTrue(capped.length <= 120)
        assertTrue(capped.endsWith(".xapk"))
    }

    @Test
    fun `deduplicateFileName resolves case-insensitive collisions with numbered suffix`() {
        assertEquals(
            "file.apk",
            BrowserDownloadNaming.deduplicateFileName("file.apk", emptySet()),
        )
        assertEquals(
            "file (1).apk",
            BrowserDownloadNaming.deduplicateFileName("file.apk", setOf("FILE.APK")),
        )
        assertEquals(
            "file (2).apk",
            BrowserDownloadNaming.deduplicateFileName("file.apk", setOf("FILE.APK", "file (1).apk")),
        )
        assertEquals(
            "readme (1)",
            BrowserDownloadNaming.deduplicateFileName("readme", setOf("README")),
        )
    }

    @Test
    fun `store encodes and decodes tasks faithfully and handles malformed json gracefully`() {
        val original = listOf(
            BrowserDownloadTask(
                id = "task-1",
                url = "https://example.com/app.apk?token=1&b=2",
                fileName = "测试 \"应用\"\\v1.apk",
                mimeType = "application/vnd.android.package-archive",
                targetSourceKey = "local",
                targetDirectoryPath = "Download/LunariaBrowser",
                savedFilePath = "Download/LunariaBrowser/测试 \"应用\"\\v1.apk",
                targetLabel = "本机 / Download/LunariaBrowser",
                totalBytes = 5_000_000_000L,
                downloadedBytes = 5_000_000_000L,
                status = BrowserDownloadStatus.Completed,
                errorMessage = null,
                createdAtMillis = 1_765_000_000_123L,
            ),
            BrowserDownloadTask(
                id = "task-2",
                url = "https://example.com/archive.zip",
                fileName = "archive.zip",
                mimeType = "application/zip",
                targetSourceKey = "smb:nas-1",
                targetDirectoryPath = "Downloads/Browser",
                savedFilePath = null,
                targetLabel = "家庭 NAS / Downloads/Browser",
                totalBytes = -1L,
                downloadedBytes = 1_048_576L,
                status = BrowserDownloadStatus.Failed,
                errorMessage = "服务器返回错误 (502)\n请稍后\t重试",
                createdAtMillis = 1_765_000_000_456L,
            ),
            BrowserDownloadTask(
                id = "task-3",
                url = "https://example.com/movie.mp4",
                fileName = "movie.mp4",
                mimeType = "video/mp4",
                targetSourceKey = "local",
                targetDirectoryPath = "Download/LunariaBrowser",
                totalBytes = 2_000L,
                downloadedBytes = 500L,
                status = BrowserDownloadStatus.Downloading,
                createdAtMillis = 1_765_000_000_789L,
            ),
        )

        val json = BrowserDownloadStore.encodeTasks(original)
        val decoded = BrowserDownloadStore.decodeTasks(json)

        assertEquals(original, decoded)
        assertTrue(decoded[0].isInstallablePackage)
        assertEquals(1f, decoded[0].progressFraction)
        assertFalse(decoded[1].isInstallablePackage)
        assertNull(decoded[1].progressFraction)
        assertEquals(0.25f, decoded[2].progressFraction)

        assertEquals(emptyList(), BrowserDownloadStore.decodeTasks(null))
        assertEquals(emptyList(), BrowserDownloadStore.decodeTasks(""))
        assertEquals(emptyList(), BrowserDownloadStore.decodeTasks("   "))
        assertEquals(emptyList(), BrowserDownloadStore.decodeTasks("not-json"))
        assertEquals(emptyList(), BrowserDownloadStore.decodeTasks("{}"))
        assertEquals(emptyList(), BrowserDownloadStore.decodeTasks("[{\"id\":\"only\"}, 123]"))
        assertEquals(emptyList(), BrowserDownloadStore.decodeTasks("[{\"id\":\"missing-url\"}"))
    }
}
