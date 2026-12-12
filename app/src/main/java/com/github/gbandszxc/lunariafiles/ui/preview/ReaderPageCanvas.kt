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
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.github.gbandszxc.lunariafiles.data.CodeLanguage
import com.github.gbandszxc.lunariafiles.data.ReadingMode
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

internal data class PageLayout(
    val window: TextWindow,
    val lines: List<VisualLine>,
    val pages: List<ReaderPage>,
    val pageIndex: Int,
    val layout: TextLayoutResult,
    val gutter: Int,
    val numberGap: Int,
    val totalLength: Int,
    val panLimit: Float,
) {
    val page get() = pages[pageIndex]
    val previousOffset get() = pages.getOrNull(pageIndex - 1)?.start ?: (window.start - 1).takeIf { it >= 0 }
    val nextOffset get() = pages.getOrNull(pageIndex + 1)?.start ?: window.end.takeIf { it < totalLength }
    val line get() = lines[page.rows.first].sourceLine
}

private val numberStyle = TvType.caption.copy(color = TvColors.TextSecondary, fontFamily = FontFamily.Monospace)

@Composable
internal fun rememberPageLayout(
    content: ReaderContent,
    state: ReaderState,
    width: Int,
    height: Int,
): PageLayout {
    val measurer = rememberTextMeasurer(cacheSize = 3)
    val window = content.at(state.location.offset)
    val code = state.mode == ReadingMode.Code
    val novel = state.mode == ReadingMode.Novel
    val options = state.options
    val numbers = code || (!novel && options.showLineNumbers)
    val wrap = !code || options.wrapCode
    val density = LocalDensity.current
    val numberGap = with(density) { TvSpacing.md.roundToPx() }
    val spacing = if (novel) with(density) { options.paragraphGapDp.dp.toPx() } else 0f
    val style = when {
        code -> TvType.body.copy(color = TvColors.TextPrimary, fontFamily = FontFamily.Monospace, textDirection = TextDirection.Ltr)
        novel -> TvType.body.copy(
            color = TvColors.TextPrimary,
            fontSize = options.novelFontSp.sp,
            lineHeight = (options.novelFontSp * options.lineHeightPercent / 100f).sp,
        )
        else -> TvType.body.copy(color = TvColors.TextPrimary)
    }
    val resource = state.section?.resource
    val headings = remember(novel, resource, state.catalog.chapters) {
        if (novel) state.catalog.chapters.asSequence()
            .filter { it.location.resource == resource }
            .associate { it.location.offset to it.title }
        else emptyMap()
    }
    val text = remember(content, window, code, state.language, headings) {
        val plain = content.text.substring(window.start, window.end)
        when {
            code -> annotatedCode(plain, window, state.language)
            headings.isEmpty() -> AnnotatedString(plain)
            else -> buildAnnotatedString {
                append(plain)
                for ((offset, title) in headings) {
                    if (offset !in window.start until window.end) continue
                    val start = offset - window.start
                    val end = plain.indexOf('\n', start).takeIf { it >= 0 } ?: plain.length
                    // EPUB 的回退目录可能直接指向首段，只强调页面中实际存在的章名。
                    if (plain.substring(start, end).trim() == title) {
                        addStyle(SpanStyle(fontWeight = FontWeight.SemiBold), start, end)
                    }
                }
            }
        }
    }
    val gutter = remember(measurer, text, numbers, window, numberGap) {
        if (!numbers) 0 else {
            val digits = (window.firstLine + text.count { it == '\n' }).toString().length.coerceAtLeast(2)
            measurer.measure("8".repeat(digits), numberStyle).size.width + 2 * numberGap
        }
    }
    val bodyWidth = (width - gutter).coerceAtLeast(1)
    val result = remember(measurer, text, style, bodyWidth, wrap) {
        measurer.measure(text, style, softWrap = wrap, overflow = TextOverflow.Visible,
            constraints = Constraints(maxWidth = bodyWidth))
    }
    val extraBreak = window.end < content.text.length || state.section?.next != null
    val lines = remember(result, window, extraBreak) {
        var number = window.firstLine
        val count = if (extraBreak && text.endsWith('\n')) (result.lineCount - 1).coerceAtLeast(1) else result.lineCount
        List(count) { index ->
            val start = result.getLineStart(index)
            val logicalStart = start == 0 || text[start - 1] == '\n'
            if (index > 0 && logicalStart) number++
            VisualLine(window.start + start, result.getLineTop(index), result.getLineBottom(index), number, logicalStart)
        }
    }
    val pages = remember(lines, height, spacing, window, headings) {
        pageRanges(lines, window.end, height.toFloat(), spacing, headings.keys)
    }
    val pageIndex = pages.indexOfLast { it.start <= state.location.offset }.coerceAtLeast(0)
    val limit = if (wrap) 0f else pages[pageIndex].rows.maxOf { result.getLineRight(it) - bodyWidth }.coerceAtLeast(0f)
    return PageLayout(window, lines, pages, pageIndex, result, gutter, numberGap, content.text.length, limit)
}

