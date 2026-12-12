package com.github.gbandszxc.lunariafiles.domain.reader

import com.github.gbandszxc.lunariafiles.data.cacheKey
import com.github.gbandszxc.lunariafiles.domain.PreviewMetadataRepository
import com.github.gbandszxc.lunariafiles.domain.ThumbnailRepository
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class EpubDocumentTest {
    private val cover = byteArrayOf(1, 3, 5, 7)
    private val picture = byteArrayOf(2, 4, 6, 8)

    private fun epub(
        version: Int = 3,
        navigation: Boolean = true,
        fixed: Boolean = false,
        protected: Boolean = false,
        unsafe: Boolean = false,
        includeUnrelated: Boolean = false,
    ): DocumentFixture {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.setComment("含有尾注的 EPUB")
            fun member(name: String, content: ByteArray, stored: Boolean = false) {
                val entry = ZipEntry(name)
                if (stored) {
                    entry.method = ZipEntry.STORED
                    entry.size = content.size.toLong()
                    entry.crc = CRC32().apply { update(content) }.value
                }
                zip.putNextEntry(entry)
                zip.write(content)
                zip.closeEntry()
            }
            fun xml(path: String, content: String) = member(path, content.trimIndent().toByteArray())
            member("mimetype", "application/epub+zip".toByteArray(), stored = true)
            xml("META-INF/container.xml", """<container><rootfiles><rootfile full-path="OEBPS/book.opf"/></rootfiles></container>""")
            val layout = if (fixed) """<meta property="rendition:layout">pre-paginated</meta>""" else ""
            val coverTag = if (version == 2) """<meta name="cover" content="j"/>""" else ""
            val properties = if (version == 3) """properties="cover-image"""" else ""
            xml("OEBPS/book.opf", """
                <package version="$version.0" xmlns:dc="http://purl.org/dc/elements/1.1/">
                <metadata><dc:title>长河</dc:title><dc:creator>叶青</dc:creator>$coverTag$layout</metadata>
                <manifest>
                <item id="a" href="text/a%20b.xhtml" media-type="application/xhtml+xml"/>
                <item id="b" href="text/b.xhtml" media-type="application/xhtml+xml"/>
                <item id="j" href="img/sky.png" media-type="image/png" $properties/>
                <item id="p" href="img/page+1.png" media-type="image/png"/>
                <item id="nav" href="nav.xhtml" properties="nav" media-type="application/xhtml+xml"/>
                <item id="toc" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
                </manifest><spine toc="toc"><itemref idref="a"/><itemref idref="b"/></spine>
                </package>
            """)
            if (navigation && version == 3) {
                xml("OEBPS/nav.xhtml", """
                    <html><body><nav epub:type="toc"><ol>
                      <li><a href="text/a%20b.xhtml">上卷</a><ol>
                      <li><a href="text/a%20b.xhtml#%E5%B2%B8">河岸</a></li></ol></li>
                      <li><a href="text/b.xhtml">渡口</a></li>
                    </ol></nav></body></html>
                """)
            } else if (navigation) {
                xml("OEBPS/toc.ncx", """
                    <ncx><navMap>
                      <navPoint><navLabel><text>上卷</text></navLabel><content src="text/a%20b.xhtml"/>
                        <navPoint><navLabel><text>河岸</text></navLabel><content src="text/a%20b.xhtml#岸"/></navPoint>
                      </navPoint>
                      <navPoint><navLabel><text>渡口</text></navLabel><content src="text/b.xhtml"/></navPoint>
                    </navMap></ncx>
                """)
            }
            if (protected) {
                xml("META-INF/encryption.xml", """<encryption><CipherReference URI="OEBPS/text/a%20b.xhtml"/></encryption>""")
            }
            if (unsafe) xml("../../other.txt", "unsafe")
            member("OEBPS/img/sky.png", cover, stored = true)
            member("OEBPS/img/page+1.png", picture)
            xml("OEBPS/text/a b.xhtml", """
                <html><head><title>前言</title></head><body>
                <h1>开篇</h1><p>潮起之时</p><script>secret()</script><h2 id="岸">沿岸</h2>
                <p>他看见了<b>远方</b>的灯塔。</p>
                <img src="https://external.invalid/p.jpg"/><img src="../img/page+1.png"/>
                </body></html>
            """)
            if (includeUnrelated) member("OEBPS/img/unrelated.png", ByteArray(5 * 1024 * 1024), stored = true)
            xml("OEBPS/text/b.xhtml", "<html><body><p>终章</p></body></html>")
        }
        return DocumentFixture(output.toByteArray(), readLimit = 8177)
    }

    @Test
    fun bookMetadataAndCoverShareTheDiskCacheAcrossBrowserAndHistoryWithoutProbingOrdinaryText() = runBlocking {
        val source = epub()
        val book = source.media("book.epub").item
        val ordinary = source.media("notes.txt").item
        val cache = Files.createTempDirectory("book-covers").toFile()
        try {
            val repository = ThumbnailRepository(
                cacheDir = cache,
                exifThumbnailer = { _, _ -> error("unexpected EXIF") },
                coverWriter = { bytes, file ->
                    assertContentEquals(cover, bytes)
                    file.parentFile?.mkdirs()
                    file.writeBytes(bytes)
                    file
                },
            )
            assertNull(repository.thumbnailFile(source, ordinary))
            assertEquals(0L, source.read)
            val entries = PreviewMetadataRepository().read(source, book).entries.associate { it.label to it.value }
            assertEquals("长河", entries["书名"])
            assertEquals("叶青", entries["作者"])
            assertEquals("3 个章节", entries["目录"])
            val result = repository.thumbnailFile(source, book)
            assertTrue(result?.isFile == true)
            val read = source.read
            val history = ThumbnailRepository(cache) { _, _ -> null }
            assertEquals(result, history.findCachedFiles(listOf(book))[book.cacheKey()])
            assertEquals(read, source.read)
        } finally {
            cache.deleteRecursively()
        }
    }

    @Test
    fun epub2And3RespectSpineNestedTocAnchorsAndLocalImagesOnly() = runBlocking {
        for (version in listOf(2, 3)) {
            val source = epub(version, includeUnrelated = true)
            EpubDocument.open(source.media("book.epub")).use { book ->
                assertEquals("长河", book.info.title)
                assertEquals("叶青", book.info.author)
                assertContentEquals(cover, book.image(book.info.cover!!))
                val first = book.section("")
                val toc = book.catalog.value.chapters
                assertEquals(listOf("上卷", "河岸", "渡口"), toc.map { it.title })
                assertEquals(listOf(0, 1, 0), toc.map { it.depth })
                assertEquals("沿岸", first.text.substring(toc[1].location.offset).take(2))
                assertEquals(1, first.images.size)
                assertContentEquals(picture, book.image(first.images.values.single()))
                assertNull(book.image("https://external.invalid/p.jpg"))
                assertFalse("secret" in first.text)
                assertTrue("他看见了远方的灯塔。" in first.text)
                assertTrue("<script>" in first.markup.orEmpty())
                assertEquals("终章", book.section(first.next!!).text)
                assertTrue(source.read < 100 * 1024, "意外读取了大图，共 ${source.read} 字节")
                assertFalse(source.accesses.any { 2_000_000L in it })
            }
        }
    }

    @Test
    fun missingNavigationFallsBackToSpineAndInvalidContainersAreRejected() = runBlocking {
        EpubDocument.open(epub(navigation = false).media("book.epub")).use {
            assertEquals(2, it.catalog.value.chapters.size)
            it.section("")
            assertEquals("开篇", it.catalog.value.chapters.first().title)
        }
        for (source in listOf(epub(protected = true), epub(fixed = true), epub(unsafe = true), DocumentFixture(ByteArray(128)))) {
            assertFailsWith<ReaderError> { EpubDocument.open(source.media("broken.epub")) }
        }
        assertNull(bookPath("a/b", "%2e%2e/%2e%2e/secret"))
        assertNull(bookPath("a/b", "file:///path"))
        assertNull(bookPath("a/b", "//remote/book"))
        assertFailsWith<ReaderError> { parseMarkup("""<!DOCTYPE foo [<!ENTITY x "data">]><foo>&x;</foo>""") }
        Unit
    }
}
