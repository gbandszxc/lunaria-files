package com.github.gbandszxc.lunariafiles.browser.reader

import java.util.Locale
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

/**
 * 网页正文抽取结果，供电视双页小说模式直接排版阅读。
 */
internal data class ExtractedWebArticle(
    val title: String,
    val byline: String?,
    val siteName: String?,
    val sourceUrl: String,
    val paragraphs: List<String>,
    val plainText: String,
)

/**
 * 纯 JVM 网页正文抽取器：过滤导航、广告、评论区与低正文密度区块，
 * 输出适合 Lunaria 双页小说阅读模式的纯文本结构。
 */
internal object WebReadabilityExtractor {

    private const val BLOCK_SELECTOR = "p, h1, h2, h3, h4, blockquote, li, pre"
    private const val CANDIDATE_SELECTOR = "article, main, section, div"
    private const val UNCONDITIONAL_STRIP_SELECTOR =
        "script, style, noscript, template, svg, canvas, nav, footer, aside, " +
            "form, button, input, select, textarea, iframe, [aria-hidden=true], [hidden]"
    private const val LINE_BREAK_SENTINEL = "\u0007LUNARIA_BR\u0007"
    private const val MAX_BYLINE_LENGTH = 80
    private const val MAX_LINK_DENSITY = 0.55
    private const val MIN_CANDIDATE_SCORE = 12.0

    private val WHITESPACE_RUN = Regex("""\s+""")
    private val TOKEN_SPLIT = Regex("""[^a-z0-9]+""")
    private val TITLE_SUFFIX_SEPARATOR = Regex("""\s+(?:-|\||_|—|–|::)\s+|\|""")
    private val HIDDEN_STYLE_PATTERN = Regex("""(?:display\s*:\s*none|visibility\s*:\s*hidden)""", RegexOption.IGNORE_CASE)

    private val PROTECTED_TAGS = setOf("html", "body", "article", "main")
    private val SENTENCE_PUNCTUATION = setOf('。', '！', '？', '，', '、', '.', ',', '!', '?')

    private val NEGATIVE_KEYWORDS = listOf(
        "comment",
        "sidebar",
        "widget",
        "footer",
        "header",
        "nav",
        "menu",
        "breadcrumb",
        "social",
        "share",
        "related",
        "recommend",
        "advert",
        "ad-",
        "promo",
        "popup",
        "modal",
        "cookie",
    )

    private val NEGATIVE_TOKENS = setOf("ad", "ads")

    private val POSITIVE_KEYWORDS = listOf(
        "article",
        "content",
        "entry",
        "post",
        "story",
        "chapter",
        "text",
        "main",
        "body",
        "read",
    )

    fun extract(
        html: String,
        baseUrl: String = "",
        fallbackTitle: String = "",
    ): ExtractedWebArticle {
        val cleanUrl = baseUrl.trim()
        val cleanFallback = normalizeInlineWhitespace(fallbackTitle)
        if (html.isBlank()) {
            return ExtractedWebArticle(
                title = cleanFallback,
                byline = null,
                siteName = null,
                sourceUrl = cleanUrl,
                paragraphs = emptyList(),
                plainText = cleanFallback,
            )
        }

        val document = Jsoup.parse(html, cleanUrl)
        val siteName = extractSiteName(document)
        val byline = extractByline(document)
        val title = extractTitle(document, siteName, cleanFallback)

        val workingDoc = document.clone()
        val body = workingDoc.body()

        stripNonContentNodes(body)

        val bestCandidate = findTopCandidate(body)
        val paragraphs = collectParagraphs(bestCandidate, body, title, byline)
        val resolvedTitle = title.ifBlank { cleanFallback }
        val plainText = formatPlainText(resolvedTitle, byline, siteName, paragraphs)

        return ExtractedWebArticle(
            title = resolvedTitle,
            byline = byline,
            siteName = siteName,
            sourceUrl = cleanUrl,
            paragraphs = paragraphs,
            plainText = plainText,
        )
    }

    private fun extractSiteName(doc: Document): String? =
        doc.selectFirst("meta[property=og:site_name]")
            ?.attr("content")
            ?.let(::normalizeInlineWhitespace)
            ?.takeIf { it.isNotEmpty() }

