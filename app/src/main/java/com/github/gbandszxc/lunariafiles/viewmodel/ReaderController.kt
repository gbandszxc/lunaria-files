package com.github.gbandszxc.lunariafiles.viewmodel

import com.github.gbandszxc.lunariafiles.data.CodeLanguage
import com.github.gbandszxc.lunariafiles.data.ReadingLocation
import com.github.gbandszxc.lunariafiles.data.ReadingMode
import com.github.gbandszxc.lunariafiles.data.ReadingOptions
import com.github.gbandszxc.lunariafiles.data.ReadingState
import com.github.gbandszxc.lunariafiles.data.persistence.ReadingRepository
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.domain.reader.BookFormat
import com.github.gbandszxc.lunariafiles.domain.reader.Chapter
import com.github.gbandszxc.lunariafiles.domain.reader.DocumentInfo
import com.github.gbandszxc.lunariafiles.domain.reader.ReaderCatalog
import com.github.gbandszxc.lunariafiles.domain.reader.ReaderDocument
import com.github.gbandszxc.lunariafiles.domain.reader.ReaderError
import com.github.gbandszxc.lunariafiles.domain.reader.ReaderSection
import com.github.gbandszxc.lunariafiles.domain.reader.bookFormat
import com.github.gbandszxc.lunariafiles.domain.reader.openDocument
import com.github.gbandszxc.lunariafiles.domain.reader.optionalResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class ReaderState(
    val options: ReadingOptions = ReadingOptions(),
    val location: ReadingLocation = ReadingLocation(),
    val info: DocumentInfo? = null,
    val catalog: ReaderCatalog = ReaderCatalog(),
    val section: ReaderSection? = null,
    val loading: Boolean = true,
    val error: String? = null,
) {
    val mode: ReadingMode get() = options.mode.takeUnless { it == ReadingMode.Auto } ?: info?.autoMode ?: ReadingMode.Plain
    val language: CodeLanguage get() = options.language.takeUnless { it == CodeLanguage.Auto } ?: info?.language ?: CodeLanguage.Auto

    val currentChapter: Int
        get() {
            val byte = location.resource.toLongOrNull()
            return catalog.chapters.indexOfLast { chapter ->
                val start = chapter.location
                if (byte != null && start.resource != location.resource) {
                    (start.resource.toLongOrNull() ?: Long.MAX_VALUE) < byte
                } else start.resource == location.resource && start.offset <= location.offset
            }
        }
}

private data class Target(val location: ReadingLocation, val anchor: String? = null, val serial: Long = 0)

