package com.github.gbandszxc.lunariafiles.domain.reader

import com.github.gbandszxc.lunariafiles.data.RandomAccessReader
import com.github.gbandszxc.lunariafiles.data.ReadingLocation
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import kotlinx.coroutines.flow.MutableStateFlow
import org.jsoup.nodes.Element

private data class ManifestItem(
    val id: String,
    val path: String,
    val type: String,
    val properties: List<String>,
)

private fun Element.manifestItem(opf: String): ManifestItem? {
    val id = attr("id").takeIf { it.isNotBlank() } ?: return null
    val path = bookPath(opf, attr("href")) ?: return null
    return ManifestItem(id, path, attr("media-type"), attr("properties").split(' '))
}

private suspend fun BookArchive.xml(path: String, limit: Int = MaxMetadataBytes): Element =
    parseMarkup(decodeMarkup(read(path, limit)).text)

private suspend fun BookArchive.coverPath(
    opf: String,
    packageRoot: Element,
    manifest: Map<String, ManifestItem>,
): String? {
    val images = manifest.values.filter { it.type.startsWith("image/") }
    val id = packageRoot.elements("meta").firstOrNull { it.attr("name") == "cover" }?.attr("content")
    val image = images.firstOrNull { "cover-image" in it.properties } ?: images.firstOrNull { it.id == id }
    if (image != null) return image.path
    val link = packageRoot.elements("reference").firstOrNull { it.attr("type") == "cover" }?.attr("href")
    val cover = link?.let { bookPath(opf, it) } ?: manifest[id]?.path
        ?: manifest.values.firstOrNull { it.id.equals("cover", true) }?.path
    if (cover != null && cover in this) {
        if (images.any { it.path == cover }) return cover
        val embedded = optionalResource {
            val source = xml(cover).getAllElements().firstOrNull { it.tag == "image" || it.tag == "img" }
            source?.let { bookPath(cover, it.imageHref()) }
        }
        if (embedded != null && images.any { it.path == embedded }) return embedded
    }
    return images.firstOrNull { it.path.substringAfterLast('/').substringBefore('.').equals("cover", true) }?.path
}

private suspend fun BookArchive.navigation(
    file: ManifestItem,
    resources: Set<String>,
    ncx: Boolean,
): List<Chapter> {
    val root = xml(file.path)
    val chapters = mutableListOf<Chapter>()
    fun item(title: String, href: String, depth: Int) {
        if (title.isBlank() || href.isBlank() || chapters.size >= 20_000) return
        val resource = bookPath(file.path, href)?.takeIf { it in resources } ?: return
        val anchor = href.substringAfter('#', "").takeIf { it.isNotBlank() }?.let(::decodeHref)
        chapters.add(Chapter(title.take(256), ReadingLocation(resource), depth.coerceAtMost(5), anchor))
    }

    fun visit(parent: Element, depth: Int) {
        if (depth > 12) return
        for (point in parent.children()) {
            if (ncx && point.tag == "navpoint") {
                val label = point.child("navlabel")?.text().orEmpty()
                item(label, point.child("content")?.attr("src").orEmpty(), depth)
                visit(point, depth + 1)
            } else if (!ncx && point.tag == "li") {
                val link = point.child("a")
                val label = link ?: point.child("span")
                val destination = link ?: point.getElementsByTag("a").firstOrNull()
                item(label?.text().orEmpty(), destination?.attr("href").orEmpty(), depth)
                point.child("ol")?.let { visit(it, depth + 1) }
            }
        }
    }

    val list = if (ncx) {
        root.elements("navmap").firstOrNull()
    } else {
        val navs = root.elements("nav")
        val toc = navs.firstOrNull { nav ->
            "toc" in nav.attr("epub:type").split(' ') || nav.attr("role") == "doc-toc"
        } ?: navs.firstOrNull()
        toc?.elements("ol")?.firstOrNull()
    }
    if (list != null) visit(list, 0)
    return chapters
}

