package com.github.gbandszxc.lunariafiles.domain

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.media.MediaDataSource
import android.media.ThumbnailUtils
import android.os.Build
import android.util.Base64
import android.util.Size
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.FileSource
import com.github.gbandszxc.lunariafiles.data.cacheKey
import com.github.gbandszxc.lunariafiles.data.commitCacheFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.UUID

class ThumbnailRepository internal constructor(
    private val cacheDir: File,
    private val exifThumbnailer: (ByteArray, File) -> File?,
) {
    // ponytail: 浏览百万唯一文件时改用带引用计数的锁池；常规目录规模下永久保留最简单可靠。
    private val imageLocks = ConcurrentHashMap<String, Mutex>()
    // 目录 → 封面图片字节（空数组表示已确认无封面）；仓库实例生命周期内有效。
    private val siblingCovers = ConcurrentHashMap<String, ByteArray>()
    // 同一目录首次扫描只允许一个请求列目录/读封面，其余等待后直接命中缓存。
    private val siblingLocks = ConcurrentHashMap<String, Mutex>()

    constructor(context: Context) : this(context.cacheDir, ::createExifThumbnail)

    suspend fun thumbnailFile(source: FileSource, item: FileItem): File? = withContext(Dispatchers.IO) {
        val key = item.cacheKey()
        lockFor(key).withLock {
            when (item.kind) {
                FileKind.Image -> thumbnailFileLocked(source, item, key)
                FileKind.Audio -> audioCover(source, item, key)
                FileKind.Video -> videoFrame(source, item, key)
                FileKind.Directory, FileKind.Text, FileKind.Other -> null
            }
        }
    }

    private suspend fun thumbnailFileLocked(source: FileSource, item: FileItem, key: String): File? {
        val file = File(cacheDir, "image-thumbs/${hash(key)}.jpg")
        if (file.exists() && file.length() > 0L) return file
        val path = item.handle.path
        var prefix = source.readPrefix(path, EXIF_INITIAL_BYTES)
        var incomplete = false
        var embedded = extractExifThumbnail(prefix) { incomplete = true }
        if (incomplete && prefix.size == EXIF_INITIAL_BYTES) {
            prefix += source.readRange(path, prefix.size.toLong(), EXIF_MAX_BYTES - prefix.size)
            embedded = extractExifThumbnail(prefix)
        }
        embedded?.let { exifThumbnailer(it, file)?.let { thumbnail -> return thumbnail } }
        return streamThumbnail(source, item, file, prefix)
    }

    private fun lockFor(key: String): Mutex = imageLocks[key] ?: Mutex().let { imageLocks.putIfAbsent(key, it) ?: it }

    private suspend fun streamThumbnail(source: FileSource, item: FileItem, target: File, prefix: ByteArray): File? {
        val path = item.handle.path
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(prefix, 0, prefix.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            source.openStream(path).use { BitmapFactory.decodeStream(it, null, bounds) }
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val bitmap = source.openStream(path, item.size).use { input ->
            BitmapFactory.decodeStream(input, null, thumbnailOptions(bounds))
        } ?: return null
        return try {
            currentCoroutineContext().ensureActive()
            writeThumbnail(target) { bitmap.compress(Bitmap.CompressFormat.JPEG, 70, it) }
        } finally {
            bitmap.recycle()
        }
    }

    private suspend fun audioCover(source: FileSource, item: FileItem, key: String): File? {
        val target = File(cacheDir, "covers/${hash(key)}.jpg")
        if (target.exists() && target.length() > 0L) return target
        val picture = siblingCover(source, item)
            ?: embeddedCoverFast(source, item)
            ?: runCatching { withRetriever(source, item) { it.embeddedPicture } }.getOrNull()
            ?: return null
        return writeCover(target, picture)
    }

    /**
     * 只读取标签区解析内嵌封面，避免 MediaMetadataRetriever 在 SMB 上随机读取整段数据。
     * 未覆盖的容器（M4A/Ogg/WAV 等）返回 null，交给 MediaMetadataRetriever 兜底。
     * internal 供单测直接构造 fake FileSource 验证局部读取。
     */
    internal suspend fun embeddedCoverFast(source: FileSource, item: FileItem): ByteArray? = try {
        val path = item.handle.path
        val prefix = source.readPrefix(path, TAG_PREFIX_BYTES)
        when {
            prefix.isEmpty() -> null
            AudioBinaryTags.startsWithAscii(prefix, "fLaC") -> flacEmbeddedCover(source, path, prefix)
            AudioBinaryTags.startsWithAscii(prefix, "ID3") -> id3EmbeddedCover(source, path, prefix)
            else -> null
        }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }

    /**
     * FLAC 元数据块是链表结构，块头自带本块长度，因此按块头逐块跳转：
     * 只读块头（前缀内切片或精确读 4 字节）即可跳过任意大小的 padding/seektable，
     * 不会因块体超出前缀而放弃。
     */
    private suspend fun flacEmbeddedCover(source: FileSource, path: String, prefix: ByteArray): ByteArray? {
        var offset = 4
        var visited = 0
        while (visited++ < MAX_FLAC_METADATA_BLOCKS) {
            val header = readFlacHeaderAt(source, path, prefix, offset) ?: return null
            val start = offset + 4L
            val end = start + header.length
            if (end > MAX_FLAC_BLOCK_BYTES) return null
            when (header.type) {
                FLAC_PICTURE_BLOCK -> {
                    val body = readFlacBlock(source, path, prefix, start, end, MAX_EMBEDDED_PICTURE_BYTES) ?: return null
                    val picture = AudioBinaryTags.flacPicture(body) ?: return null
                    return picture.data.takeIf(ByteArray::isNotEmpty)
                }
                FLAC_VORBIS_COMMENT_BLOCK -> {
                    // 注释块读不到或没有封面时继续向后找 PICTURE 块，而不是直接放弃。
                    val body = readFlacBlock(source, path, prefix, start, end, MAX_VORBIS_COMMENT_BYTES)
                    val encoded = body?.let { AudioBinaryTags.vorbisComments(it)["METADATA_BLOCK_PICTURE"] }
                    if (encoded != null) {
                        val decoded = try {
                            Base64.decode(encoded, Base64.DEFAULT)
                        } catch (_: IllegalArgumentException) {
                            null
                        }
                        val picture = decoded?.let(AudioBinaryTags::flacPicture)
                        if (picture != null && picture.data.isNotEmpty()) return picture.data
                    }
                }
            }
            if (header.last) return null
            if (end <= offset) return null
            offset = end.toInt()
        }
        return null
    }

    /** 读取指定偏移的 FLAC 块头：前缀内有则直接解析，否则只向源读取 4 字节。 */
    private suspend fun readFlacHeaderAt(source: FileSource, path: String, prefix: ByteArray, offset: Int): AudioBinaryTags.FlacBlockHeader? = try {
        if (offset >= 0 && offset + 4 <= prefix.size) {
            AudioBinaryTags.flacBlockHeader(prefix, offset)
        } else {
            source.readRange(path, offset.toLong(), FLAC_BLOCK_HEADER_BYTES)
                .takeIf { it.size == FLAC_BLOCK_HEADER_BYTES }
                ?.let { AudioBinaryTags.flacBlockHeader(it, 0) }
        }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }

    /** 块体完全在前缀内直接切片，否则按块头声明的偏移/长度精确读取；读取不完整返回 null。 */
    private suspend fun readFlacBlock(source: FileSource, path: String, prefix: ByteArray, start: Long, end: Long, maxBytes: Int): ByteArray? {
        val length = end - start
        if (length !in 1..maxBytes.toLong()) return null
        val body = if (end <= prefix.size) {
            prefix.copyOfRange(start.toInt(), end.toInt())
        } else {
            source.readRange(path, start, length.toInt())
        }
        return body.takeIf { it.size >= length }
    }

    private suspend fun id3EmbeddedCover(source: FileSource, path: String, prefix: ByteArray): ByteArray? {
        val tagLength = AudioBinaryTags.id3TagLength(prefix) ?: return null
        if (tagLength > MAX_ID3_TAG_BYTES) return null
        val tag = if (tagLength <= prefix.size) prefix else source.readRange(path, 0, tagLength)
        if (tag.size < tagLength) return null
        return AudioBinaryTags.id3Picture(tag)?.data?.takeIf(ByteArray::isNotEmpty)
    }

    /** 同目录封面文件优先于内嵌封面；每个目录只列举一次并缓存图片字节。 */
    private suspend fun siblingCover(source: FileSource, item: FileItem): ByteArray? {
        val parentPath = item.handle.path.substringBeforeLast('/', "")
        val directoryKey = "${item.handle.sourceKey}|$parentPath"
        siblingCovers[directoryKey]?.let { return it.takeIf(ByteArray::isNotEmpty) }
        return siblingLockFor(directoryKey).withLock {
            siblingCovers[directoryKey]?.let { return@withLock it.takeIf(ByteArray::isNotEmpty) }
            // 列举失败不缓存结论，避免一次网络抖动把目录永久判定为无封面。
            val names = try {
                source.list(parentPath).map(FileItem::name)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                return@withLock null
            }
            var bytes: ByteArray? = null
            for (name in siblingCoverCandidates(names)) {
                val data = readSiblingCover(source, parentPath, name)
                if (data != null) {
                    bytes = data
                    break
                }
            }
            siblingCovers[directoryKey] = bytes ?: EMPTY_COVER
            bytes
        }
    }

    private fun siblingLockFor(directoryKey: String): Mutex =
        siblingLocks[directoryKey] ?: Mutex().let { siblingLocks.putIfAbsent(directoryKey, it) ?: it }

    private suspend fun readSiblingCover(source: FileSource, parentPath: String, name: String): ByteArray? {
        val path = if (parentPath.isEmpty()) name else "$parentPath/$name"
        return runCatching { source.readPrefix(path, COVER_PREFIX_BYTES) }.getOrNull()?.takeIf(::isImage)
    }

    /**
     * 将任意格式的封面压缩为缓存 JPEG：先降采样到 [COVER_MAX_EDGE_PX] 以内，
     * 优先 ARGB_8888（透明 PNG 不失真），解码失败再用 RGB_565 重试。
     */
    private fun writeCover(target: File, picture: ByteArray): File? {
        if (picture.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(picture, 0, picture.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > COVER_MAX_EDGE_PX) sample *= 2
        val bitmap = decodeCover(picture, sample, Bitmap.Config.ARGB_8888)
            ?: decodeCover(picture, sample, Bitmap.Config.RGB_565)
            ?: return null
        target.parentFile?.mkdirs()
        val partial = File(target.parentFile, ".${target.name}.${UUID.randomUUID()}.part")
        return try {
            val compressed = partial.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            when {
                !compressed -> null
                target.exists() && target.length() > 0L -> target
                commitCacheFile(partial, target) -> target
                else -> null
            }
        } finally {
            partial.delete()
            bitmap.recycle()
        }
    }

    private fun decodeCover(picture: ByteArray, sample: Int, config: Bitmap.Config): Bitmap? = runCatching {
        BitmapFactory.decodeByteArray(
            picture,
            0,
            picture.size,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = config
            },
        )
    }.getOrNull()

    private fun isImage(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        return bounds.outWidth > 0 && bounds.outHeight > 0
    }

    private suspend fun videoFrame(source: FileSource, item: FileItem, key: String): File? {
        val target = File(cacheDir, "video-frames/${hash(key)}.jpg")
        if (target.exists() && target.length() > 0L) return target
        return runCatching {
            val bitmap = withRetriever(source, item) { it.getFrameAtTime(VIDEO_FRAME_TIME_US, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) } ?: return null
            target.also {
                it.parentFile?.mkdirs()
                it.outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out) }
            }
        }.getOrNull()
    }

    private fun hash(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        return digest.take(16).joinToString("") { "%02x".format(it) }
    }

    private inline fun <T> withRetriever(source: FileSource, item: FileItem, block: (MediaMetadataRetriever) -> T): T {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(FileSourceMediaDataSource(source, item.handle.path, item.size ?: -1L))
            block(retriever)
        } finally {
            retriever.release()
        }
    }

    private companion object {
        const val EXIF_INITIAL_BYTES = 64 * 1024
        const val EXIF_MAX_BYTES = 256 * 1024
        const val THUMBNAIL_EDGE_PX = 640
        const val COVER_PREFIX_BYTES = 8 * 1024 * 1024
        const val TAG_PREFIX_BYTES = 16 * 1024
        const val MAX_EMBEDDED_PICTURE_BYTES = 16 * 1024 * 1024
        const val MAX_ID3_TAG_BYTES = 16 * 1024 * 1024
        const val MAX_VORBIS_COMMENT_BYTES = 4 * 1024 * 1024
        const val MAX_FLAC_BLOCK_BYTES = 64L * 1024 * 1024
        const val MAX_FLAC_METADATA_BLOCKS = 128
        const val FLAC_BLOCK_HEADER_BYTES = 4
        const val COVER_MAX_EDGE_PX = 1280
        const val FLAC_PICTURE_BLOCK = 6
        const val FLAC_VORBIS_COMMENT_BLOCK = 4
        const val VIDEO_FRAME_TIME_US = 3_000_000L
        val EMPTY_COVER = ByteArray(0)

        fun thumbnailOptions(bounds: BitmapFactory.Options): BitmapFactory.Options {
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= THUMBNAIL_EDGE_PX) sample *= 2
            return BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
        }

        fun createExifThumbnail(bytes: ByteArray, target: File): File? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, thumbnailOptions(bounds)) ?: return null
            return try {
                writeThumbnail(target) { output ->
                    if (maxOf(bounds.outWidth, bounds.outHeight) <= THUMBNAIL_EDGE_PX) {
                        output.write(bytes)
                        true
                    } else {
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 70, output)
                    }
                }
            } finally {
                bitmap.recycle()
            }
        }

        fun writeThumbnail(target: File, write: (OutputStream) -> Boolean): File? {
            target.parentFile?.mkdirs()
            val partial = File(target.parentFile, ".${target.name}.${UUID.randomUUID()}.part")
            return try {
                if (partial.outputStream().use(write) && commitCacheFile(partial, target)) target else null
            } finally {
                partial.delete()
            }
        }
    }
}

