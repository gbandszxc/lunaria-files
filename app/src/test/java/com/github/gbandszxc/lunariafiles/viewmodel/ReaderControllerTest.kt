package com.github.gbandszxc.lunariafiles.viewmodel

import com.github.gbandszxc.lunariafiles.data.CodeReadingSettings
import com.github.gbandszxc.lunariafiles.data.NovelReadingSettings
import com.github.gbandszxc.lunariafiles.data.PlainReadingSettings
import com.github.gbandszxc.lunariafiles.data.ReadingLocation
import com.github.gbandszxc.lunariafiles.data.ReadingMode
import com.github.gbandszxc.lunariafiles.data.ReadingOptions
import com.github.gbandszxc.lunariafiles.data.ReadingState
import com.github.gbandszxc.lunariafiles.data.TextEncoding
import com.github.gbandszxc.lunariafiles.data.TextReadingSettings
import com.github.gbandszxc.lunariafiles.domain.reader.DocumentFixture
import com.github.gbandszxc.lunariafiles.domain.reader.charset
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReaderControllerTest {
    @Test
    fun jumpThenReflowAndClosePersistsLastPositionEvenInsideTheDebounceWindow() = runBlocking {
        val text = "第一章 春天\n" + "山中雾气弥漫。\n".repeat(30_000) + "第二章 夏夜\n最后一段。"
        val media = DocumentFixture(text.toByteArray()).media("story.txt")
        var saved = ReadingState(ReadingOptions(mode = ReadingMode.Novel))
        var savedNovel = NovelReadingSettings.Default
        var opens = 0
        val controller = ReaderController(
            media = media,
            restore = { saved },
            save = { saved = it },
            saveNovel = { savedNovel = it },
        )
        val session = launch { controller.run { opens++ } }
        val catalog = withTimeout(5000) {
            controller.state.first { !it.loading && it.catalog.chapters.size == 2 }
        }
        val chapter = catalog.catalog.chapters.last()
        controller.jump(chapter)
        val current = withTimeout(5000) { controller.state.first { it.location == chapter.location } }
        assertTrue(current.section!!.text.substring(current.location.offset).startsWith("第二章 夏夜"))
        controller.updateNovelSettings { it.copy(fontSp = 32) }
        controller.setOptions(current.options.copy(mode = ReadingMode.Plain))
        session.cancelAndJoin()
        assertEquals(1, opens)
        assertEquals(chapter.location.offset, saved.location.offset)
        assertEquals(32, savedNovel.fontSp)
        assertEquals(ReadingMode.Plain, saved.options.mode)
        val reopened = ReaderController(media, { saved }, { saved = it }, readSettings = { TextReadingSettings(novel = savedNovel) })
        val again = launch { reopened.run { opens++ } }
        val restored = withTimeout(5000) { reopened.state.first { it.section != null } }
        assertEquals(chapter.location, restored.location)
        assertEquals(ReadingMode.Plain, restored.mode)
        assertEquals(32, restored.settings.novel.fontSp)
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

    @Test
    fun liveSyncUpdatesReaderFromExternalSettingsAndIsolatesModeResets() = runBlocking {
        val store = MutableStateFlow(TextReadingSettings(novel = NovelReadingSettings(fontSp = 24)))
        val media = DocumentFixture("正文内容\n第二行".toByteArray()).media("notes.txt")
        val controller = ReaderController(
            media = media,
            restore = { ReadingState() },
            save = {},
            observeSettings = { store },
            readSettings = { store.value },
            saveNovel = { novel -> store.value = store.value.copy(novel = novel) },
            saveCode = { code -> store.value = store.value.copy(code = code) },
            savePlain = { plain -> store.value = store.value.copy(plain = plain) },
            resetNovel = { store.value = store.value.copy(novel = NovelReadingSettings.Default) },
            resetCode = { store.value = store.value.copy(code = CodeReadingSettings.Default) },
            resetPlain = { store.value = store.value.copy(plain = PlainReadingSettings.Default) },
        )
        val session = launch { controller.run {} }
        withTimeout(5000) { controller.state.first { it.section != null && it.settings.novel.fontSp == 24 } }

        store.value = store.value.copy(
            code = CodeReadingSettings(fontSp = 22, wrapLines = false),
            plain = PlainReadingSettings(fontSp = 19, showLineNumbers = true),
        )
        val externallyUpdated = withTimeout(5000) {
            controller.state.first { it.settings.code.fontSp == 22 && it.settings.plain.showLineNumbers }
        }
        assertFalse(externallyUpdated.settings.code.wrapLines)
        assertEquals(19, externallyUpdated.settings.plain.fontSp)

        controller.updateCodeSettings { it.copy(fontSp = 26) }
        controller.resetCodeSettings()
        withTimeout(5000) {
            store.first { it.code == CodeReadingSettings.Default }
            controller.state.first { it.settings.code == CodeReadingSettings.Default }
        }
        assertEquals(24, store.value.novel.fontSp)
        assertEquals(19, store.value.plain.fontSp)

        controller.updatePlainSettings { it.copy(fontSp = 29) }
        controller.resetNovelSettings()
        withTimeout(5000) { store.first { it.novel == NovelReadingSettings.Default && it.plain.fontSp == 29 } }
        assertEquals(CodeReadingSettings.Default, store.value.code)

        controller.resetPlainSettings()
        withTimeout(5000) { store.first { it.plain == PlainReadingSettings.Default } }
        session.cancelAndJoin()
        assertEquals(TextReadingSettings.Default, store.value)
    }
}