    private fun extractByline(doc: Document): String? {
        val candidates = sequenceOf(
            doc.selectFirst("meta[name=author]")?.attr("content"),
            doc.selectFirst("[rel=author]")?.text(),
            doc.selectFirst(".byline")?.text(),
            doc.selectFirst(".author")?.text(),
        )
        return candidates
            .mapNotNull { it?.let(::normalizeInlineWhitespace) }
            .firstOrNull { it.isNotEmpty() && it.length <= MAX_BYLINE_LENGTH }
    }

    private fun extractTitle(doc: Document, siteName: String?, fallbackTitle: String): String {
        val rawDocTitle = normalizeInlineWhitespace(doc.title())
        val h1Candidates = doc.select("h1")
            .map { normalizeInlineWhitespace(it.text()) }
            .filter { it.length >= 2 && !it.equals(siteName, ignoreCase = true) }

        if (rawDocTitle.isNotEmpty()) {
            val matchingH1 = h1Candidates
                .filter { h1 -> rawDocTitle.startsWith(h1, ignoreCase = true) }
                .maxByOrNull { it.length }
            if (matchingH1 != null) return matchingH1
        }

        val ogTitle = doc.selectFirst("meta[property=og:title]")
            ?.attr("content")
            ?.let(::normalizeInlineWhitespace)
            ?.takeIf { it.isNotEmpty() }
        if (ogTitle != null) {
            return if (ogTitle.equals(rawDocTitle, ignoreCase = true)) {
                stripTitleSuffix(ogTitle, siteName)
            } else {
                stripKnownSiteSuffix(ogTitle, siteName)
            }
        }

        if (rawDocTitle.isNotEmpty()) {
            return stripTitleSuffix(rawDocTitle, siteName)
        }

        return fallbackTitle.ifBlank { h1Candidates.firstOrNull().orEmpty() }
    }

    private fun stripKnownSiteSuffix(rawTitle: String, siteName: String?): String {
        if (siteName.isNullOrBlank()) return rawTitle
        val separators = listOf(" - ", " | ", " _ ", " — ", " – ", " :: ", "|")
        for (sep in separators) {
            val suffix = "$sep$siteName"
            if (rawTitle.endsWith(suffix, ignoreCase = true)) {
                val stripped = rawTitle.dropLast(suffix.length).trim()
                if (stripped.length >= 2) return stripped
            }
        }
        return rawTitle
    }

    private fun stripTitleSuffix(rawTitle: String, siteName: String?): String {
        val withoutSite = stripKnownSiteSuffix(rawTitle, siteName)
        if (withoutSite != rawTitle) return withoutSite

        val matches = TITLE_SUFFIX_SEPARATOR.findAll(rawTitle).toList()
        if (matches.isEmpty()) return rawTitle

        for (match in matches.asReversed()) {
            val candidate = rawTitle.substring(0, match.range.first).trim()
            val suffix = rawTitle.substring(match.range.last + 1).trim()
            if (candidate.length >= 2 && suffix.isNotEmpty()) {
                return candidate
            }
        }
        return rawTitle
    }

    private fun stripNonContentNodes(body: Element) {
        body.select(UNCONDITIONAL_STRIP_SELECTOR).forEach { el ->
            if (el.parent() != null) el.remove()
        }

        val headersToRemove = body.select("header").filter { header ->
            header.parent() != null &&
                !wrapsMainContainer(header) &&
                !isInsideMainContainer(header)
        }
        headersToRemove.forEach { if (it.parent() != null) it.remove() }

        val negativeNodes = body.select("*").filter { el ->
            el.parent() != null && isNegativeNoiseNode(el)
        }
        negativeNodes.forEach { if (it.parent() != null) it.remove() }
    }

    private fun wrapsMainContainer(el: Element): Boolean =
        el.selectFirst("article, main") != null

    private fun isInsideMainContainer(el: Element): Boolean =
        el.parents().any { parent ->
            val tag = parent.tagName().lowercase(Locale.ROOT)
            tag == "article" || tag == "main"
        }

    private fun isNegativeNoiseNode(el: Element): Boolean {
        val tag = el.tagName().lowercase(Locale.ROOT)
        if (tag in PROTECTED_TAGS || wrapsMainContainer(el)) return false

        val style = el.attr("style")
        if (style.isNotBlank() && HIDDEN_STYLE_PATTERN.containsMatchIn(style)) {
            return true
        }

        val attr = "${el.id()} ${el.className()}".lowercase(Locale.ROOT).trim()
        if (attr.isEmpty()) return false

        if (NEGATIVE_KEYWORDS.any { attr.contains(it) }) return true
        val tokens = TOKEN_SPLIT.split(attr)
        return tokens.any { it in NEGATIVE_TOKENS }
    }

