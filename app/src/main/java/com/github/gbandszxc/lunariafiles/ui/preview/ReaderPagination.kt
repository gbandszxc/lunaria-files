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
                // 优先完整段落。单行超过分片上限时避免把非 BMP 字符一分为二。
                if (lastBreak > start) end = lastBreak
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
): List<ReaderPage> {
    val pages = mutableListOf<ReaderPage>()
    var first = 0
    while (first < lines.size) {
        var i = first
        var extra = 0f
        val offsets = mutableListOf<Float>()
        while (i < lines.size) {
            val row = lines[i]
            // 翻页、查目录和恢复进度使用同一组页边界，跳章后上一章末段不会挤在标题上方。
            if (i != first && row.start in chapterStarts) break
            if (i != first && row.startsParagraph) extra += paragraphSpacing
            val shift = extra - lines[first].top
            if (i != first && row.bottom + shift > height) break
            offsets += shift
            i++
        }
        pages += ReaderPage(lines[first].start, lines.getOrNull(i)?.start ?: textLength, first until i, offsets)
        first = i
    }
    return pages
}
