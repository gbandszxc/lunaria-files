package com.github.gbandszxc.lunariafiles.domain.reader

import com.github.gbandszxc.lunariafiles.data.CodeLanguage
import com.github.gbandszxc.lunariafiles.data.RandomAccessReader
import com.github.gbandszxc.lunariafiles.data.ReadingOptions
import com.github.gbandszxc.lunariafiles.data.TextEncoding
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.yield

private const val BlockBytes = 64 * 1024
private data class Block(
    val start: Long,
    val bytes: Int,
    val firstLine: Long,
    val continued: Boolean,
    val syntax: SyntaxState,
)
private data class DecodedBlock(val text: String, val bytes: Int)

/** 未结束的块尽量切在行末。超长行让 CharsetDecoder 保留未消耗的多字节字符，下一块接着解码。 */
private fun decodeBlock(
    data: ByteArray,
    encoding: TextEncoding,
    last: Boolean,
): DecodedBlock {
    val width = if (encoding == TextEncoding.Utf16Be || encoding == TextEncoding.Utf16Le) 2 else 1
    var length = data.size
    if (!last) {
        length -= length % width
        var i = length - width
        while (i >= length * 3 / 4) {
            if (data[i + if (encoding == TextEncoding.Utf16Be) 1 else 0].toInt() == 10 &&
                (width == 1 || data[i + if (encoding == TextEncoding.Utf16Be) 0 else 1].toInt() == 0)
            ) {
                length = i + width
                break
            }
            i -= width
        }
    }
    val input = ByteBuffer.wrap(data, 0, length)
    val decoder = encoding.charset.newDecoder()
        .onMalformedInput(CodingErrorAction.REPLACE)
        .onUnmappableCharacter(CodingErrorAction.REPLACE)
    val output = CharBuffer.allocate(length + 1)
    val status = decoder.decode(input, output, last)
    requireDocument(status.isUnderflow, "当前编码无法解码文档，请尝试其他编码")
    var size = input.position()
    var text = String(output.array(), 0, output.position())
    if (!last && text.endsWith('\r')) {
        size -= width
        text = text.dropLast(1)
    }
    requireDocument(last || size > 0, "文档包含无法识别的字符")
    return DecodedBlock(text.replace("\r\n", "\n").replace('\r', '\n'), size)
}

