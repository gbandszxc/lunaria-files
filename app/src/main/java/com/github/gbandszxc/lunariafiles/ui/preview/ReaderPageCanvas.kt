package com.github.gbandszxc.lunariafiles.ui.preview

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.github.gbandszxc.lunariafiles.data.CodeLanguage
import com.github.gbandszxc.lunariafiles.data.NovelPaper
import com.github.gbandszxc.lunariafiles.data.ReadingMode
import com.github.gbandszxc.lunariafiles.data.TextReadingSettings
import com.github.gbandszxc.lunariafiles.domain.reader.Chapter
import com.github.gbandszxc.lunariafiles.domain.reader.ReaderSection
import com.github.gbandszxc.lunariafiles.domain.reader.SyntaxSpan
import com.github.gbandszxc.lunariafiles.domain.reader.TokenKind
import com.github.gbandszxc.lunariafiles.domain.reader.scanSyntax
import com.github.gbandszxc.lunariafiles.ui.components.TvSpinner
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvSyntaxColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.viewmodel.ReaderController
import com.github.gbandszxc.lunariafiles.viewmodel.ReaderState

private fun annotatedCode(text: String, window: TextWindow, language: CodeLanguage): AnnotatedString {
    val spans = mutableListOf<SyntaxSpan>()
    scanSyntax(text, language, window.syntax, spans)
    return buildAnnotatedString {
        append(text)
        for (span in spans) {
            val color = when (span.kind) {
                TokenKind.Keyword -> TvSyntaxColors.Keyword
                TokenKind.Function -> TvSyntaxColors.Function
                TokenKind.Type -> TvSyntaxColors.Type
                TokenKind.Number -> TvSyntaxColors.Number
                TokenKind.Property -> TvSyntaxColors.Property
                TokenKind.Comment -> TvSyntaxColors.Comment
                TokenKind.StringLiteral -> TvSyntaxColors.StringLiteral
            }
            addStyle(SpanStyle(color), span.start, span.end)
        }
    }
}

internal class MeasuredRow(
    val text: TextLayoutResult,
    val index: Int,
    val heading: Boolean = false,
)

internal data class PageLayout(
    val window: TextWindow,
    val lines: List<VisualLine>,
    val pages: List<ReaderPage>,
    val pageIndex: Int,
    val rows: List<MeasuredRow>,
    val gutter: Int,
    val numberGap: Int,
    val totalLength: Int,
    val panLimit: Float,
    val numberStyle: TextStyle,
) {
    val page get() = pages[pageIndex]
    val previousOffset get() = pages.getOrNull(pageIndex - 1)?.start ?: (window.start - 1).takeIf { it >= 0 }
    val nextOffset get() = pages.getOrNull(pageIndex + 1)?.start ?: window.end.takeIf { it < totalLength }
    val line get() = lines[page.rows.first].sourceLine
}

internal val NovelPaper.background: Color
    get() = when (this) {
        NovelPaper.Green -> TvColors.PaperGreen
        NovelPaper.Cream -> TvColors.PaperCream
        NovelPaper.Night -> TvColors.Background
    }

internal val NovelPaper.ink: Color
    get() = when (this) {
        NovelPaper.Green -> TvColors.InkGreen
        NovelPaper.Cream -> TvColors.InkBrown
        NovelPaper.Night -> TvColors.TextPrimary
    }

@Composable
internal fun rememberReaderMeasurer(state: ReaderState, width: Int, height: Int): ReaderMeasurer {
    val measurer = rememberTextMeasurer(cacheSize = 8)
    val density = LocalDensity.current
    val chapters = if (state.mode == ReadingMode.Novel) state.catalog.chapters else emptyList()
    return remember(measurer, density, width, height, state.mode, state.language, state.settings, chapters) {
        ReaderMeasurer(measurer, density, width, height, state.mode, state.language, state.settings, chapters)
    }
}

