package com.github.gbandszxc.lunariafiles.data

import android.util.Log
import com.github.gbandszxc.lunariafiles.domain.FileTypeDetector
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mserref.NtStatus
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2Dialect
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.mssmb2.messages.SMB2ReadResponse
import com.hierynomus.protocol.commons.concurrent.Futures
import com.hierynomus.protocol.transport.TransportException
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.common.SMBRuntimeException
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.AsyncFileReader
import com.hierynomus.smbj.share.DiskShare
import com.hierynomus.smbj.share.File as SmbFile
import com.rapid7.client.dcerpc.mssrvs.ServerService
import com.rapid7.client.dcerpc.mssrvs.dto.NetShareInfo1
import com.rapid7.client.dcerpc.transport.SMBTransportFactories
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.ArrayDeque
import java.util.EnumSet
import java.util.UUID
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

internal inline fun <T> retryConnectionOnce(
    retryable: (Throwable) -> Boolean,
    reset: () -> Unit = {},
    block: () -> T,
): T {
    try {
        return block()
    } catch (first: Throwable) {
        if (first is CancellationException || !retryable(first)) throw first
        reset()
        return block()
    }
}

internal inline fun <R, T> useResourceWithRetryOnce(
    resources: ReusableResource<R>,
    retryable: (Throwable) -> Boolean,
    block: (ResourceLease<R>) -> T,
): T = retryConnectionOnce(retryable) {
    val lease = resources.acquire()
    try {
        block(lease)
    } catch (error: Exception) {
        if (error !is CancellationException && retryable(error)) resources.invalidate(lease.generation)
        throw error
    }
}

internal fun isRetryableSmbFailure(error: Throwable): Boolean = when (error) {
    is SMBApiException -> when (error.status) {
        NtStatus.STATUS_NETWORK_NAME_DELETED,
        NtStatus.STATUS_USER_SESSION_DELETED,
        NtStatus.STATUS_NETWORK_SESSION_EXPIRED,
        NtStatus.STATUS_CONNECTION_DISCONNECTED,
        NtStatus.STATUS_CONNECTION_RESET,
        NtStatus.STATUS_FILE_CLOSED,
        NtStatus.STATUS_IO_TIMEOUT -> true
        else -> false
    }
    is IOException, is TransportException, is SMBRuntimeException -> true
    else -> false
}

internal fun throwSmbFailure(error: Exception): Nothing = when (error) {
    is CancellationException -> throw error
    is SMBApiException -> throw IllegalStateException("SMB 访问失败：${error.status}", error)
    else -> throw IllegalStateException("SMB 连接失败：${error.message ?: error.javaClass.simpleName}", error)
}

internal inline fun readRangeFully(
    maxBytes: Int,
    chunkSize: Int,
    ensureActive: () -> Unit = {},
    read: (buffer: ByteArray, start: Int, requested: Int) -> Int,
): ByteArray {
    val buffer = ByteArray(maxBytes)
    var total = 0
    while (total < maxBytes) {
        ensureActive()
        val count = read(buffer, total, minOf(maxBytes - total, chunkSize))
        if (count <= 0) break
        total += count
    }
    return if (total == maxBytes) buffer else buffer.copyOf(total)
}

internal inline fun copyStreamCancellable(
    input: InputStream,
    output: OutputStream,
    bufferSize: Int = DEFAULT_BUFFER_SIZE,
    ensureActive: () -> Unit,
    onCopied: (Long) -> Unit = {},
): Long {
    require(bufferSize > 0)
    val buffer = ByteArray(bufferSize)
    var total = 0L
    while (true) {
        ensureActive()
        val count = input.read(buffer)
        if (count < 0) return total
        output.write(buffer, 0, count)
        total += count
        onCopied(total)
    }
}

internal fun smbReadBufferSize(negotiatedMaxReadSize: Int): Int =
    negotiatedMaxReadSize.coerceIn(64 * 1024, 1024 * 1024)

internal fun smbAuthenticationContext(info: SmbConnectionInfo): AuthenticationContext =
    if (info.isAnonymousCredentials) {
        AuthenticationContext.anonymous()
    } else {
        AuthenticationContext(info.username, info.password.toCharArray(), info.domain.orEmpty())
    }

