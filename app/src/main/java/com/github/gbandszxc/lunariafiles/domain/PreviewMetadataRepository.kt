package com.github.gbandszxc.lunariafiles.domain

import android.graphics.BitmapFactory
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.FileSource
import com.github.gbandszxc.lunariafiles.data.RandomAccessReader
import com.github.gbandszxc.lunariafiles.domain.reader.readBookMetadata
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class PreviewMetadata(val entries: List<PreviewMetadataEntry> = emptyList())

data class PreviewMetadataEntry(val label: String, val value: String)

/** 仅通过文件头/尾的范围读取生成快速预览信息，避免 SMB 媒体整文件缓存。 */
class PreviewMetadataRepository {
    suspend fun read(source: FileSource, item: FileItem): PreviewMetadata = withContext(Dispatchers.IO) {
        when (item.kind) {
            FileKind.Image -> imageMetadata(source, item)
            FileKind.Audio -> audioMetadata(readPrefix(source, item, MEDIA_PROBE_BYTES), item.size, item.name)
            FileKind.Video -> videoMetadata(source, item)
            FileKind.Text -> readBookMetadata(StreamingMedia(source, item))
            FileKind.Directory, FileKind.Other -> PreviewMetadata()
        }
    }

    private suspend fun readPrefix(source: FileSource, item: FileItem, maximum: Int): ByteArray {
        val length = item.size?.coerceAtMost(maximum.toLong())?.toInt() ?: maximum
        return if (length <= 0) ByteArray(0) else source.readRange(item.handle.path, 0, length)
    }

    private suspend fun readUpTo(reader: RandomAccessReader, offset: Long, maxBytes: Int): ByteArray {
        if (maxBytes <= 0) return ByteArray(0)
        var currentOffset = offset
        var remaining = maxBytes
        val out = ByteArrayOutputStream(minOf(maxBytes, IMAGE_INITIAL_PROBE_BYTES))
        while (remaining > 0) {
            val chunk = reader.readAt(currentOffset, remaining)
            if (chunk.isEmpty()) break
            out.write(chunk)
            currentOffset += chunk.size
            remaining -= chunk.size
        }
        return out.toByteArray()
    }

    private suspend fun imageMetadata(source: FileSource, item: FileItem): PreviewMetadata {
        val maxProbe = item.size?.coerceAtMost(IMAGE_PREFIX_BYTES.toLong())?.toInt() ?: IMAGE_PREFIX_BYTES
        if (maxProbe <= 0) return PreviewMetadata()
        val initialLength = minOf(maxProbe, IMAGE_INITIAL_PROBE_BYTES)
        return source.openRandomAccess(item.handle.path, item.size).use { reader ->
            val initial = readUpTo(reader, 0L, initialLength)
            if (initial.isEmpty()) return@use PreviewMetadata()
            var options = decodeImageBounds(initial)
            if ((options.outWidth <= 0 || options.outHeight <= 0) &&
                initial.size == initialLength &&
                maxProbe > initialLength
            ) {
                val extra = readUpTo(reader, initial.size.toLong(), maxProbe - initial.size)
                if (extra.isNotEmpty()) options = decodeImageBounds(initial + extra)
            }
            PreviewMetadata(buildList {
                if (options.outWidth > 0 && options.outHeight > 0) add(PreviewMetadataEntry("分辨率", "${options.outWidth} × ${options.outHeight}"))
                options.outMimeType?.substringAfterLast('/')?.uppercase(Locale.ROOT)?.let { add(PreviewMetadataEntry("格式", it)) }
            })
        }
    }