    private data class CandidateScore(
        val element: Element,
        val score: Double,
        val cleanTextLen: Int,
        val blockCount: Int,
    )

    private fun findTopCandidate(body: Element): CandidateScore? {
        var best: CandidateScore? = null
        for (el in body.select(CANDIDATE_SELECTOR)) {
            val scored = scoreCandidate(el) ?: continue
            if ((scored.cleanTextLen >= 25 || scored.blockCount >= 2) && scored.score >= MIN_CANDIDATE_SCORE) {
                if (best == null || scored.score > best.score) {
                    best = scored
                }
            }
        }
        return best
    }

    private fun scoreCandidate(el: Element): CandidateScore? {
        val totalText = normalizeInlineWhitespace(el.text())
        if (totalText.isEmpty()) return null

        val links = el.select("a")
        var linkTextLen = 0
        var linkPunctuation = 0
        for (link in links) {
            val text = normalizeInlineWhitespace(link.text())
            linkTextLen += text.length
            linkPunctuation += countSentencePunctuation(text)
        }
        val clampedLinkLen = linkTextLen.coerceAtMost(totalText.length)
        val linkDensity = clampedLinkLen.toDouble() / totalText.length.toDouble()
        if (linkDensity > MAX_LINK_DENSITY) return null

        val cleanTextLen = (totalText.length - clampedLinkLen).coerceAtLeast(0)
        val punctuationCount = (countSentencePunctuation(totalText) - linkPunctuation).coerceAtLeast(0)
        val blockCount = countProseBlocks(el)

        val baseScore = (cleanTextLen / 20.0) + (blockCount * 4.0) + (punctuationCount * 1.5)
        val densityFactor = (1.0 - linkDensity).coerceIn(0.05, 1.0)

        val tag = el.tagName().lowercase(Locale.ROOT)
        val tagBonus = when (tag) {
            "article" -> 40.0
            "main" -> 16.0
            "section" -> 6.0
            else -> 0.0
        }
        val positiveBonus = computePositiveClassIdBonus(el, tag)
        val structureBonus = if (cleanTextLen >= 25 || blockCount >= 1) tagBonus + positiveBonus else 0.0
        val totalScore = baseScore * densityFactor + structureBonus

        return CandidateScore(
            element = el,
            score = totalScore,
            cleanTextLen = cleanTextLen,
            blockCount = blockCount,
        )
    }

    private fun countProseBlocks(container: Element): Int {
        var count = 0
        for (block in container.select(BLOCK_SELECTOR)) {
            if (hasNestedBlocks(block)) continue
            val text = normalizeInlineWhitespace(block.text())
            if (text.length < 4) continue

            val linkLen = block.select("a").sumOf { normalizeInlineWhitespace(it.text()).length }
            val blockLinkDensity = linkLen.toDouble() / text.length.toDouble()
            val isList = block.tagName().equals("li", ignoreCase = true)
            if (isList && (text.length < 20 || blockLinkDensity > MAX_LINK_DENSITY)) continue
            if (!isList && blockLinkDensity > 0.70 && text.length - linkLen < 4) continue
            count++
        }
        return count
    }

    private fun computePositiveClassIdBonus(el: Element, tagName: String): Double {
        val attr = "${el.id()} ${el.className()}".lowercase(Locale.ROOT).trim()
        if (attr.isEmpty()) return 0.0
        val skipOwnTag = if (tagName == "article" || tagName == "main") tagName else null
        val matchCount = POSITIVE_KEYWORDS.count { keyword ->
            keyword != skipOwnTag && attr.contains(keyword)
        }
        if (matchCount == 0) return 0.0
        return (18.0 + (matchCount - 1) * 6.0).coerceAtMost(32.0)
    }

