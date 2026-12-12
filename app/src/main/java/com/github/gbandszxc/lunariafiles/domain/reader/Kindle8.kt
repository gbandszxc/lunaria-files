package com.github.gbandszxc.lunariafiles.domain.reader

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val InvalidIndex = "AZW3 章节结构损坏或使用了未支持的排版"
private data class Tag(val key: Int, val width: Int, val mask: Int, val control: Int)
private data class IndexRecord(val name: String, val values: Map<Int, List<Int>>) {
    fun value(key: Int, n: Int = 0): Int = values[key]?.getOrNull(n) ?: throw ReaderError(InvalidIndex)
}

private fun ByteBuffer.u8(index: Int): Int = get(index).toInt() and 0xff

private fun ByteBuffer.indexRecord(from: Int, to: Int, controls: Int, tags: List<Tag>): IndexRecord {
    val keyLength = u8(from)
    val control = from + 1 + keyLength
    var pos = control + controls
    requireDocument(pos <= to, InvalidIndex)
    val key = String(array(), from + 1, keyLength, Charsets.US_ASCII)
    fun number(): Int {
        var value = 0
        repeat(5) {
            requireDocument(pos < to && value <= Int.MAX_VALUE ushr 7, InvalidIndex)
            val byte = u8(pos++)
            value = (value shl 7) or (byte and 0x7f)
            if (byte >= 128) return value
        }
        throw ReaderError(InvalidIndex)
    }
    // TAGX 声明每个控制字节对应的字段。多位掩码全置位时，先读字节长度再读变长整数。
    val lengths = IntArray(tags.size)
    for ((i, tag) in tags.withIndex()) {
        val bits = u8(control + tag.control) and tag.mask
        lengths[i] = if (bits == tag.mask && Integer.bitCount(bits) > 1) {
            -number()
        } else {
            (bits ushr Integer.numberOfTrailingZeros(tag.mask)) * tag.width
        }
    }
    val values = mutableMapOf<Int, List<Int>>()
    for ((i, count) in lengths.withIndex()) {
        if (count == 0) continue
        requireDocument(count in -1024..128, InvalidIndex)
        values[tags[i].key] = if (count < 0) {
            val end = pos - count
            buildList { while (pos < end) add(number()) }
        } else List(count) { number() }
    }
    return IndexRecord(key, values)
}

private suspend fun PalmBook.index(record: Int): List<IndexRecord> {
    val root = ByteBuffer.wrap(record(record))
    requireDocument(root.limit() >= 28 && root.int == 0x494e4458, InvalidIndex)
    val table = root.getInt(4)
    val records = root.getInt(24)
    requireDocument(table in 28..root.limit() - 12 && root.getInt(table) == 0x54414758 && records in 1..256, InvalidIndex)
    val length = root.getInt(table + 4)
    val controls = root.getInt(table + 8)
    requireDocument(length in 12..minOf(512, root.limit() - table) && length % 4 == 0 && controls in 1..16, InvalidIndex)
    val tags = mutableListOf<Tag>()
    var control = 0
    for (pos in table + 12 until table + length step 4) {
        if (root.u8(pos + 3) == 1) {
            control++
        } else {
            val tag = Tag(root.u8(pos), root.u8(pos + 1), root.u8(pos + 2), control)
            requireDocument(control < controls && tag.mask > 0 && tag.width in 1..8, InvalidIndex)
            tags.add(tag)
        }
    }
    val rows = mutableListOf<IndexRecord>()
    for (section in 1..records) {
        val data = ByteBuffer.wrap(record(record + section, 128 * 1024))
        requireDocument(data.limit() >= 28 && data.int == 0x494e4458, InvalidIndex)
        val start = data.getInt(20)
        val count = data.getInt(24)
        requireDocument(start in 28..data.limit() - 4 && data.getInt(start) == 0x49445854 &&
            count in 0..(data.limit() - start - 4) / 2 && rows.size + count <= 24_000, InvalidIndex)
        fun entry(i: Int): Int = if (i == count) start else data.getShort(start + 4 + 2 * i).toInt() and 0xffff
        for (i in 0 until count) {
            val from = entry(i)
            val to = entry(i + 1)
            requireDocument(from in 28 until to && to <= start, InvalidIndex)
            rows.add(data.indexRecord(from, to, controls, tags))
        }
    }
    return rows
}

/** KF8 第一个 flow 是 XHTML。按 SKEL / FRAG 索引将每节片段插入骨架，跳过其后的 CSS、字体等内容。 */
internal suspend fun PalmBook.reflowKindle8(header: ByteBuffer, bytes: ByteArray): ByteArray {
    requireDocument(header.getInt(20) >= 240, InvalidIndex)
    val flowRecord = header.getInt(192)
    val end = if (flowRecord > 0 && hasRecord(flowRecord)) {
        val flows = ByteBuffer.wrap(record(flowRecord))
        requireDocument(flows.limit() >= 20 && flows.int == 0x46445354 && flows.getInt(12) == 0, InvalidIndex)
        flows.getInt(16).also { requireDocument(it in 1..bytes.size, InvalidIndex) }
    } else bytes.size
    val fragmentIndex = header.getInt(248)
    val skeletonIndex = header.getInt(252)
    if (skeletonIndex <= 0 && fragmentIndex <= 0) return bytes.copyOf(end)
    val skeletons = index(skeletonIndex)
    val fragments = index(fragmentIndex)
    val output = ByteArrayOutputStream(end)
    var cursor = 0
    for ((section, skeleton) in skeletons.withIndex()) {
        currentCoroutineContext().ensureActive()
        val start = skeleton.value(6)
        val length = skeleton.value(6, 1)
        val count = skeleton.value(1)
        requireDocument(start in 0..end && length in 0..end - start &&
            count in 0..fragments.size - cursor && output.size() + length <= end, InvalidIndex)
        var copied = 0
        var inserted = 0
        repeat(count) {
            val fragment = fragments[cursor++]
            val position = fragment.name.toIntOrNull() ?: throw ReaderError(InvalidIndex)
            val insertion = position - start - inserted
            val displacement = fragment.value(6)
            val size = fragment.value(6, 1)
            requireDocument(fragment.value(3) == section && insertion in copied..length &&
                displacement in 0..end - start - length && size in 0..end - start - length - displacement &&
                output.size() + length - copied + size <= end, InvalidIndex)
            output.write(bytes, start + copied, insertion - copied)
            output.write(bytes, start + length + displacement, size)
            copied = insertion
            inserted += size
        }
        output.write(bytes, start + copied, length - copied)
    }
    requireDocument(cursor == fragments.size && output.size() > 0, InvalidIndex)
    return output.toByteArray()
}
