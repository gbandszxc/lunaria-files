package com.github.gbandszxc.lunariafiles.ui.preview

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import com.github.gbandszxc.lunariafiles.data.ReadingLocation
import com.github.gbandszxc.lunariafiles.data.ReadingMode
import com.github.gbandszxc.lunariafiles.data.TextReadingSettings
import com.github.gbandszxc.lunariafiles.domain.reader.ReaderSection
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.viewmodel.ReaderController
import com.github.gbandszxc.lunariafiles.viewmodel.ReaderState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal data class ReadingArea(val width: Int, val height: Int, val gap: Int, val doublePage: Boolean)

/** 纸张尺寸只取决于屏幕和排版。菜单、焦点与加载状态不参与测量。 */
internal fun Density.readingArea(
    width: Int,
    height: Int,
    mode: ReadingMode,
    settings: TextReadingSettings,
): ReadingArea {
    if (mode != ReadingMode.Novel) {
        return ReadingArea(
            (width - 2 * TvSpacing.xxl.roundToPx()).coerceAtLeast(1),
            (height - 2 * TvSpacing.lg.roundToPx()).coerceAtLeast(1),
            gap = 0, doublePage = false,
        )
    }
    val novel = settings.novel
    val em = novel.fontSp.sp.toPx()
    val doublePage = novel.doublePage && width > height && width >= 24 * em
    val gap = if (doublePage) (width * 0.044f).roundToInt() else 0
    val columns = if (doublePage) 2 else 1
    val margin = minOf(TvSpacing.lg.roundToPx(), width / 32)
    val available = (width - gap - 2 * margin) / columns
    // 1080p 默认 20sp 每栏约 28 个全角字。超宽屏和单页也限制行长，避免视线跨越整个屏幕。
    val maxMeasure = minOf(width.toFloat() / columns, em * if (doublePage) 42 else 54)
    val pageWidth = (maxMeasure * novel.widthPercent / 100).roundToInt().coerceAtMost(available)
    return ReadingArea(pageWidth.coerceAtLeast(1), (height * 0.90f).roundToInt().coerceAtLeast(1), gap, doublePage)
}

/** 页码依附原文中的资源和偏移。-1 及 MAX_VALUE 只用于寻找前一窗口或资源的末页。 */
internal class ReaderLeaf(val section: ReaderSection, val content: ReaderContent, val frame: PageLayout) {
    val start get() = ReadingLocation(section.resource, frame.page.start)
    val previous get() = frame.previousOffset?.let { ReadingLocation(section.resource, it) }
        ?: section.previous?.let { ReadingLocation(it, Int.MAX_VALUE) }
    val next get() = frame.nextOffset?.let { ReadingLocation(section.resource, it) }
        ?: section.next?.let { ReadingLocation(it) }
}

internal class ReaderSpread(
    val first: ReaderLeaf,
    val second: ReaderLeaf? = null,
    val pending: Boolean = false,
    val failed: Boolean = false,
) {
    val next get() = (second ?: first).next
    val previous get() = first.previous
}

/** 仅在确实跨资源时读相邻章节。回翻按同一份实测页界逆向取页，避免按字符数猜测。 */
internal class ReaderPager(
    private val measurer: ReaderMeasurer,
    private val controller: ReaderController,
) {
    fun leaf(section: ReaderSection, content: ReaderContent, offset: Int) =
        ReaderLeaf(section, content, measurer.layout(section, content, offset))

    suspend fun adjacent(from: ReaderLeaf, location: ReadingLocation): ReaderLeaf? {
        if (location.resource == from.section.resource) return leaf(from.section, from.content, location.offset)
        val section = controller.peek(location.resource) ?: return null
        val content = withContext(Dispatchers.Default) {
            readerContent(section, ReadingMode.Novel, controller.state.value.language)
        }
        return leaf(section, content, location.offset)
    }

    suspend fun previousSpread(first: ReaderLeaf): ReadingLocation? {
        val before = first.previous ?: return null
        val right = adjacent(first, before) ?: return before
        val left = right.previous ?: return right.start
        return adjacent(right, left)?.start ?: left
    }
}

@Composable
internal fun rememberSpread(
    pager: ReaderPager,
    state: ReaderState,
    content: ReaderContent,
    doublePage: Boolean,
): ReaderSpread {
    val section = checkNotNull(state.section)
    val first = remember(pager, section, content, state.location) {
        pager.leaf(section, content, state.location.offset)
    }
    val next = first.next
    if (!doublePage || next == null) return ReaderSpread(first)
    if (next.resource == section.resource) {
        val second = remember(pager, first) { pager.leaf(section, content, next.offset) }
        return ReaderSpread(first, second)
    }
    return key(pager, first) {
        val spread by produceState(ReaderSpread(first, pending = true)) {
            val second = pager.adjacent(first, next)
            value = ReaderSpread(first, second, failed = second == null)
        }
        spread
    }
}