private class FileSourceMediaDataSource(private val source: FileSource, private val path: String, private val size: Long) : MediaDataSource() {
    override fun getSize(): Long = size
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, requested: Int): Int {
        if (position < 0 || requested <= 0) return -1
        val bytes = kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) { source.readRange(path, position, requested.coerceAtMost(1024 * 1024)) }
        if (bytes.isEmpty()) return -1
        bytes.copyInto(buffer, offset)
        return bytes.size
    }
    override fun close() = Unit
}

internal fun extractExifThumbnail(jpeg: ByteArray, onIncomplete: () -> Unit = {}): ByteArray? {
    if (jpeg.size < 4 || jpeg[0] != 0xff.toByte() || jpeg[1] != 0xd8.toByte()) return null
    fun incomplete(): ByteArray? {
        onIncomplete()
        return null
    }
    var position = 2
    while (position < jpeg.size) {
        if (jpeg[position] != 0xff.toByte()) return null
        while (position < jpeg.size && jpeg[position] == 0xff.toByte()) position++
        if (position >= jpeg.size) return incomplete()
        val marker = jpeg[position++].toInt() and 0xff
        if (marker == 0xd9 || marker == 0xda) return null
        if (marker == 0x01 || marker in 0xd0..0xd7) continue
        if (position + 2 > jpeg.size) return incomplete()
        val length = ((jpeg[position].toInt() and 0xff) shl 8) or (jpeg[position + 1].toInt() and 0xff)
        if (length < 2) return null
        val start = position + 2
        val end = start.toLong() + length - 2L
        if (end > jpeg.size) return incomplete()
        if (marker == 0xe1) parseExifThumbnail(jpeg, start, end.toInt())?.let { return it }
        position = end.toInt()
    }
    return incomplete()
}

