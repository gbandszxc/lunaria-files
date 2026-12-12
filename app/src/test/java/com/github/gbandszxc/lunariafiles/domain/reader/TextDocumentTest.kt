package com.github.gbandszxc.lunariafiles.domain.reader

import com.github.gbandszxc.lunariafiles.data.CodeLanguage
import com.github.gbandszxc.lunariafiles.data.ReadingOptions
import com.github.gbandszxc.lunariafiles.data.TextEncoding
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class TextDocumentTest {
    @Test
    fun progressiveIndexAndBackwardNavigationPreserveMultiByteTextAcrossShortReads() = runBlocking {
        val story = "第一章 山路\r\n" + ("小镇的🚂开出了车站。".repeat(17_003) + "\r\n\r\n").repeat(4) +
            "第二章 海风\r\n直至文末。"
        val normalized = story.replace("\r\n", "\n")
        for (encoding in listOf(TextEncoding.Gb18030, TextEncoding.Utf8, TextEncoding.Utf16Be, TextEncoding.Utf16Le)) {
            val input = if (encoding == TextEncoding.Utf16Be || encoding == TextEncoding.Utf16Le) "\uFEFF$story" else story
            val bytes = input.toByteArray(encoding.charset)
            val source = DocumentFixture(bytes, readLimit = 8971)
            val media = source.media("长篇.txt", if (encoding == TextEncoding.Utf8) null else bytes.size.toLong())
            TextDocument.open(media, ReadingOptions()).use { document ->
                val first = document.section("")
                assertTrue(source.read < 70_000)
                assertNull(document.catalog.value.totalChars)
                assertEquals(encoding, document.info.encoding)
                document.index()
                assertEquals(normalized.length.toLong(), document.catalog.value.totalChars)
                assertEquals(bytes.size.toLong(), source.read)
                val target = document.catalog.value.chapters.last().location
                var section = document.section(target.resource)
                assertTrue(section.text.substring(target.offset).startsWith("第二章 海风\n"))
                val blocks = mutableListOf(section)
                while (true) {
                    section = document.section(section.previous ?: break)
                    blocks.add(section)
                }
                assertEquals(first, section)
                assertEquals(normalized, blocks.asReversed().joinToString("") { it.text })
                assertEquals(10L, blocks.first().firstLine + blocks.first().text.count { it == '\n' } - 1)
            }
        }
    }

    @Test
    fun openingSavedBlockNearEndOfLargeRemoteSourceDoesNotScanEarlierChapters() = runBlocking {
        val input = "/* 说明\n" + "这是一个跨页注释。\n".repeat(70_000) + "*/ val end = true"
        val bytes = input.toByteArray()
        val original = DocumentFixture(bytes)
        val last = TextDocument.open(original.media("data.kt"), ReadingOptions()).use { book ->
            book.index()
            book.section(bytes.size.toString())
        }
        val remote = DocumentFixture(bytes)
        TextDocument.open(remote.media("data.kt"), ReadingOptions()).use { book ->
            val restored = book.section(last.resumeResource)
            assertEquals(last, restored)
            assertEquals("*/", restored.syntax.delimiter)
            assertTrue(remote.read < 140_000L)
            assertTrue(remote.accesses.none { 1_000_000L in it })
        }
    }

    @Test
    fun crlfStraddlingBlockAndAnOversizedLinePreserveContentAndSourceLineNumbers() = runBlocking {
        val prefix = "x".repeat(65535)
        val input = "$prefix\r\n\r\n/*\n" + "a".repeat(80_000) + "\n*/ val name = \"cat\""
        val source = DocumentFixture(input.toByteArray())
        TextDocument.open(source.media("file.kt"), ReadingOptions()).use { document ->
            val first = document.section("")
            val next = document.section(first.next!!)
            val last = document.section(next.next!!)
            assertEquals(prefix, first.text)
            assertTrue(next.continued)
            assertEquals(4L, last.firstLine)
            assertTrue(last.continued)
            assertEquals("*/", last.syntax.delimiter)
            assertEquals(input.replace("\r\n", "\n"), first.text + next.text + last.text)
        }
    }

    @Test
    fun syntaxResumesNestedMarkupAndMultilineCommentsWithoutHighlightingGiantJson() {
        val tokens = mutableListOf<SyntaxSpan>()
        val state = scanSyntax("/*开头\n", CodeLanguage.Kotlin)
        val rest = "尾部*/ val x = \"/*\"\n"
        scanSyntax(rest, CodeLanguage.Kotlin, state, tokens)
        assertEquals(listOf("尾部*/", "val", "\"/*\""), tokens.map { rest.substring(it.start, it.end) })
        tokens.clear()
        val xml = "<root id=\"value\"><!--\n"
        val inComment = scanSyntax(xml, CodeLanguage.Xml, spans = tokens)
        assertEquals("-->", inComment.delimiter)
        assertTrue(tokens.any { it.kind == TokenKind.Property && xml.substring(it.start, it.end) == "id" })
        tokens.clear()
        val giant = "{\"id\":1},".repeat(100_000)
        scanSyntax(giant, CodeLanguage.Json, spans = tokens)
        assertTrue(tokens.isEmpty())
    }
}
