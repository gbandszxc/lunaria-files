package com.github.gbandszxc.lunariafiles.domain

import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.FileSource
import com.github.gbandszxc.lunariafiles.data.SourceKind
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** 内嵌封面快速路径：验证 FLAC 块按块头跳转，不会读取被跳过的 padding 块体。 */
class ThumbnailCoverFastPathTest {
    private val cacheDir = createTempDirectory("lunaria-files-covers-").toFile()

    @AfterTest
    fun cleanUp() {
        cacheDir.deleteRecursively()
    }

    @Test
    fun `超过前缀的 padding 之后仍能取到 PICTURE 封面且不读 padding 块体`() = runBlocking {
        val bytes = flacFile(prefixPadding = true)
        val source = FakeSource(bytes)

        val cover = assertNotNull(repository().embeddedCoverFast(source, audioItem(bytes.size)))

        assertTrue(JPEG.contentEquals(cover), "封面数据应与 PICTURE 块内的图片完全一致")
        val paddingBodyRange = paddingBodyStart until paddingBodyStart + PADDING_BYTES
        val paddingReads = source.requests.filter { (offset, maxBytes) ->
            maxBytes > HEADER_BYTES && offset in paddingBodyRange
        }
        assertTrue(paddingReads.isEmpty(), "不应请求 padding 块体，实际请求：$paddingReads")
        assertTrue(source.totalBytesRead < 64 * 1024, "总读取 ${source.totalBytesRead} 字节，不应包含 1 MB padding")
    }

    @Test
    fun `小块 FLAC 的 PICTURE 块直接从已读前缀切片`() = runBlocking {
        val bytes = flacFile(prefixPadding = false)
        val source = FakeSource(bytes)

        val cover = assertNotNull(repository().embeddedCoverFast(source, audioItem(bytes.size)))

        assertTrue(JPEG.contentEquals(cover))
        // 整个文件落在 16 KiB 前缀内，块头与块体都可从已读前缀切片，无需额外读取。
        assertEquals(listOf(0L to TAG_PREFIX_BYTES), source.requests)
        assertEquals(bytes.size.toLong(), source.totalBytesRead)
    }

    @Test
    fun `确认无封面的 FLAC 跳过 Retriever 并缓存无封面结论`() = runBlocking {
        val flacWithoutPicture = "fLaC".encodeToByteArray() + flacBlock(type = 0, last = true, body = ByteArray(STREAMINFO_BYTES))
        val source = FakeSource(flacWithoutPicture)
        val repo = repository()
        val item = audioItem(flacWithoutPicture.size)
        repo.rememberDirectory("smb:test", "music", listOf(item))

        assertNull(repo.thumbnailFile(source, item))
        val readsAfterFirst = source.requests.size
        assertEquals(0, source.listCalls)

        // 第二次命中确认无封面负缓存，不产生任何源读取（未触碰 MediaMetadataRetriever）。
        assertNull(repo.thumbnailFile(source, item))
        assertEquals(readsAfterFirst, source.requests.size)
    }

    @Test
    fun `同目录多首曲目共享单一封面文件且不重复列举目录`() = runBlocking {
        val track1 = audioItem(100).copy(name = "01.mp3", handle = FileHandle("smb:test", SourceKind.Smb, "album/01.mp3"))
        val track2 = audioItem(120).copy(name = "02.mp3", handle = FileHandle("smb:test", SourceKind.Smb, "album/02.mp3"))
        val coverItem = FileItem("cover.jpg", FileHandle("smb:test", SourceKind.Smb, "album/cover.jpg"), FileKind.Image, JPEG.size.toLong(), 42L)
        val source = FakeSource(ByteArray(0), files = mapOf("album/cover.jpg" to JPEG))
        val repo = repository()
        repo.rememberDirectory("smb:test", "album", listOf(track1, track2, coverItem))

        val first = assertNotNull(repo.thumbnailFile(source, track1))
        val second = assertNotNull(repo.thumbnailFile(source, track2))

        assertEquals(first.absolutePath, second.absolutePath)
        assertEquals(0, source.listCalls)
        assertEquals(listOf("album/cover.jpg"), source.requestedPaths)
    }