private fun parseExifThumbnail(bytes: ByteArray, start: Int, end: Int): ByteArray? {
    val signature = byteArrayOf(0x45, 0x78, 0x69, 0x66, 0, 0)
    if (end - start < 14 || !bytes.copyOfRange(start, start + 6).contentEquals(signature)) return null
    val tiff = start + 6
    val littleEndian = when {
        bytes[tiff] == 0x49.toByte() && bytes[tiff + 1] == 0x49.toByte() -> true
        bytes[tiff] == 0x4d.toByte() && bytes[tiff + 1] == 0x4d.toByte() -> false
        else -> return null
    }
    fun u16(index: Int): Int? {
        if (index < tiff || index.toLong() + 2 > end) return null
        val first = bytes[index].toInt() and 0xff
        val second = bytes[index + 1].toInt() and 0xff
        return if (littleEndian) first or (second shl 8) else (first shl 8) or second
    }
    fun u32(index: Int): Long? {
        if (index < tiff || index.toLong() + 4 > end) return null
        var value = 0L
        if (littleEndian) for (shift in 0..24 step 8) value = value or ((bytes[index + shift / 8].toLong() and 0xff) shl shift)
        else for (offset in 0..3) value = (value shl 8) or (bytes[index + offset].toLong() and 0xff)
        return value
    }
    fun absolute(offset: Long, size: Long = 0): Int? {
        val absolute = tiff.toLong() + offset
        if (offset < 0 || size < 0 || absolute < tiff || absolute + size < absolute || absolute + size > end) return null
        return absolute.toInt()
    }
    if (u16(tiff + 2) != 42) return null
    val ifd0 = absolute(u32(tiff + 4) ?: return null, 2) ?: return null
    val ifd0Count = u16(ifd0) ?: return null
    val ifd0End = ifd0.toLong() + 2L + ifd0Count.toLong() * 12
    if (ifd0End + 4 > end) return null
    val ifd1Offset = u32(ifd0End.toInt()) ?: return null
    if (ifd1Offset == 0L) return null
    val ifd1 = absolute(ifd1Offset, 2) ?: return null
    val count = u16(ifd1) ?: return null
    if (ifd1.toLong() + 2L + count.toLong() * 12 + 4 > end) return null
    var thumbnailOffset: Long? = null
    var thumbnailLength: Long? = null
    repeat(count) { index ->
        val entry = ifd1 + 2 + index * 12
        val tag = u16(entry) ?: return null
        val type = u16(entry + 2) ?: return null
        val values = u32(entry + 4) ?: return null
        val value = u32(entry + 8) ?: return null
        if (type == 4 && values >= 1) when (tag) {
            0x0201 -> thumbnailOffset = value
            0x0202 -> thumbnailLength = value
        }
    }
    val offset = thumbnailOffset ?: return null
    val length = thumbnailLength ?: return null
    if (length <= 0 || length > Int.MAX_VALUE) return null
    val thumbnailStart = absolute(offset, length) ?: return null
    val thumbnailEnd = thumbnailStart + length.toInt()
    if (thumbnailEnd < thumbnailStart || bytes[thumbnailStart] != 0xff.toByte() || bytes.getOrNull(thumbnailStart + 1) != 0xd8.toByte()) return null
    return bytes.copyOfRange(thumbnailStart, thumbnailEnd)
}

private val SIBLING_COVER_STEMS = listOf("cover", "folder", "front", "albumart", "album", "artwork")
private val SIBLING_COVER_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp")

/** 按优先级列出同目录中可作为封面的文件名（保留原始大小写）。 */
internal fun siblingCoverCandidates(names: List<String>): List<String> = SIBLING_COVER_STEMS.mapNotNull { stem ->
    names.firstOrNull { name ->
        val base = name.substringBeforeLast('.', name)
        val extension = name.substringAfterLast('.', "")
        base.equals(stem, ignoreCase = true) && extension.lowercase(Locale.ROOT) in SIBLING_COVER_EXTENSIONS
    }
}

internal fun pickSiblingCoverName(names: List<String>): String? = siblingCoverCandidates(names).firstOrNull()
