package com.github.gbandszxc.lunariafiles.ui.preview

import com.github.gbandszxc.lunariafiles.data.CodeLanguage
import com.github.gbandszxc.lunariafiles.data.ReadingMode
import com.github.gbandszxc.lunariafiles.domain.reader.ReaderSection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class TextPreviewTest {
    @Test
    fun windowsPreserveEveryCharacterAndLineNumberIncludingBlankLinesAndMultibyteBoundaries() = runBlocking {
        val text = "长".repeat(4095) + "🌕".repeat(3201) + "\n\n/* 开始\n" + "这段注释跨过多个分片。\n".repeat(520) +
            "结束 */\n\nval end = true"
        val section = ReaderSection("0", text, previous = null, next = null, firstLine = 108)
        val content = readerContent(section, ReadingMode.Code, CodeLanguage.Kotlin)
        val windows = content.windows
        assertEquals(text, windows.joinToString("") { text.substring(it.start, it.end) })
        for (window in windows) {
            assertEquals(108L + text.take(window.start).count { it == '\n' }, window.firstLine)
            assertEquals(window, content.at(window.end - 1))
            assertFalse(text[window.start].isLowSurrogate())
        }
        assertTrue(windows.last().syntax.delimiter == "*/")
    }

    @Test
    fun illustrationsOccupyTheirOwnWindowsAndPlainModeStillShowsAllParagraphs() = runBlocking {
        val section = ReaderSection("chapter", "上段\n\uFFFC\n下段", null, null, images = mapOf(3 to "image"))
        val novel = readerContent(section, ReadingMode.Novel, CodeLanguage.Auto)
        assertEquals(listOf(null, "image", null), novel.windows.map { it.image })
        assertEquals(5, novel.at(5).start)
        val plain = readerContent(section, ReadingMode.Plain, CodeLanguage.Auto)
        assertEquals("上段\n \n下段", plain.text)
        assertEquals(1, plain.windows.size)
    }

    @Test
    fun artificialBoundariesBalanceOnlyTheContinuingChapterWithoutLosingOrClippingRows() {
        val lines = List(44) { row ->
            VisualLine(row * 2, row * 20f, (row + 1) * 20f, row + 1L, startsParagraph = true)
        }
        // 第一章仅三行，第二章还有后续分片。每页最多 20 行，直接按高度切会只剩一行。
        val chapters = setOf(0, 6)
        val natural = pageRanges(lines, 88, 480f, 4f, chapters)
        assertEquals(listOf(3, 20, 20, 1), natural.map { it.rows.count() })
        val balanced = pageRanges(lines, 88, 480f, 4f, chapters, continues = true)
        assertEquals(listOf(3, 14, 14, 13), balanced.map { it.rows.count() })
        assertEquals(natural.first(), balanced.first())
        assertEquals(lines.indices.toList(), balanced.flatMap { it.rows })
        for (page in balanced) {
            assertEquals(0f, lines[page.rows.first].top + page.offsets.first())
            assertTrue(lines[page.rows.last].bottom + page.offsets.last() <= 480f)
        }
    }

    @Test
    fun paginationFollowsMeasuredHeightAcrossWrapsAndNeverLosesTextWhenSpacingChanges() {
        val original = "春天的山路，一直延伸到海边。\n\n站台\n"
        val starts = listOf(0, 4, 9, 15, 16)
        val lines = starts.mapIndexed { index, start ->
            VisualLine(start, index * 20f, (index + 1) * 20f, when (index) {
                in 0..2 -> 1L
                3 -> 2L
                else -> 3L
            }, index == 0 || index >= 3)
        }
        for (height in listOf(10f, 20f, 39f, 41f, 65f, 400f)) {
            for (gap in listOf(0f, 8f, 24f)) {
                val pages = pageRanges(lines, original.length, height, gap)
                assertEquals(original, pages.joinToString("") { original.substring(it.start, it.end) })
                assertEquals(lines.indices.toList(), pages.flatMap { it.rows })
                for (page in pages) {
                    assertEquals(0f, lines[page.rows.first].top + page.offsets.first())
                    assertTrue(page.rows.count() == 1 || lines[page.rows.last].bottom + page.offsets.last() <= height)
                }
            }
        }
        assertEquals(listOf(0, 9, 15, 16), pageRanges(lines, original.length, 40f, 8f).map { it.start })
        // 章名之前即便还有空间也应断页，起始行本身是章名时不能产生空白页。
        val chapters = pageRanges(lines, original.length, 400f, 8f, setOf(0, 16))
        assertEquals(listOf(0, 16), chapters.map { it.start })
        assertEquals(original, chapters.joinToString("") { original.substring(it.start, it.end) })
        assertEquals(0f, lines.last().top + chapters.last().offsets.first())
    }
}
