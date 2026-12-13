package com.github.gbandszxc.lunariafiles.data.persistence

import com.github.gbandszxc.lunariafiles.data.CodeReadingSettings
import com.github.gbandszxc.lunariafiles.data.NovelPaper
import com.github.gbandszxc.lunariafiles.data.NovelReadingSettings
import com.github.gbandszxc.lunariafiles.data.PlainReadingSettings
import com.github.gbandszxc.lunariafiles.data.TextReadingSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TextSettingsTest {
    @Test
    fun defaultsUse20SpForNovelAndIndependent17SpForCodeAndPlain() {
        val defaults = TextReadingSettings.Default
        assertEquals(20, defaults.novel.fontSp)
        assertEquals(155, defaults.novel.lineHeightPercent)
        assertEquals(8, defaults.novel.paragraphGapDp)
        assertEquals(90, defaults.novel.widthPercent)
        assertTrue(defaults.novel.doublePage)
        assertEquals(NovelPaper.Green, defaults.novel.paper)

        assertEquals(17, defaults.code.fontSp)
        assertTrue(defaults.code.wrapLines)

        assertEquals(17, defaults.plain.fontSp)
        assertFalse(defaults.plain.showLineNumbers)
        assertTrue(defaults.isDefault)
    }

    @Test
    fun parsingClampsOutOfRangeValuesAndFallsBackOnInvalidEntries() {
        val parsed = TextSettingsRepository.parseSettings(
            mapOf(
                TextSettingsRepository.NOVEL_FONT_SP to "99",
                TextSettingsRepository.NOVEL_LINE_HEIGHT to "80",
                TextSettingsRepository.NOVEL_PARAGRAPH_GAP to "-4",
                TextSettingsRepository.NOVEL_WIDTH_PERCENT to "120",
                TextSettingsRepository.NOVEL_DOUBLE_PAGE to "not-a-bool",
                TextSettingsRepository.NOVEL_PAPER to "UnknownPaper",
                TextSettingsRepository.CODE_FONT_SP to "5",
                TextSettingsRepository.CODE_WRAP to "false",
                TextSettingsRepository.PLAIN_FONT_SP to "abc",
                TextSettingsRepository.PLAIN_LINE_NUMBERS to "true",
            ),
        )

        assertEquals(NovelReadingSettings.FONT_RANGE.last, parsed.novel.fontSp)
        assertEquals(NovelReadingSettings.LINE_HEIGHT_RANGE.first, parsed.novel.lineHeightPercent)
        assertEquals(NovelReadingSettings.PARAGRAPH_GAP_RANGE.first, parsed.novel.paragraphGapDp)
        assertEquals(NovelReadingSettings.WIDTH_PERCENT_RANGE.last, parsed.novel.widthPercent)
        assertTrue(parsed.novel.doublePage)
        assertEquals(NovelPaper.Green, parsed.novel.paper)

        assertEquals(CodeReadingSettings.FONT_RANGE.first, parsed.code.fontSp)
        assertFalse(parsed.code.wrapLines)

        assertEquals(PlainReadingSettings.DEFAULT_FONT_SP, parsed.plain.fontSp)
        assertTrue(parsed.plain.showLineNumbers)
    }

    @Test
    fun perModeDefaultFlagsStayIndependentAcrossModes() {
        val onlyCodeChanged = TextReadingSettings(code = CodeReadingSettings(fontSp = 24))
        assertTrue(onlyCodeChanged.isNovelDefault)
        assertFalse(onlyCodeChanged.isCodeDefault)
        assertTrue(onlyCodeChanged.isPlainDefault)
        assertFalse(onlyCodeChanged.isDefault)

        val onlyPlainChanged = TextReadingSettings(plain = PlainReadingSettings(fontSp = 22, showLineNumbers = true))
        assertTrue(onlyPlainChanged.isNovelDefault)
        assertTrue(onlyPlainChanged.isCodeDefault)
        assertFalse(onlyPlainChanged.isPlainDefault)
        assertFalse(onlyPlainChanged.isDefault)
    }
}