/** 与当前预览的 Job 同寿命。翻页、跳章、切编码共用一个可取消的打开会话。 */
class ReaderController internal constructor(
    internal val media: StreamingMedia,
    private val restore: suspend () -> ReadingState,
    private val save: suspend (ReadingState) -> Unit,
) {
    internal constructor(media: StreamingMedia, repository: ReadingRepository) : this(
        media, { repository.read(media.item) }, { repository.save(media.item, it) },
    )

    private val view = MutableStateFlow(ReaderState())
    internal val state = view.asStateFlow()
    private val updates = MutableStateFlow<ReadingState?>(null)
    private val reopen = MutableStateFlow(0)
    private val target = MutableStateFlow(Target(ReadingLocation()))
    private val io = Mutex()
    private var active: ReaderDocument? = null
    // 只保留相邻的一节。右页预览与真实跳转共用解析结果，不把预读当成用户翻页。
    private var neighbor: ReaderSection? = null
    internal val supportsEncoding: Boolean
        get() = view.value.info?.canChangeEncoding ?: when (media.item.bookFormat) {
            BookFormat.Html, BookFormat.FictionBook, null -> true
            else -> false
        }

    internal suspend fun run(onOpen: () -> Unit) = coroutineScope {
        val initial = optionalResource { restore() } ?: ReadingState()
        view.value = ReaderState(options = initial.options, location = initial.location)
        val writer = launch {
            updates.filterNotNull().collectLatest {
                delay(350)
                optionalResource { save(it) }
            }
        }
        var recorded = false
        try {
            reopen.collectLatest {
                val opening = view.value
                view.value = opening.copy(loading = true, error = null, section = null, catalog = ReaderCatalog())
                target.value = Target(opening.location)
                try {
                    withContext(Dispatchers.IO) {
                        io.withLock { active = openDocument(media, opening.options) }
                    }
                    val document = checkNotNull(active)
                    view.update { it.copy(info = document.info, catalog = document.catalog.value) }
                    coroutineScope {
                        launch { document.catalog.collect { result -> view.update { it.copy(catalog = result) } } }
                        var indexing = false
                        target.collectLatest load@{ request ->
                            view.update { it.copy(loading = true, error = null) }
                            val section = try {
                                withContext(Dispatchers.IO) {
                                    io.withLock {
                                        val resource = request.location.resource
                                        val loaded = neighbor?.takeIf { it.resource == resource } ?: document.section(resource)
                                        neighbor = view.value.section?.takeUnless { it.resource == loaded.resource }
                                        loaded
                                    }
                                }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                view.update { it.copy(loading = false, error = error.readError()) }
                                return@load
                            }
                            val offset = section.anchors[request.anchor] ?: request.location.offset
                            val length = section.content(view.value.mode).length
                            view.update {
                                it.copy(
                                    section = section,
                                    location = ReadingLocation(section.resource, offset.coerceIn(0, length)),
                                    loading = false,
                                    error = null,
                                )
                            }
                            rememberProgress()
                            if (!recorded) {
                                recorded = true
                                onOpen()
                            }
                            if (!indexing) {
                                indexing = true
                                launch(Dispatchers.IO) { document.index() }
                            }
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    view.update { it.copy(loading = false, error = error.readError()) }
                } finally {
                    withContext(NonCancellable + Dispatchers.IO) {
                        io.withLock {
                            optionalResource { active?.close() }
                            active = null
                            neighbor = null
                        }
                    }
                }
            }
        } finally {
            withContext(NonCancellable) {
                writer.cancelAndJoin()
                updates.value?.let { last -> optionalResource { save(last) } }
            }
        }
    }

    private fun rememberProgress() {
        val current = view.value
        val section = current.section ?: return
        updates.value = ReadingState(current.options, current.location.copy(resource = section.resumeResource))
    }

    internal fun setOptions(options: ReadingOptions) {
        val before = view.value
        val normalized = options.normalized()
        if (normalized == before.options) return
        var after = before.copy(options = normalized)
        val section = before.section
        if (section?.markup != null && before.mode != after.mode) {
            val offset = mapReadingOffset(section.content(before.mode), section.content(after.mode), before.location.offset)
            after = after.copy(location = before.location.copy(offset = offset))
        }
        view.value = after
        if (before.options.encoding != normalized.encoding || before.options.language != normalized.language) {
            reopen.value++
        } else {
            rememberProgress()
        }
    }

    internal fun moveTo(offset: Int) {
        val current = view.value
        if (current.loading || current.section == null || current.location.offset == offset) return
        view.value = current.copy(location = current.location.copy(offset = offset.coerceAtLeast(0)))
        rememberProgress()
    }

    internal fun jump(chapter: Chapter) = goTo(chapter.location, chapter.anchor)

    internal fun turnTo(location: ReadingLocation) = goTo(location)

    /** 预读失败时仍可阅读当前页。用户实际翻到该节时沿用正式读取的重试和错误处理。 */
    internal suspend fun peek(resource: String): ReaderSection? = withContext(Dispatchers.IO) {
        io.withLock {
            neighbor?.takeIf { it.resource == resource } ?: optionalResource {
                active?.section(resource)?.also { neighbor = it }
            }
        }
    }

    /** 每次只在读一节时占用文件，后台排版不挤掉翻页预读，也不写入阅读位置。 */
    internal suspend fun sectionForPagination(resource: String): ReaderSection? = withContext(Dispatchers.IO) {
        io.withLock {
            val current = view.value.section
            when {
                current != null && (current.resource == resource || resource.isEmpty() && current.previous == null) -> current
                neighbor?.resource == resource -> neighbor
                else -> active?.sectionForPagination(resource)
            }
        }
    }

    private fun goTo(location: ReadingLocation, anchor: String? = null) {
        val current = view.value
        if (current.section?.resource == location.resource && !current.loading) {
            moveTo(current.section.anchors[anchor] ?: location.offset)
        } else {
            target.value = Target(location, anchor, target.value.serial + 1)
        }
    }

    internal fun retry() {
        if (view.value.info == null || view.value.section == null) reopen.value++
        else target.update { it.copy(serial = it.serial + 1) }
    }

    internal fun keepReading() {
        view.update { it.copy(error = null) }
    }

    internal suspend fun image(resource: String): ByteArray? = withContext(Dispatchers.IO) {
        io.withLock { optionalResource { active?.image(resource) } }
    }
}

private fun Exception.readError() = if (this is ReaderError) message ?: "无法解析文档" else "无法读取文档，请检查文件和网络连接"

/** 切换正文和标记源码时优先查找当前位置的短文本，在标记或空白内才按相对位置回退。 */
internal fun mapReadingOffset(from: String, to: String, offset: Int): Int {
    val at = offset.coerceIn(0, from.length)
    if (from === to || at == 0 || to.isEmpty()) return at.coerceAtMost(to.length)
    val piece = from.substring(at, minOf(from.length, at + 32)).substringBefore('\n').substringBefore('<').trim()
    if (piece.length >= 4) {
        val found = to.indexOf(piece)
        if (found >= 0) return found
    }
    return (at.toLong() * to.length / from.length).toInt()
}
