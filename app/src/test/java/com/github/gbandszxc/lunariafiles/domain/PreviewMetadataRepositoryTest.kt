package com.github.gbandszxc.lunariafiles.domain

import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.FileSource
import com.github.gbandszxc.lunariafiles.data.SourceKind
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PreviewMetadataRepositoryTest {
    @Test
    fun `audio metadata reads only the configured SMB prefix`() = runBlocking {
        val source = RecordingSource()
        val item = FileItem(
            name = "song.mp3",
            handle = FileHandle("smb:nas", SourceKind.Smb, "Music/song.mp3"),
            kind = FileKind.Audio,
            size = 10L * 1024 * 1024,
            modifiedAtMillis = null,
        )

        val metadata = PreviewMetadataRepository().read(source, item)

        assertEquals(listOf(0L to 512 * 1024), source.requests)
        assertTrue(metadata.entries.any { it.label == "码率" && it.value == "128 kbps" })
    }

    @Test
    fun `non-mp4 video metadata skips network reads`() = runBlocking {
        val source = RecordingSource()
        val item = FileItem(
            name = "movie.mkv",
            handle = FileHandle("smb:nas", SourceKind.Smb, "Videos/movie.mkv"),
            kind = FileKind.Video,
            size = 1_000L * 1024 * 1024,
            modifiedAtMillis = null,
        )

        val metadata = PreviewMetadataRepository().read(source, item)

        assertTrue(source.requests.isEmpty())
        assertEquals(listOf(PreviewMetadataEntry("格式", "MKV")), metadata.entries)
    }

    @Test
    fun `faststart mp4 video metadata reads only prefix when moov is at start`() = runBlocking {
        val source = RecordingSource(payload = faststartMp4Prefix(scale = 1_000, duration = 120_000))
        val item = FileItem(
            name = "movie.mp4",
            handle = FileHandle("smb:nas", SourceKind.Smb, "Videos/movie.mp4"),
            kind = FileKind.Video,
            size = 2L * 1024 * 1024,
            modifiedAtMillis = null,
        )

        val metadata = PreviewMetadataRepository().read(source, item)

        assertEquals(listOf(0L to 512 * 1024), source.requests)
        assertTrue(metadata.entries.any { it.label == "时长" && it.value == "2:00" })
        assertTrue(metadata.entries.any { it.label == "格式" && it.value == "MP4" })
    }

    private fun faststartMp4Prefix(scale: Int, duration: Int): ByteArray = ByteArray(512 * 1024).apply {
        fun writeU32(offset: Int, value: Int) {
            this[offset] = (value ushr 24).toByte()
            this[offset + 1] = (value ushr 16).toByte()
            this[offset + 2] = (value ushr 8).toByte()
            this[offset + 3] = value.toByte()
        }
        fun writeAscii(offset: Int, value: String) {
            value.toByteArray(Charsets.US_ASCII).copyInto(this, offset)
        }
        writeU32(0, 40)
        writeAscii(4, "moov")
        writeU32(8, 32)
        writeAscii(12, "mvhd")
        writeU32(28, scale)
        writeU32(32, duration)
    }

    private class RecordingSource(private val payload: ByteArray? = null) : FileSource {
        val requests = mutableListOf<Pair<Long, Int>>()
        override val key = "smb:nas"
        override val kind = SourceKind.Smb
        override val title = "NAS"
        override suspend fun list(path: String) = emptyList<FileItem>()
        override suspend fun readRange(path: String, offset: Long, maxBytes: Int): ByteArray {
            requests += offset to maxBytes
            if (payload != null) {
                val start = offset.toInt().coerceAtMost(payload.size)
                val end = (start + maxBytes).coerceAtMost(payload.size)
                return payload.copyOfRange(start, end)
            }
            return ByteArray(maxBytes).also {
                it[0] = 0xff.toByte()
                it[1] = 0xfb.toByte()
                it[2] = 0x90.toByte()
                it[3] = 0
            }
        }
        override suspend fun openStream(path: String): InputStream = ByteArrayInputStream(ByteArray(0))
        override suspend fun copyTo(path: String, target: File) = Unit
    }
}
