package com.github.gbandszxc.lunariafiles.domain

import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.github.gbandszxc.lunariafiles.data.BufferedRandomAccessReader
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileSource
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.data.RandomAccessReader
import com.github.gbandszxc.lunariafiles.data.SmbFileSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

data class StreamingMedia(val source: FileSource, val item: FileItem) {
    val uri: Uri by lazy { "lunariafiles://media/${Uri.encode(item.name)}".toUri() }
}

internal fun StreamingMedia.openPlaybackReader(): RandomAccessReader {
    val raw = if (source is SmbFileSource) source.openPlaybackReader(item)
        else source.openRandomAccess(item.handle.path, item.size)
    return if (source is LocalFileSource) raw else BufferedRandomAccessReader.forStreaming(raw, item.size)
}

data class TimedTextCue(val startMs: Long, val endMs: Long, val text: String)

internal class SharedMediaReader(private val media: StreamingMedia) : AutoCloseable {
    private val lock = Any()
    private var reader: RandomAccessReader? = null
    private var activeSources = 0
    private var idleCloseFuture: ScheduledFuture<*>? = null
    @Volatile private var closed = false

    fun acquireReader(): RandomAccessReader = synchronized(lock) {
        if (closed) throw IOException("媒体读取器已关闭")
        idleCloseFuture?.cancel(false)
        idleCloseFuture = null
        activeSources++
        reader ?: media.openPlaybackReader().also { reader = it }
    }

    fun releaseSource() {
        synchronized(lock) {
            activeSources = (activeSources - 1).coerceAtLeast(0)
            if (activeSources == 0 && !closed && reader != null) {
                idleCloseFuture?.cancel(false)
                idleCloseFuture = idleScheduler.schedule({ closeIfIdle() }, IDLE_CLOSE_SECONDS, TimeUnit.SECONDS)
            }
        }
    }

    private fun closeIfIdle() {
        val toClose = synchronized(lock) {
            if (activeSources == 0) reader.also { reader = null } else null
        }
        runCatching { toClose?.close() }
    }

    fun closeAsync() {
        val toClose = synchronized(lock) {
            if (closed) return
            closed = true
            idleCloseFuture?.cancel(false)
            idleCloseFuture = null
            activeSources = 0
            reader.also { reader = null }
        }
        if (toClose != null) {
            closeExecutor.execute { runCatching { toClose.close() } }
        }
    }

    override fun close() {
        val toClose = synchronized(lock) {
            closed = true
            idleCloseFuture?.cancel(false)
            idleCloseFuture = null
            activeSources = 0
            reader.also { reader = null }
        }
        runCatching { toClose?.close() }
    }

    private companion object {
        const val IDLE_CLOSE_SECONDS = 3L
        val idleScheduler = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "MediaReaderIdle").apply { isDaemon = true }
        }
        val closeExecutor = Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "MediaReaderClose").apply { isDaemon = true }
        }
    }
}

@OptIn(UnstableApi::class)
class FileSourceDataSource internal constructor(
    private val media: StreamingMedia,
    private val sharedReader: SharedMediaReader,
    private val ownsReader: Boolean = false,
    private val recovery: SmbPlaybackRecovery? = null,
) : BaseDataSource(false) {
    constructor(media: StreamingMedia) : this(media, SharedMediaReader(media), ownsReader = true)

    private var position = 0L
    private var remaining = 0L
    private var opened = false
    private var activeReader: RandomAccessReader? = null

    override fun open(dataSpec: DataSpec): Long {
        if (opened) close()
        transferInitializing(dataSpec)
        val size = media.item.size ?: C.LENGTH_UNSET.toLong()
        position = dataSpec.position
        remaining = when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
            size != C.LENGTH_UNSET.toLong() -> (size - position).coerceAtLeast(0)
            else -> C.LENGTH_UNSET.toLong()
        }
        activeReader = sharedReader.acquireReader()
        opened = true
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val reader = activeReader ?: return C.RESULT_END_OF_INPUT
        val requested = if (remaining != C.LENGTH_UNSET.toLong()) {
            minOf(length.toLong(), remaining).toInt()
        } else {
            length
        }
        val read = recovery?.read(reader, position, buffer, offset, requested)
            ?: reader.readAtBlocking(position, buffer, offset, requested)
        if (read <= 0) return C.RESULT_END_OF_INPUT
        position += read
        if (remaining != C.LENGTH_UNSET.toLong()) remaining -= read
        bytesTransferred(read)
        return read
    }

    override fun getUri(): Uri = media.uri

    override fun close() {
        if (opened) {
            opened = false
            activeReader = null
            sharedReader.releaseSource()
            transferEnded()
        }
        if (ownsReader) sharedReader.close()
    }

    class Factory internal constructor(
        private val media: StreamingMedia,
        private val sharedReader: SharedMediaReader,
        private val ownsReader: Boolean = false,
        private val recovery: SmbPlaybackRecovery? = null,
    ) : DataSource.Factory, AutoCloseable {
        constructor(media: StreamingMedia) : this(media, SharedMediaReader(media), ownsReader = true)

        override fun createDataSource(): DataSource = FileSourceDataSource(media, sharedReader, recovery = recovery)

        override fun close() {
            if (ownsReader) sharedReader.closeAsync()
        }
    }
}