    private fun decodeImageBounds(bytes: ByteArray): BitmapFactory.Options =
        BitmapFactory.Options().apply { inJustDecodeBounds = true }.also {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, it)
        }

    private fun audioMetadata(bytes: ByteArray, size: Long?, name: String): PreviewMetadata {
        if (AudioBinaryTags.startsWithAscii(bytes, "fLaC")) return flacMetadata(bytes, size)
        val metadata = mp3Metadata(bytes, size)
        return if (metadata.entries.isEmpty()) PreviewMetadata(listOf(PreviewMetadataEntry("格式", extension(name)))) else metadata
    }

    private suspend fun videoMetadata(source: FileSource, item: FileItem): PreviewMetadata {
        val ext = item.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext !in MP4_EXTENSIONS) return PreviewMetadata(listOf(PreviewMetadataEntry("格式", extension(item.name))))
        val prefixLength = item.size?.coerceAtMost(MEDIA_PROBE_BYTES.toLong())?.toInt() ?: MEDIA_PROBE_BYTES
        if (prefixLength <= 0) return PreviewMetadata(listOf(PreviewMetadataEntry("格式", extension(item.name))))
        val duration = source.openRandomAccess(item.handle.path, item.size).use { reader ->
            val prefix = readUpTo(reader, 0L, prefixLength)
            val prefixDuration = mp4Duration(prefix)
            if (prefixDuration != null) return@use prefixDuration
            val totalSize = item.size ?: return@use null
            if (totalSize <= prefix.size) return@use null
            val suffixLength = totalSize.coerceAtMost(MEDIA_PROBE_BYTES.toLong()).toInt()
            val suffix = readUpTo(reader, totalSize - suffixLength, suffixLength)
            mp4Duration(suffix)
        }
        if (duration == null) return PreviewMetadata(listOf(PreviewMetadataEntry("格式", extension(item.name))))
        return PreviewMetadata(buildList {
            add(PreviewMetadataEntry("时长", formatDuration(duration)))
            item.size?.let { bitrate(it, duration)?.let { value -> add(PreviewMetadataEntry("码率", value)) } }
            add(PreviewMetadataEntry("格式", extension(item.name)))
        })
    }

    private fun mp3Metadata(bytes: ByteArray, size: Long?): PreviewMetadata {
        val tags = parseId3(bytes)
        val firstFrame = if (AudioBinaryTags.startsWithAscii(bytes, "ID3") && bytes.size >= 10) 10 + AudioBinaryTags.synchsafeInt(bytes, 6) else 0
        val bitrate = findMp3Bitrate(bytes, firstFrame)
        return PreviewMetadata(buildList {
            bitrate?.let { rate ->
                size?.let { add(PreviewMetadataEntry("时长", formatDuration(it * 8_000L / rate))) }
                add(PreviewMetadataEntry("码率", "${rate / 1_000L} kbps"))
            }
            tags["TITLE"]?.let { add(PreviewMetadataEntry("标题", it)) }
            tags["ARTIST"]?.let { add(PreviewMetadataEntry("艺术家", it)) }
            tags["ALBUM"]?.let { add(PreviewMetadataEntry("专辑", it)) }
            tags["GENRE"]?.let { add(PreviewMetadataEntry("流派", it)) }
            tags["DATE"]?.let { add(PreviewMetadataEntry("年份", it)) }
            tags["TRACKNUMBER"]?.let { add(PreviewMetadataEntry("音轨", it)) }
            if (isEmpty()) add(PreviewMetadataEntry("格式", "MP3"))
        })
    }

    private fun flacMetadata(bytes: ByteArray, size: Long?): PreviewMetadata {
        if (bytes.size < 42) return PreviewMetadata()
        var duration: Long? = null
        val tags = mutableMapOf<String, String>()
        for (block in AudioBinaryTags.flacBlocks(bytes)) {
            if (block.type == 0 && block.end - block.start >= 34) {
                val packed = AudioBinaryTags.u64(bytes, block.start + 10)
                val rate = packed shr 44
                val samples = packed and 0x0fff_fffffL
                if (rate > 0 && samples > 0) duration = samples * 1_000L / rate
            } else if (block.type == 4) {
                tags.putAll(AudioBinaryTags.vorbisComments(bytes.copyOfRange(block.start, block.end)))
            }
        }
        return PreviewMetadata(buildList {
            duration?.let { value -> add(PreviewMetadataEntry("时长", formatDuration(value))) }
            duration?.let { value -> size?.let { bitrate(it, value)?.let { rate -> add(PreviewMetadataEntry("码率", rate)) } } }
            tags["TITLE"]?.let { add(PreviewMetadataEntry("标题", it)) }
            tags["ARTIST"]?.let { add(PreviewMetadataEntry("艺术家", it)) }
            tags["ALBUM"]?.let { add(PreviewMetadataEntry("专辑", it)) }
            tags["GENRE"]?.let { add(PreviewMetadataEntry("流派", it)) }
            (tags["DATE"] ?: tags["YEAR"])?.let { add(PreviewMetadataEntry("年份", it)) }
            tags["TRACKNUMBER"]?.let { add(PreviewMetadataEntry("音轨", it)) }
            add(PreviewMetadataEntry("格式", "FLAC"))
        })
    }

    private fun parseId3(bytes: ByteArray): Map<String, String> {
        val tags = mutableMapOf<String, String>()
        for (frame in AudioBinaryTags.id3Frames(bytes)) {
            val key = when (frame.id) {
                "TIT2" -> "TITLE"; "TPE1" -> "ARTIST"; "TALB" -> "ALBUM"; "TCON" -> "GENRE"
                "TYER", "TDRC" -> "DATE"; "TRCK" -> "TRACKNUMBER"; else -> null
            } ?: continue
            AudioBinaryTags.decodeId3Text(bytes.copyOfRange(frame.start, frame.end))?.let { tags[key] = it }
        }
        return tags
    }

    private fun findMp3Bitrate(bytes: ByteArray, start: Int): Long? {
        for (offset in start until (bytes.size - 4).coerceAtLeast(start)) {
            val header = u32(bytes, offset).toInt()
            if (header and 0xffe0_0000.toInt() != 0xffe0_0000.toInt()) continue
            val version = header ushr 19 and 0x3
            val layer = header ushr 17 and 0x3
            val index = header ushr 12 and 0xf
            if (layer != 1 || index == 0 || index == 15) continue
            return (if (version == 3) MP3_MPEG1_LAYER3_BITRATES else MP3_MPEG2_LAYER3_BITRATES)[index]?.times(1_000L)
        }
        return null
    }

    private fun mp4Duration(bytes: ByteArray): Long? {
        val moov = findBox(bytes, "moov") ?: return null
        var offset = moov.first + 8
        val end = moov.first + moov.second
        while (offset + 8 <= end) {
            val size = readBox(bytes, offset, end) ?: break
            if (bytes.ascii(offset + 4, 4) == "mvhd") {
                val payload = offset + 8
                val version = bytes.getOrNull(payload)?.toInt()?.and(0xff) ?: return null
                val scaleOffset = if (version == 1) payload + 20 else payload + 12
                val durationOffset = if (version == 1) payload + 24 else payload + 16
                val durationBytes = if (version == 1) 8 else 4
                if (durationOffset + durationBytes > offset + size) return null
                val scale = u32(bytes, scaleOffset)
                val duration = if (version == 1) u64(bytes, durationOffset) else u32(bytes, durationOffset)
                return if (scale > 0 && duration > 0) duration * 1_000L / scale else null
            }
            offset += size
        }
        return null
    }

    private fun findBox(bytes: ByteArray, type: String): Pair<Int, Int>? {
        for (index in 4 until bytes.size - 4) {
            if (bytes.ascii(index, 4) != type) continue
            val start = index - 4
            val size = readBox(bytes, start, bytes.size) ?: continue
            return start to size
        }
        return null
    }

    private fun readBox(bytes: ByteArray, start: Int, end: Int): Int? {
        if (start + 8 > end) return null
        val size = u32(bytes, start)
        return if (size in 8..Int.MAX_VALUE.toLong() && start.toLong() + size <= end) size.toInt() else null
    }

    private fun ByteArray.ascii(offset: Int, length: Int): String = AudioBinaryTags.ascii(this, offset, length)
    private fun u32(bytes: ByteArray, offset: Int): Long = AudioBinaryTags.u32(bytes, offset)
    private fun u64(bytes: ByteArray, offset: Int): Long = AudioBinaryTags.u64(bytes, offset)
    private fun formatDuration(milliseconds: Long): String = TimeUnit.MILLISECONDS.toSeconds(milliseconds).let { seconds -> if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, (seconds % 3600) / 60, seconds % 60) else "%d:%02d".format(seconds / 60, seconds % 60) }
    private fun bitrate(size: Long, durationMillis: Long): String? = durationMillis.takeIf { it > 0 }?.let { "${(size * 8_000L / it / 1_000L).coerceAtLeast(1)} kbps" }
    private fun extension(name: String): String = name.substringAfterLast('.', "文件").uppercase(Locale.ROOT)

    private companion object {
        const val IMAGE_INITIAL_PROBE_BYTES = 64 * 1024
        const val IMAGE_PREFIX_BYTES = 256 * 1024
        const val MEDIA_PROBE_BYTES = 512 * 1024
        val MP4_EXTENSIONS = setOf("mp4", "m4v", "mov")
        val MP3_MPEG1_LAYER3_BITRATES = arrayOf<Long?>(null, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, null)
        val MP3_MPEG2_LAYER3_BITRATES = arrayOf<Long?>(null, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, null)
    }
}