/**
 * 匿名会话没有用户会话密钥，而部分服务器在 SMB3 匿名认证响应中不设置
 * IS_NULL / IS_GUEST 标志，smbj 会对空密钥派生签名密钥导致 NPE；
 * 匿名连接因此把协商限制在 SMB 2.1 及以下（不派生 SMB3 密钥）。
 */
internal fun smbAnonymousDialects(): List<SMB2Dialect> = listOf(SMB2Dialect.SMB_2_0_2, SMB2Dialect.SMB_2_1)

/** 将来源路径拆分为目标共享名与该共享内的相对路径；连接未绑定共享时以路径首段为目标共享。 */
internal fun resolveSmbSharePath(connectionShare: String, path: String): Pair<String, String> {
    val share = connectionShare.trim().trim('/')
    if (share.isNotEmpty()) return share to path.trim().trim('/')
    val trimmed = path.trim().trim('/')
    check(trimmed.isNotEmpty()) { "SMB 根目录需要先选择共享目录" }
    return if ('/' in trimmed) trimmed.substringBefore('/') to trimmed.substringAfter('/') else trimmed to ""
}

internal fun smbIsDiskShareType(type: Int): Boolean = type and SMB_SHARE_TYPE_MASK == 0

/** 将服务器枚举出的共享过滤为磁盘共享并按名称排序，作为来源根目录展示。 */
internal fun smbServerShareItems(
    shares: List<NetShareInfo1>,
    sourceKey: String,
    sourceKind: SourceKind,
): List<FileItem> = shares.asSequence()
    .filter { smbIsDiskShareType(it.type) }
    .map { share ->
        FileItem(
            name = share.netName,
            handle = FileHandle(sourceKey, sourceKind, share.netName),
            kind = FileKind.Directory,
            size = null,
            modifiedAtMillis = null,
        )
    }
    .sortedBy { it.name.lowercase() }
    .toList()

class SmbFileSource(private val info: SmbConnectionInfo) : WritableFileSource, AutoCloseable {
    override val key = "smb:${info.id}"
    override val kind = SourceKind.Smb
    override val title = info.name

    private val config = SmbConfig.builder()
        .withNegotiatedBufferSize()
        .withTimeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .withSoTimeout(60, TimeUnit.SECONDS)
        .apply { if (info.isAnonymousCredentials) withDialects(*smbAnonymousDialects().toTypedArray()) }
        .build()
    private val resources = ReusableResource(
        factory = ::connectResources,
        usable = SmbResources::isUsable,
        close = SmbResources::close,
    )

    override suspend fun list(path: String): List<FileItem> = withContext(Dispatchers.IO) {
        val started = System.nanoTime()
        var generation = 0L
        var count = 0
        try {
            if (info.share.isBlank() && path.trim('/').isEmpty()) {
                listServerShares(started).also { count = it.size }
            } else {
                val (shareName, relativePath) = resolveSmbSharePath(info.share, path)
                withShare(shareName) { lease ->
                    generation = lease.generation
                    lease.share.list(relativePath)
                        .filterNot { it.fileName == "." || it.fileName == ".." || it.fileName.startsWith(FileStagePrefix) }
                        .map { entry ->
                            val isDirectory = (entry.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value) != 0L
                            val childPath = join(path, entry.fileName)
                            FileItem(
                                name = entry.fileName,
                                handle = FileHandle(key, kind, childPath),
                                kind = FileTypeDetector.detect(entry.fileName, isDirectory),
                                size = if (isDirectory) null else entry.endOfFile,
                                modifiedAtMillis = entry.lastWriteTime.toEpochMillis(),
                                    isReparsePoint = (entry.fileAttributes and FileAttributes.FILE_ATTRIBUTE_REPARSE_POINT.value) != 0L,
                            )
                        }
                        .sortedWith(compareBy<FileItem> { it.kind != FileKind.Directory }.thenBy { it.name.lowercase() })
                        .also { count = it.size }
                }
            }
        } finally {
            logPerformance("list", started, generation, path, count = count)
        }
    }

