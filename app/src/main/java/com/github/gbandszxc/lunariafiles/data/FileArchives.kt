package com.github.gbandszxc.lunariafiles.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.model.FileHeader
import net.sf.sevenzipjbinding.ArchiveFormat
import net.sf.sevenzipjbinding.ExtractAskMode
import net.sf.sevenzipjbinding.ExtractOperationResult
import net.sf.sevenzipjbinding.IArchiveExtractCallback
import net.sf.sevenzipjbinding.IArchiveOpenCallback
import net.sf.sevenzipjbinding.ICryptoGetTextPassword
import net.sf.sevenzipjbinding.ISequentialOutStream
import net.sf.sevenzipjbinding.PropID
import net.sf.sevenzipjbinding.SevenZip
import net.sf.sevenzipjbinding.SevenZipException
import net.sf.sevenzipjbinding.impl.RandomAccessFileInStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal val archiveExtensions = setOf("zip", "rar", "7z")
internal fun FileItem.isArchive(): Boolean = kind != FileKind.Directory && name.substringAfterLast('.', "").lowercase() in archiveExtensions
internal class ArchivePasswordRequired(val incorrect: Boolean) : IOException()

internal class FileArchives(private val cache: File, private val operations: FileOperations) {
    suspend fun compress(
        entries: List<Pair<WritableFileSource, FileItem>>,
        destination: WritableFileSource,
        directory: String,
        name: String,
    ): String = withContext(Dispatchers.IO) {
        val fileName = if (name.endsWith(".zip", ignoreCase = true)) name else "$name.zip"
        val target = availablePath(destination, directory, fileName, directory = false)
        stagedOutput(destination, directory, target, directory = false) { stage ->
            destination.writeNew(stage) { output ->
                ZipOutputStream(output).use { zip ->
                    val topNames = mutableSetOf<String>()
                    for ((source, item) in entries) {
                        var top = item.name
                        var index = 2
                        while (!topNames.add(top)) top = "${item.name} (${index++})"
                        writeZipItem(source, item, zip, childPath("", top))
                    }
                }
            }
        }
        target.substringAfterLast('/')
    }

    suspend fun extract(
        source: WritableFileSource,
        item: FileItem,
        destination: WritableFileSource,
        directory: String,
        password: String?,
    ): Int = withContext(Dispatchers.IO) {
        operations.requireItemLocation(source, item)
        val workspace = File(cache, "archive-${UUID.randomUUID()}")
        check(workspace.mkdir()) { "无法创建解压临时目录" }
        try {
            val input = if (source is LocalFileSource) source.mutationFile(item.handle.path)
            else File(workspace, "archive").also { source.copyTo(item.handle.path, it) }
            val extracted = File(workspace, "contents")
            check(extracted.mkdir()) { "无法创建解压临时目录" }
            val output = ArchiveOutput(extracted)
            val extension = item.name.substringAfterLast('.').lowercase()
            val mode = if (extension == "zip") extractZip(input, output, password)
            else extractNative(input, output, extension, password)
            if (mode == ArchiveLayout.Wrapped) {
                val base = item.name.substringBeforeLast('.').takeUnless { it.isBlank() || it == "." || it == ".." }
                    ?: "解压文件"
                publish(extracted, destination, directory, base)
                1
            } else {
                val roots = checkNotNull(extracted.listFiles()) { "无法读取解压结果" }
                var completed = 0
                try {
                    for (root in roots) {
                        publish(root, destination, directory, root.name)
                        completed++
                    }
                } catch (error: IOException) {
                    if (completed == 0) throw error
                    throw IOException("已解压 $completed 项，其余项目写入失败", error)
                } catch (error: IllegalStateException) {
                    if (completed == 0) throw error
                    throw IOException("已解压 $completed 项，其余项目写入失败", error)
                }
                completed
            }
        } finally {
            workspace.deleteRecursively()
        }
    }

    private suspend fun writeZipItem(source: WritableFileSource, item: FileItem, zip: ZipOutputStream, name: String) {
        operations.requireItemLocation(source, item)
        val directory = item.kind == FileKind.Directory
        zip.putNextEntry(ZipEntry(if (directory) "$name/" else name).also { entry ->
            item.modifiedAtMillis?.let { entry.time = it }
        })
        if (!directory) {
            source.copyFileContents(item, zip)
        }
        zip.closeEntry()
        if (directory) {
            source.list(item.handle.path).forEach { writeZipItem(source, it, zip, childPath(name, it.name)) }
        }
    }

    private suspend fun publish(file: File, destination: WritableFileSource, directory: String, name: String) {
        val target = availablePath(destination, directory, name, file.isDirectory)
        stagedOutput(destination, directory, target, directory = file.isDirectory) { stage ->
            upload(file, destination, stage)
        }
    }

    private suspend fun upload(file: File, destination: WritableFileSource, path: String) {
        if (file.isDirectory) {
            destination.createDirectory(path)
            checkNotNull(file.listFiles()).forEach { upload(it, destination, childPath(path, it.name)) }
        } else {
            destination.writeNew(path) { output -> file.inputStream().use { it.copyChecked(output, file.length()) } }
        }
    }

