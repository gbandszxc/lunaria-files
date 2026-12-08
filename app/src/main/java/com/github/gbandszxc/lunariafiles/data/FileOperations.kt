package com.github.gbandszxc.lunariafiles.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

private const val INVALID_DIRECTORY_NAME_CHARS = "/\\:*?\"<>|"

internal fun isValidDirectoryName(raw: String): Boolean {
    val name = raw.trim()
    return name.isNotEmpty() &&
        name !in listOf(".", "..") &&
        name.none { it in INVALID_DIRECTORY_NAME_CHARS || it.code < 0x20 }
}

internal class FileOperations {
    suspend fun createDirectory(
        destination: WritableFileSource,
        parent: String,
        rawName: String,
    ): String = withContext(Dispatchers.IO) {
        val name = rawName.trim()
        require(isValidDirectoryName(name)) { "文件夹名称包含不支持的字符" }
        requireNotNull(destination.location(parent)) { "请先进入目标目录" }
        val target = childPath(parent, name)
        require(!destination.exists(target)) { "已存在同名文件或文件夹：$name" }
        destination.createDirectory(target)
        target
    }

    suspend fun paste(
        source: WritableFileSource,
        item: FileItem,
        destination: WritableFileSource,
        directory: String,
        cut: Boolean,
    ): String? = withContext(Dispatchers.IO) {
        val original = requireItemLocation(source, item)
        val target = requireNotNull(destination.location(directory)) { "请先进入目标目录" }
        val sameVolume = original.volume == target.volume
        if (sameVolume) {
            if (cut && original.path.substringBeforeLast('/', "") == target.path) return@withContext null
            require(item.kind != FileKind.Directory || !target.path.isAtOrWithin(original.path)) {
                "不能将文件夹粘贴到它自己或其子目录"
            }
        }
        val output = availablePath(destination, directory, item.name, item.kind == FileKind.Directory)
        if (cut && sameVolume && source === destination) {
            source.move(item.handle.path, output)
            return@withContext null
        }
        stagedOutput(destination, directory, output, item.kind == FileKind.Directory) { stage ->
            copyTree(source, item, destination, stage)
        }
        if (!cut) return@withContext null
        try {
            delete(source, item)
            null
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            "已复制「${item.name}」，但原位置未能完全删除"
        }
    }

    suspend fun delete(source: WritableFileSource, item: FileItem): Unit = withContext(Dispatchers.IO) {
        requireItemLocation(source, item)
        if (source is LocalFileSource) {
            source.delete(item.handle.path, item.kind == FileKind.Directory)
        } else {
            if (item.kind == FileKind.Directory) {
                source.list(item.handle.path).forEach { delete(source, it) }
            }
            source.delete(item.handle.path, item.kind == FileKind.Directory)
        }
    }

    suspend fun requireItemLocation(source: WritableFileSource, item: FileItem): FileLocation {
        currentCoroutineContext().ensureActive()
        val path = item.handle.path
        require(!item.isReparsePoint) { "无法修改网络链接：${item.name}" }
        require(item.handle.sourceKey == source.key && source.canModify(path)) { "无法修改存储或共享根目录" }
        if (source is LocalFileSource) source.mutationFile(path)
        return requireNotNull(source.location(path))
    }

    private suspend fun copyTree(source: WritableFileSource, item: FileItem, destination: WritableFileSource, path: String) {
        requireItemLocation(source, item)
        if (item.kind == FileKind.Directory) {
            destination.createDirectory(path)
            source.list(item.handle.path).forEach { child ->
                copyTree(source, child, destination, childPath(path, child.name))
            }
        } else {
            destination.writeNew(path) { output ->
                source.copyFileContents(item, output)
            }
        }
    }
}

internal fun String.isAtOrWithin(parent: String): Boolean = this == parent || startsWith("$parent/")

internal suspend fun WritableFileSource.copyFileContents(item: FileItem, output: OutputStream) {
    if (this is SmbFileSource) {
        copyFileContents(item.handle.path, item.size, output)
    } else {
        openStream(item.handle.path, item.size).use { it.copyChecked(output, item.size) }
    }
}

internal suspend fun availablePath(source: WritableFileSource, parent: String, name: String, directory: Boolean): String {
    var target = childPath(parent, name)
    val base = if (!directory && name.lastIndexOf('.') > 0) name.substringBeforeLast('.') else name
    val suffix = name.removePrefix(base)
    var counter = 2
    while (source.exists(target)) {
        currentCoroutineContext().ensureActive()
        target = childPath(parent, "$base (${counter++})$suffix")
    }
    return target
}

internal suspend fun stagedOutput(
    destination: WritableFileSource,
    parent: String,
    target: String,
    directory: Boolean,
    write: suspend (String) -> Unit,
) {
    val stage = childPath(parent, FileStagePrefix + UUID.randomUUID())
    var committed = false
    try {
        write(stage)
        destination.move(stage, target)
        committed = true
    } finally {
        if (!committed) withContext(NonCancellable) {
            runCatching {
                if (destination.exists(stage)) deleteStage(destination, stage, directory)
            }
        }
    }
}

private suspend fun deleteStage(source: WritableFileSource, path: String, directory: Boolean) {
    if (directory && source !is LocalFileSource) {
        source.list(path).forEach { deleteStage(source, it.handle.path, it.kind == FileKind.Directory) }
    }
    source.delete(path, directory)
}

internal suspend fun InputStream.copyChecked(output: OutputStream, expectedSize: Long? = null) {
    val coroutine = currentCoroutineContext()
    val buffer = ByteArray(64 * 1024)
    var written = 0L
    while (true) {
        coroutine.ensureActive()
        val count = read(buffer)
        if (count < 0) break
        output.write(buffer, 0, count)
        written += count
    }
    if (expectedSize != null && written != expectedSize) throw EOFException("读取期间文件大小发生变化")
}