    override suspend fun readRange(path: String, offset: Long, maxBytes: Int): ByteArray = withContext(Dispatchers.IO) {
        require(offset >= 0 && maxBytes >= 0)
        if (maxBytes == 0) return@withContext ByteArray(0)
        val coroutine = currentCoroutineContext()
        var generation = 0L
        var byteCount = 0L
        val started = System.nanoTime()
        try {
            val (shareName, relativePath) = resolveSmbSharePath(info.share, path)
            withOpenFile(shareName, relativePath, coroutine::ensureActive) { opened ->
                generation = opened.generation
                readRangeFully(
                    maxBytes = maxBytes,
                    chunkSize = opened.readBufferSize,
                    ensureActive = coroutine::ensureActive,
                ) { buffer, start, requested ->
                    opened.file.read(buffer, offset + start, start, requested)
                }.also { byteCount = it.size.toLong() }
            }
        } finally {
            logPerformance("readRange", started, generation, path, bytes = byteCount, count = 1)
        }
    }

    override suspend fun openStream(path: String): InputStream = openStream(path, null)

    override fun location(path: String): FileLocation? {
        if (info.share.isBlank() && path.isBlank()) return null
        val (share, relative) = resolveSmbSharePath(info.share, path)
        return FileLocation("${info.host.lowercase()}:${info.port}/${share.lowercase()}", relative.lowercase())
    }

    override suspend fun exists(path: String): Boolean = atWritablePath(path) { share, relative ->
        try {
            share.getFileInformation(relative)
            true
        } catch (error: SMBApiException) {
            when (error.status) {
                NtStatus.STATUS_NO_SUCH_FILE, NtStatus.STATUS_OBJECT_NAME_NOT_FOUND, NtStatus.STATUS_OBJECT_PATH_NOT_FOUND -> false
                else -> throw error
            }
        }
    }

    override suspend fun createDirectory(path: String) = atWritablePath(path, DiskShare::mkdir)

    override suspend fun writeNew(path: String, write: suspend (OutputStream) -> Unit) = withContext(Dispatchers.IO) {
        val file = atWritablePath(path) { share, relative ->
            share.openFile(relative, EnumSet.of(AccessMask.GENERIC_WRITE), null,
                SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_CREATE, null)
        }
        file.use { it.outputStream.buffered(64 * 1024).use { output -> write(output) } }
    }

    override suspend fun move(from: String, to: String) = atWritablePath(from) { share, relative ->
        require(canModify(to) && location(from)?.volume == location(to)?.volume) { "无法跨共享目录直接移动" }
        val target = resolveSmbSharePath(info.share, to).second.replace('/', '\\')
        share.open(relative, EnumSet.of(AccessMask.DELETE), null, SMB2ShareAccess.ALL,
            SMB2CreateDisposition.FILE_OPEN, null).use { it.rename(target, false) }
    }

    override suspend fun delete(path: String, directory: Boolean) = atWritablePath(path) { share, relative ->
        if (directory) share.rmdir(relative, false) else share.rm(relative)
    }

    private suspend fun <T> atWritablePath(path: String, action: (DiskShare, String) -> T): T = withContext(Dispatchers.IO) {
        require(canModify(path)) { "无法修改共享根目录" }
        val (shareName, relative) = resolveSmbSharePath(info.share, path)
        val lease = resources.acquire()
        try {
            action(connectDiskShare(lease.value.session, shareName), relative.replace('/', '\\'))
        } catch (error: Exception) {
            if (isRetryableSmbFailure(error)) resources.invalidate(lease.generation)
            throwSmbFailure(error)
        }
    }

    override suspend fun openStream(path: String, sizeHint: Long?): InputStream = openStream(path, sizeHint, null)

    private suspend fun openStream(path: String, sizeHint: Long?, length: Long?): InputStream {
        val stream = SmbInputStream(path, sizeHint, length, currentCoroutineContext()[Job])
        return try {
            // Open on the fetch dispatcher before Coil enters its interruptible decoder.
            withContext(Dispatchers.IO) { stream.open() }
            stream
        } catch (error: Throwable) {
            withContext(NonCancellable + Dispatchers.IO) { stream.close() }
            throw error
        }
    }

