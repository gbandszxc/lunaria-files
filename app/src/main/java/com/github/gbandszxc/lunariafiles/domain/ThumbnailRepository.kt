package com.github.gbandszxc.lunariafiles.domain

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.os.Build
import com.github.gbandszxc.lunariafiles.data.BufferedRandomAccessReader
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.FileSource
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.data.RandomAccessReader
import com.github.gbandszxc.lunariafiles.data.SmbFileSource
import com.github.gbandszxc.lunariafiles.data.cacheKey
import com.github.gbandszxc.lunariafiles.data.commitCacheFile
import com.github.gbandszxc.lunariafiles.domain.reader.ReaderError
import com.github.gbandszxc.lunariafiles.domain.reader.hasBookCover
import com.github.gbandszxc.lunariafiles.domain.reader.readBookCover
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.io.SequenceInputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class ThumbnailRepository internal constructor(
    private val cacheDir: File,
    private val exifThumbnailer: (ByteArray, File) -> File?,
    private val coverWriter: (ByteArray, File) -> File?,
) {
    internal constructor(
        cacheDir: File,
        exifThumbnailer: (ByteArray, File) -> File?,
    ) : this(cacheDir, exifThumbnailer, ::writeCoverWithBitmapFactory)

    // 已确认存在的缩略图缓存（cacheKey → File），受 CacheRepository.generation 自动失效保护。
    private val imageLocks = ConcurrentHashMap<String, Mutex>()
    private val resolvedThumbnails = ConcurrentHashMap<String, File>()
    // 仅记录“确认不存在缩略图/封面”的文件，绝不缓存网络超时等瞬时失败。
    private val missingThumbnails = ConcurrentHashMap<String, Boolean>()
    // 目录 → 共享封面缓存文件（NO_COVER_SENTINEL 表示已确认该目录无同级封面文件）。
    private val siblingCoverFiles = ConcurrentHashMap<String, File>()
    // 同一目录首次扫描只允许一个请求列目录/读封面，其余等待后直接复用共享文件。
    private val siblingLocks = ConcurrentHashMap<String, Mutex>()
    // 最近浏览过的目录条目清单（directoryKey → items），用于零开销定位同目录封面。
    private val knownDirectories = ConcurrentHashMap<String, List<FileItem>>()
    private val cacheInvalidationLock = Any()
    @Volatile private var lastCacheGeneration = CacheRepository.currentGeneration()

    constructor(context: Context) : this(context.cacheDir, ::createExifThumbnail, ::writeCoverWithBitmapFactory)

    fun rememberDirectory(sourceKey: String, parentPath: String, items: List<FileItem>) {
        invalidateIfCacheCleared()
        val key = directoryKey(sourceKey, parentPath)
        if (knownDirectories.size >= MAX_KNOWN_DIRECTORIES && !knownDirectories.containsKey(key)) {
            knownDirectories.clear()
        }
        knownDirectories[key] = items
    }

    /** O(1) 内存级命中检查（不触发磁盘或网络 I/O），供音频打开瞬间同步展示封面。 */
    fun peekCachedFile(item: FileItem): File? {
        invalidateIfCacheCleared()
        if (!item.supportsThumbnail()) return null
        val key = item.cacheKey()
        resolvedThumbnails[key]?.takeIf { it.exists() && it.length() > 0L }?.let { return it }
        if (item.kind == FileKind.Audio) {
            val dirKey = directoryKey(item.handle.sourceKey, item.handle.path.substringBeforeLast('/', ""))
            val dirCover = siblingCoverFiles[dirKey]
            if (dirCover != null && dirCover !== NO_COVER_SENTINEL && dirCover.exists() && dirCover.length() > 0L) {
                return dirCover
            }
        }
        return null
    }

    /** 在 IO 线程批量查找目录内已落盘或内存命中的缩略图，避免浏览器加载首帧白闪。 */
    suspend fun findCachedFiles(items: List<FileItem>): Map<String, File> = withContext(Dispatchers.IO) {
        invalidateIfCacheCleared()
        val result = HashMap<String, File>(items.size)
        for (item in items) {
            if (!item.supportsThumbnail()) continue
            val key = item.cacheKey()
            val cached = peekCachedFile(item) ?: diskCacheFile(item.kind, key)?.takeIf { it.exists() && it.length() > 0L }?.also {
                resolvedThumbnails[key] = it
            }
            if (cached != null) result[key] = cached
        }
        result
    }

    suspend fun thumbnailFile(source: FileSource, item: FileItem): File? = withContext(Dispatchers.IO) {
        invalidateIfCacheCleared()
        if (!item.supportsThumbnail()) return@withContext null
        val key = item.cacheKey()
        peekCachedFile(item)?.let { return@withContext it }
        if (missingThumbnails.containsKey(key)) return@withContext null
        lockFor(key).withLock {
            peekCachedFile(item)?.let { return@withLock it }
            if (missingThumbnails.containsKey(key)) return@withLock null
            when (item.kind) {
                FileKind.Image -> thumbnailFileLocked(source, item, key)
                FileKind.Audio -> audioCover(source, item, key)
                FileKind.Video -> videoFrame(source, item, key)
                FileKind.Text -> bookCover(source, item, key)
                FileKind.Directory, FileKind.Other -> null
            }
        }
    }

    private suspend fun thumbnailFileLocked(source: FileSource, item: FileItem, key: String): File? {
        val file = File(cacheDir, "image-thumbs/${hash(key)}.jpg")
        if (file.exists() && file.length() > 0L) {
            resolvedThumbnails[key] = file
            return file
        }
        val path = item.handle.path
        if (source is LocalFileSource) {
            val localFile = runCatching { source.resolveExistingFile(path) }.getOrNull()
            if (localFile != null && localFile.isFile) {
                return localImageThumbnail(localFile, file, key)
            }
        }
        var prefix = ByteArray(0)
        var incomplete = false
        var embedded: ByteArray? = null
        source.openRandomAccess(path, item.size).use { reader ->
            prefix = reader.readAt(0L, EXIF_INITIAL_BYTES)
            embedded = extractExifThumbnail(prefix) { incomplete = true }
            if (incomplete && prefix.size == EXIF_INITIAL_BYTES) {
                val extra = reader.readAt(prefix.size.toLong(), EXIF_MAX_BYTES - prefix.size)
                if (extra.isNotEmpty()) {
                    prefix += extra
                    embedded = extractExifThumbnail(prefix)
                }
            }
        }
        embedded?.let { exifBytes ->
            exifThumbnailer(exifBytes, file)?.let { thumbnail ->
                resolvedThumbnails[key] = thumbnail
                return thumbnail
            }
        }
        return streamThumbnail(source, item, file, prefix, key)?.also { resolvedThumbnails[key] = it }
    }

    private fun localImageThumbnail(localFile: File, target: File, key: String): File? {
        var prefix = readFilePrefix(localFile, EXIF_INITIAL_BYTES)
        var incomplete = false
        var embedded = extractExifThumbnail(prefix) { incomplete = true }
        if (incomplete && prefix.size == EXIF_INITIAL_BYTES) {
            prefix = readFilePrefix(localFile, EXIF_MAX_BYTES)
            embedded = extractExifThumbnail(prefix)
        }
        embedded?.let { exifBytes ->
            exifThumbnailer(exifBytes, target)?.let { thumbnail ->
                resolvedThumbnails[key] = thumbnail
                return thumbnail
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(prefix, 0, prefix.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            BitmapFactory.decodeFile(localFile.path, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            missingThumbnails[key] = true
            return null
        }
        val bitmap = BitmapFactory.decodeFile(localFile.path, thumbnailOptions(bounds))
        if (bitmap == null) {
            missingThumbnails[key] = true
            return null
        }
        return try {
            writeThumbnail(target) { bitmap.compress(Bitmap.CompressFormat.JPEG, 70, it) }
                ?.also { resolvedThumbnails[key] = it }
        } finally {
            bitmap.recycle()
        }
    }

    private fun readFilePrefix(file: File, maxBytes: Int): ByteArray = RandomAccessFile(file, "r").use { raf ->
        val toRead = minOf(maxBytes.toLong(), raf.length().coerceAtLeast(0L)).toInt()
        if (toRead <= 0) return@use ByteArray(0)
        val buffer = ByteArray(toRead)
        var total = 0
        while (total < toRead) {
            val read = raf.read(buffer, total, toRead - total)
            if (read <= 0) break
            total += read
        }
        if (total == toRead) buffer else buffer.copyOf(total)
    }

    private fun lockFor(key: String): Mutex = imageLocks[key] ?: Mutex().let { imageLocks.putIfAbsent(key, it) ?: it }

    private suspend fun streamThumbnail(
        source: FileSource,
        item: FileItem,
        target: File,
        prefix: ByteArray,
        key: String,
    ): File? {
        val path = item.handle.path
        val fullInPrefix = item.size != null && prefix.size.toLong() >= item.size
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(prefix, 0, prefix.size, bounds)
        val hadBoundsInPrefix = bounds.outWidth > 0 && bounds.outHeight > 0
        if (!hadBoundsInPrefix) {
            if (fullInPrefix) {
                missingThumbnails[key] = true
                return null
            }
            source.openStream(path, item.size).use { BitmapFactory.decodeStream(it, null, bounds) }
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            missingThumbnails[key] = true
            return null
        }
        val options = thumbnailOptions(bounds)
        val bitmap = when {
            fullInPrefix -> BitmapFactory.decodeByteArray(prefix, 0, prefix.size, options)
            hadBoundsInPrefix && source is SmbFileSource -> {
                val tailStream = source.openStreamFrom(path, prefix.size.toLong(), item.size)
                SequenceInputStream(ByteArrayInputStream(prefix), tailStream).use { combined ->
                    BitmapFactory.decodeStream(combined, null, options)
                }
            }
            else -> source.openStream(path, item.size).use { input ->
                BitmapFactory.decodeStream(input, null, options)
            }
        }
        if (bitmap == null) {
            missingThumbnails[key] = true
            return null
        }
        return try {
            currentCoroutineContext().ensureActive()
            writeThumbnail(target) { bitmap.compress(Bitmap.CompressFormat.JPEG, 70, it) }
        } finally {
            bitmap.recycle()
        }
    }

    private suspend fun bookCover(source: FileSource, item: FileItem, key: String): File? {
        val target = diskCacheFile(FileKind.Text, key) ?: return null
        if (target.isFile && target.length() > 0L) {
            resolvedThumbnails[key] = target
            return target
        }
        val picture = try {
            readBookCover(StreamingMedia(source, item))
        } catch (_: ReaderError) {
            return null
        }
        if (picture == null) {
            missingThumbnails[key] = true
            return null
        }
        currentCoroutineContext().ensureActive()
        return writeCover(target, picture)?.also { resolvedThumbnails[key] = it }
    }

    private suspend fun audioCover(source: FileSource, item: FileItem, key: String): File? {
        val target = File(cacheDir, "covers/${hash(key)}.jpg")
        if (target.exists() && target.length() > 0L) {
            resolvedThumbnails[key] = target
            return target
        }
        siblingCoverFile(source, item)?.let { shared ->
            resolvedThumbnails[key] = shared
            return shared
        }
        when (val embedded = probeEmbeddedCover(source, item)) {
            is EmbeddedCoverResult.Found -> {
                val written = writeCover(target, embedded.bytes)
                if (written != null) {
                    resolvedThumbnails[key] = written
                    return written
                }
                missingThumbnails[key] = true
                return null
            }
            EmbeddedCoverResult.Absent -> {
                missingThumbnails[key] = true
                return null
            }
            EmbeddedCoverResult.Failed -> return null
            EmbeddedCoverResult.Unsupported -> {
                val picture = try {
                    withRetriever(source, item) { it.embeddedPicture }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    return null
                }
                if (picture == null) {
                    missingThumbnails[key] = true
                    return null
                }
                val written = writeCover(target, picture)
                if (written != null) resolvedThumbnails[key] = written else missingThumbnails[key] = true
                return written
            }
        }
    }

    /**
     * 只读取标签区解析内嵌封面，避免 MediaMetadataRetriever 在 SMB 上随机读取整段数据。
     * internal 供单测直接构造 fake FileSource 验证局部读取。
     */
    internal suspend fun embeddedCoverFast(source: FileSource, item: FileItem): ByteArray? =
        (probeEmbeddedCover(source, item) as? EmbeddedCoverResult.Found)?.bytes

    private suspend fun probeEmbeddedCover(source: FileSource, item: FileItem): EmbeddedCoverResult = try {
        val path = item.handle.path
        source.openRandomAccess(path, item.size).use { reader ->
            val prefix = reader.readAt(0L, TAG_PREFIX_BYTES)
            when {
                prefix.isEmpty() -> EmbeddedCoverResult.Absent
                AudioBinaryTags.startsWithAscii(prefix, "fLaC") -> flacEmbeddedCover(reader, prefix)
                AudioBinaryTags.startsWithAscii(prefix, "ID3") -> id3EmbeddedCover(reader, prefix)
                prefix.size >= 8 && AudioBinaryTags.ascii(prefix, 4, 4) == "ftyp" -> {
                    val bytes = AudioBinaryTags.mp4EmbeddedCover(reader, item.size, MAX_EMBEDDED_PICTURE_BYTES)
                    if (bytes != null) EmbeddedCoverResult.Found(bytes) else EmbeddedCoverResult.Absent
                }
                AudioBinaryTags.startsWithAscii(prefix, "OggS") -> {
                    val bytes = AudioBinaryTags.oggEmbeddedCover(reader, prefix)
                    if (bytes != null) EmbeddedCoverResult.Found(bytes) else EmbeddedCoverResult.Absent
                }
                item.name.endsWith(".mp3", ignoreCase = true) && prefix.size >= 2 &&
                    (prefix[0].toInt() and 0xff) == 0xff && (prefix[1].toInt() and 0xe0) == 0xe0 -> {
                    EmbeddedCoverResult.Absent
                }
                else -> EmbeddedCoverResult.Unsupported
            }
        }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        EmbeddedCoverResult.Failed
    }

    /**
     * FLAC 元数据块是链表结构，块头自带本块长度，因此按块头逐块跳转：
     * 只读块头（前缀内切片或精确读 4 字节）即可跳过任意大小的 padding/seektable，
     * 不会因块体超出前缀而放弃；在单一 [RandomAccessReader] 句柄上完成全部跳转。
     */
    private suspend fun flacEmbeddedCover(reader: RandomAccessReader, prefix: ByteArray): EmbeddedCoverResult {
        var offset = 4
        var visited = 0
        while (visited++ < MAX_FLAC_METADATA_BLOCKS) {
            val header = readFlacHeaderAt(reader, prefix, offset) ?: return EmbeddedCoverResult.Absent
            val start = offset + 4L
            val end = start + header.length
            if (end > MAX_FLAC_BLOCK_BYTES) return EmbeddedCoverResult.Absent
            when (header.type) {
                FLAC_PICTURE_BLOCK -> {
                    val body = readFlacBlock(reader, prefix, start, end, MAX_EMBEDDED_PICTURE_BYTES)
                        ?: return EmbeddedCoverResult.Absent
                    val picture = AudioBinaryTags.flacPicture(body) ?: return EmbeddedCoverResult.Absent
                    return if (picture.data.isNotEmpty()) {
                        EmbeddedCoverResult.Found(picture.data)
                    } else {
                        EmbeddedCoverResult.Absent
                    }
                }
                FLAC_VORBIS_COMMENT_BLOCK -> {
                    // 注释块读不到或没有封面时继续向后找 PICTURE 块，而不是直接放弃。
                    val body = readFlacBlock(reader, prefix, start, end, MAX_VORBIS_COMMENT_BYTES)
                    val encoded = body?.let { AudioBinaryTags.vorbisComments(it)["METADATA_BLOCK_PICTURE"] }
                    if (encoded != null) {
                        val decoded = AudioBinaryTags.decodeBase64(encoded)
                        val picture = decoded?.let(AudioBinaryTags::flacPicture)
                        if (picture != null && picture.data.isNotEmpty()) {
                            return EmbeddedCoverResult.Found(picture.data)
                        }
                    }
                }
            }
            if (header.last || end <= offset) return EmbeddedCoverResult.Absent
            offset = end.toInt()
        }
        return EmbeddedCoverResult.Absent
    }

    private suspend fun readFlacHeaderAt(reader: RandomAccessReader, prefix: ByteArray, offset: Int): AudioBinaryTags.FlacBlockHeader? {
        if (offset >= 0 && offset + 4 <= prefix.size) {
            return AudioBinaryTags.flacBlockHeader(prefix, offset)
        }
        val bytes = reader.readAt(offset.toLong(), FLAC_BLOCK_HEADER_BYTES)
        return bytes.takeIf { it.size == FLAC_BLOCK_HEADER_BYTES }
            ?.let { AudioBinaryTags.flacBlockHeader(it, 0) }
    }

    private suspend fun readFlacBlock(
        reader: RandomAccessReader,
        prefix: ByteArray,
        start: Long,
        end: Long,
        maxBytes: Int,
    ): ByteArray? {
        val length = end - start
        if (length !in 1..maxBytes.toLong()) return null
        val body = if (end <= prefix.size) {
            prefix.copyOfRange(start.toInt(), end.toInt())
        } else {
            reader.readAt(start, length.toInt())
        }
        return body.takeIf { it.size >= length }
    }

    private suspend fun id3EmbeddedCover(reader: RandomAccessReader, prefix: ByteArray): EmbeddedCoverResult {
        val tagLength = AudioBinaryTags.id3TagLength(prefix) ?: return EmbeddedCoverResult.Unsupported
        if (tagLength > MAX_ID3_TAG_BYTES) return EmbeddedCoverResult.Unsupported
        val tag = if (tagLength <= prefix.size) {
            prefix
        } else {
            prefix + reader.readAt(prefix.size.toLong(), tagLength - prefix.size)
        }
        if (tag.size < tagLength) return EmbeddedCoverResult.Absent
        val data = AudioBinaryTags.id3Picture(tag)?.data?.takeIf(ByteArray::isNotEmpty)
        return if (data != null) EmbeddedCoverResult.Found(data) else EmbeddedCoverResult.Absent
    }

    /** 同目录封面文件优先于内嵌封面；同一目录只解码/落盘一次，多首曲目共享同一个缓存文件。 */
    private suspend fun siblingCoverFile(source: FileSource, item: FileItem): File? {
        val parentPath = item.handle.path.substringBeforeLast('/', "")
        val directoryKey = directoryKey(item.handle.sourceKey, parentPath)
        siblingCoverFiles[directoryKey]?.let { cached ->
            if (cached === NO_COVER_SENTINEL) return null
            if (cached.exists() && cached.length() > 0L) return cached
        }
        return siblingLockFor(directoryKey).withLock {
            siblingCoverFiles[directoryKey]?.let { cached ->
                if (cached === NO_COVER_SENTINEL) return@withLock null
                if (cached.exists() && cached.length() > 0L) return@withLock cached
            }
            val items = knownDirectories[directoryKey] ?: try {
                source.list(parentPath).also { knownDirectories[directoryKey] = it }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // 列举失败不缓存结论，避免一次网络抖动把目录永久判定为无封面。
                return@withLock null
            }
            val itemsByName = items.associateBy(FileItem::name)
            var resolvedFile: File? = null
            var hadTransientFailure = false
            for (name in siblingCoverCandidates(items.map(FileItem::name))) {
                val candidate = itemsByName[name] ?: continue
                val dirCacheKey = "$directoryKey|$name|${candidate.size ?: ""}|${candidate.modifiedAtMillis ?: ""}"
                val target = File(cacheDir, "covers/dir-${hash(dirCacheKey)}.jpg")
                if (target.exists() && target.length() > 0L) {
                    resolvedFile = target
                    break
                }
                val candidatePath = if (parentPath.isEmpty()) name else "$parentPath/$name"
                if (source is LocalFileSource) {
                    val localFile = runCatching { source.resolveExistingFile(candidatePath) }.getOrNull()
                    if (localFile != null && localFile.isFile) {
                        val written = writeCoverFromFile(target, localFile)
                        if (written != null) {
                            resolvedFile = written
                            break
                        }
                        continue
                    }
                }
                val readSize = candidate.size?.coerceAtMost(COVER_PREFIX_BYTES.toLong())?.toInt() ?: COVER_PREFIX_BYTES
                val data = try {
                    source.readPrefix(candidatePath, readSize)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    hadTransientFailure = true
                    break
                }
                if (data.isNotEmpty()) {
                    val written = writeCover(target, data)
                    if (written != null) {
                        resolvedFile = written
                        break
                    }
                }
            }
            if (resolvedFile != null) {
                siblingCoverFiles[directoryKey] = resolvedFile
            } else if (!hadTransientFailure) {
                siblingCoverFiles[directoryKey] = NO_COVER_SENTINEL
            }
            resolvedFile
        }
    }

    private fun siblingLockFor(directoryKey: String): Mutex =
        siblingLocks[directoryKey] ?: Mutex().let { siblingLocks.putIfAbsent(directoryKey, it) ?: it }

    private fun writeCoverFromFile(target: File, file: File): File? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sample = coverSampleSize(bounds.outWidth, bounds.outHeight)
        val bitmap = decodeCoverFile(file.path, sample, Bitmap.Config.ARGB_8888)
            ?: decodeCoverFile(file.path, sample, Bitmap.Config.RGB_565)
            ?: return null
        return writeCoverBitmap(target, bitmap)
    }

    private fun writeCover(target: File, picture: ByteArray): File? = coverWriter(picture, target)

    private suspend fun videoFrame(source: FileSource, item: FileItem, key: String): File? {
        val target = File(cacheDir, "video-frames/${hash(key)}.jpg")
        if (target.exists() && target.length() > 0L) {
            resolvedThumbnails[key] = target
            return target
        }
        val bitmap = try {
            withRetriever(source, item) { retriever ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    retriever.getScaledFrameAtTime(
                        VIDEO_FRAME_TIME_US,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        THUMBNAIL_EDGE_PX,
                        THUMBNAIL_EDGE_PX,
                    ) ?: retriever.getScaledFrameAtTime(
                        0L,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        THUMBNAIL_EDGE_PX,
                        THUMBNAIL_EDGE_PX,
                    )
                } else {
                    retriever.getFrameAtTime(VIDEO_FRAME_TIME_US, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return null
        }
        if (bitmap == null) {
            missingThumbnails[key] = true
            return null
        }
        return try {
            val scaled = scaleDownIfNeeded(bitmap, THUMBNAIL_EDGE_PX)
            try {
                writeThumbnail(target) { scaled.compress(Bitmap.CompressFormat.JPEG, 82, it) }
                    ?.also { resolvedThumbnails[key] = it }
            } finally {
                if (scaled !== bitmap) scaled.recycle()
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxEdge: Int): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        val longest = maxOf(width, height)
        if (longest <= maxEdge || longest <= 0) return bitmap
        val ratio = maxEdge.toFloat() / longest
        val targetWidth = (width * ratio).toInt().coerceAtLeast(1)
        val targetHeight = (height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)
    }

    private fun diskCacheFile(kind: FileKind, key: String): File? = when (kind) {
        FileKind.Image -> File(cacheDir, "image-thumbs/${hash(key)}.jpg")
        FileKind.Audio, FileKind.Text -> File(cacheDir, "covers/${hash(key)}.jpg")
        FileKind.Video -> File(cacheDir, "video-frames/${hash(key)}.jpg")
        FileKind.Directory, FileKind.Other -> null
    }

    private fun invalidateIfCacheCleared() {
        val current = CacheRepository.currentGeneration()
        if (current == lastCacheGeneration) return
        synchronized(cacheInvalidationLock) {
            if (current != lastCacheGeneration) {
                resolvedThumbnails.clear()
                missingThumbnails.clear()
                siblingCoverFiles.clear()
                knownDirectories.clear()
                lastCacheGeneration = current
            }
        }
    }

    private fun directoryKey(sourceKey: String, parentPath: String): String = "$sourceKey|$parentPath"

    private fun hash(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        val chars = CharArray(32)
        for (i in 0 until 16) {
            val b = digest[i].toInt() and 0xff
            chars[i * 2] = HEX_CHARS[b ushr 4]
            chars[i * 2 + 1] = HEX_CHARS[b and 0x0f]
        }
        return String(chars)
    }

    private inline fun <T> withRetriever(source: FileSource, item: FileItem, block: (MediaMetadataRetriever) -> T): T {
        val retriever = MediaMetadataRetriever()
        var mediaDataSource: MediaDataSource? = null
        return try {
            val localFile = (source as? LocalFileSource)?.let {
                runCatching { it.resolveExistingFile(item.handle.path) }.getOrNull()
            }
            if (localFile != null && localFile.isFile) {
                retriever.setDataSource(localFile.path)
            } else {
                val buffered = BufferedRandomAccessReader.forMetadata(
                    source.openRandomAccess(item.handle.path, item.size),
                    item.size,
                )
                mediaDataSource = BufferedMediaDataSource(buffered, item.size ?: -1L)
                retriever.setDataSource(mediaDataSource)
            }
            block(retriever)
        } finally {
            runCatching { mediaDataSource?.close() }
            runCatching { retriever.release() }
        }
    }

    private sealed interface EmbeddedCoverResult {
        class Found(val bytes: ByteArray) : EmbeddedCoverResult
        data object Absent : EmbeddedCoverResult
        data object Failed : EmbeddedCoverResult
        data object Unsupported : EmbeddedCoverResult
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
        const val MAX_KNOWN_DIRECTORIES = 64
        val NO_COVER_SENTINEL = File("")
        val HEX_CHARS = "0123456789abcdef".toCharArray()

        fun writeCoverWithBitmapFactory(picture: ByteArray, target: File): File? {
            if (picture.isEmpty()) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(picture, 0, picture.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val sample = coverSampleSize(bounds.outWidth, bounds.outHeight)
            val bitmap = decodeCover(picture, sample, Bitmap.Config.ARGB_8888)
                ?: decodeCover(picture, sample, Bitmap.Config.RGB_565)
                ?: return null
            return writeCoverBitmap(target, bitmap)
        }

        fun coverSampleSize(width: Int, height: Int): Int {
            var sample = 1
            while (maxOf(width, height) / sample > COVER_MAX_EDGE_PX) sample *= 2
            return sample
        }

        fun writeCoverBitmap(target: File, bitmap: Bitmap): File? {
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

        fun decodeCover(picture: ByteArray, sample: Int, config: Bitmap.Config): Bitmap? = runCatching {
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

        fun decodeCoverFile(path: String, sample: Int, config: Bitmap.Config): Bitmap? = runCatching {
            BitmapFactory.decodeFile(
                path,
                BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = config
                },
            )
        }.getOrNull()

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
            if (maxOf(bounds.outWidth, bounds.outHeight) <= THUMBNAIL_EDGE_PX && bounds.outMimeType == "image/jpeg") {
                val probe = BitmapFactory.decodeByteArray(
                    bytes,
                    0,
                    bytes.size,
                    BitmapFactory.Options().apply {
                        inSampleSize = 4
                        inPreferredConfig = Bitmap.Config.RGB_565
                    },
                ) ?: return null
                probe.recycle()
                return writeThumbnail(target) { output ->
                    output.write(bytes)
                    true
                }
            }
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, thumbnailOptions(bounds)) ?: return null
            return try {
                writeThumbnail(target) { bitmap.compress(Bitmap.CompressFormat.JPEG, 70, it) }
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

private class BufferedMediaDataSource(
    private val reader: RandomAccessReader,
    private val size: Long,
) : MediaDataSource() {
    override fun getSize(): Long = size

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, requested: Int): Int {
        if (position < 0 || requested <= 0) return -1
        val read = reader.readAtBlocking(position, buffer, offset, requested)
        return if (read <= 0) -1 else read
    }

    override fun close() = reader.close()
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

internal fun FileItem.supportsThumbnail(): Boolean = when (kind) {
    FileKind.Image, FileKind.Audio, FileKind.Video -> true
    FileKind.Text -> hasBookCover
    else -> false
}
