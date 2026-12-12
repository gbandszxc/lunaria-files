package com.github.gbandszxc.lunariafiles.ui.preview

import com.github.gbandszxc.lunariafiles.data.CodeLanguage
import com.github.gbandszxc.lunariafiles.data.ReadingMode
import com.github.gbandszxc.lunariafiles.domain.reader.ReaderSection
import com.github.gbandszxc.lunariafiles.domain.reader.SyntaxState
import com.github.gbandszxc.lunariafiles.domain.reader.scanSyntax
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val MaxWindowChars = 4096
private const val MaxWindowLines = 160

/** 分片只限制一次文字测量的成本，实际分页始终按排版后的可见高度计算。 */
internal data class TextWindow(
    val start: Int,
    val end: Int,
    val firstLine: Long,
    val syntax: SyntaxState,
    val image: String? = null,
)

internal data class ReaderContent(val text: String, val windows: List<TextWindow>) {
    fun at(offset: Int): TextWindow {
        val index = windows.binarySearchBy(offset) { it.start }
        return windows[if (index >= 0) index else (-index - 2).coerceIn(windows.indices)]
    }
}

internal suspend fun readerContent(
    section: ReaderSection,
    mode: ReadingMode,
    language: CodeLanguage,
): ReaderContent {
    val text = section.content(mode)
    val images = if (mode == ReadingMode.Novel) section.images else emptyMap()
    val windows = mutableListOf<TextWindow>()
    var start = 0
    var line = section.firstLine
    var syntax = section.syntax
    do {
        currentCoroutineContext().ensureActive()
        val image = images[start]
        val upper = minOf(text.length, start + MaxWindowChars)
        var end = start
        var lines = 0
        var lastBreak = -1
        if (image != null) {
            end++
            if (text.getOrNull(end) == '\n') {
                lines++
                end++
            }
        } else {
            while (end < upper && lines < MaxWindowLines) {
                if (text[end] == '\uFFFC' && end in images) break
                if (text[end++] == '\n') {
                    lastBreak = end
                    lines++
                }
            }
            if (end == upper && end < text.length && lastBreak != end) {
                // 优先完整段落。超长段前只有少量文字时继续测量，避免章名独占一页。
                val keepParagraph = mode != ReadingMode.Novel || lastBreak - start >= MaxWindowChars / 2
                if (lastBreak > start && keepParagraph) end = lastBreak
                else if (text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end--
            }
        }
        val oversized = mode == ReadingMode.Code && end < text.length && text.getOrNull(end - 1) != '\n'
        if (oversized) syntax = syntax.copy(oversizedLine = true)
        windows += TextWindow(start, end, line, syntax, image)
        if (mode == ReadingMode.Code && end < text.length) {
            syntax = scanSyntax(text.substring(start, end), language, syntax)
        }
        line += lines
        start = end
    } while (start < text.length)
    return ReaderContent(text, windows)
}

internal data class VisualLine(
    val start: Int,
    val top: Float,
    val bottom: Float,
    val sourceLine: Long,
    val startsParagraph: Boolean,
)

internal data class ReaderPage(
    val start: Int,
    val end: Int,
    val rows: IntRange,
    val offsets: List<Float>,
)

/** 用原始字符起点定位。折行后的行号沿用源行，空行有真实高度，段距不挤占下一页的首行。 */
internal fun pageRanges(
    lines: List<VisualLine>,
    textLength: Int,
    height: Float,
    paragraphSpacing: Float,
    chapterStarts: Set<Int> = emptySet(),
    continues: Boolean = false,
): List<ReaderPage> {
    if (lines.isEmpty()) return emptyList()
    // 段距前缀和让任意页段都能按同一规则测高，页首永远没有额外段距。
    val spaces = FloatArray(lines.size)
    for (index in 1 until lines.size) {
        spaces[index] = spaces[index - 1] + if (lines[index].startsParagraph) paragraphSpacing else 0f
    }
    fun shift(first: Int, row: Int) = spaces[row] - spaces[first] - lines[first].top
    fun extent(first: Int, last: Int) = lines[last].bottom + shift(first, last)

    val starts = mutableListOf(0)
    for (row in 1 until lines.size) {
        if (lines[row].start in chapterStarts || extent(starts.last(), row) > height) starts += row
    }
    // 4096 字或 160 行的测量边界不应留下只有一两行的残页。只均衡还在延续的这一章，
    // 从后往前借行，不增加页数、不越过章首，也不改变真实章末、插图和书末的留白。
    if (continues && starts.size > 1) {
        val chapter = starts.indexOfLast { lines[it].start in chapterStarts }.coerceAtLeast(0)
        var last = lines.lastIndex
        for (page in starts.lastIndex downTo chapter + 1) {
            val average = extent(starts[chapter], last) / (page - chapter + 1)
            val limit = minOf(height, average)
            while (starts[page] > starts[page - 1] + 1 && extent(starts[page] - 1, last) <= limit) {
                starts[page]--
            }
            last = starts[page] - 1
        }
    }
    return starts.mapIndexed { index, first ->
        val end = starts.getOrNull(index + 1) ?: lines.size
        val rows = first until end
        ReaderPage(lines[first].start, lines.getOrNull(end)?.start ?: textLength, rows, rows.map { shift(first, it) })
    }
}
