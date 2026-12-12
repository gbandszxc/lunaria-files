package com.github.gbandszxc.lunariafiles.viewmodel

import com.github.gbandszxc.lunariafiles.data.ReadingLocation
import com.github.gbandszxc.lunariafiles.data.ReadingMode
import com.github.gbandszxc.lunariafiles.data.ReadingOptions
import com.github.gbandszxc.lunariafiles.data.ReadingState
import com.github.gbandszxc.lunariafiles.data.TextEncoding
import com.github.gbandszxc.lunariafiles.domain.reader.DocumentFixture
import com.github.gbandszxc.lunariafiles.domain.reader.charset
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReaderControllerTest {
    @Test
    fun jumpThenReflowAndClosePersistsLastPositionEvenInsideTheDebounceWindow() = runBlocking {
        val text = "第一章 春天\n" + "山中雾气弥漫。\n".repeat(30_000) + "第二章 夏夜\n最后一段。"
        val media = DocumentFixture(text.toByteArray()).media("story.txt")
        var saved = ReadingState(ReadingOptions(mode = ReadingMode.Novel))
        var opens = 0
        val controller = ReaderController(media, { saved }, { saved = it })
        val session = launch { controller.run { opens++ } }
        val catalog = withTimeout(5000) {
            controller.state.first { !it.loading && it.catalog.chapters.size == 2 }
        }
        val chapter = catalog.catalog.chapters.last()
        controller.jump(chapter)
        val current = withTimeout(5000) { controller.state.first { it.location == chapter.location } }
        assertTrue(current.section!!.text.substring(current.location.offset).startsWith("第二章 夏夜"))
        controller.setOptions(current.options.copy(novelFontSp = 32, mode = ReadingMode.Plain))
        session.cancelAndJoin()
        assertEquals(1, opens)
        assertEquals(chapter.location.offset, saved.location.offset)
        assertEquals(32, saved.options.novelFontSp)
        assertEquals(ReadingMode.Plain, saved.options.mode)
        val reopened = ReaderController(media, { saved }, { saved = it })
        val again = launch { reopened.run { opens++ } }
        val restored = withTimeout(5000) { reopened.state.first { it.section != null } }
        assertEquals(chapter.location, restored.location)
        assertEquals(ReadingMode.Plain, restored.mode)
        again.cancelAndJoin()
    }

    @Test
    fun changingEncodingReopensReaderOnceAndRetainsTheAnchorAndMode() = runBlocking {
        val text = "導言\n一陣陣微風吹來"
        val media = DocumentFixture(text.toByteArray(TextEncoding.Big5.charset)).media("notes.txt")
        val initial = ReadingState(ReadingOptions(mode = ReadingMode.Plain), ReadingLocation("0", 3))
        val controller = ReaderController(media, { initial }, {})
        var opens = 0
        val session = launch { controller.run { opens++ } }
        val before = withTimeout(5000) { controller.state.first { it.section != null } }
        controller.setOptions(before.options.copy(encoding = TextEncoding.Big5))
        val after = withTimeout(5000) { controller.state.first { !it.loading && it.info?.encoding == TextEncoding.Big5 } }
        assertEquals(text, after.section!!.text)
        assertEquals(initial.location, after.location)
        assertEquals(initial.options.mode, after.mode)
        session.cancelAndJoin()
        assertEquals(1, opens)
    }
}
