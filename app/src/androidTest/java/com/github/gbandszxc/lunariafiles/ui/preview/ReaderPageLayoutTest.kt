package com.github.gbandszxc.lunariafiles.ui.preview

import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.gbandszxc.lunariafiles.data.CodeLanguage
import com.github.gbandszxc.lunariafiles.data.ReadingMode
import com.github.gbandszxc.lunariafiles.data.ReadingOptions
import com.github.gbandszxc.lunariafiles.domain.reader.DocumentInfo
import com.github.gbandszxc.lunariafiles.domain.reader.ReaderSection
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
                val soft = rememberPageLayout(content, state, width = 640, height = 240)
                val fixed = rememberPageLayout(content, state.copy(options = ReadingOptions(wrapCode = false)), width = 640, height = 240)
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
}