    private suspend fun extractZip(file: File, output: ArchiveOutput, password: String?): ArchiveLayout {
        val secret = password?.toCharArray()
        try {
            ZipFile(file, secret).use { zip ->
                // 先保留原始字节，再按 UTF-8 标志、Unicode 扩展字段或旧编码逐条判断。
                zip.charset = Charsets.ISO_8859_1
                val headers = zip.fileHeaders
                val entries = output.plan(headers.map { ArchiveEntry(zipEntryName(it), it.isDirectory, it.uncompressedSize) })
                if (secret == null && zip.isEncrypted) throw ArchivePasswordRequired(false)
                headers.zip(entries).forEach { (header, entry) ->
                    if (!entry.directory) {
                        try {
                            output.open(entry).use { stream ->
                                zip.getInputStream(header).use { it.copyChecked(stream, entry.size) }
                            }
                        } catch (error: ZipException) {
                            if (error.type == ZipException.Type.WRONG_PASSWORD) throw ArchivePasswordRequired(secret != null)
                            throw error
                        }
                    }
                }
                return output.layout
            }
        } finally {
            secret?.fill('\u0000')
        }
    }

    private suspend fun extractNative(file: File, output: ArchiveOutput, extension: String, password: String?): ArchiveLayout {
        val job = currentCoroutineContext()[Job]
        val callback = OpenArchiveCallback(password)
        try {
            RandomAccessFileInStream(RandomAccessFile(file, "r")).use { input ->
                val format = if (extension == "7z") ArchiveFormat.SEVEN_ZIP else null
                SevenZip.openInArchive(format, input, callback).use { archive ->
                    require(extension != "rar" || archive.archiveFormat in setOf(ArchiveFormat.RAR, ArchiveFormat.RAR5)) {
                        "文件内容不是 RAR 格式"
                    }
                    val count = archive.numberOfItems
                    require(count in 1..MaxArchiveEntries) { "压缩包条目数量超出支持范围" }
                    val encrypted = BooleanArray(count)
                    val mapped = (0 until count).map { index ->
                        job?.ensureActive()
                        encrypted[index] = archive.getProperty(index, PropID.ENCRYPTED) == true
                        require(archive.getProperty(index, PropID.SYM_LINK) == null && archive.getProperty(index, PropID.HARD_LINK) == null) {
                            "压缩包内含链接，无法安全解压"
                        }
                        ArchiveEntry(
                            name = archive.getStringProperty(index, PropID.PATH) ?: "",
                            directory = archive.getProperty(index, PropID.IS_FOLDER) == true,
                            size = archive.getProperty(index, PropID.SIZE) as? Long,
                        )
                    }
                    if (password == null && encrypted.any { it }) throw ArchivePasswordRequired(false)
                    val entries = output.plan(mapped)
                    NativeExtractCallback(entries, output, password, encrypted, job).use { extraction ->
                        val files = entries.indices.filter { !entries[it].directory }.toIntArray()
                        if (files.isNotEmpty()) archive.extract(files, false, extraction)
                        extraction.passwordError?.let { throw it }
                        extraction.checkComplete(files.size)
                    }
                }
            }
        } catch (error: SevenZipException) {
            job?.ensureActive()
            if (callback.requested) throw ArchivePasswordRequired(password != null)
            throw IOException("无法读取压缩包，文件可能损坏或格式不受支持", error)
        }
        return output.layout
    }
}

private class OpenArchiveCallback(private val password: String?) : IArchiveOpenCallback, ICryptoGetTextPassword {
    var requested = false
        private set
    override fun setTotal(files: Long?, bytes: Long?) = Unit
    override fun setCompleted(files: Long?, bytes: Long?) = Unit
    override fun cryptoGetTextPassword(): String {
        requested = true
        return password ?: throw SevenZipException("需要压缩包密码")
    }
}

private class NativeExtractCallback(
    private val entries: List<ArchiveEntry>,
    private val output: ArchiveOutput,
    private val password: String?,
    private val encrypted: BooleanArray,
    private val job: Job?,
) : IArchiveExtractCallback, ICryptoGetTextPassword, AutoCloseable {
    private var stream: OutputStream? = null
    private var current = -1
    private var written = 0L
    private var completed = 0
    var passwordError: ArchivePasswordRequired? = null
        private set

    override fun setTotal(total: Long) = Unit
    override fun setCompleted(complete: Long) { job?.ensureActive() }
    override fun prepareOperation(mode: ExtractAskMode) = Unit
    override fun cryptoGetTextPassword(): String = password ?: throw SevenZipException("需要压缩包密码")

    override fun getStream(index: Int, mode: ExtractAskMode): ISequentialOutStream? {
        if (mode != ExtractAskMode.EXTRACT) return null
        close()
        current = index
        written = 0
        val opened = output.open(entries[index])
        stream = opened
        return ISequentialOutStream { bytes ->
            job?.ensureActive()
            opened.write(bytes)
            written += bytes.size
            bytes.size
        }
    }

    override fun setOperationResult(result: ExtractOperationResult) {
        close()
        if (current < 0) return
        if (result == ExtractOperationResult.WRONG_PASSWORD ||
            (encrypted[current] && result in setOf(ExtractOperationResult.DATAERROR, ExtractOperationResult.CRCERROR))) {
            passwordError = ArchivePasswordRequired(password != null)
        } else {
            check(result == ExtractOperationResult.OK && (entries[current].size?.let { it == written } != false)) {
                "压缩包条目损坏：${entries[current].name}"
            }
        }
        completed++
        current = -1
    }

    fun checkComplete(expected: Int) {
        check(completed == expected) { "压缩包内容未完整解压" }
    }

    override fun close() {
        stream?.close()
        stream = null
    }
}

