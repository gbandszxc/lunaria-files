package com.github.gbandszxc.lunariafiles.ui.preview

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import com.github.gbandszxc.lunariafiles.data.CodeLanguage
import com.github.gbandszxc.lunariafiles.data.NovelPaper
import com.github.gbandszxc.lunariafiles.data.ReadingMode
import com.github.gbandszxc.lunariafiles.data.TextReadingSettings
import com.github.gbandszxc.lunariafiles.domain.reader.optionalResource
import com.github.gbandszxc.lunariafiles.viewmodel.ReaderController
import com.github.gbandszxc.lunariafiles.viewmodel.ReaderState
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** 每个测量分片只保留首个页码，翻页时直接加上绘制使用的片内页序。 */
private class NovelPageIndex(
    private val firstPages: Map<String, LongArray>,
    private val total: Long,
) {
    fun label(leaf: ReaderLeaf): String {
        val window = leaf.content.windows.binarySearchBy(leaf.frame.window.start) { it.start }
        val first = firstPages[leaf.section.resource]?.getOrNull(window) ?: return Unavailable
        val page = first + leaf.frame.pageIndex
        val percent = if (page == total) "100" else {
            String.format(Locale.ROOT, "%.2f", (page * 100.0 / total).coerceAtMost(99.99)).trimEnd('0').trimEnd('.')
        }
        return "$page/$total  $percent%"
    }
}

private const val Unavailable = "页码暂不可用"
private const val Counting = "正在计算页数"

private suspend fun ReaderController.countNovelPages(measurer: ReaderMeasurer, language: CodeLanguage): NovelPageIndex {
    val firstPages = mutableMapOf<String, LongArray>()
    var total = 0L
    var resource = ""
    while (true) {
        val section = checkNotNull(sectionForPagination(resource))
        check(section.resource !in firstPages)
        val content = readerContent(section, ReadingMode.Novel, language)
        val starts = LongArray(content.windows.size)
        for ((index, window) in content.windows.withIndex()) {
            currentCoroutineContext().ensureActive()
            starts[index] = total + 1
            total += measurer.layout(section, content, window.start).pages.size
        }
        firstPages[section.resource] = starts
        resource = section.next ?: break
    }
    return NovelPageIndex(firstPages, total)
}

@Composable
internal fun rememberNovelProgress(
    controller: ReaderController,
    reader: ReaderState,
    area: ReadingArea,
    spread: ReaderSpread,
): String {
    // TXT 的章首会强制分页，等目录稳定后再算。纸色、翻页和 EPUB 的目录标题补全不影响页界。
    if (reader.catalog.indexing) return Counting
    val novel = reader.settings.novel.copy(paper = NovelPaper.Green)
    val density = LocalDensity.current
    return key(controller, reader.info, area, density, novel) {
        // 单独的测量器和缓存，避免后台扫描与正文绘制竞争或冲掉当前页。
        val text = rememberTextMeasurer(cacheSize = 8)
        val pages by produceState<NovelPageIndex?>(null, text) {
            value = withContext(Dispatchers.Default) {
                optionalResource {
                    val measurer = ReaderMeasurer(
                        text, density, area.width, area.height, ReadingMode.Novel,
                        reader.language, TextReadingSettings(novel = novel), reader.catalog.chapters,
                    )
                    controller.countNovelPages(measurer, reader.language)
                } ?: NovelPageIndex(emptyMap(), 0)
            }
        }
        pages?.label(spread.second ?: spread.first) ?: Counting
    }
}