    internal suspend fun copyFileContents(
        path: String,
        expectedSize: Long?,
        output: OutputStream,
        onProgress: ((copied: Long, total: Long) -> Unit)? = null,
    ): Long =
        withContext(Dispatchers.IO) {
            val (shareName, relative) = resolveSmbSharePath(info.share, path)
            fun stat() = withShare(shareName) { it.share.getFileInformation(relative) }
            val before = stat()
            val size = before.standardInformation.endOfFile
            if (expectedSize != null && size != expectedSize) throw EOFException("SMB 文件大小已发生变化")
            onProgress?.invoke(0L, size)
            val coroutine = currentCoroutineContext()
            val copied = openStream(path, size, size).use { input ->
                copyStreamCancellable(input, output, READ_AHEAD_CHUNK_BYTES, coroutine::ensureActive) {
                    onProgress?.invoke(it, size)
                }
            }
            val after = stat()
            if (copied != size || after.standardInformation.endOfFile != size ||
                after.basicInformation.lastWriteTime != before.basicInformation.lastWriteTime) {
                throw EOFException("SMB 文件在读取期间发生变化")
            }
            size
        }

    override suspend fun copyTo(path: String, target: File) = withContext(Dispatchers.IO) {
        if (target.exists() && target.length() > 0L) return@withContext
        val parent = requireNotNull(target.parentFile) { "缓存文件缺少父目录" }.also { it.mkdirs() }
        val partial = File(parent, ".${target.name}.${UUID.randomUUID()}.part")
        val started = System.nanoTime()
        var copiedBytes = 0L
        try {
            partial.outputStream().use { output -> copiedBytes = copyFileContents(path, null, output) }
            check(commitCacheFile(partial, target)) { "无法提交缓存文件：${target.name}" }
        } finally {
            partial.delete()
            logPerformance("copyTo", started, 0L, path, bytes = copiedBytes, count = 1)
        }
    }

    override fun close() = resources.close()

    private fun openFile(share: DiskShare, path: String): SmbFile = share.openFile(
        path.trim('/'),
        EnumSet.of(AccessMask.GENERIC_READ),
        null,
        SMB2ShareAccess.ALL,
        SMB2CreateDisposition.FILE_OPEN,
        null,
    )

    private fun openRetainedFile(path: String, ensureActive: () -> Unit): OpenedFile {
        val (shareName, relativePath) = resolveSmbSharePath(info.share, path)
        return withShare(shareName, ensureActive) { lease ->
            OpenedFile(openFile(lease.share, relativePath), lease.generation, lease.readBufferSize)
        }
    }

    private fun <T> withOpenFile(shareName: String, relativePath: String, ensureActive: () -> Unit, block: (OpenedFile) -> T): T =
        withShare(shareName, ensureActive) { lease ->
            val opened = OpenedFile(openFile(lease.share, relativePath), lease.generation, lease.readBufferSize)
            opened.file.use { block(opened) }
        }

    private fun <T> withShare(shareName: String, ensureActive: () -> Unit = {}, block: (ShareLease) -> T): T = withSession(ensureActive) { lease ->
        block(
            ShareLease(
                share = connectDiskShare(lease.session, shareName),
                generation = lease.generation,
                readBufferSize = lease.readBufferSize,
            ),
        )
    }

    private fun <T> withSession(ensureActive: () -> Unit, block: (SessionLease) -> T): T = try {
        ensureActive()
        val started = System.nanoTime()
        useResourceWithRetryOnce(
            resources = resources,
            retryable = {
                ensureActive()
                isRetryableSmbFailure(it)
            },
        ) { current ->
            ensureActive()
            logPerformance("resourceAcquire", started, current.generation, null, count = 1)
            block(
                SessionLease(
                    session = current.value.session,
                    generation = current.generation,
                    readBufferSize = current.value.readBufferSize,
                ),
            )
        }
    } catch (e: Exception) {
        throwSmbFailure(e)
    }