internal class TextDocument private constructor(
    private val reader: RandomAccessReader,
    private val size: Long?,
    private val language: CodeLanguage,
    override val info: DocumentInfo,
    skip: Int,
    prefix: ByteArray,
) : ReaderDocument {
    override val catalog = MutableStateFlow(ReaderCatalog(indexing = true))
    private val lock = Mutex()
    private val blocks = mutableListOf<Block>()
    private val chapterIndex = ChapterIndex()
    private var nextByte = skip.toLong()
    private var nextChar = 0L
    private var line = 1L
    private var continued = false
    private var syntax = SyntaxState()
    private var remainder = prefix.copyOfRange(skip, prefix.size)
    private var eof = false
    private var lastUpdate = 0L
    private val recent = object : LinkedHashMap<Long, String>(3, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, String>?): Boolean = size > 3
    }

    companion object {
        suspend fun open(media: StreamingMedia, options: ReadingOptions): TextDocument {
            val item = media.item
            val reader = media.source.openRandomAccess(item.handle.path, item.size)
            try {
                val prefix = reader.readUpTo(0, minOf(item.size ?: Long.MAX_VALUE, BlockBytes + 4L).toInt())
                val sample = sampleText(prefix, options.encoding)
                val language = detectLanguage(item.name, sample.text)
                val info = DocumentInfo(
                    title = item.name,
                    autoMode = detectMode(item.name, language, sample.text),
                    language = language,
                    encoding = sample.encoding,
                    canChangeEncoding = true,
                    sample = prefix.copyOf(minOf(prefix.size, 768)),
                )
                return TextDocument(
                    reader, item.size, options.language.takeUnless { it == CodeLanguage.Auto } ?: language,
                    info, sample.skip, prefix,
                )
            } catch (error: Throwable) {
                reader.close()
                throw error
            }
        }
    }

    private suspend fun append() {
        val count = minOf(BlockBytes + 1L, size?.minus(nextByte) ?: Long.MAX_VALUE).toInt()
        val bytes = when {
            remainder.size >= count -> remainder
            remainder.isEmpty() -> reader.readUpTo(nextByte, count)
            else -> remainder + reader.readUpTo(nextByte + remainder.size, count - remainder.size)
        }
        requireDocument(size == null || bytes.size >= count, "文档读取中断，请检查文件或网络连接")
        val last = bytes.size <= BlockBytes && (size == null || nextByte + bytes.size == size)
        val (text, consumed) = decodeBlock(if (last) bytes else bytes.copyOf(BlockBytes), info.encoding, last)
        val block = Block(nextByte, consumed, line, continued, syntax)
        blocks += block
        recent[nextByte] = text
        val continues = !last && !text.endsWith('\n')
        chapterIndex.append(nextByte.toString(), text, nextChar, continued, continues)
        syntax = scanSyntax(text, language, syntax)
        continued = continues
        line += text.count { it == '\n' }
        nextByte += consumed
        nextChar += text.length
        remainder = bytes.copyOfRange(consumed, bytes.size)
        eof = last
        val now = System.nanoTime()
        if (last || blocks.size == 1 || now - lastUpdate > 250_000_000) {
            val chapters = if (catalog.value.chapters.size == chapterIndex.size) catalog.value.chapters else chapterIndex.snapshot()
            catalog.value = ReaderCatalog(chapters, nextChar.takeIf { last }, indexing = !last)
            lastUpdate = now
        }
    }

    /**
     * 进度随块起点附带该行的排版上下文。恢复 NAS 长篇先只读命中块，后台再从开头补建章节。
     * 常规目录与页间跳转仍只传字节位置，版本或编码变化时丢弃附加上下文。
     */
    private fun resumeResource(block: Block, previous: Long?): String {
        if (previous == null || size == null) return block.start.toString()
        val syntax = block.syntax
        val flags = (if (block.continued) 1 else 0) or (if (syntax.markupTag) 2 else 0) or
            (if (syntax.oversizedLine) 4 else 0) or (if (syntax.kind == TokenKind.StringLiteral) 8 else 0)
        return listOf(
            block.start, "v1", block.bytes, previous, block.firstLine, info.encoding.name, language.name, flags, syntax.delimiter,
        ).joinToString("|")
    }

    private suspend fun restoredSection(resource: String, start: Long): ReaderSection? {
        if (size == null || start <= nextByte || start >= size) return null
        val fields = resource.split('|')
        if (fields.size != 9 || fields[1] != "v1" || fields[5] != info.encoding.name || fields[6] != language.name) return null
        val bytes = fields[2].toIntOrNull()?.takeIf { it in 1..BlockBytes && it <= size - start } ?: return null
        val previous = fields[3].toLongOrNull()?.takeIf { it >= 0 && start - it in 1..BlockBytes } ?: return null
        val number = fields[4].toLongOrNull()?.takeIf { it in 1..start + 1 } ?: return null
        val flags = fields[7].toIntOrNull()?.takeIf { it in 0..15 } ?: return null
        val syntax = SyntaxState(
            delimiter = fields[8].takeIf { it.length <= 3 } ?: return null,
            kind = if (flags and 8 != 0) TokenKind.StringLiteral else TokenKind.Comment,
            markupTag = flags and 2 != 0,
            oversizedLine = flags and 4 != 0,
        )
        val block = Block(start, bytes, number, flags and 1 != 0, syntax)
        return load(block, previous, hasNext = start + bytes < size)
    }

    override suspend fun section(resource: String): ReaderSection = lock.withLock {
        val target = resource.substringBefore('|').toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        if ('|' in resource) restoredSection(resource, target)?.let { return@withLock it }
        while (!eof && (blocks.isEmpty() || nextByte <= target)) append()
        val search = blocks.binarySearchBy(target) { it.start }
        val index = if (search >= 0) search else (-search - 2).coerceIn(blocks.indices)
        load(blocks[index], blocks.getOrNull(index - 1)?.start, !eof || index < blocks.lastIndex)
    }

    private suspend fun load(block: Block, previous: Long?, hasNext: Boolean): ReaderSection {
        val text = recent[block.start] ?: decodeBlock(
            reader.readExactly(block.start, block.bytes), info.encoding, last = true,
        ).text.also { recent[block.start] = it }
        val total = size?.takeIf { it > 0 }?.toDouble()
        return ReaderSection(
            resource = block.start.toString(),
            text = text,
            previous = previous?.toString(),
            next = if (hasNext) (block.start + block.bytes).toString() else null,
            firstLine = block.firstLine,
            continued = block.continued,
            syntax = block.syntax,
            position = if (total != null) block.start / total else 0.0,
            extent = if (total != null) block.bytes / total else 0.0,
            resumeResource = resumeResource(block, previous),
        )
    }

    override suspend fun index() {
        try {
            while (true) {
                currentCoroutineContext().ensureActive()
                lock.withLock { if (eof) return else append() }
                yield()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            catalog.value = ReaderCatalog(chapterIndex.snapshot(), warning = "目录索引中断，可继续翻页")
        }
    }

    override fun close() = reader.close()
}
