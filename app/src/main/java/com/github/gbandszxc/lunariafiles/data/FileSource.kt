package com.github.gbandszxc.lunariafiles.data

import java.io.File
import java.io.InputStream
import java.io.OutputStream

interface FileSource {
    val key: String
    val kind: SourceKind
    val title: String

    suspend fun list(path: String): List<FileItem>
    suspend fun readRange(path: String, offset: Long, maxBytes: Int): ByteArray
    suspend fun readPrefix(path: String, maxBytes: Int): ByteArray = readRange(path, 0, maxBytes)
    suspend fun openStream(path: String): InputStream
    suspend fun openStream(path: String, sizeHint: Long?): InputStream = openStream(path)
    suspend fun copyTo(path: String, target: File)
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
