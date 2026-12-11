package com.github.gbandszxc.lunariafiles.domain

import android.content.Context
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.data.SmbFileSource
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.data.cacheKey
import com.github.gbandszxc.lunariafiles.data.persistence.FileOpenHistoryEntry
import com.github.gbandszxc.lunariafiles.data.persistence.SmbConnectionRepository
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

internal fun FileOpenHistoryEntry.asFileItem(): FileItem = FileItem(
    name = name,
    handle = FileHandle(sourceKey, if (sourceKey == "local") SourceKind.Local else SourceKind.Smb, path),
    kind = FileKind.entries.firstOrNull { it.name == kind } ?: FileKind.Other,
    size = size,
    modifiedAtMillis = modifiedAtMillis,
)

/** 与浏览器共用磁盘缓存。仅为进入视窗且缓存未命中的文件访问来源。 */
internal class HistoryThumbnails(context: Context) {
    private val thumbnails = ThumbnailRepository(context)
    private val local = LocalFileSource()
    private val localSlots = Semaphore(2)
    private val connections = SmbConnectionRepository(context)
    private val network = Mutex()
    private val sources = mutableMapOf<String, SmbFileSource>()

    suspend fun load(item: FileItem): File? {
        if (item.kind !in setOf(FileKind.Image, FileKind.Audio, FileKind.Video)) return null
        return try {
            thumbnails.findCachedFiles(listOf(item))[item.cacheKey()]?.let { return it }
            if (item.handle.sourceKind == SourceKind.Local) {
                localSlots.withPermit { thumbnails.thumbnailFile(local, item) }
            } else {
                network.withLock {
                    val key = item.handle.sourceKey
                    val source = sources.getOrPut(key) {
                        val info = connections.all.first().find { "smb:${it.id}" == key } ?: return null
                        SmbFileSource(info)
                    }
                    thumbnails.thumbnailFile(source, item)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // 离线或无法解码时保留类型图标和目录操作，真正打开时再提示错误。
            null
        }
    }

    suspend fun close() = withContext(NonCancellable + Dispatchers.IO) {
        network.withLock {
            sources.values.forEach(SmbFileSource::close)
            sources.clear()
        }
    }
}
