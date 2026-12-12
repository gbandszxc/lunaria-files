package com.github.gbandszxc.lunariafiles.domain.reader

import com.github.gbandszxc.lunariafiles.data.RandomAccessReader
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val MaxDirectoryBytes = 8 * 1024 * 1024
private const val MaxEntries = 30_000
internal const val MaxMetadataBytes = 2 * 1024 * 1024
internal const val MaxChapterBytes = 4 * 1024 * 1024
internal const val MaxImageBytes = 12 * 1024 * 1024

private fun ByteBuffer.uint16(offset: Int): Int = getShort(offset).toInt() and 0xffff
private fun ByteBuffer.uint32(offset: Int): Long = getInt(offset).toLong() and 0xffff_ffff
private fun ByteArray.littleEndian(): ByteBuffer = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)

internal fun decodeHref(value: String): String? = try {
    URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
} catch (_: IllegalArgumentException) {
    null
}

/** 只解析容器内相对引用。绝对路径、外部协议和跳出容器的引用都不能成为文件源路径。 */
internal fun bookPath(base: String, href: String): String? {
    val target = decodeHref(href.trim().substringBefore('#').substringBefore('?')) ?: return null
    if (target.isEmpty()) return base.takeIf { it.isNotEmpty() }
    if (target.startsWith('/') || target.any { it == '\\' || it == ':' || it < ' ' }) return null
    val parts = base.split('/').dropLast(1).toMutableList()
    for (part in target.split('/')) {
        when (part) {
            "", "." -> Unit
            ".." -> if (parts.isEmpty()) return null else parts.removeAt(parts.lastIndex)
            else -> parts.add(part)
        }
    }
    return parts.joinToString("/").ifEmpty { null }
}

private data class Entry(
    val offset: Long,
    val compressed: Long,
    val size: Long,
    val method: Int,
    val encrypted: Boolean,
    val crc: Long,
)

/** EPUB 只允许 stored/deflated。读取中央目录与请求的成员，不写临时文件，也不扫描无关图片。 */
internal class BookArchive private constructor(
    private val reader: RandomAccessReader,
    private val directoryOffset: Long,
    private val entries: Map<String, Entry>,
) {
    companion object {
        suspend fun open(reader: RandomAccessReader, size: Long): BookArchive {
            requireDocument(size >= 22, "EPUB 文件不完整")
            var end = reader.readExactly(size - 22, 22).littleEndian()
            if (end.getInt(0) != 0x06054b50 || end.uint16(20) != 0) {
                val count = minOf(size, 65_535L + 22).toInt()
                val tail = reader.readExactly(size - count, count).littleEndian()
                val at = (count - 22 downTo 0).firstOrNull { index ->
                    tail.getInt(index) == 0x06054b50 && tail.uint16(index + 20) + index + 22 == count
                } ?: throw ReaderError("EPUB 缺少有效的 ZIP 目录")
                end = ByteBuffer.wrap(tail.array(), at, 22).slice().order(ByteOrder.LITTLE_ENDIAN)
            }
            val total = end.uint16(10)
            val length = end.uint32(12)
            val offset = end.uint32(16)
            requireDocument(end.getInt(4) == 0 && total == end.uint16(8), "暂不支持分卷 EPUB")
            requireDocument(total in 1..MaxEntries && length <= MaxDirectoryBytes && offset + length <= size - 22,
                "EPUB 目录过大、损坏或使用了 ZIP64")
            val directory = reader.readExactly(offset, length.toInt()).littleEndian()
            val entries = HashMap<String, Entry>(total)
            var p = 0
            repeat(total) {
                if (it % 512 == 0) currentCoroutineContext().ensureActive()
                requireDocument(p + 46 <= length && directory.getInt(p) == 0x02014b50, "EPUB 目录已损坏")
                val nameLength = directory.uint16(p + 28)
                val next = p + 46 + nameLength + directory.uint16(p + 30) + directory.uint16(p + 32)
                requireDocument(next <= length && nameLength in 1..4096, "EPUB 资源名无效")
                val name = String(directory.array(), p + 46, nameLength, Charsets.UTF_8)
                requireDocument(!name.startsWith('/') && '\\' !in name && ':' !in name && ".." !in name.split('/') &&
                    name.none { char -> char < ' ' } && name !in entries, "EPUB 包含重复或越界资源路径")
                if (!name.endsWith('/')) {
                    entries[name] = Entry(
                        offset = directory.uint32(p + 42),
                        compressed = directory.uint32(p + 20),
                        size = directory.uint32(p + 24),
                        method = directory.uint16(p + 10),
                        encrypted = directory.uint16(p + 8) and 1 != 0,
                        crc = directory.uint32(p + 16),
                    )
                }
                p = next
            }
            return BookArchive(reader, offset, entries)
        }
    }

    operator fun contains(name: String): Boolean = name in entries

    suspend fun read(name: String, maxBytes: Int): ByteArray {
        val entry = entries[name] ?: throw ReaderError("EPUB 缺少所需资源")
        requireDocument(!entry.encrypted, "暂不支持受保护的 EPUB")
        requireDocument(entry.method == 0 || entry.method == 8, "不支持该 EPUB 的压缩方式")
        requireDocument(entry.size <= maxBytes && entry.compressed <= maxBytes + 65_536L,
            "EPUB 单个章节或图片过大，无法安全载入")
        requireDocument(entry.offset + 30 <= directoryOffset, "EPUB 条目位置无效")
        val header = reader.readExactly(entry.offset, 30).littleEndian()
        requireDocument(header.getInt(0) == 0x04034b50 && header.uint16(8) == entry.method && header.uint16(6) and 1 == 0,
            "EPUB 资源头已损坏或加密")
        val offset = entry.offset + 30 + header.uint16(26) + header.uint16(28)
        requireDocument(offset + entry.compressed <= directoryOffset, "EPUB 资源位置越界")
        val bytes = reader.readExactly(offset, entry.compressed.toInt())
        val data = if (entry.method == 0) bytes else inflate(bytes, entry.size.toInt())
        requireDocument(data.size.toLong() == entry.size && CRC32().apply { update(data) }.value == entry.crc,
            "EPUB 资源校验失败，文件可能已损坏")
        return data
    }

    private suspend fun inflate(compressed: ByteArray, size: Int): ByteArray {
        val inflater = Inflater(true)
        try {
            inflater.setInput(compressed)
            val output = ByteArray(size)
            var at = 0
            while (!inflater.finished() && at < size) {
                currentCoroutineContext().ensureActive()
                val count = inflater.inflate(output, at, minOf(64 * 1024, output.size - at))
                if (count <= 0) break
                at += count
            }
            // 额外探测一个字节，防止条目伪造解压大小，避免为大图复制整份解压缓冲区。
            val extra = if (inflater.finished()) 0 else inflater.inflate(ByteArray(1))
            requireDocument(at == size && extra == 0 && inflater.finished(), "EPUB 资源解压大小异常")
            return output
        } catch (_: DataFormatException) {
            throw ReaderError("EPUB 资源解压失败")
        } finally {
            inflater.end()
        }
    }
}
