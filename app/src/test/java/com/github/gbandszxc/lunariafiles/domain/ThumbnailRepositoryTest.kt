package com.github.gbandszxc.lunariafiles.domain

import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.FileSource
import com.github.gbandszxc.lunariafiles.data.SourceKind
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay

class ThumbnailRepositoryTest {
    private val cacheDir = createTempDirectory("lunaria-files-thumb-").toFile()

    @AfterTest
    fun cleanUp() {
        cacheDir.deleteRecursively()
    }

    @Test
    fun `extracts little and big endian Exif thumbnails`() {
        val thumbnail = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 1, 2, 0xff.toByte(), 0xd9.toByte())

        assertTrue(thumbnail.contentEquals(extractExifThumbnail(exifJpeg(littleEndian = true, thumbnail))))
        assertTrue(thumbnail.contentEquals(extractExifThumbnail(exifJpeg(littleEndian = false, thumbnail))))
    }

    @Test
    fun `rejects Exif thumbnail length outside APP1 bounds`() {
        val jpeg = exifJpeg(littleEndian = true, byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xd9.toByte()))
        val offsetField = 2 + 2 + 2 + 6 + 14 + 2 + 12 + 8
        repeat(4) { jpeg[offsetField + it] = 0x7f }

        assertNull(extractExifThumbnail(jpeg))
    }

    @Test
    fun `embedded Exif thumbnail avoids full image copy`() = runBlocking {
        val thumbnail = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 1, 2, 0xff.toByte(), 0xd9.toByte())
        val source = RecordingFileSource(13 * 1024 * 1024, exifJpeg(littleEndian = true, thumbnail))

        val result = repository().thumbnailFile(source, imageItem.copy(size = 13L * 1024 * 1024))

        assertNotNull(result)
        assertContentEquals(thumbnail, result.readBytes())
        assertEquals(listOf(0L to 64 * 1024), source.requestedRanges)
        assertEquals(0, source.copyCount)
    }

    @Test
    fun `Exif after a long JPEG metadata segment expands the probe once`() = runBlocking {
        val thumbnail = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xd9.toByte())
        val jpeg = exifJpeg(littleEndian = true, thumbnail)
        val app2 = byteArrayOf(0xff.toByte(), 0xe2.toByte(), 0xff.toByte(), 0xff.toByte()) + ByteArray(65533)
        val source = RecordingFileSource(jpeg.size + app2.size, jpeg.copyOfRange(0, 2) + app2 + jpeg.copyOfRange(2, jpeg.size))

        val result = assertNotNull(repository().thumbnailFile(source, imageItem))

        assertContentEquals(thumbnail, result.readBytes())
        assertEquals(listOf(0L to 64 * 1024, 64L * 1024 to 192 * 1024), source.requestedRanges)
        assertEquals(0, source.copyCount)
    }

    private fun repository() = ThumbnailRepository(cacheDir) { bytes, target ->
        target.parentFile?.mkdirs()
        target.writeBytes(bytes)
        target
    }

    private val imageItem = FileItem(
        name = "photo.jpg",
        handle = FileHandle("smb:test", SourceKind.Smb, "photos/photo.jpg"),
        kind = FileKind.Image,
        size = 10L * 1024 * 1024,
        modifiedAtMillis = 1234L,
    )

    private class RecordingFileSource(
        private val totalSize: Int,
        private val prefix: ByteArray = ByteArray(0),
        private val copyDelayMillis: Long = 0,
    ) : FileSource {
        override val key = "smb:test"
        override val kind = SourceKind.Smb
        override val title = "test"
        private val bytesRead = AtomicLong()
        val requestedRanges = mutableListOf<Pair<Long, Int>>()
        private val copies = AtomicInteger()
        private val activeCopies = AtomicInteger()
        private val peakCopies = AtomicInteger()
        val totalBytesRead get() = bytesRead.get()
        val copyCount get() = copies.get()
        val maxConcurrentCopies get() = peakCopies.get()

        override suspend fun list(path: String) = emptyList<FileItem>()

        override suspend fun readRange(path: String, offset: Long, maxBytes: Int): ByteArray {
            requestedRanges += offset to maxBytes
            if (prefix.isNotEmpty()) return prefix.copyOfRange(
                offset.toInt().coerceAtMost(prefix.size),
                (offset + maxBytes).coerceAtMost(prefix.size.toLong()).toInt(),
            )
            val size = minOf(maxBytes, (totalSize - offset).coerceAtLeast(0).toInt())
            bytesRead.addAndGet(size.toLong())
            return ByteArray(size)
        }

        override suspend fun openStream(path: String): InputStream = ByteArrayInputStream(ByteArray(0))

        override suspend fun copyTo(path: String, target: File) {
            copies.incrementAndGet()
            val active = activeCopies.incrementAndGet()
            peakCopies.updateAndGet { maxOf(it, active) }
            try {
                if (copyDelayMillis > 0) delay(copyDelayMillis)
                target.parentFile?.mkdirs()
                RandomAccessFile(target, "rw").use { it.setLength(totalSize.toLong()) }
            } finally {
                activeCopies.decrementAndGet()
            }
        }
    }

    private fun exifJpeg(littleEndian: Boolean, thumbnail: ByteArray): ByteArray {
        val tiff = ArrayList<Byte>()
        fun u16(value: Int) {
            val bytes = if (littleEndian) intArrayOf(value, value ushr 8) else intArrayOf(value ushr 8, value)
            bytes.forEach { tiff += it.toByte() }
        }
        fun u32(value: Int) {
            val shifts = if (littleEndian) intArrayOf(0, 8, 16, 24) else intArrayOf(24, 16, 8, 0)
            shifts.forEach { tiff += (value ushr it).toByte() }
        }
        tiff += if (littleEndian) listOf(0x49, 0x49).map(Int::toByte) else listOf(0x4d, 0x4d).map(Int::toByte)
        u16(42)
        u32(8)
        u16(0)
        u32(14)
        u16(2)
        u16(0x0201); u16(4); u32(1); u32(44)
        u16(0x0202); u16(4); u32(1); u32(thumbnail.size)
        u32(0)
        tiff += thumbnail.toList()
        val payload = "Exif\u0000\u0000".encodeToByteArray() + tiff.toByteArray()
        val length = payload.size + 2
        return byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xe1.toByte(), (length ushr 8).toByte(), length.toByte()) +
            payload + byteArrayOf(0xff.toByte(), 0xd9.toByte())
    }
}