/** 同一排版下复用当前窗口和相邻窗口，两个书页只测量一次。切换章节、重排均按原文位置寻页。 */
internal class ReaderMeasurer(
    private val measurer: TextMeasurer,
    density: Density,
    private val width: Int,
    private val height: Int,
    mode: ReadingMode,
    private val language: CodeLanguage,
    settings: TextReadingSettings,
    chapters: List<Chapter>,
) {
    private val novel = mode == ReadingMode.Novel
    private val code = mode == ReadingMode.Code
    private val novelSettings = settings.novel
    private val codeSettings = settings.code
    private val plainSettings = settings.plain
    private val wrap = !code || codeSettings.wrapLines
    private val numbers = code || (!novel && plainSettings.showLineNumbers)
    private val numberGap = with(density) { TvSpacing.md.roundToPx() }
    private val spacing = if (novel) with(density) { novelSettings.paragraphGapDp.dp.toPx() } else 0f
    private val ruleGap = with(density) { (novelSettings.fontSp * 0.55f).sp.toPx() }
    private val titles = chapters.groupBy { it.location.resource }
    private val headingsByResource = mutableMapOf<String, Map<Int, String>>()
    private val cache = LinkedHashMap<Pair<String, Int>, PageLayout>(4, 0.75f, true)
    private val activeNonNovelFontSp = if (code) codeSettings.fontSp else plainSettings.fontSp
    private val numberStyle = TvType.caption.copy(
        color = TvColors.TextSecondary,
        fontFamily = FontFamily.Monospace,
        fontSize = (activeNonNovelFontSp * 14f / 17f).coerceIn(11f, 32f).sp,
        lineHeight = (activeNonNovelFontSp * 17f / 17f).coerceIn(14f, 40f).sp,
    )
    private val style = when {
        code -> TvType.body.copy(
            color = TvColors.TextPrimary,
            fontFamily = FontFamily.Monospace,
            textDirection = TextDirection.Ltr,
            fontSize = codeSettings.fontSp.sp,
            lineHeight = (codeSettings.fontSp * 24f / 17f).sp,
        )
        novel -> TvType.body.copy(
            color = novelSettings.paper.ink,
            fontSize = novelSettings.fontSp.sp,
            lineHeight = (novelSettings.fontSp * novelSettings.lineHeightPercent / 100f).sp,
        )
        else -> TvType.body.copy(
            color = TvColors.TextPrimary,
            fontSize = plainSettings.fontSp.sp,
            lineHeight = (plainSettings.fontSp * 24f / 17f).sp,
        )
    }

    fun layout(section: ReaderSection, content: ReaderContent, offset: Int): PageLayout {
        val window = content.at(offset)
        val key = section.resource to window.start
        val frame = cache.getOrPut(key) {
            measure(section, content, window)
        }
        if (cache.size > 3) cache.remove(cache.keys.first())
        val index = frame.pages.indexOfLast { it.start <= offset }.coerceAtLeast(0)
        val limit = if (wrap) 0f else frame.pages[index].rows.maxOf {
            val row = frame.rows[it]
            row.text.getLineRight(row.index) - (width - frame.gutter)
        }.coerceAtLeast(0f)
        return frame.copy(pageIndex = index, panLimit = limit)
    }

    private fun measure(section: ReaderSection, content: ReaderContent, window: TextWindow): PageLayout {
        val plain = content.text.substring(window.start, window.end)
        val gutter = if (!numbers) 0 else {
            val digits = (window.firstLine + plain.count { it == '\n' }).toString().length.coerceAtLeast(2)
            measurer.measure("8".repeat(digits), numberStyle).size.width + 2 * numberGap
        }
        val bodyWidth = (width - gutter).coerceAtLeast(1)
        val lines = mutableListOf<VisualLine>()
        val rows = mutableListOf<MeasuredRow>()
        // 单文件长篇可能有数千个章首，整书分页时同一资源只解析一次锚点。
        val headings = headingsByResource.getOrPut(section.resource) {
            titles[section.resource].orEmpty().associate { chapter ->
                (section.anchors[chapter.anchor] ?: chapter.location.offset) to (section.fallbackTitle ?: chapter.title)
            }
        }
        var number = window.firstLine

        fun append(text: AnnotatedString, start: Int, typography: TextStyle, heading: Boolean = false) {
            val layout = measurer.measure(
                text, typography, softWrap = wrap, overflow = TextOverflow.Visible,
                constraints = Constraints(minWidth = if (heading) bodyWidth else 0, maxWidth = bodyWidth),
            )
            val skipTrailingLine = text.endsWith('\n') && (window.end < content.text.length || section.next != null)
            val count = if (skipTrailingLine) (layout.lineCount - 1).coerceAtLeast(1) else layout.lineCount
            val top = lines.lastOrNull()?.bottom ?: 0f
            for (index in 0 until count) {
                val local = layout.getLineStart(index)
                val paragraph = local == 0 || text[local - 1] == '\n'
                if (rows.isNotEmpty() && paragraph) number++
                val rule = if (heading && index == count - 1) ruleGap else 0f
                lines += VisualLine(
                    window.start + start + local, top + layout.getLineTop(index),
                    top + layout.getLineBottom(index) + rule, number, paragraph,
                )
                rows += MeasuredRow(layout, index, heading)
            }
        }
        if (novel) {
            // 按段设置缩进和标题样式，不往原文插入空格或换行，目录锚点和恢复偏移保持有效。
            var start = 0
            do {
                val end = plain.indexOf('\n', start).takeIf { it >= 0 } ?: plain.length
                val text = plain.substring(start, end)
                val at = window.start + start
                val title = headings[at]
                val heading = at in section.headingOffsets ||
                    !title.isNullOrBlank() && text.filterNot(Char::isWhitespace) == title.filterNot(Char::isWhitespace)
                val continued = if (at == 0) section.continued else content.text[at - 1] != '\n'
                val typography = when {
                    heading -> style.copy(
                        textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold,
                        fontSize = (novelSettings.fontSp * 1.4f).sp,
                        lineHeight = (novelSettings.fontSp * 2f).sp,
                    )
                    !continued && text.isNotEmpty() && !text.first().isWhitespace() &&
                        text.take(16).any { it in '\u3000'..'\u9fff' } ->
                        style.copy(textIndent = TextIndent(firstLine = (novelSettings.fontSp * 2).sp))
                    else -> style
                }
                append(AnnotatedString(text), start, typography, heading)
                start = end + 1
            } while (start < plain.length)
        } else {
            append(if (code) annotatedCode(plain, window, language) else AnnotatedString(plain), 0, style)
        }

        val continues = novel && window.image == null && when {
            window.end < content.text.length -> window.end !in section.images && window.end !in headings
            else -> section.markup == null && section.next != null
        }
        val pages = pageRanges(lines, window.end, height.toFloat(), spacing, headings.keys, continues)
        return PageLayout(window, lines, pages, 0, rows, gutter, numberGap, content.text.length, 0f, numberStyle)
    }
}

