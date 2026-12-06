package com.github.gbandszxc.lunariafiles.data

import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import androidx.annotation.RequiresApi
import com.github.gbandszxc.lunariafiles.BuildConfig
import com.github.gbandszxc.lunariafiles.domain.FileTypeDetector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID

class LocalFileSource internal constructor(private val rootDirectory: File) : WritableFileSource {
    @Suppress("DEPRECATION")
    constructor() : this(Environment.getExternalStorageDirectory())

    override val key = "local"
    override val kind = SourceKind.Local
    override val title = "本地文件"
    private val root by lazy { rootDirectory.canonicalFile }
    private val rootPrefix by lazy { root.path.trimEnd(File.separatorChar) + File.separator }
    internal val recycleDirectory by lazy { File(root, ".lunaria-recycle-${BuildConfig.APPLICATION_ID}") }

    override suspend fun list(path: String): List<FileItem> = withContext(Dispatchers.IO) {
        val dir = resolve(path)
        val files = dir.listFiles().orEmpty()
        buildList(files.size) {
            for (file in files) {
                if (file.isManagementFile()) continue
                val (isDirectory, size, modifiedAtMillis) = readEntryMetadata(file)
                add(
                    FileItem(
                        name = file.name,
                        handle = FileHandle(key, kind, relativePath(file)),
                        kind = FileTypeDetector.detect(file.name, isDirectory),
                        size = size,
                        modifiedAtMillis = modifiedAtMillis,
                    ),
                )
            }
        }.sortedWith(
            Comparator { left, right ->
                val leftDir = left.kind == FileKind.Directory
                val rightDir = right.kind == FileKind.Directory
                if (leftDir != rightDir) {
                    if (leftDir) -1 else 1
                } else {
                    left.name.compareTo(right.name, ignoreCase = true)
                }
            },
        )
    }

    override suspend fun readRange(path: String, offset: Long, maxBytes: Int): ByteArray = withContext(Dispatchers.IO) {
        require(offset >= 0 && maxBytes >= 0)
        if (maxBytes == 0) return@withContext ByteArray(0)
        RandomAccessFile(resolve(path), "r").use { input ->
            input.seek(offset)
            val buffer = ByteArray(maxBytes)
            val read = input.read(buffer)
            if (read <= 0) ByteArray(0) else buffer.copyOf(read)
        }
    }

    override suspend fun openStream(path: String): InputStream = withContext(Dispatchers.IO) {
        resolve(path).inputStream()
    }

    override fun openRandomAccess(path: String, sizeHint: Long?): RandomAccessReader =
        LocalRandomAccessReader(resolve(path))

    internal fun resolveExistingFile(path: String): File = resolve(path)

    override fun location(path: String): FileLocation = FileLocation(root.path, path)

    override suspend fun exists(path: String): Boolean = mutationFile(path).exists()

    override suspend fun createDirectory(path: String) {
        check(mutationFile(path).mkdir()) { "无法创建目录：${path.substringAfterLast('/')}" }
    }

    override suspend fun writeNew(path: String, write: suspend (OutputStream) -> Unit) {
        val target = mutationFile(path)
        check(target.createNewFile()) { "文件已存在：${target.name}" }
        target.outputStream().buffered().use { write(it) }
    }

    override suspend fun move(from: String, to: String) = moveLocalFile(mutationFile(from), mutationFile(to))

    override suspend fun delete(path: String, directory: Boolean) {
        deleteLocalFile(mutationFile(path))
    }

    internal fun mutationFile(path: String): File {
        require(path.isNotEmpty()) { "无法修改存储根目录" }
        val parts = path.split('/')
        parts.forEach { childPath("", it) }
        val file = File(root, path)
        require(file == file.canonicalFile && file != recycleDirectory && !file.path.startsWith("${recycleDirectory.path}/")) {
            "无法修改受保护的路径：${file.name}"
        }
        return file
    }

