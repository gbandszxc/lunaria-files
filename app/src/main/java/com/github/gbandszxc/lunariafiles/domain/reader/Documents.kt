package com.github.gbandszxc.lunariafiles.domain.reader

import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.ReadingOptions
import com.github.gbandszxc.lunariafiles.domain.PreviewMetadata
import com.github.gbandszxc.lunariafiles.domain.PreviewMetadataEntry
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal val FileItem.bookFormat: BookFormat? get() = BookFormat.of(name)
internal val FileItem.hasBookCover: Boolean
    get() = when (bookFormat) {
        BookFormat.Epub, BookFormat.FictionBook, BookFormat.Mobipocket -> true
        BookFormat.Html, null -> false
    }

internal suspend fun openDocument(
    media: StreamingMedia,
    options: ReadingOptions = ReadingOptions(),
    coverOnly: Boolean = false,
): ReaderDocument = when (media.item.bookFormat) {
    BookFormat.Epub -> EpubDocument.open(media, coverOnly)
    BookFormat.FictionBook -> MarkupDocument.open(media, options, fictionBook = true, coverOnly = coverOnly)
    BookFormat.Html -> MarkupDocument.open(media, options, fictionBook = false)
    BookFormat.Mobipocket -> openMobipocket(media, coverOnly)
    null -> TextDocument.open(media, options)
}

// 浏览器可同时请求多个封面和焦点信息。限制解析并发，避免大封面与整本 FB2 一起占满电视内存。
private val probes = Semaphore(1)

internal suspend fun readBookCover(media: StreamingMedia): ByteArray? = probes.withPermit {
    if (!media.item.hasBookCover) return@withPermit null
    openDocument(media, coverOnly = true).use { book ->
        book.info.cover?.let { book.image(it) }
    }
}

internal suspend fun readBookMetadata(media: StreamingMedia): PreviewMetadata = probes.withPermit {
    if (media.item.bookFormat == null) return@withPermit PreviewMetadata()
    openDocument(media).use { book ->
        val info = book.info
        val chapters = book.catalog.value.chapters
        PreviewMetadata(buildList {
            add(PreviewMetadataEntry("书名", info.title))
            if (info.author.isNotBlank()) add(PreviewMetadataEntry("作者", info.author))
            if (chapters.isNotEmpty()) add(PreviewMetadataEntry("目录", "${chapters.size} 个章节"))
        })
    }
}