private fun TextMeasurer.lineNumber(number: Long, style: TextStyle): TextLayoutResult = measure(number.toString(), style)

@Composable
internal fun ReaderPageCanvas(
    content: ReaderContent,
    frame: PageLayout,
    pan: Float,
    controller: ReaderController,
    ink: Color = TvColors.TextSecondary,
) {
    val image = frame.window.image
    if (image != null) {
        ReaderIllustration(controller, image, Modifier.fillMaxSize(), ink)
        return
    }
    if (content.text.isEmpty() || content.text.length <= 8 && content.text.isBlank()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("此页没有可显示的文字", style = TvType.body, color = ink)
        }
        return
    }
    val page = frame.page
    val measurer = rememberTextMeasurer(cacheSize = 40)
    val numbers = remember(measurer, frame.gutter, frame.numberStyle, page, frame.lines) {
        if (frame.gutter == 0) emptyMap() else page.rows.filter { index ->
            index == page.rows.first || frame.lines[index].startsParagraph
        }.associateWith { measurer.lineNumber(frame.lines[it].sourceLine, frame.numberStyle) }
    }
    val visible = remember(page, content) { AnnotatedString(content.text.substring(page.start, page.end)) }
    Canvas(Modifier.fillMaxSize().semantics { text = visible }) {
        val gutter = frame.gutter.toFloat()
        if (gutter > 0f) {
            val x = gutter - frame.numberGap
            drawLine(TvColors.OutlineVariant, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
            for ((index, label) in numbers) {
                val row = frame.rows[index]
                val baseline = row.text.getLineBaseline(row.index) + page.offsets[index - page.rows.first]
                drawText(label, topLeft = Offset(x - frame.numberGap - label.size.width, baseline - label.firstBaseline))
            }
        }
        // 同一段落合并绘制，只裁切已经测量的行，绝不二次折行或省略页尾。
        var row = page.rows.first
        while (row <= page.rows.last) {
            val start = row
            val shift = page.offsets[row - page.rows.first]
            val run = frame.rows[start]
            while (row < page.rows.last && frame.rows[row + 1].text === run.text &&
                frame.rows[row + 1].index == frame.rows[row].index + 1 &&
                page.offsets[row + 1 - page.rows.first] == shift
            ) row++
            val top = frame.lines[start].top + shift
            val bottom = (frame.lines[row].bottom + shift).coerceAtMost(size.height)
            clipRect(gutter, top, size.width, bottom) {
                drawText(run.text, topLeft = Offset(gutter - pan, top - run.text.getLineTop(run.index)))
            }
            if (run.heading && frame.rows[row].index == run.text.lineCount - 1) {
                val y = bottom - 2.dp.toPx()
                drawLine(ink.copy(alpha = 0.55f), Offset(0f, y), Offset(size.width, y), 0.75.dp.toPx())
            }
            row++
        }
    }
}

@Composable
internal fun ReaderIllustration(
    controller: ReaderController,
    image: String,
    modifier: Modifier = Modifier,
    ink: Color = TvColors.TextSecondary,
) {
    var failed by remember(controller, image) { mutableStateOf(false) }
    val bytes by produceState<ByteArray?>(null, controller, image) {
        value = null
        value = controller.image(image) ?: ByteArray(0)
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        val data = bytes
        when {
            data == null -> TvSpinner(size = PreviewSpinnerSize)
            data.isEmpty() || failed -> Text("图片不可用", style = TvType.meta, color = ink)
            else -> AsyncImage(
                model = data,
                onError = { failed = true },
                contentDescription = "书中图片",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