private fun TextMeasurer.lineNumber(number: Long): TextLayoutResult = measure(number.toString(), numberStyle)

@Composable
internal fun ReaderPageCanvas(content: ReaderContent, frame: PageLayout, pan: Float, controller: ReaderController) {
    val image = frame.window.image
    if (image != null) {
        ReaderIllustration(controller, image)
        return
    }
    if (content.text.isEmpty() || content.text.length <= 8 && content.text.isBlank()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("此页没有可显示的文字", style = TvType.body, color = TvColors.TextSecondary)
        }
        return
    }
    val page = frame.page
    val measurer = rememberTextMeasurer(cacheSize = 40)
    val numbers = remember(measurer, frame.gutter, page, frame.lines) {
        if (frame.gutter == 0) emptyMap() else page.rows.filter { index ->
            index == page.rows.first || frame.lines[index].startsParagraph
        }.associateWith { measurer.lineNumber(frame.lines[it].sourceLine) }
    }
    val visible = remember(page, content) { AnnotatedString(content.text.substring(page.start, page.end)) }
    Canvas(Modifier.fillMaxSize().semantics { text = visible }) {
        val gutter = frame.gutter.toFloat()
        if (gutter > 0f) {
            val x = gutter - frame.numberGap
            drawLine(TvColors.OutlineVariant, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
            for ((index, label) in numbers) {
                val baseline = frame.layout.getLineBaseline(index) + page.offsets[index - page.rows.first]
                drawText(label, topLeft = Offset(x - frame.numberGap - label.size.width, baseline - label.firstBaseline))
            }
        }
        // 同一段落合并绘制，只裁切已经测量的行，绝不二次折行或省略页尾。
        var row = page.rows.first
        while (row <= page.rows.last) {
            val start = row
            val shift = page.offsets[row - page.rows.first]
            while (row < page.rows.last && page.offsets[row + 1 - page.rows.first] == shift) row++
            val top = frame.lines[start].top + shift
            val bottom = frame.lines[row].bottom + shift
            clipRect(gutter, top, size.width, bottom.coerceAtMost(size.height)) {
                drawText(frame.layout, topLeft = Offset(gutter - pan, shift))
            }
            row++
        }
    }
}

@Composable
internal fun ReaderIllustration(controller: ReaderController, image: String, modifier: Modifier = Modifier) {
    var failed by remember(controller, image) { mutableStateOf(false) }
    val bytes by produceState<ByteArray?>(null, controller, image) {
        value = null
        value = controller.image(image) ?: ByteArray(0)
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        val data = bytes
        when {
            data == null -> TvSpinner(size = PreviewSpinnerSize)
            data.isEmpty() || failed -> Text("图片不可用", style = TvType.meta, color = TvColors.TextSecondary)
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