    private fun collectParagraphs(
        bestCandidate: CandidateScore?,
        body: Element,
        title: String,
        byline: String?,
    ): List<String> {
        if (bestCandidate != null) {
            val container = bestCandidate.element
            val structured = collectStructuredBlocks(container, title, byline)
            val structuredLen = structured.sumOf { it.length }
            if (structured.isNotEmpty() && structuredLen >= bestCandidate.cleanTextLen * 0.25) {
                return structured
            }
            val lineSplit = extractLineSplitParagraphs(container, title, byline)
            if (lineSplit.sumOf { it.length } > structuredLen) {
                return lineSplit
            }
            if (structured.isNotEmpty()) return structured
        }

        val fallbackParagraphs = collectBlocksFromElements(body.select("p"), title, byline)
        if (fallbackParagraphs.isNotEmpty()) return fallbackParagraphs

        return extractLineSplitParagraphs(body, title, byline)
    }

    private fun collectStructuredBlocks(
        container: Element,
        title: String,
        byline: String?,
    ): List<String> = collectBlocksFromElements(container.select(BLOCK_SELECTOR), title, byline)

    private fun collectBlocksFromElements(
        elements: Iterable<Element>,
        title: String,
        byline: String?,
    ): List<String> {
        val result = ArrayList<String>()
        for (block in elements) {
            if (hasNestedBlocks(block)) continue
            val isPre = block.tagName().equals("pre", ignoreCase = true)
            val text = if (isPre) normalizePreText(block.wholeText()) else normalizeInlineWhitespace(block.text())
            if (text.isEmpty()) continue

            if (block.tagName().equals("h1", ignoreCase = true) && text.equals(title, ignoreCase = true)) {
                continue
            }
            if (byline != null && text.equals(byline, ignoreCase = true)) {
                continue
            }
            if (block.tagName().equals("li", ignoreCase = true)) {
                val linkLen = block.select("a").sumOf { normalizeInlineWhitespace(it.text()).length }
                val density = linkLen.toDouble() / text.length.toDouble()
                if (density > 0.65 && text.length < 40) continue
            }

            if (result.lastOrNull() != text) {
                result.add(text)
            }
        }
        return result
    }

    private fun extractLineSplitParagraphs(
        root: Element,
        title: String,
        byline: String?,
    ): List<String> {
        val working = root.clone()
        working.select("br").forEach { it.after(TextNode(LINE_BREAK_SENTINEL)) }
        working.select("p, div, h1, h2, h3, h4, h5, h6, li, blockquote, tr, pre, section, article")
            .forEach { el ->
                el.before(TextNode(LINE_BREAK_SENTINEL))
                el.after(TextNode(LINE_BREAK_SENTINEL))
            }

        val rawText = working.text()
        if (rawText.isBlank()) return emptyList()

        val result = ArrayList<String>()
        for (segment in rawText.split(LINE_BREAK_SENTINEL)) {
            val cleaned = normalizeInlineWhitespace(segment)
            if (cleaned.isEmpty()) continue
            if (result.isEmpty() && cleaned.equals(title, ignoreCase = true)) continue
            if (byline != null && cleaned.equals(byline, ignoreCase = true)) continue
            if (result.lastOrNull() != cleaned) {
                result.add(cleaned)
            }
        }
        return result
    }

    private fun hasNestedBlocks(block: Element): Boolean =
        block.children().select(BLOCK_SELECTOR).isNotEmpty()

    private fun countSentencePunctuation(text: String): Int {
        var count = 0
        for (ch in text) {
            if (ch in SENTENCE_PUNCTUATION) count++
        }
        return count
    }

    private fun normalizeInlineWhitespace(text: String): String =
        text.replace('\u00A0', ' ')
            .replace(WHITESPACE_RUN, " ")
            .trim()

    private fun normalizePreText(raw: String): String =
        raw.replace("\r\n", "\n")
            .replace('\r', '\n')
            .lines()
            .dropWhile { it.isBlank() }
            .dropLastWhile { it.isBlank() }
            .joinToString("\n") { it.trimEnd() }

    private fun formatPlainText(
        title: String,
        byline: String?,
        siteName: String?,
        paragraphs: List<String>,
    ): String {
        val metaLine = listOfNotNull(
            byline?.takeIf { it.isNotBlank() },
            siteName?.takeIf { it.isNotBlank() && !it.equals(byline, ignoreCase = true) },
        ).joinToString(" · ").takeIf { it.isNotEmpty() }

        val header = listOfNotNull(
            title.takeIf { it.isNotBlank() },
            metaLine,
        ).joinToString("\n")

        val body = paragraphs.joinToString("\n\n")
        return when {
            header.isNotEmpty() && body.isNotEmpty() -> "$header\n\n$body"
            header.isNotEmpty() -> header
            else -> body
        }
    }
}
