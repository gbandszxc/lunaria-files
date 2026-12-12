package com.github.gbandszxc.lunariafiles.domain.reader

import com.github.gbandszxc.lunariafiles.data.CodeLanguage
import com.github.gbandszxc.lunariafiles.data.RandomAccessReader
import com.github.gbandszxc.lunariafiles.data.ReadingMode
import com.github.gbandszxc.lunariafiles.data.TextEncoding
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow

internal data class DocumentInfo(
    val title: String,
    val author: String = "",
    val autoMode: ReadingMode = ReadingMode.Novel,
    val language: CodeLanguage = CodeLanguage.Html,
    val encoding: TextEncoding = TextEncoding.Utf8,
    val canChangeEncoding: Boolean = false,
    val cover: String? = null,
    val sample: ByteArray? = null,
)

internal data class ReaderCatalog(
    val chapters: List<Chapter> = emptyList(),
    val totalChars: Long? = null,
    val indexing: Boolean = false,
    val warning: String? = null,
)

/** 纯文本块与电子书的 spine 资源共用同一导航模型。图像位置对应正文中的 U+FFFC。 */
internal data class ReaderSection(
    val resource: String,
    val text: String,
    val previous: String?,
    val next: String?,
    val firstLine: Long = 1L,
    val continued: Boolean = false,
    val syntax: SyntaxState = SyntaxState(),
    val markup: String? = null,
    val anchors: Map<String, Int> = emptyMap(),
    // EPUB 目录可能使用缩写或别名，排版以 XHTML 中实际标题的位置为准。
    val headingOffsets: Set<Int> = emptySet(),
    val fallbackTitle: String? = null,
    val images: Map<Int, String> = emptyMap(),
    val position: Double = 0.0,
    val extent: Double = 1.0,
    val resumeResource: String = resource,
) {
    fun content(mode: ReadingMode): String = when {
        mode == ReadingMode.Code && markup != null -> markup
        mode != ReadingMode.Novel && images.isNotEmpty() -> text.replace('\uFFFC', ' ')
        else -> text
    }

    fun progress(offset: Int, length: Int): Int =
        ((position + extent * offset / length.coerceAtLeast(1)) * 100).toInt().coerceIn(0, 100)
}

internal interface ReaderDocument : AutoCloseable {
    val info: DocumentInfo
    val catalog: StateFlow<ReaderCatalog>

    suspend fun section(resource: String): ReaderSection
    /** 后台分页只读取正文，不逐节发布目录变化。 */
    suspend fun sectionForPagination(resource: String): ReaderSection = section(resource)
    suspend fun index() = Unit
    suspend fun image(resource: String): ByteArray? = null
    override fun close() = Unit
}

/** 有些 FileSource 在实际 EOF 之前就短读，不能据一次 readAt 判定文档或 ZIP 条目已结束。 */
internal suspend fun RandomAccessReader.readUpTo(offset: Long, count: Int): ByteArray {
    requireDocument(offset >= 0L && count >= 0, "文档偏移无效")
    if (count == 0) return ByteArray(0)
    currentCoroutineContext().ensureActive()
    val first = readAt(offset, count)
    if (first.size == count || first.isEmpty()) return first
    var read = first.size
    var result: ByteArray? = null
    while (read < count) {
        currentCoroutineContext().ensureActive()
        val part = readAt(offset + read, count - read)
        if (part.isEmpty()) break
        if (result == null) result = first.copyOf(count)
        part.copyInto(result, read)
        read += part.size
    }
    return when {
        result == null -> first
        read == count -> result
        else -> result.copyOf(read)
    }
}

internal suspend fun RandomAccessReader.readExactly(offset: Long, count: Int): ByteArray =
    readUpTo(offset, count).also { requireDocument(it.size == count, "文档未完整读取，请检查文件或网络连接") }

internal suspend inline fun <T> optionalResource(block: () -> T): T? = try {
    block()
} catch (cancelled: kotlinx.coroutines.CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}
