package com.github.gbandszxc.lunariafiles.domain.reader

import com.github.gbandszxc.lunariafiles.data.CodeLanguage
import com.github.gbandszxc.lunariafiles.data.ReadingMode
import com.github.gbandszxc.lunariafiles.data.TextEncoding
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TextDetectionTest {
    @Test
    fun sampleExcludesBinaryAndIgnoresIncompleteCharactersAtTheBoundary() {
        val utf8 = "小猫走进了屋子🐈".toByteArray()
        val gb = "风吹帘动，疑是故人来。".toByteArray(TextEncoding.Gb18030.charset)
        assertEquals(TextEncoding.Utf8, sampleText(utf8.copyOf(utf8.size - 1)).encoding)
        assertEquals(TextEncoding.Gb18030, sampleText(gb).encoding)
        assertEquals(TextEncoding.Utf16Be, sampleText("console.log()".toByteArray(Charsets.UTF_16BE)).encoding)
        assertEquals("很久以前", sampleText("\uFEFF很久以前".toByteArray(Charsets.UTF_16LE)).text)
        assertFailsWith<ReaderError> { sampleText(byteArrayOf(1, 0, 0, 0, 0, 1, 12, 32)) }
        assertFailsWith<ReaderError> { sampleText("PK\u0003\u0004".toByteArray(), TextEncoding.Utf8) }
    }

    @Test
    fun automaticModeNeedsEvidenceAndDiscriminatesVideoTransportStreams() {
        val body = "村庄里的人，依旧过着日出而作、日落而息的生活。\r\n".repeat(3)
        val book = "第一〇章 春风\r\n${body}第１１章 雨夜\r\n$body"
        fun mode(sample: String, name: String = "file.txt") = detectMode(name, detectLanguage(name, sample), sample)
        assertEquals(ReadingMode.Novel, mode(book))
        assertEquals(ReadingMode.Novel, mode("第一章归来\n正文一\n第二章故乡\n正文二\n第三章庭院\n正文三\n"))
        assertEquals(ReadingMode.Novel, mode("Chapter IV\n${body}CHAPTER V: The First Storm\n"))
        assertEquals(ReadingMode.Plain, mode(book, "status.log"))
        assertEquals(ReadingMode.Plain, mode("目录\n第一章\n第二章\n第三章\n"))
        assertEquals(ReadingMode.Plain, mode("第一章\n${body}第三十章\n"))
        assertEquals(ReadingMode.Plain, mode("第一章提到了这个问题\n${body}第二章亦然\n"))
        assertEquals(ReadingMode.Plain, mode("只有一个 { 变量 }\n"))
        assertEquals(ReadingMode.Code, mode("#!/usr/bin/env python3\nprint(1)\n", "script"))
        assertEquals(CodeLanguage.TypeScript, detectLanguage("test.ts", ""))
        assertTrue(looksLikeTypeScript("export interface Node { id: string }".toByteArray()))
        assertFalse(looksLikeTypeScript(ByteArray(188 * 4) { if (it % 188 == 0) 0x47 else 0x20 }))
    }

    @Test
    fun headingIndexDiscardsRepeatedContentsAndKeepsNestedVolumesAndCharacterOffsets() {
        val headings = "第1卷 东海\n第一回 漫游\n第二回 返乡\n"
        val body = "这些是小说的正文，不应当在目录中出现。\n".repeat(2)
        val opening = "目录\n$headings\n第1卷 东海\n第一回 漫游\n$body"
        val index = ChapterIndex()
        index.append("0", opening, 0, false, false)
        index.append("128", "第二回 返乡\n$body", opening.length.toLong(), false, false)
        val contents = index.snapshot()
        assertEquals(headings.trim().lines(), contents.map { it.title })
        assertEquals(listOf(0, 1, 1), contents.map { it.depth })
        assertEquals(opening.lastIndexOf("第一回"), contents[1].location.offset)
        assertEquals("128", contents[2].location.resource)
    }
}