    /** 复用会话内缓存的树连接；缓存连接失效时重新树连接，保持与旧连接级复用一致的自愈行为。 */
    private fun connectDiskShare(session: Session, shareName: String): DiskShare {
        val share = session.connectShare(shareName) as? DiskShare ?: error("不是磁盘共享：$shareName")
        if (share.isConnected) return share
        runCatching { share.close() }
        return session.connectShare(shareName) as? DiskShare ?: error("不是磁盘共享：$shareName")
    }

    /** 共享目录未配置时，浏览根目录通过 MS-SRVS 枚举服务器暴露的共享。 */
    private suspend fun listServerShares(started: Long): List<FileItem> = withContext(Dispatchers.IO) {
        var count = 0
        try {
            SMBClient(config).use { client ->
                client.connect(info.host, info.port).use { connection ->
                    val session = connection.authenticate(smbAuthenticationContext(info))
                    val transport = SMBTransportFactories.SRVSVC.getTransport(session)
                    val shares = ServerService(transport).getShares1()
                    smbServerShareItems(shares, key, kind).also { count = it.size }
                }
            }
        } catch (e: Exception) {
            throwSmbFailure(e)
        } finally {
            logPerformance("listShares", started, 0L, null, count = count)
        }
    }

    private fun connectResources(): SmbResources {
        val started = System.nanoTime()
        val nextClient = SMBClient(config)
        var nextConnection: Connection? = null
        var connected = false
        try {
            nextConnection = nextClient.connect(info.host, info.port)
            val nextSession = nextConnection.authenticate(smbAuthenticationContext(info))
            connected = true
            return SmbResources(nextClient, nextConnection, nextSession)
        } catch (e: Exception) {
            runCatching { nextConnection?.close(true) }
            runCatching { nextClient.close() }
            throw e
        } finally {
            logPerformance("connect", started, 0L, null, count = if (connected) 1 else 0)
        }
    }

    private fun join(parent: String, child: String): String = listOf(parent.trim('/'), child.trim('/'))
        .filter { it.isNotBlank() }
        .joinToString("/")