internal class EpubDocument private constructor(
    private val reader: RandomAccessReader,
    private val archive: BookArchive,
    override val info: DocumentInfo,
    private val spine: List<String>,
    private val images: Set<String>,
    private val navigation: List<Chapter>,
) : ReaderDocument {
    override val catalog = MutableStateFlow(
        ReaderCatalog(navigation.ifEmpty {
            spine.mapIndexed { index, path -> Chapter("第 ${index + 1} 节", ReadingLocation(path)) }
        }),
    )

    companion object {
        suspend fun open(media: StreamingMedia, coverOnly: Boolean = false): EpubDocument {
            val item = media.item
            val reader = media.source.openRandomAccess(item.handle.path, item.size)
            try {
                val archive = BookArchive.open(reader, item.size ?: throw ReaderError("无法确定 EPUB 的文件大小"))
                val container = archive.xml("META-INF/container.xml", 128 * 1024)
                val opf = container.elements("rootfile").firstNotNullOfOrNull {
                    bookPath("", it.attr("full-path"))?.takeIf { path -> path in archive }
                } ?: throw ReaderError("EPUB 缺少书籍描述文件")
                val root = archive.xml(opf).elements("package").firstOrNull()
                    ?: throw ReaderError("EPUB 书籍描述无效")
                val metadata = root.child("metadata") ?: throw ReaderError("EPUB 缺少书籍信息")
                val fixed = metadata.elements("meta").any {
                    it.attr("property") == "rendition:layout" && it.text() == "pre-paginated" ||
                        it.attr("name") == "fixed-layout" && it.attr("content") == "true"
                }
                requireDocument(!fixed, "暂不支持固定版式 EPUB，请使用可重排版本")
                val manifest = root.child("manifest")?.elements("item").orEmpty()
                    .mapNotNull { it.manifestItem(opf) }.associateBy { it.id }
                val sequence = root.child("spine") ?: throw ReaderError("EPUB 缺少阅读顺序")
                val references = sequence.elements("itemref")
                val linear = references.filter { it.attr("linear") != "no" }.ifEmpty { references }
                requireDocument(linear.none { "layout-pre-paginated" in it.attr("properties") },
                    "暂不支持固定版式 EPUB，请使用可重排版本")
                val spine = linear.mapNotNull { manifest[it.attr("idref")] }
                    .filter { it.type == "application/xhtml+xml" || it.type == "text/html" }
                    .map { it.path }.distinct()
                requireDocument(spine.isNotEmpty(), "EPUB 没有可重排的正文")
                val resources = spine.toSet()
                if ("META-INF/encryption.xml" in archive) {
                    val protected = archive.xml("META-INF/encryption.xml").elements("cipherreference")
                        .mapNotNull { bookPath("", it.attr("URI")) }
                    requireDocument(protected.isNotEmpty() && protected.none { it in resources || it == opf },
                        "暂不支持受保护的 EPUB")
                }
                val nav = manifest.values.firstOrNull { "nav" in it.properties }
                val ncx = manifest[sequence.attr("toc")] ?: manifest.values.firstOrNull { it.type == "application/x-dtbncx+xml" }
                val chapters = if (coverOnly) emptyList() else {
                    val links = nav?.let { optionalResource { archive.navigation(it, resources, false) } }
                    links?.takeIf { it.isNotEmpty() } ?: ncx?.let {
                        optionalResource { archive.navigation(it, resources, true) }
                    }.orEmpty()
                }
                val info = DocumentInfo(
                    title = metadata.child("title")?.text()?.take(512)?.ifBlank { null } ?: item.name,
                    author = metadata.elements("creator").take(8).joinToString("、") { it.text().take(128) },
                    cover = archive.coverPath(opf, root, manifest),
                )
                val images = manifest.values.filter { it.type.startsWith("image/") }.map { it.path }.toSet()
                return EpubDocument(reader, archive, info, spine, images, chapters)
            } catch (error: Throwable) {
                reader.close()
                throw error
            }
        }
    }

    override suspend fun section(resource: String): ReaderSection {
        val section = sectionForPagination(resource)
        val chapters = catalog.value.chapters.map { chapter ->
            if (chapter.location.resource != section.resource) return@map chapter
            val offset = section.anchors[chapter.anchor] ?: 0
            chapter.copy(title = section.fallbackTitle ?: chapter.title, location = ReadingLocation(section.resource, offset))
        }
        catalog.value = ReaderCatalog(chapters)
        return section
    }

    override suspend fun sectionForPagination(resource: String): ReaderSection {
        val index = spine.indexOf(resource).coerceAtLeast(0)
        val path = spine[index]
        val markup = decodeMarkup(archive.read(path, MaxChapterBytes)).text
        val source = parseMarkup(markup, xml = false)
        val body = extractBody(source.body(), path) { href ->
            bookPath(path, href)?.takeIf { it in images && it in archive }
        }
        return ReaderSection(
            resource = path,
            text = body.text,
            previous = spine.getOrNull(index - 1),
            next = spine.getOrNull(index + 1),
            markup = markup,
            anchors = body.anchors,
            headingOffsets = body.chapters.mapTo(mutableSetOf()) { it.location.offset },
            fallbackTitle = if (navigation.isEmpty()) {
                body.chapters.firstOrNull()?.title ?: source.title().takeIf { it.isNotBlank() }
            } else null,
            images = body.images,
            position = index.toDouble() / spine.size,
            extent = 1.0 / spine.size,
        )
    }

    override suspend fun image(resource: String): ByteArray? =
        if (resource in images) archive.read(resource, MaxImageBytes) else null

    override fun close() = reader.close()
}