    internal fun openReadOnlyDescriptor(path: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(resolve(path), ParcelFileDescriptor.MODE_READ_ONLY)

    override suspend fun copyTo(path: String, target: File) = withContext(Dispatchers.IO) {
        if (target.exists() && target.length() > 0L) return@withContext
        val parent = requireNotNull(target.parentFile) { "缓存文件缺少父目录" }.also { it.mkdirs() }
        val partial = File(parent, ".${target.name}.${UUID.randomUUID()}.part")
        try {
            resolve(path).inputStream().use { input -> partial.outputStream().use(input::copyTo) }
            check(commitCacheFile(partial, target)) { "无法提交缓存文件：${target.name}" }
        } finally {
            partial.delete()
        }
    }

    internal fun normalizePath(path: String): String = runCatching {
        val cleaned = systemPath(path)
        val rootPath = root.path
        val legacyRootPath = rootPath.trimStart(File.separatorChar)
        val relative = when {
            cleaned == rootPath || cleaned == legacyRootPath -> ""
            cleaned.startsWith("$rootPath${File.separator}") -> cleaned.removePrefix(rootPath).trimStart(File.separatorChar)
            cleaned.startsWith("$legacyRootPath${File.separator}") -> cleaned.removePrefix(legacyRootPath).trimStart(File.separatorChar)
            else -> cleaned
        }
        relativePath(resolve(relative))
    }.getOrDefault("")

    private fun resolve(path: String): File {
        val requested = File(systemPath(path))
        val resolved = (if (requested.isAbsolute) requested else File(root, requested.path)).canonicalFile
        require(resolved == root || resolved.path.startsWith(rootPrefix)) {
            "本地路径超出共享存储根目录"
        }
        require(resolved != recycleDirectory && !resolved.path.startsWith("${recycleDirectory.path}/")) {
            "请从顶栏打开回收站"
        }
        return resolved
    }

    private fun File.isManagementFile(): Boolean = name.startsWith(FileStagePrefix) || name.startsWith(".lunaria-recycle-")

    private fun relativePath(file: File): String =
        if (file == root) "" else file.absolutePath.removePrefix(rootPrefix).replace(File.separatorChar, '/')

    private fun systemPath(path: String): String = path
        .replace('\\', File.separatorChar)
        .replace('/', File.separatorChar)

    private fun readEntryMetadata(file: File): EntryMetadata {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            readAttributesApi26(file)?.let { return it }
        }
        val isDir = file.isDirectory
        val size = if (isDir) null else file.takeIf { it.isFile }?.length()
        val modified = file.lastModified().takeIf { it > 0L }
        return EntryMetadata(isDir, size, modified)
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun readAttributesApi26(file: File): EntryMetadata? = runCatching {
        val attrs = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
        val isDir = attrs.isDirectory
        val size = if (!isDir && attrs.isRegularFile) attrs.size() else null
        val modified = attrs.lastModifiedTime().toMillis().takeIf { it > 0L }
        EntryMetadata(isDir, size, modified)
    }.getOrNull()

    private data class EntryMetadata(
        val isDirectory: Boolean,
        val size: Long?,
        val modifiedAtMillis: Long?,
    )
}

private class LocalRandomAccessReader(private val file: File) : RandomAccessReader {
    private val lock = Any()
    private var channel: FileChannel? = null
    @Volatile private var closed = false

    private fun ensureChannel(): FileChannel = synchronized(lock) {
        check(!closed) { "本地文件读取器已关闭" }
        channel ?: RandomAccessFile(file, "r").channel.also { channel = it }
    }

    override fun readAtBlocking(offset: Long, target: ByteArray, targetOffset: Int, maxBytes: Int): Int {
        if (offset < 0L || maxBytes <= 0) return 0
        val ch = ensureChannel()
        val buffer = ByteBuffer.wrap(target, targetOffset, maxBytes)
        var total = 0
        while (total < maxBytes) {
            val read = ch.read(buffer, offset + total)
            if (read <= 0) break
            total += read
        }
        return total
    }

    override suspend fun readAt(offset: Long, maxBytes: Int): ByteArray = withContext(Dispatchers.IO) {
        if (offset < 0L || maxBytes <= 0) return@withContext ByteArray(0)
        val buffer = ByteArray(maxBytes)
        val read = readAtBlocking(offset, buffer, 0, maxBytes)
        if (read <= 0) ByteArray(0) else if (read == maxBytes) buffer else buffer.copyOf(read)
    }

    override fun close() {
        closed = true
        val current = synchronized(lock) { channel.also { channel = null } }
        runCatching { current?.close() }
    }
}

internal fun moveLocalFile(from: File, to: File) {
    check(!to.exists()) { "文件已存在：${to.name}" }
    check(from.renameTo(to)) { "无法移动：${from.name}" }
}

internal fun deleteLocalFile(file: File) {
    if (file == file.canonicalFile && file.isDirectory) {
        val children = checkNotNull(file.listFiles()) { "无法读取目录：${file.name}" }
        children.forEach(::deleteLocalFile)
    }
    check(file.delete()) { "无法删除：${file.name}" }
}