    private fun repository() = ThumbnailRepository(
        cacheDir = cacheDir,
        exifThumbnailer = { _, _ -> null },
        coverWriter = { bytes, target ->
            target.parentFile?.mkdirs()
            target.writeBytes(bytes)
            target
        },
    )

    private fun audioItem(size: Int) = FileItem(
        name = "a.flac",
        handle = FileHandle("smb:test", SourceKind.Smb, "music/a.flac"),
        kind = FileKind.Audio,
        size = size.toLong(),
        modifiedAtMillis = null,
    )

    private class FakeSource(
        private val bytes: ByteArray,
        private val files: Map<String, ByteArray> = emptyMap(),
    ) : FileSource {
        override val key = "smb:test"
        override val kind = SourceKind.Smb
        override val title = "test"

        /** 按调用顺序记录 (offset, maxBytes)。 */
        val requests = mutableListOf<Pair<Long, Int>>()
        val requestedPaths = mutableListOf<String>()
        var listCalls = 0
            private set
        var totalBytesRead = 0L
            private set

        override suspend fun list(path: String): List<FileItem> {
            listCalls++
            return emptyList()
        }

        override suspend fun readRange(path: String, offset: Long, maxBytes: Int): ByteArray {
            requests += offset to maxBytes
            requestedPaths += path
            val payload = files[path] ?: bytes
            if (offset < 0 || offset >= payload.size) return ByteArray(0)
            val start = offset.toInt()
            val end = minOf(payload.size.toLong(), start.toLong() + maxBytes).toInt()
            return payload.copyOfRange(start, end).also { totalBytesRead += it.size }
        }

        override suspend fun openStream(path: String): InputStream = ByteArrayInputStream(files[path] ?: bytes)

        override suspend fun copyTo(path: String, target: File) = Unit
    }

    private fun flacFile(prefixPadding: Boolean): ByteArray {
        val streamInfo = flacBlock(type = 0, last = false, body = ByteArray(STREAMINFO_BYTES))
        val padding = if (prefixPadding) flacBlock(type = 1, last = false, body = ByteArray(PADDING_BYTES)) else ByteArray(0)
        val picture = flacBlock(type = 6, last = true, body = flacPictureBody(JPEG))
        return "fLaC".encodeToByteArray() + streamInfo + padding + picture
    }

    private fun flacBlock(type: Int, last: Boolean, body: ByteArray): ByteArray = byteArrayOf(
        ((if (last) 0x80 else 0) or type).toByte(),
        ((body.size shr 16) and 0xff).toByte(),
        ((body.size shr 8) and 0xff).toByte(),
        (body.size and 0xff).toByte(),
    ) + body

    private fun flacPictureBody(data: ByteArray): ByteArray {
        val mime = "image/jpeg".encodeToByteArray()
        return u32(3) + u32(mime.size) + mime + u32(0) + u32(600) + u32(600) + u32(24) + u32(0) + u32(data.size) + data
    }

    private fun u32(value: Int): ByteArray = byteArrayOf(
        (value shr 24).toByte(),
        (value shr 16).toByte(),
        (value shr 8).toByte(),
        value.toByte(),
    )

    private companion object {
        const val HEADER_BYTES = 4
        const val STREAMINFO_BYTES = 34
        const val PADDING_BYTES = 1_000_000
        const val TAG_PREFIX_BYTES = 16 * 1024

        /** "fLaC" + STREAMINFO 块头与块体之后即为 padding 块头，再加 4 字节块头得到块体起点。 */
        val paddingBodyStart = 4L + HEADER_BYTES + STREAMINFO_BYTES + HEADER_BYTES

        val JPEG = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xe0.toByte(), 1, 2, 3, 4, 0xff.toByte(), 0xd9.toByte())
    }
}
