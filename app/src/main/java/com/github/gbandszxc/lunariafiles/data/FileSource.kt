package com.github.gbandszxc.lunariafiles.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.InputStream
import java.io.OutputStream

interface RandomAccessReader : AutoCloseable {
    /**
     * 从 [offset] 读取最多 [maxBytes] 字节写入 [target] 的 [targetOffset] 处。
     * 返回实际读取的字节数；到达文件末尾（EOF）时返回 0。
     */
    fun readAtBlocking(offset: Long, target: ByteArray, targetOffset: Int, maxBytes: Int): Int

    suspend fun readAt(offset: Long, maxBytes: Int): ByteArray

    override fun close()
}

interface FileSource {
    val key: String
    val kind: SourceKind
    val title: String

    suspend fun list(path: String): List<FileItem>
    suspend fun readRange(path: String, offset: Long, maxBytes: Int): ByteArray
    suspend fun readPrefix(path: String, maxBytes: Int): ByteArray = readRange(path, 0, maxBytes)

    /** 目录已有长度时不向 SMB 预发越过文件尾的并行请求。 */
    suspend fun readPrefix(item: FileItem, maxBytes: Int): ByteArray {
        val length = minOf(item.size ?: Long.MAX_VALUE, maxBytes.toLong())
        return if (length <= 0L) ByteArray(0) else readPrefix(item.handle.path, length.toInt())
    }

    suspend fun openStream(path: String): InputStream
    suspend fun openStream(path: String, sizeHint: Long?): InputStream = openStream(path)
    fun openRandomAccess(path: String, sizeHint: Long? = null): RandomAccessReader =
        DefaultRandomAccessReader(this, path)
    suspend fun warmUp(path: String = "") {}
    suspend fun copyTo(path: String, target: File)
}

private class DefaultRandomAccessReader(
    private val source: FileSource,
    private val path: String,
) : RandomAccessReader {
    override fun readAtBlocking(offset: Long, target: ByteArray, targetOffset: Int, maxBytes: Int): Int {
        if (offset < 0L || maxBytes <= 0) return 0
        val bytes = runBlocking(Dispatchers.IO) { source.readRange(path, offset, maxBytes) }
        if (bytes.isEmpty()) return 0
        val count = minOf(bytes.size, maxBytes)
        bytes.copyInto(target, destinationOffset = targetOffset, startIndex = 0, endIndex = count)
        return count
    }

    override suspend fun readAt(offset: Long, maxBytes: Int): ByteArray =
        if (offset < 0L || maxBytes <= 0) ByteArray(0) else source.readRange(path, offset, maxBytes)

    override fun close() = Unit
}

interface WritableFileSource : FileSource {
    fun location(path: String): FileLocation?
    fun canModify(path: String): Boolean = location(path)?.path?.isNotEmpty() == true
    suspend fun exists(path: String): Boolean
    suspend fun createDirectory(path: String)
    suspend fun writeNew(path: String, write: suspend (OutputStream) -> Unit)
    suspend fun move(from: String, to: String)
    suspend fun delete(path: String, directory: Boolean)
}

data class FileLocation(val volume: String, val path: String)

internal fun childPath(parent: String, name: String): String {
    require(name.isNotEmpty() && name !in listOf(".", "..") && name.none { it == '/' || it == '\\' || it == '\u0000' }) {
        "文件名不受支持：$name"
    }
    return if (parent.isEmpty()) name else "$parent/$name"
}

internal const val FileStagePrefix = ".lunaria-stage-"

internal fun commitCacheFile(partial: File, target: File): Boolean {
    if (target.exists() && target.length() > 0L) {
        partial.delete()
        return true
    }
    if (target.exists() && !target.delete()) return false
    return partial.renameTo(target)
}
