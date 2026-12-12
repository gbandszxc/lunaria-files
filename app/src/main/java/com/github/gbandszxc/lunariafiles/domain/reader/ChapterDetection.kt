package com.github.gbandszxc.lunariafiles.domain.reader

import com.github.gbandszxc.lunariafiles.data.ReadingLocation

internal data class Chapter(
    val title: String,
    val location: ReadingLocation,
    val depth: Int = 0,
    val anchor: String? = null,
)

private data class Heading(val number: Int?, val isVolume: Boolean)
private val numbered = Regex(
    """^(?:正文\s*)?第\s*([0-9零〇一二三四五六七八九十百千万两壹贰叁肆伍陆柒捌玖拾佰仟]{1,12})\s*([卷部篇章回节節集])(.*)$""",
)
private val compactTitle = Regex("""^(?!提到|提及|讲述|介绍|所述|里面|之后|之前|中的|亦然|[是有为的里中和])[\u3400-\u9fff]{1,14}$""")
private val volume = Regex("""^(?:[上中下前后後][部篇卷]|[卷部][0-9一二三四五六七八九十百]{1,5})(?:[\s:：·、.。—\-].*)?$""")
private val named = Regex(
    """^(?:楔子|前言|引子|序章?|序言|终章|終章|尾声|尾聲|后记|後記|番外(?:篇)?\s*[〇零一二三四五六七八九十0-9]*|prologue|epilogue)(?:[\s:：·、.。—\-〈《【「（(].*)?$""",
    RegexOption.IGNORE_CASE,
)
private val english = Regex(
    """^(chapter|book|part|volume)\s+([0-9]{1,9}|[ivxlcdm]{1,10})(?:[\s:.—\-].*)?$""",
    RegexOption.IGNORE_CASE,
)

private fun heading(title: String): Heading? {
    if (title.isEmpty() || title.length > 72 || title.endsWith('。')) return null
    if (title.first() !in "正第上中下前后後卷部楔引序终終尾番CcBbPpVvEe") return null
    val normalized = if (title.none { it in '０'..'９' }) title else buildString {
        for (char in title) append(if (char in '０'..'９') '0' + (char - '０') else char)
    }
    numbered.matchEntire(normalized)?.destructured?.let { (number, kind, suffix) ->
        if (suffix.isNotEmpty() && !suffix.first().isWhitespace() && suffix.first() !in ":：·、.。—-〈《【「（(" &&
            !compactTitle.matches(suffix)
        ) return null
        return Heading(number.toIntOrNull() ?: chineseNumber(number), kind in "部卷篇")
    }
    english.matchEntire(normalized)?.destructured?.let { (kind, number) ->
        return Heading(number.toIntOrNull() ?: romanNumber(number), !kind.equals("chapter", ignoreCase = true))
    }
    return when {
        volume.matches(normalized) -> Heading(null, true)
        named.matches(normalized) -> Heading(null, false)
        else -> null
    }
}

private fun chineseNumber(number: String): Int? {
    var total = 0
    var group = 0
    var current = 0
    for (char in number) {
        val unit = when (char) {
            '拾', '十' -> 10
            '佰', '百' -> 100
            '仟', '千' -> 1000
            '万' -> 10000
            else -> 0
        }
        if (unit == 10000) {
            total += (group + current).coerceAtLeast(1) * unit
            group = 0
            current = 0
        } else if (unit > 0) {
            group += current.coerceAtLeast(1) * unit
            current = 0
        } else {
            val digit = when (char) {
                '两' -> 2
                else -> maxOf("〇一二三四五六七八九".indexOf(char), "零壹贰叁肆伍陆柒捌玖".indexOf(char))
            }
            if (digit < 0 || current > 1_000_000) return null
            current = current * 10 + digit
        }
    }
    return total + group + current
}

private fun romanNumber(number: String): Int {
    var result = 0
    var previous = 0
    for (char in number.uppercase().reversed()) {
        val value = when (char) {
            'I' -> 1
            'V' -> 5
            'X' -> 10
            'L' -> 50
            'C' -> 100
            'D' -> 500
            else -> 1000
        }
        result += if (value < previous) -value else value
        previous = value
    }
    return result
}

private data class HeadingEntry(val title: String, val heading: Heading, val offset: Int, val end: Int)

private inline fun headings(text: String, firstContinued: Boolean, lastContinues: Boolean, visit: (HeadingEntry) -> Unit) {
    var start = 0
    while (start < text.length) {
        val end = text.indexOf('\n', start).let { if (it < 0) text.length else it }
        if (end - start in 1..96 && !(firstContinued && start == 0) && !(lastContinues && end == text.length)) {
            val title = text.substring(start, end).trim()
            val heading = heading(title)
            if (heading != null) visit(HeadingEntry(title, heading, start, end))
        }
        start = end + 1
    }
}

/** 目录列表、相隔数行的短笔记、单次提及章节都不能独立触发自动切换。 */
internal fun hasChapterSequence(sample: String): Boolean {
    val text = sample.replace("\r\n", "\n").replace('\r', '\n')
    var previous: HeadingEntry? = null
    var weakPairs = 0
    headings(text, firstContinued = false, lastContinues = false) { current ->
        val before = previous
        if (before != null) {
            val from = before.heading.number
            val to = current.heading.number
            val bodyLength = text.substring(before.end, current.offset).count { !it.isWhitespace() }
            val sequential = from != null && to != null && to == from + 1 && before.heading.isVolume == current.heading.isVolume
            if (sequential && bodyLength >= 12) return true
            if (sequential && bodyLength >= 2 && ++weakPairs >= 2) return true
            if (bodyLength >= 24 && (from == null || to == null) && ++weakPairs >= 2) return true
        }
        previous = current
    }
    return false
}

/** 只保存标题和稀疏位置。开头的重复目录在确认连续两项都重现时才剔除。 */
internal class ChapterIndex {
    private val entries = mutableListOf<Chapter>()
    private var inVolume = false
    private var bodyStart = 0
    private var previousEnd = 0L
    private var leadingCount = 0
    private var pastList = false
    private var pendingMatch = -1
    var size = 0
        private set

    fun append(resource: String, text: String, offset: Long, firstContinued: Boolean, lastContinues: Boolean) {
        headings(text, firstContinued, lastContinues) { entry ->
            if (entries.size >= 50_000) return
            val at = entries.size
            if (!pastList) {
                if (offset + entry.offset - previousEnd <= if (at == 0) 2048 else 12) leadingCount++ else pastList = true
            }
            if (bodyStart == 0 && leadingCount >= 2) {
                if (at == pendingMatch + 1 && pendingMatch >= 2 && entries[1].title == entry.title) {
                    bodyStart = pendingMatch
                    pastList = true
                }
                if (entries.first().title == entry.title) pendingMatch = at
            }
            if (entry.heading.isVolume) inVolume = true
            entries += Chapter(
                entry.title,
                ReadingLocation(resource, entry.offset),
                if (inVolume && !entry.heading.isVolume) 1 else 0,
            )
            size = entries.size - bodyStart
            previousEnd = offset + entry.end
        }
    }

    fun snapshot(): List<Chapter> = entries.drop(bodyStart)
}