fun parseLrc(text: String): List<TimedTextCue> {
    // `[offset:±毫秒]` 表示整体平移：正值让歌词延后，负值提前。标签行本身不是歌词。
    val offset = LRC_OFFSET.findAll(text).lastOrNull()?.groupValues?.get(1)?.toLongOrNull() ?: 0L
    val entries = text.lineSequence()
        .filterNot { LRC_OFFSET.containsMatchIn(it) }
        .flatMap { line ->
            val content = line.replace(LRC_TIME, "").trim()
            LRC_TIME.findAll(line).mapNotNull { match -> lrcTime(match.groupValues)?.let { it + offset to content } }
        }.sortedBy(Pair<Long, String>::first).toList()
    return entries.mapIndexed { index, entry ->
        TimedTextCue(entry.first, entries.getOrNull(index + 1)?.first ?: Long.MAX_VALUE, entry.second)
    }
}

/** 返回最后一个 `startMs <= positionMs` 的歌词下标；没有返回 -1。 */
internal fun currentCueIndex(cues: List<TimedTextCue>, positionMs: Long): Int {
    var low = 0
    var high = cues.lastIndex
    var result = -1
    while (low <= high) {
        val middle = (low + high) ushr 1
        if (cues[middle].startMs <= positionMs) {
            result = middle
            low = middle + 1
        } else {
            high = middle - 1
        }
    }
    return result
}

private const val MAX_SUBTITLE_BYTES = 1024 * 1024

enum class VideoSubtitleFormat(val extension: String) {
    Ass("ass"), Ssa("ssa"), Srt("srt");

    companion object {
        fun fromName(name: String): VideoSubtitleFormat? = entries.firstOrNull {
            name.substringAfterLast('.', "").equals(it.extension, ignoreCase = true)
        }
    }
}

sealed interface ExternalVideoSubtitle {
    data class Plain(val cues: List<TimedTextCue>) : ExternalVideoSubtitle
    data class Styled(val script: String) : ExternalVideoSubtitle
}

internal suspend fun readVideoSubtitle(source: FileSource, path: String): ExternalVideoSubtitle = withContext(Dispatchers.IO) {
    val format = requireNotNull(VideoSubtitleFormat.fromName(path)) { "字幕格式无效" }
    val bytes = source.readPrefix(path, MAX_SUBTITLE_BYTES + 1)
    require(bytes.size <= MAX_SUBTITLE_BYTES) { "字幕文件超过 1 MiB" }
    val script = decodeVideoSubtitle(bytes, path.substringAfterLast('/')).removePrefix("\uFEFF")
    if (format == VideoSubtitleFormat.Srt) {
        val cues = parseSrt(script).filter { it.startMs >= 0 && it.endMs > it.startMs && it.text.isNotBlank() }
            .sortedBy { it.startMs }
        require(cues.isNotEmpty()) { "字幕文件中没有可播放的内容" }
        ExternalVideoSubtitle.Plain(cues)
    } else {
        require(script.lineSequence().any { it.trim().startsWith("Dialogue:", ignoreCase = true) }) {
            "字幕文件中没有可播放的内容"
        }
        ExternalVideoSubtitle.Styled(script)
    }
}

private fun decodeVideoSubtitle(bytes: ByteArray, fileName: String): String {
    val bom = if (bytes.size >= 2) ((bytes[0].toInt() and 0xff) shl 8) or (bytes[1].toInt() and 0xff) else 0
    if (bom == 0xfffe || bom == 0xfeff) return bytes.toString(Charsets.UTF_16)
    val tags = subtitleTags(fileName.substringBeforeLast('.'))
    val legacyEncoding = when {
        "big5hkscs" in tags || ("big5" in tags && "hkscs" in tags) -> "Big5-HKSCS"
        "big5" in tags -> "Big5"
        tags.any { it in legacySimplifiedChineseEncodings } -> "GB18030"
        else -> return bytes.toString(Charsets.UTF_8)
    }
    // 编码标记也常用于区分语言，内容为 UTF-8 时继续按 UTF-8 读取。
    return try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        bytes.toString(Charset.forName(legacyEncoding))
    }
}

private val legacySimplifiedChineseEncodings = setOf("gb", "gb2312", "gbk", "gb18030")

fun parseSrt(text: String): List<TimedTextCue> = text.replace("\r\n", "\n").trim().split(Regex("\n{2,}")).mapNotNull { block ->
    val lines = block.lines()
    val timeIndex = lines.indexOfFirst { "-->" in it }
    if (timeIndex < 0) return@mapNotNull null
    val times = lines[timeIndex].split("-->", limit = 2).map(String::trim)
    val start = srtTime(times.getOrNull(0)) ?: return@mapNotNull null
    val end = srtTime(times.getOrNull(1)) ?: return@mapNotNull null
    TimedTextCue(start, end, lines.drop(timeIndex + 1).joinToString("\n").trim())
}

private val LRC_TIME = Regex("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?]")

private val LRC_OFFSET = Regex("\\[offset:\\s*([+-]?\\d+)]", RegexOption.IGNORE_CASE)

private fun lrcTime(parts: List<String>): Long? {
    val minutes = parts.getOrNull(1)?.toLongOrNull() ?: return null
    val seconds = parts.getOrNull(2)?.toLongOrNull() ?: return null
    val fraction = parts.getOrNull(3).orEmpty()
    val millis = when (fraction.length) { 1 -> fraction.toLongOrNull()?.times(100); 2 -> fraction.toLongOrNull()?.times(10); else -> fraction.take(3).padEnd(3, '0').toLongOrNull() } ?: 0
    return (minutes * 60 + seconds) * 1000 + millis
}

private fun srtTime(value: String?): Long? {
    val parts = value?.split(':', ',') ?: return null
    if (parts.size != 4) return null
    val numbers = parts.map { it.toLongOrNull() ?: return null }
    return ((numbers[0] * 60 + numbers[1]) * 60 + numbers[2]) * 1000 + numbers[3]
}