internal enum class ArchiveLayout { Direct, Wrapped }
internal data class ArchiveEntry(val name: String, val directory: Boolean, val size: Long?)

private const val MaxArchiveEntries = 100_000
private const val ReserveBytes = 32L * 1024 * 1024

internal fun safeArchivePath(name: String): String {
    val path = name.replace('\\', '/').trimEnd('/')
    val parts = path.split('/')
    require(parts.size <= 64 && parts.all { it.isNotEmpty() && it != "." && it != ".." && ':' !in it && '\u0000' !in it }) {
        "压缩包内有不安全的路径"
    }
    require(parts.none { it.startsWith(FileStagePrefix) || it.startsWith(".lunaria-recycle-") }) {
        "压缩包内有保留名称"
    }
    return path
}

private class ArchiveOutput(private val root: File) {
    private var remaining = (root.usableSpace - ReserveBytes).coerceAtLeast(0L)
    lateinit var layout: ArchiveLayout
        private set

    fun plan(entries: List<ArchiveEntry>): List<ArchiveEntry> {
        require(entries.size in 1..MaxArchiveEntries) { "压缩包为空或条目过多" }
        val seen = mutableMapOf<String, Boolean>()
        val sanitized = entries.map { entry ->
            val path = safeArchivePath(entry.name)
            val old = seen.put(path, entry.directory)
            require(old == null || (old && entry.directory)) { "压缩包内有重复路径：$path" }
            entry.copy(name = path)
        }
        var planned = 0L
        for (entry in sanitized) {
            if (!entry.directory) {
                val size = entry.size ?: 0
                require(size >= 0 && size <= remaining - planned) { "设备剩余空间不足，无法解压" }
                planned += size
            } else {
                ensureDirectory(File(root, entry.name))
            }
        }
        layout = if (sanitized.size == 1 || sanitized.any { it.directory || '/' in it.name }) ArchiveLayout.Direct else ArchiveLayout.Wrapped
        return sanitized
    }

    fun open(entry: ArchiveEntry): OutputStream {
        val file = File(root, entry.name)
        ensureDirectory(checkNotNull(file.parentFile))
        check(file.createNewFile()) { "压缩包内有冲突路径：${entry.name}" }
        val fileOutput = file.outputStream().buffered()
        return object : OutputStream() {
            override fun write(byte: Int) {
                consume(1)
                fileOutput.write(byte)
            }

            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                consume(length)
                fileOutput.write(bytes, offset, length)
            }

            override fun close() = fileOutput.close()
        }
    }

    private fun consume(bytes: Int) {
        check(bytes <= remaining) { "设备剩余空间不足，无法解压" }
        remaining -= bytes
    }

    private fun ensureDirectory(directory: File) {
        check(directory.isDirectory || directory.mkdirs()) { "压缩包内有冲突路径：${directory.name}" }
    }
}

private fun zipEntryName(header: FileHeader): String {
    val raw = header.fileName.toByteArray(Charsets.ISO_8859_1)
    if (header.isFileNameUTF8Encoded) return raw.toString(Charsets.UTF_8)
    val crc = CRC32().apply { update(raw) }.value.toInt()
    header.extraDataRecords.orEmpty().firstOrNull { it.header == 0x7075L }?.data?.let { data ->
        if (data.size >= 5 && data[0].toInt() == 1 && ByteBuffer.wrap(data, 1, 4).order(ByteOrder.LITTLE_ENDIAN).int == crc) {
            decodeStrict(data.copyOfRange(5, data.size), Charsets.UTF_8)?.let { return it }
        }
    }
    return decodeLegacyZipName(raw)
}

internal fun decodeLegacyZipName(raw: ByteArray): String {
    decodeStrict(raw, Charsets.UTF_8)?.let { return it }
    val chinese = decodeStrict(raw, Charset.forName("GB18030"))
    if (chinese?.any { it in '\u3400'..'\u9FFF' } == true) return chinese
    val japanese = decodeStrict(raw, Charset.forName("Shift_JIS"))
    if (japanese?.any { it in '\u3040'..'\u30FF' } == true) return japanese
    return raw.toString(Charset.forName("CP437"))
}

private fun decodeStrict(bytes: ByteArray, charset: Charset): String? = try {
    charset.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
} catch (_: CharacterCodingException) {
    null
}
