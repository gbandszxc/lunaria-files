package com.github.gbandszxc.lunariafiles.ui.preview

import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.gbandszxc.lunariafiles.data.CodeLanguage
import com.github.gbandszxc.lunariafiles.data.CodeReadingSettings
import com.github.gbandszxc.lunariafiles.data.PlainReadingSettings
import com.github.gbandszxc.lunariafiles.data.ReadingLocation
import com.github.gbandszxc.lunariafiles.data.ReadingMode
import com.github.gbandszxc.lunariafiles.data.TextReadingSettings
import com.github.gbandszxc.lunariafiles.domain.reader.Chapter
import com.github.gbandszxc.lunariafiles.domain.reader.DocumentInfo
import com.github.gbandszxc.lunariafiles.domain.reader.ReaderCatalog
import com.github.gbandszxc.lunariafiles.domain.reader.ReaderSection
import com.github.gbandszxc.lunariafiles.ui.theme.TvDisplayScale
import com.github.gbandszxc.lunariafiles.ui.theme.TvTheme
import com.github.gbandszxc.lunariafiles.viewmodel.ReaderState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReaderPageLayoutTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun novelReflowsFromSourceAnchorsAndReversesAcrossEvictedMeasurementWindows() {
        val first = "第一章 风起\n" + "山".repeat(5000) + "\n\n"
        val source = first + "第二章 归航\n" + "远处的灯塔亮了起来。🌙\n".repeat(540)
        val section = ReaderSection("body", source, null, null)
        val chapters = listOf(
            Chapter("第一章 风起", ReadingLocation("body")),
            Chapter("第二章 归航", ReadingLocation("body", first.length)),
        )
        val state = ReaderState(info = DocumentInfo("远航"), section = section, catalog = ReaderCatalog(chapters))
        val content = runBlocking { readerContent(section, state.mode, state.language) }
        lateinit var spread: ReaderMeasurer
        lateinit var single: ReaderMeasurer
        compose.setContent {
            TvTheme {
                TvDisplayScale(1f) {
                    val larger = state.copy(
                        settings = state.settings.copy(
                            novel = state.settings.novel.copy(doublePage = false, fontSp = 26),
                        ),
                    )
                    val density = LocalDensity.current
                    fun area(reader: ReaderState) = with(density) {
                        readingArea(960.dp.roundToPx(), 540.dp.roundToPx(), reader.mode, reader.settings)
                    }
                    val columns = area(state)
                    val full = area(larger)
                    val smallFont = rememberReaderMeasurer(state, columns.width, columns.height)
                    val largeFont = rememberReaderMeasurer(larger, full.width, full.height)
                    SideEffect {
                        spread = smallFont
                        single = largeFont
                    }
                }
            }
        }
        compose.runOnIdle {
            fun measure(at: Int) = spread.layout(section, content, at)
            val initial = measure(0)
            val row = initial.rows.first { !it.heading && it.index == 1 }
            assertTrue(row.text.getLineEnd(1) - row.text.getLineStart(1) in 27..30)
            val starts = mutableListOf<Int>()
            var page = initial
            while (true) {
                starts += page.page.start
                val next = page.nextOffset ?: break
                assertEquals(page.page.end, next)
                assertTrue(next > page.page.start && !source[next].isLowSurrogate())
                page = measure(next)
                assertEquals(next, page.page.start)
            }
            assertEquals(source.length, page.page.end)
            assertTrue(first.length in starts)
            for (start in starts.asReversed()) {
                assertEquals(start, page.page.start)
                page.previousOffset?.let { page = measure(it) }
            }
            val anchor = starts[starts.size / 2]
            val reflow = single.layout(section, content, anchor).page
            assertTrue(anchor in reflow.start until reflow.end)
        }
    }

    @Test
    fun measuredCjkWrapsPreserveSourceLinesAndUnwrappedCodeCanReachItsLastColumn() {
        val source = "val message = \"" + "早晨的月亮🌙和云层。".repeat(40) + "\"\n\nprintln(message)"
        val section = ReaderSection("0", source, null, null, firstLine = 999)
        val state = ReaderState(
            info = DocumentInfo("sample.kt", autoMode = ReadingMode.Code, language = CodeLanguage.Kotlin),
            section = section, loading = false,
        )
        val content = runBlocking { readerContent(section, state.mode, state.language) }
        lateinit var wrapped: PageLayout
        lateinit var unwrapped: PageLayout
        compose.setContent {
            TvTheme {
                val soft = rememberReaderMeasurer(state, width = 640, height = 240).layout(section, content, 0)
                val fixed = rememberReaderMeasurer(
                    state.copy(settings = TextReadingSettings(code = CodeReadingSettings(wrapLines = false))),
                    width = 640,
                    height = 240,
                ).layout(section, content, 0)
                SideEffect {
                    wrapped = soft
                    unwrapped = fixed
                }
            }
        }
        compose.runOnIdle {
            assertTrue(wrapped.pages.size > 1)
            assertEquals(source, wrapped.pages.joinToString("") { source.substring(it.start, it.end) })
            assertEquals(listOf(999L, 1000L, 1001L), wrapped.lines.map { it.sourceLine }.distinct())
            assertTrue(wrapped.lines.count { it.sourceLine == 999L } > 1)
            for (page in wrapped.pages) {
                assertTrue(wrapped.lines[page.rows.last].bottom + page.offsets.last() <= 240f)
                assertTrue(!source[page.start].isLowSurrogate())
            }
            assertEquals(3, unwrapped.lines.size)
            assertTrue(unwrapped.panLimit > 0f)
            assertEquals(0f, wrapped.panLimit, 0f)
        }
    }

    @Test
    fun codeAndPlainTextAdjustFontSizeIndependently() {
        val sample = "val line = \"早晨的月亮和云层\"\n".repeat(12)
        val section = ReaderSection("0", sample, null, null, firstLine = 1)
        val codeBaseState = ReaderState(
            info = DocumentInfo("sample.kt", autoMode = ReadingMode.Code, language = CodeLanguage.Kotlin),
            section = section, loading = false,
        )
        val plainBaseState = ReaderState(
            info = DocumentInfo("note.txt", autoMode = ReadingMode.Plain),
            section = section, loading = false,
        )
        val codeContent = runBlocking { readerContent(section, ReadingMode.Code, CodeLanguage.Kotlin) }
        val plainContent = runBlocking { readerContent(section, ReadingMode.Plain, CodeLanguage.Auto) }
        lateinit var codeDefault: PageLayout
        lateinit var codeLarge: PageLayout
        lateinit var plainDefault: PageLayout
        lateinit var plainLarge: PageLayout
        compose.setContent {
            TvTheme {
                codeDefault = rememberReaderMeasurer(codeBaseState, width = 640, height = 360).layout(section, codeContent, 0)
                codeLarge = rememberReaderMeasurer(
                    codeBaseState.copy(
                        settings = TextReadingSettings(
                            code = CodeReadingSettings(fontSp = 28),
                            plain = PlainReadingSettings(fontSp = 12),
                        ),
                    ),
                    width = 640,
                    height = 360,
                ).layout(section, codeContent, 0)
                plainDefault = rememberReaderMeasurer(plainBaseState, width = 640, height = 360).layout(section, plainContent, 0)
                plainLarge = rememberReaderMeasurer(
                    plainBaseState.copy(
                        settings = TextReadingSettings(
                            code = CodeReadingSettings(fontSp = 12),
                            plain = PlainReadingSettings(fontSp = 28, showLineNumbers = true),
                        ),
                    ),
                    width = 640,
                    height = 360,
                ).layout(section, plainContent, 0)
            }
        }
        compose.runOnIdle {
            assertTrue(codeLarge.pages.size > codeDefault.pages.size)
            assertTrue(codeLarge.numberStyle.fontSize > codeDefault.numberStyle.fontSize)
            assertTrue(plainLarge.pages.size > plainDefault.pages.size)
            assertTrue(plainLarge.gutter > 0)
            assertEquals(0, plainDefault.gutter)
        }
    }
}
