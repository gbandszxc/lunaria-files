package com.github.gbandszxc.lunariafiles.domain.reader

import com.github.gbandszxc.lunariafiles.data.ReadingMode
import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class MarkupDocumentTest {
    @Test
    fun fictionBookAndHtmlExtractLocalImagesAndKeepSourceSeparate() = runBlocking {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <FictionBook xmlns:l="http://www.w3.org/1999/xlink">
              <description><title-info><book-title>潮汐</book-title>
              <author><nickname>小波</nickname></author><coverpage><image l:href="#pic"/></coverpage>
              </title-info></description>
              <body><section><title><p>上卷</p></title>
                <section><title><p>第一章</p></title><p>山前</p><image l:href="#pic"/></section>
              </section></body>
              <binary id="pic" content-type="image/jpeg">AQID</binary>
            </FictionBook>
        """.trimIndent()
        val media = DocumentFixture(xml.toByteArray()).media("book.fb2")
        assertContentEquals(byteArrayOf(1, 2, 3), readBookCover(media))
        openDocument(media).use { book ->
            assertEquals("潮汐", book.info.title)
            assertEquals("小波", book.info.author)
            assertEquals(listOf(0, 1), book.catalog.value.chapters.map { it.depth })
            val section = book.section("")
            assertContentEquals(byteArrayOf(1, 2, 3), book.image(section.images.values.single()))
            assertTrue("山前" in section.content(ReadingMode.Plain))
            assertTrue("<section>" in section.content(ReadingMode.Code))
        }
        val html = """<html><head><title>湖</title></head><body><h1>序</h1><p>风吹<i>湖面</i></p>
            <img src="file:///local.jpg"/><img src="data:image/png;base64,AQID"/>
            <script>danger()</script></body></html>"""
        openDocument(DocumentFixture(html.toByteArray()).media("book.html")).use { book ->
            assertEquals("湖", book.info.title)
            val section = book.section("")
            assertEquals("序\n风吹湖面\n\uFFFC", section.text)
            assertContentEquals(byteArrayOf(1, 2, 3), book.image(section.images.values.single()))
            assertEquals(html, section.content(ReadingMode.Code))
        }
    }

    @Test
    fun palmDocBackreferencesAndMalformedOffsetsAreBounded() {
        val compressed = byteArrayOf(3, 97, 98, 99, 0x80.toByte(), 0x1b, 0xe1.toByte())
        val output = ByteArray(11)
        assertEquals(11, decodePalmDoc(compressed, 0, compressed.size, output, 0))
        assertEquals("abcabcabc a", output.decodeToString())
        assertFailsWith<ReaderError> { decodePalmDoc(compressed, 3, 5, output, 0) }
    }

    @Test
    fun kf8ReassemblesSkeletonAndFragmentBeforeParsingAndRejectsEncryption() = runBlocking {
        val skeleton = "<html><body></body></html>"
        val fragment = "<h2>山路</h2><p>风吹帘动</p>".toByteArray()
        val payload = skeleton.toByteArray() + fragment
        val header = ByteBuffer.allocate(272).apply {
            putShort(0, 1)
            putInt(4, payload.size)
            putShort(8, 1)
            putInt(16, 0x4d4f4249)
            putInt(20, 256)
            putInt(28, 65001)
            putInt(36, 8)
            putInt(248, 2)
            putInt(252, 4)
        }
        fun index(id: Byte, key: String, first: Int, length: Int): List<ByteArray> {
            val metadata = ByteBuffer.allocate(52).apply {
                putInt(0x494e4458)
                putInt(28)
                putInt(24, 1)
                position(28)
                putInt(0x54414758)
                putInt(24)
                putInt(1)
                put(byteArrayOf(id, 1, 1, 0, 6, 2, 2, 0, 0, 0, 0, 1))
            }
            val data = ByteBuffer.allocate(64).apply {
                putInt(0x494e4458)
                putInt(20, 56)
                putInt(24, 1)
                position(28)
                put(key.length.toByte())
                put(key.toByteArray())
                put(3)
                put((first + 128).toByte())
                put(128.toByte())
                put((length + 128).toByte())
                position(56)
                putInt(0x49445854)
                putShort(28)
            }
            return listOf(metadata.array(), data.array())
        }
        fun file(): DocumentFixture {
            val records = listOf(header.array(), payload) + index(3, "12", 0, fragment.size) + index(1, "s", 1, skeleton.length)
            val start = 78 + 8 * records.size
            val result = ByteBuffer.allocate(start + records.sumOf { it.size })
            result.position(60)
            result.put("BOOKMOBI".toByteArray())
            result.putShort(76, records.size.toShort())
            result.position(start)
            records.forEachIndexed { i, bytes ->
                result.putInt(78 + 8 * i, result.position())
                result.put(bytes)
            }
            return DocumentFixture(result.array())
        }
        openDocument(file().media("demo.azw3")).use { book ->
            assertEquals("山路\n风吹帘动", book.section("").text)
            assertEquals("山路", book.catalog.value.chapters.single().title)
        }
        header.putShort(12, 2)
        assertFailsWith<ReaderError> { openDocument(file().media("demo.azw3")) }
        Unit
    }
}
