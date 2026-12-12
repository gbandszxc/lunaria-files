package com.github.gbandszxc.lunariafiles.domain.reader

import com.github.gbandszxc.lunariafiles.data.CodeLanguage
import com.github.gbandszxc.lunariafiles.data.ReadingOptions
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import java.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import org.jsoup.nodes.Element

private const val MaxFictionBookBytes = 12 * 1024 * 1024
private const val MaxStandaloneHtmlBytes = 6 * 1024 * 1024
private const val BodyResource = "body"

internal class MarkupDocument(
    override val info: DocumentInfo,
    body: MarkupBody,
    source: String,
    private val loadImage: suspend (String) -> ByteArray? = { null },
    private val cleanup: () -> Unit = {},
) : ReaderDocument {
    private val current = ReaderSection(
        BodyResource, body.text, previous = null, next = null,
        markup = source, images = body.images, anchors = body.anchors,
    )
    override val catalog = MutableStateFlow(ReaderCatalog(body.chapters.ifEmpty {
        // 旧版 MOBI 常用内联字体模拟章标题，缺少语义标题时沿用 TXT 的短行规则。
        ChapterIndex().apply { append(BodyResource, body.text, 0, false, false) }.snapshot()
    }, body.text.length.toLong()))
    override suspend fun section(resource: String) = current
    override suspend fun image(resource: String): ByteArray? = loadImage(resource)
    override fun close() = cleanup()

    companion object {
        suspend fun open(
            media: StreamingMedia,
            options: ReadingOptions,
            fictionBook: Boolean,
            coverOnly: Boolean = false,
        ): MarkupDocument {
            val item = media.item
            val limit = if (fictionBook) MaxFictionBookBytes else MaxStandaloneHtmlBytes
            requireDocument((item.size ?: 0L) <= limit,
                "文件过大，单文件${if (fictionBook) " FB2" else " HTML"} 最多支持 ${limit / 1024 / 1024} MiB")
            val bytes = media.source.openRandomAccess(item.handle.path, item.size).use { reader ->
                if (item.size != null) reader.readExactly(0, item.size.toInt()) else reader.readUpTo(0, limit + 1)
            }
            requireDocument(bytes.size <= limit, "单文件电子书过大，无法安全载入")
            val sample = decodeMarkup(bytes, options.encoding)
            return if (fictionBook) fictionBook(item.name, sample, bytes, coverOnly) else html(item.name, sample, bytes)
        }

        private fun html(name: String, sample: TextSample, bytes: ByteArray): MarkupDocument {
            val source = parseMarkup(sample.text, xml = false)
            val info = DocumentInfo(
                title = source.title().take(512).ifBlank { name },
                author = source.elements("meta").firstOrNull { it.attr("name") == "author" }?.attr("content").orEmpty().take(256),
                encoding = sample.encoding,
                canChangeEncoding = true,
                sample = bytes.copyOf(minOf(bytes.size, 768)),
            )
            val embedded = mutableMapOf<String, String>()
            val body = extractBody(source.body(), BodyResource) { href ->
                if (href.startsWith("data:image/", true) && href.substringBefore(',').endsWith(";base64", true)) {
                    val key = embedded.size.toString()
                    embedded[key] = href.substringAfter(',')
                    key
                } else null
            }
            return MarkupDocument(info, body, sample.text, loadImage = { embedded[it]?.let(::base64) })
        }

        private fun fictionBook(name: String, sample: TextSample, bytes: ByteArray, coverOnly: Boolean): MarkupDocument {
            val source = parseMarkup(sample.text)
            val root = source.child("fictionbook") ?: throw ReaderError("FB2 根节点无效")
            val metadata = root.child("description")?.child("title-info")
            val cover = metadata?.child("coverpage")?.child("image")?.ref()?.removePrefix("#")
            val pictures = root.children().filter {
                it.tag == "binary" && (!coverOnly || it.id() == cover) && it.attr("content-type").startsWith("image/")
            }.associate { it.id() to it.wholeText() }
            val info = DocumentInfo(
                title = metadata?.child("book-title")?.text()?.take(512)?.ifBlank { null } ?: name,
                author = metadata?.elements("author").orEmpty().take(8).joinToString("、") { writer ->
                    listOf("first-name", "middle-name", "last-name").mapNotNull { writer.child(it)?.text() }
                        .joinToString(" ").ifBlank { writer.child("nickname")?.text().orEmpty() }.take(128)
                },
                language = CodeLanguage.Xml,
                encoding = sample.encoding,
                canChangeEncoding = true,
                cover = cover?.takeIf { it in pictures },
                sample = bytes.copyOf(minOf(bytes.size, 768)),
            )
            if (coverOnly) {
                return MarkupDocument(info, MarkupBody("", emptyList(), emptyMap(), emptyMap()), "",
                    loadImage = { pictures[it]?.let(::base64) })
            }
            val bodies = root.children().filter { it.tag == "body" }
            requireDocument(bodies.isNotEmpty(), "FB2 缺少正文")
            val wrapper = Element("div")
            bodies.forEach { wrapper.appendChild(it) }
            val body = extractBody(wrapper, BodyResource) { href -> href.removePrefix("#").takeIf { it in pictures } }
            return MarkupDocument(info, body, wrapper.html(), loadImage = { pictures[it]?.let(::base64) })
        }

        private fun base64(data: String): ByteArray? =
            if (data.length > MaxImageBytes * 4 / 3) null else Base64.getMimeDecoder().decode(data)
    }
}
