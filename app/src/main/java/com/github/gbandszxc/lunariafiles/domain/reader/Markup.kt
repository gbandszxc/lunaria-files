package com.github.gbandszxc.lunariafiles.domain.reader

import com.github.gbandszxc.lunariafiles.data.ReadingLocation
import com.github.gbandszxc.lunariafiles.data.TextEncoding
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser

private const val MaxMarkupNodes = 90_000
private const val MaxMarkupDepth = 128
private val xmlEncoding = Regex("""(?i)(?:encoding|charset)\s*=\s*["']?([A-Za-z0-9._-]+)""")
private val skippedTags = setOf("script", "style", "iframe", "head", "object", "embed", "noscript", "template", "binary", "audio", "video")
private val headingTags = setOf("h1", "h2", "h3", "h4", "h5", "h6", "title")
private val blockTags = setOf(
    "p", "div", "article", "aside", "section", "header", "footer", "blockquote", "figcaption", "figure",
    "tr", "pre", "li", "ul", "ol", "dl", "dt", "dd", "subtitle", "v", "stanza", "cite", "text-author",
)

internal fun decodeMarkup(data: ByteArray, forced: TextEncoding = TextEncoding.Auto): TextSample {
    val header = String(data, 0, minOf(512, data.size), Charsets.ISO_8859_1)
    val declared = xmlEncoding.find(header)?.groupValues?.get(1)?.let { name ->
        TextEncoding.entries.firstOrNull { it.label.equals(name, true) }
            ?: when (name.lowercase()) {
                "gbk", "gb2312" -> TextEncoding.Gb18030
                "iso-8859-1" -> TextEncoding.Windows1252
                else -> null
            }
    }
    return sampleText(data, if (forced == TextEncoding.Auto) declared ?: forced else forced)
}

internal fun parseMarkup(source: String, xml: Boolean = true): Document {
    requireDocument(source.count { it == '<' } <= MaxMarkupNodes, "文档结构过于复杂，请拆分后阅读")
    requireDocument(!source.contains("<!ENTITY", ignoreCase = true), "文档包含不支持的实体声明")
    // 只解析传入的字符串。不使用 URL、脚本引擎或网络资源加载器。
    return Jsoup.parse(source, "", if (xml) Parser.xmlParser() else Parser.htmlParser())
}

internal val Element.tag: String get() = normalName().substringAfterLast(':')
internal fun Element.elements(tag: String): List<Element> = getAllElements().filter { it.tag == tag }
internal fun Element.child(tag: String): Element? = children().firstOrNull { it.tag == tag }
internal fun Element.ref(): String = attr("href").ifBlank { attr("xlink:href") }.ifBlank {
    attributes().firstOrNull { it.key.endsWith(":href") }?.value.orEmpty()
}

internal fun Element.imageHref(): String = attr("src").ifBlank { ref() }.ifBlank { attr("recindex") }

internal data class MarkupBody(
    val text: String,
    val chapters: List<Chapter>,
    val images: Map<Int, String>,
    val anchors: Map<String, Int>,
)

/** 用同一套非交互文字排版呈现 XHTML 和 FB2。块元素分段，插图占一个独立的逻辑位置。 */
internal fun extractBody(
    body: Element,
    resource: String,
    resolveImage: (String) -> String? = { null },
): MarkupBody {
    val out = StringBuilder()
    val anchors = mutableMapOf<String, Int>()
    val images = mutableMapOf<Int, String>()
    val chapters = mutableListOf<Chapter>()
    var pendingSpace = false

    fun lineBreak(force: Boolean = false) {
        if (force || out.isNotEmpty() && out.last() != '\n') out.append('\n')
        pendingSpace = false
    }

    fun appendText(value: String, preserve: Boolean) {
        if (preserve) {
            out.append(value.replace("\r\n", "\n").replace('\r', '\n'))
            return
        }
        for (c in value) {
            if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                pendingSpace = out.isNotEmpty() && out.last() != '\n'
            } else {
                if (pendingSpace) out.append(' ')
                pendingSpace = false
                out.append(c)
            }
        }
    }

    fun visit(node: Node, depth: Int, sections: Int, preserve: Boolean) {
        requireDocument(depth <= MaxMarkupDepth, "文档嵌套过深")
        if (node is TextNode) {
            appendText(node.wholeText, preserve)
            return
        }
        if (node !is Element) return
        val tag = node.tag
        if (tag in skippedTags || node.hasAttr("hidden") || node.attr("aria-hidden") == "true") return
        val isHeading = tag in headingTags
        val block = isHeading || tag in blockTags
        if (block) lineBreak()
        val start = out.length
        val id = node.id().ifBlank { node.attr("name") }
        if (id.isNotBlank() && id.length <= 512) anchors[id] = start
        when (tag) {
            "br", "empty-line" -> lineBreak(force = true)
            "img", "image" -> {
                val href = node.imageHref()
                val key = href.takeIf { it.isNotBlank() }?.let(resolveImage)
                if (key != null) {
                    lineBreak()
                    images[out.length] = key
                    out.append('\uFFFC')
                    lineBreak()
                } else {
                    node.attr("alt").takeIf { it.isNotBlank() }?.let { appendText(it, false) }
                }
            }
            else -> {
                val level = if (tag == "section") sections + 1 else sections
                for (child in node.childNodes()) visit(child, depth + 1, level, preserve || tag == "pre")
                if (isHeading && out.length - start in 1..256 && chapters.size < 20_000) {
                    val title = out.substring(start).replace('\n', ' ').trim()
                    if (title.isNotEmpty()) {
                        val headingLevel = if (tag == "title") (sections - 1).coerceAtLeast(0) else tag.last() - '1'
                        chapters.add(Chapter(title, ReadingLocation(resource, start), headingLevel.coerceAtMost(5)))
                    }
                }
                if (block) lineBreak()
                if (tag == "td" || tag == "th") pendingSpace = true
            }
        }
    }

    visit(body, depth = 0, sections = 0, preserve = false)
    return MarkupBody(out.toString().trimEnd('\n'), chapters, images, anchors)
}