    private inner class SmbInputStream(
        private val path: String,
        sizeHint: Long?,
        private val length: Long?,
        private val job: Job?,
    ) : InputStream() {
        private val readAheadEnd = sizeHint?.takeIf { it >= READ_AHEAD_MIN_BYTES } ?: 0L
        private val pending = ArrayDeque<PendingRead>()
        private var opened: OpenedFile? = null
        private var nextOffset = 0L
        private var offset = 0L
        private var data = ByteArray(0)
        private var position = 0
        private var eof = false
        private var mayReconnect = true
        private var closed = false
        private val started = System.nanoTime()

        fun open(): OpenedFile = openRetainedFile(path) { job?.ensureActive() }.also { opened = it }

        override fun read(): Int {
            if (!hasData()) return -1
            return data[position++].toInt() and 0xff
        }

        override fun read(buffer: ByteArray, start: Int, length: Int): Int {
            if (start < 0 || length < 0 || length > buffer.size - start) throw IndexOutOfBoundsException()
            if (length == 0) return 0
            if (!hasData()) return -1
            val count = minOf(length, data.size - position)
            data.copyInto(buffer, start, position, position + count)
            position += count
            return count
        }

        private fun hasData(): Boolean {
            check(!closed) { "流已关闭" }
            job?.ensureActive()
            if (position < data.size) return true
            if (eof || offset == length) return false
            data = retryConnectionOnce(retryable = { mayReconnect && isRetryableSmbFailure(it) }, reset = {
                mayReconnect = false
            }) {
                job?.ensureActive()
                val current = opened ?: open()
                try {
                    readChunk(current)
                } catch (error: Exception) {
                    // Coil interrupts the decoder on a photo change; SMBJ wraps that interruption as a transport error.
                    job?.ensureActive()
                    if (isRetryableSmbFailure(error)) {
                        pending.clear()
                        nextOffset = offset
                        opened = null
                        resources.invalidate(current.generation)
                        logPerformance("streamReconnect", started, current.generation, path, bytes = offset)
                    }
                    throw error
                }
            }
            position = 0
            offset += data.size
            eof = data.isEmpty()
            return !eof
        }

        private fun readChunk(current: OpenedFile): ByteArray {
            val chunkSize = minOf(current.readBufferSize, READ_AHEAD_CHUNK_BYTES)
            while (nextOffset < readAheadEnd && pending.size < READ_AHEAD_REQUESTS) {
                job?.ensureActive()
                val requested = minOf(chunkSize.toLong(), readAheadEnd - nextOffset).toInt()
                pending.addLast(PendingRead(nextOffset, requested, AsyncFileReader.read(current.file, nextOffset, requested)))
                nextOffset += requested
            }
            val next = pending.peekFirst()
            val request = if (next?.offset == offset) next else {
                // SMB credits can shrink a read. Fill the gap before consuming the next prefetched chunk.
                val requested = minOf(
                    chunkSize.toLong(), next?.let { it.offset - offset } ?: Long.MAX_VALUE,
                    length?.let { it - offset } ?: Long.MAX_VALUE,
                ).toInt()
                PendingRead(offset, requested, AsyncFileReader.read(current.file, offset, requested))
            }
            val response = try {
                Futures.get(request.future, REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS, TransportException.Wrapper)
            } catch (error: Exception) {
                if (job?.isCancelled == true && !request.future.isDone) runCatching { request.future.cancel(false) }
                throw error
            }
            if (next === request) pending.removeFirst()
            job?.ensureActive()
            val bytes = when (response.header.statusCode) {
                NtStatus.STATUS_SUCCESS.value -> if (response.dataLength == 0) ByteArray(0) else response.data
                NtStatus.STATUS_END_OF_FILE.value -> ByteArray(0)
                else -> throw SMBApiException(response.header, "SMB 文件读取失败")
            }
            if (bytes.size > request.length) throw IOException("SMB 文件返回的字节数超过请求长度")
            if (bytes.isEmpty() && offset < readAheadEnd) throw EOFException("SMB 文件读取提前结束")
            return bytes
        }

        override fun close() {
            if (closed) return
            closed = true
            pending.forEach { if (!it.future.isDone) runCatching { it.future.cancel(false) } }
            pending.clear()
            opened?.let { current ->
                // Closing a file only releases its own handle. Other reads may be using this session.
                runCatching { current.file.close() }
                logPerformance("stream", started, current.generation, path, bytes = offset, count = 1)
            }
        }
    }

    private fun logPerformance(
        operation: String,
        startedNanos: Long,
        generation: Long,
        path: String?,
        bytes: Long = 0L,
        count: Int = 0,
    ) {
        val durationMs = (System.nanoTime() - startedNanos) / 1_000_000
        val pathId = path?.hashCode()?.toUInt()?.toString(16) ?: "none"
        runCatching {
            Log.d(TAG, "operation=$operation durationMs=$durationMs bytes=$bytes count=$count generation=$generation pathId=$pathId")
        }
    }

    private data class SessionLease(
        val session: Session,
        val generation: Long,
        val readBufferSize: Int,
    )
    private data class ShareLease(
        val share: DiskShare,
        val generation: Long,
        val readBufferSize: Int,
    )
    private data class OpenedFile(
        val file: SmbFile,
        val generation: Long,
        val readBufferSize: Int,
    )

    private data class SmbResources(
        val client: SMBClient,
        val connection: Connection,
        val session: Session,
    ) {
        val readBufferSize = smbReadBufferSize(connection.negotiatedProtocol.maxReadSize)

        fun isUsable() = connection.isConnected

        fun close() {
            runCatching { connection.close(true) }
            runCatching { client.close() }
        }
    }

    private companion object {
        const val TAG = "SmbFileSource"
        const val READ_AHEAD_REQUESTS = 4
        const val READ_AHEAD_CHUNK_BYTES = 256 * 1024
        const val READ_AHEAD_MIN_BYTES = 4L * 1024 * 1024
        const val REQUEST_TIMEOUT_SECONDS = 8L
    }

    private data class PendingRead(
        val offset: Long,
        val length: Int,
        val future: Future<SMB2ReadResponse>,
    )
}

private const val SMB_SHARE_TYPE_MASK = 0x3
