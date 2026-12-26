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
import com.hierynomus.security.AEADBlockCipher
import com.hierynomus.security.Cipher
import com.hierynomus.security.DerivationFunction
import com.hierynomus.security.Mac
import com.hierynomus.security.MessageDigest
import com.hierynomus.security.SecurityProvider
import com.hierynomus.security.bc.BCSecurityProvider
import com.hierynomus.security.jce.JceSecurityProvider
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.AsyncFileReader
import com.hierynomus.smbj.share.DiskShare
import com.hierynomus.smbj.share.File as SmbFile
import com.hierynomus.smbj.share.PipeShare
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
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.ArrayDeque
import java.util.EnumSet
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

internal inline fun <T> retryConnectionOnce(
    retryable: (Throwable) -> Boolean,
    block: () -> T,
): T {
    try {
        return block()
    } catch (first: Throwable) {
        if (first is CancellationException || !retryable(first)) throw first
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

/**
 * 混合安全提供者：对平台 JCE（Android Conscrypt / BoringSSL 硬件指令集）支持的高频算法
 * （SHA-256、SHA-512、MD5、HMAC-SHA256、HMAC-MD5、AES-GCM、SMB3 KDF）优先走 JCE；
 * 不支持或初始化失败的算法（如 MD4、AES-CMAC、AES-CCM、RC4/DES）自动缓存并回退 BouncyCastle。
 */
internal object HybridSecurityProvider : SecurityProvider {
    private val jce = JceSecurityProvider()
    private val bc = BCSecurityProvider()
    private val jceSupportCache = ConcurrentHashMap<String, Boolean>()

    private val jceDigests = setOf("SHA-256", "SHA256", "SHA-512", "MD5")
    private val jceMacs = setOf("HMACSHA256", "HMACMD5", "HMACT64")
    private val jceCiphers = setOf("AES/CBC/NoPadding", "AES/ECB/NoPadding", "AES/CTR/NoPadding")
    private val jceAeadCiphers = setOf("AES/GCM/NoPadding")
    private val jceKdfs = setOf("KDF/Counter/HMACSHA256")

    override fun getDigest(name: String): MessageDigest =
        tryJceOrFallback("digest", name, name.uppercase(Locale.ROOT) in jceDigests, { jce.getDigest(name) }, { bc.getDigest(name) })

    override fun getMac(name: String): Mac =
        tryJceOrFallback("mac", name, name.uppercase(Locale.ROOT) in jceMacs, { jce.getMac(name) }, { bc.getMac(name) })

    override fun getCipher(name: String): Cipher =
        tryJceOrFallback("cipher", name, name in jceCiphers, { jce.getCipher(name) }, { bc.getCipher(name) })

    override fun getAEADBlockCipher(name: String): AEADBlockCipher =
        tryJceOrFallback("aead", name, name in jceAeadCiphers, { jce.getAEADBlockCipher(name) }, { bc.getAEADBlockCipher(name) })

    override fun getDerivationFunction(name: String): DerivationFunction =
        tryJceOrFallback("kdf", name, name in jceKdfs, { jce.getDerivationFunction(name) }, { bc.getDerivationFunction(name) })

    private inline fun <T> tryJceOrFallback(
        kind: String,
        algorithm: String,
        eligible: Boolean,
        jceCall: () -> T,
        bcCall: () -> T,
    ): T {
        if (!eligible) return bcCall()
        val key = "$kind:$algorithm"
        if (jceSupportCache[key] == false) return bcCall()
        return try {
            jceCall().also { jceSupportCache.putIfAbsent(key, true) }
        } catch (_: Exception) {
            jceSupportCache[key] = false
            bcCall()
        }
    }
}

private class SmbSocketFactory(private val connectTimeoutMs: Int) : SocketFactory() {
    override fun createSocket(): Socket = Socket().also(::configureBeforeConnect)

    override fun createSocket(host: String, port: Int): Socket =
        connectSocket(InetSocketAddress(host, port), null)

    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
        connectSocket(InetSocketAddress(host, port), InetSocketAddress(localHost, localPort))

    override fun createSocket(address: InetAddress, port: Int): Socket =
        connectSocket(InetSocketAddress(address, port), null)

    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
        connectSocket(InetSocketAddress(address, port), InetSocketAddress(localAddress, localPort))

    private fun connectSocket(remote: InetSocketAddress, local: InetSocketAddress?): Socket {
        val socket = Socket()
        configureBeforeConnect(socket)
        try {
            if (local != null) socket.bind(local)
            socket.connect(remote, connectTimeoutMs)
            configureAfterConnect(socket)
            return socket
        } catch (error: Throwable) {
            runCatching { socket.close() }
            throw error
        }
    }

    private fun configureBeforeConnect(socket: Socket) {
        runCatching { socket.receiveBufferSize = SOCKET_RECEIVE_BUFFER_BYTES }
        runCatching { socket.sendBufferSize = SOCKET_SEND_BUFFER_BYTES }
        configureAfterConnect(socket)
    }

    private fun configureAfterConnect(socket: Socket) {
        runCatching { socket.tcpNoDelay = true }
        runCatching { socket.keepAlive = true }
    }

    private companion object {
        const val SOCKET_RECEIVE_BUFFER_BYTES = 1024 * 1024
        const val SOCKET_SEND_BUFFER_BYTES = 256 * 1024
    }
}

class SmbFileSource(private val info: SmbConnectionInfo) : WritableFileSource, AutoCloseable {
    override val key = "smb:${info.id}"
    override val kind = SourceKind.Smb
    override val title = info.name

    private val config by lazy {
        SmbConfig.builder()
            .withSecurityProvider(HybridSecurityProvider)
            .withSocketFactory(SmbSocketFactory(CONNECT_TIMEOUT_MS))
            .withNegotiatedBufferSize()
            .withTimeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .withSoTimeout(60, TimeUnit.SECONDS)
            .apply { if (info.isAnonymousCredentials) withDialects(*smbAnonymousDialects().toTypedArray()) }
            .build()
    }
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
                    val entries = lease.share.list(relativePath)
                    buildList(entries.size) {
                        for (entry in entries) {
                            val name = entry.fileName
                            if (name == "." || name == ".." || name.startsWith(FileStagePrefix)) continue
                            val isDirectory = (entry.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value) != 0L
                            val childPath = join(path, name)
                            add(
                                FileItem(
                                    name = name,
                                    handle = FileHandle(key, kind, childPath),
                                    kind = FileTypeDetector.detect(name, isDirectory),
                                    size = if (isDirectory) null else entry.endOfFile,
                                    modifiedAtMillis = entry.lastWriteTime.toEpochMillis(),
                                    isReparsePoint = (entry.fileAttributes and FileAttributes.FILE_ATTRIBUTE_REPARSE_POINT.value) != 0L,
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
                    ).also { count = it.size }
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
                val chunkSize = opened.readBufferSize
                if (maxBytes <= chunkSize) {
                    readRangeFully(
                        maxBytes = maxBytes,
                        chunkSize = chunkSize,
                        ensureActive = coroutine::ensureActive,
                    ) { buffer, start, requested ->
                        opened.file.read(buffer, offset + start, start, requested)
                    }
                } else {
                    readRangePipelined(
                        file = opened.file,
                        offset = offset,
                        maxBytes = maxBytes,
                        chunkSize = chunkSize,
                        ensureActive = coroutine::ensureActive,
                    )
                }.also { byteCount = it.size.toLong() }
            }
        } finally {
            logPerformance("readRange", started, generation, path, bytes = byteCount, count = 1)
        }
    }

    override suspend fun openStream(path: String): InputStream = openStream(path, null)

    override fun openRandomAccess(path: String, sizeHint: Long?): RandomAccessReader =
        SmbRandomAccessReader(path, sizeHint?.takeIf { it >= 0 })

    internal fun openPlaybackReader(item: FileItem): RandomAccessReader =
        SmbRandomAccessReader(item.handle.path, item.size, item)

    override suspend fun warmUp(path: String) = withContext(Dispatchers.IO) {
        try {
            if (info.share.isBlank() && path.trim('/').isEmpty()) {
                withSession({}) { }
            } else {
                val (shareName, _) = resolveSmbSharePath(info.share, path)
                withShare(shareName) { }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // 预热失败静默忽略，实际操作仍会正常建立连接或报错。
        }
    }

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
            action(lease.value.diskShare(shareName), relative.replace('/', '\\'))
        } catch (error: Exception) {
            if (isRetryableSmbFailure(error)) resources.invalidate(lease.generation)
            throwSmbFailure(error)
        }
    }

    override suspend fun openStream(path: String, sizeHint: Long?): InputStream = openStream(path, sizeHint, null)

    /** 原图与缩略图都只读目录记录的这一版。普通复制流仍会核对服务端实际长度。 */
    internal suspend fun openImageStream(item: FileItem, startOffset: Long = 0L): InputStream {
        val size = item.size?.takeIf { it >= 0L }
        require(startOffset >= 0L && (size == null || startOffset <= size))
        return try {
            openStream(item.handle.path, size, size, startOffset)
        } catch (error: CancellationException) {
            throw error
        } catch (error: IllegalStateException) {
            // withSession 在重连后包装 SMB 状态。区分文件访问失败和后续的图片解码错误。
            val status = (error.cause as? SMBApiException)?.status
            val failure = when (status) {
                NtStatus.STATUS_NO_SUCH_FILE, NtStatus.STATUS_OBJECT_NAME_NOT_FOUND,
                NtStatus.STATUS_OBJECT_PATH_NOT_FOUND -> FileNotFoundException("文件不存在或已移动")
                NtStatus.STATUS_ACCESS_DENIED, NtStatus.STATUS_LOGON_FAILURE -> SecurityException("无权读取网络文件")
                else -> IOException("网络文件打开失败")
            }
            throw failure.initCause(error)
        }
    }

    private suspend fun openStream(path: String, sizeHint: Long?, length: Long?, startOffset: Long = 0L): InputStream {
        val stream = SmbInputStream(path, sizeHint, length, currentCoroutineContext()[Job], initialOffset = startOffset)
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
                share = lease.resources.diskShare(shareName),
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
                    resources = current.value,
                    session = current.value.session,
                    generation = current.generation,
                    readBufferSize = current.value.readBufferSize,
                ),
            )
        }
    } catch (e: Exception) {
        throwSmbFailure(e)
    }

    /** 共享目录未配置时，浏览根目录通过 MS-SRVS 枚举服务器暴露的共享，复用连接池会话。 */
    private suspend fun listServerShares(started: Long): List<FileItem> = withContext(Dispatchers.IO) {
        var count = 0
        try {
            withSession({}) { lease ->
                val transport = SMBTransportFactories.SRVSVC.getTransport(lease.session)
                val shares = try {
                    ServerService(transport).getShares1()
                } finally {
                    // 仅关闭 IPC$ 命名管道树连接，保留主 SMB 会话继续复用。
                    runCatching { (lease.session.connectShare("IPC$") as? PipeShare)?.close() }
                }
                smbServerShareItems(shares, key, kind).also { count = it.size }
            }
        } finally {
            logPerformance("listShares", started, 0L, null, count = count)
        }
    }

    private fun readRangePipelined(
        file: SmbFile,
        offset: Long,
        maxBytes: Int,
        chunkSize: Int,
        ensureActive: () -> Unit,
    ): ByteArray {
        val result = ByteArray(maxBytes)
        val pending = ArrayDeque<PendingRead>()
        val total = drainPipelinedReads(
            file = file,
            pending = pending,
            pendingLock = null,
            baseOffset = offset,
            queuedInitially = 0,
            maxBytes = maxBytes,
            chunkSize = chunkSize,
            result = result,
            ensureActive = ensureActive,
        )
        return if (total == maxBytes) result else result.copyOf(total)
    }

    private fun drainPipelinedReads(
        file: SmbFile,
        pending: ArrayDeque<PendingRead>,
        pendingLock: Any?,
        baseOffset: Long,
        queuedInitially: Int,
        maxBytes: Int,
        chunkSize: Int,
        result: ByteArray,
        ensureActive: () -> Unit,
    ): Int {
        var queued = queuedInitially
        var total = 0
        try {
            while (total < maxBytes) {
                ensureActive()
                while (queued < maxBytes && pendingSize(pending, pendingLock) < READ_AHEAD_REQUESTS) {
                    ensureActive()
                    val requested = minOf(chunkSize, maxBytes - queued)
                    val readRequest = PendingRead(
                        offset = baseOffset + queued,
                        length = requested,
                        future = AsyncFileReader.read(file, baseOffset + queued, requested),
                    )
                    addPending(pending, pendingLock, readRequest)
                    queued += requested
                }
                val head = removeFirstPending(pending, pendingLock) ?: break
                val response = try {
                    Futures.get(head.future, REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS, TransportException.Wrapper)
                } catch (error: Exception) {
                    if (!head.future.isDone) runCatching { head.future.cancel(false) }
                    throw error
                }
                ensureActive()
                val bytes = decodeReadResponse(response, head.length)
                if (bytes.isEmpty()) break
                bytes.copyInto(result, destinationOffset = total, startIndex = 0, endIndex = bytes.size)
                total += bytes.size
                if (bytes.size < head.length) {
                    var gapOffset = head.offset + bytes.size
                    var remainingGap = head.length - bytes.size
                    while (remainingGap > 0) {
                        ensureActive()
                        val count = file.read(result, gapOffset, total, remainingGap)
                        if (count <= 0) return total
                        gapOffset += count
                        total += count
                        remainingGap -= count
                    }
                }
            }
            return total
        } finally {
            cancelPendingReads(pending, pendingLock)
        }
    }

    private fun pendingSize(pending: ArrayDeque<PendingRead>, lock: Any?): Int =
        if (lock == null) pending.size else synchronized(lock) { pending.size }

    private fun addPending(pending: ArrayDeque<PendingRead>, lock: Any?, item: PendingRead) {
        if (lock == null) pending.addLast(item) else synchronized(lock) { pending.addLast(item) }
    }

    private fun removeFirstPending(pending: ArrayDeque<PendingRead>, lock: Any?): PendingRead? =
        if (lock == null) {
            if (pending.isEmpty()) null else pending.removeFirst()
        } else {
            synchronized(lock) { if (pending.isEmpty()) null else pending.removeFirst() }
        }

    private fun cancelPendingReads(pending: ArrayDeque<PendingRead>, lock: Any?) {
        val snapshot = if (lock == null) pending.toList() else synchronized(lock) {
            pending.toList().also { pending.clear() }
        }
        snapshot.forEach { if (!it.future.isDone) runCatching { it.future.cancel(false) } }
    }

    private fun decodeReadResponse(response: SMB2ReadResponse, requestedLength: Int): ByteArray {
        val bytes = when (response.header.statusCode) {
            NtStatus.STATUS_SUCCESS.value -> if (response.dataLength == 0) ByteArray(0) else response.data
            NtStatus.STATUS_END_OF_FILE.value -> ByteArray(0)
            else -> throw SMBApiException(response.header, "SMB 文件读取失败")
        }
        if (bytes.size > requestedLength) throw IOException("SMB 文件返回的字节数超过请求长度")
        return bytes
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

    private inner class SmbRandomAccessReader(
        private val path: String,
        private val size: Long?,
        private val playbackItem: FileItem? = null,
    ) : AsyncChunkReader {
        private val openLock = Any()
        @Volatile private var opened: OpenedFile? = null
        @Volatile private var closed = false
        @Volatile private var previouslyOpened = false

        override fun ensurePrepared() {
            ensureOpen()
        }

        private fun ensureOpen(): OpenedFile {
            opened?.let { return it }
            if (closed) throw IOException("SMB 读取器已关闭")
            val created = openRetainedFile(path) {
                if (closed) throw CancellationException("SMB 读取器已关闭")
            }
            // 重连不能将新文件的内容拼在已有的播放缓存后面。首次打开不增加往返。
            if (previouslyOpened && playbackItem != null) {
                try {
                    val info = created.file.fileInformation
                    if ((size != null && info.standardInformation.endOfFile != size) ||
                        (playbackItem.modifiedAtMillis != null &&
                            info.basicInformation.lastWriteTime.toEpochMillis() != playbackItem.modifiedAtMillis)
                    ) throw FileNotFoundException("SMB 文件已更改，请重新打开")
                } catch (error: Exception) {
                    if (isRetryableSmbFailure(error)) resources.invalidate(created.generation)
                    runCatching { created.file.close() }
                    throw error
                }
            }
            synchronized(openLock) {
                if (closed) {
                    runCatching { created.file.close() }
                    throw IOException("SMB 读取器已关闭")
                }
                opened?.let { existing ->
                    runCatching { created.file.close() }
                    return existing
                }
                previouslyOpened = true
                opened = created
                return created
            }
        }

        private fun invalidateOpened(failed: OpenedFile) {
            // 先断开失效连接，避免在读取锁内向失联服务器同步发送 CLOSE。
            resources.invalidate(failed.generation)
            synchronized(openLock) {
                if (opened === failed) opened = null
            }
        }

        private fun availableBytes(offset: Long, maxBytes: Int): Int {
            if (offset < 0 || maxBytes <= 0) return 0
            return if (size == null) maxBytes else (size - offset).coerceIn(0L, maxBytes.toLong()).toInt()
        }

        override fun readChunkAsync(offset: Long, maxBytes: Int): ChunkFuture? =
            requestChunk(offset, availableBytes(offset, maxBytes))

        private fun requestChunk(offset: Long, maxBytes: Int): ChunkFuture? {
            val current = opened ?: return null
            if (closed || offset < 0L || maxBytes <= 0) return null
            val chunkSize = current.readBufferSize
            if (maxBytes <= chunkSize) {
                val future = try {
                    AsyncFileReader.read(current.file, offset, maxBytes)
                } catch (error: Exception) {
                    if (!closed && isRetryableSmbFailure(error)) {
                        invalidateOpened(current)
                    }
                    return null
                }
                return object : ChunkFuture {
                    override fun await(): ByteArray = try {
                        val response = Futures.get(future, REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS, TransportException.Wrapper)
                        val head = decodeReadResponse(response, maxBytes)
                        when {
                            head.isEmpty() -> ByteArray(0)
                            head.size == maxBytes -> head
                            else -> {
                                val out = ByteArray(maxBytes)
                                head.copyInto(out, destinationOffset = 0, startIndex = 0, endIndex = head.size)
                                var filled = head.size
                                while (filled < maxBytes) {
                                    if (closed) throw IOException("SMB 读取器已关闭")
                                    val count = current.file.read(out, offset + filled, filled, maxBytes - filled)
                                    if (count <= 0) break
                                    filled += count
                                }
                                if (filled == maxBytes) out else out.copyOf(filled)
                            }
                        }
                    } catch (error: Exception) {
                        if (error !is CancellationException && !closed && isRetryableSmbFailure(error)) {
                            invalidateOpened(current)
                            readSyncFresh(offset, maxBytes)
                        } else {
                            throw error
                        }
                    }

                    override fun cancel() {
                        if (!future.isDone) runCatching { future.cancel(false) }
                    }
                }
            }

            // 当单个缓存块大于服务端 maxReadSize（如 64 KiB / 128 KiB）时，在预读发起阶段即并发切片。
            val pendingLock = Any()
            val pending = ArrayDeque<PendingRead>()
            var queued = 0
            try {
                while (queued < maxBytes && pending.size < READ_AHEAD_REQUESTS) {
                    val requested = minOf(chunkSize, maxBytes - queued)
                    pending.addLast(
                        PendingRead(
                            offset = offset + queued,
                            length = requested,
                            future = AsyncFileReader.read(current.file, offset + queued, requested),
                        ),
                    )
                    queued += requested
                }
            } catch (error: Exception) {
                cancelPendingReads(pending, pendingLock)
                if (!closed && isRetryableSmbFailure(error)) {
                    invalidateOpened(current)
                }
                return null
            }
            val queuedInitially = queued
            return object : ChunkFuture {
                @Volatile private var cancelled = false

                override fun await(): ByteArray = try {
                    val out = ByteArray(maxBytes)
                    val filled = drainPipelinedReads(
                        file = current.file,
                        pending = pending,
                        pendingLock = pendingLock,
                        baseOffset = offset,
                        queuedInitially = queuedInitially,
                        maxBytes = maxBytes,
                        chunkSize = chunkSize,
                        result = out,
                        ensureActive = { if (closed || cancelled) throw IOException("SMB 读取器已关闭") },
                    )
                    if (filled == maxBytes) out else out.copyOf(filled)
                } catch (error: Exception) {
                    cancelPendingReads(pending, pendingLock)
                    if (error !is CancellationException && !closed && !cancelled && isRetryableSmbFailure(error)) {
                        invalidateOpened(current)
                        readSyncFresh(offset, maxBytes)
                    } else {
                        throw error
                    }
                }

                override fun cancel() {
                    cancelled = true
                    cancelPendingReads(pending, pendingLock)
                }
            }
        }

        private fun readSyncFresh(offset: Long, maxBytes: Int): ByteArray {
            val replacement = ensureOpen()
            return try {
                val chunkSize = replacement.readBufferSize
                if (maxBytes <= chunkSize) {
                    readRangeFully(maxBytes, chunkSize, { if (closed) throw IOException("SMB 读取器已关闭") }) { buffer, start, req ->
                        replacement.file.read(buffer, offset + start, start, req)
                    }
                } else {
                    readRangePipelined(replacement.file, offset, maxBytes, chunkSize) {
                        if (closed) throw IOException("SMB 读取器已关闭")
                    }
                }
            } catch (error: Exception) {
                if (isRetryableSmbFailure(error)) invalidateOpened(replacement)
                throw error
            }
        }

        override fun readAtBlocking(offset: Long, target: ByteArray, targetOffset: Int, maxBytes: Int): Int {
            if (offset < 0L || maxBytes <= 0) return 0
            if (targetOffset < 0 || maxBytes > target.size - targetOffset) throw IndexOutOfBoundsException()
            val limit = availableBytes(offset, maxBytes)
            if (limit == 0) return 0
            fun read(current: OpenedFile): Int {
                return try {
                    var total = 0
                    val chunkSize = current.readBufferSize
                    while (total < limit) {
                        if (closed) throw IOException("SMB 读取器已关闭")
                        val count = current.file.read(target, offset + total, targetOffset + total, minOf(limit - total, chunkSize))
                        if (count <= 0) break
                        total += count
                    }
                    total
                } catch (error: Exception) {
                    if (isRetryableSmbFailure(error)) invalidateOpened(current)
                    throw error
                }
            }
            // 打开句柄已由 withSession 快速重试，只有打开成功后的读取失败才需要重新打开。
            val initial = ensureOpen()
            return try {
                read(initial)
            } catch (error: Exception) {
                if (closed || !isRetryableSmbFailure(error)) throw error
                read(ensureOpen())
            }
        }

        override suspend fun readAt(offset: Long, maxBytes: Int): ByteArray = withContext(Dispatchers.IO) {
            val limit = availableBytes(offset, maxBytes)
            if (limit == 0) return@withContext ByteArray(0)
            val buffer = ByteArray(limit)
            val read = readAtBlocking(offset, buffer, 0, limit)
            if (read == limit) buffer else buffer.copyOf(read)
        }

        override fun close() {
            closed = true
            val current = synchronized(openLock) { opened.also { opened = null } }
            current?.let { runCatching { it.file.close() } }
        }
    }

    private inner class SmbInputStream(
        private val path: String,
        sizeHint: Long?,
        private val length: Long?,
        private val job: Job?,
        private val initialOffset: Long = 0L,
    ) : InputStream() {
        private val readAheadEnd = sizeHint?.takeIf { it >= READ_AHEAD_MIN_BYTES } ?: 0L
        private val pending = ArrayDeque<PendingRead>()
        private var opened: OpenedFile? = null
        private var nextOffset = initialOffset
        private var offset = initialOffset
        private var data = ByteArray(0)
        private var position = 0
        private var eof = false
        private var closed = false
        private val started = System.nanoTime()

        private fun ensureNotCancelled() {
            // 仅在调用协程确实被取消时中断读取，避免打开流使用的短生命周期作用域正常完成后误触发 CancellationException。
            if (job?.isCancelled == true) {
                throw CancellationException("SMB 流读取已取消")
            }
        }

        fun open(): OpenedFile = openRetainedFile(path) { ensureNotCancelled() }.also { opened = it }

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
            ensureNotCancelled()
            if (position < data.size) return true
            if (eof || offset == length) return false
            data = retryConnectionOnce(retryable = ::isRetryableSmbFailure) {
                ensureNotCancelled()
                val current = opened ?: open()
                try {
                    readChunk(current)
                } catch (error: Exception) {
                    // Coil interrupts the decoder on a photo change; SMBJ wraps that interruption as a transport error.
                    ensureNotCancelled()
                    if (isRetryableSmbFailure(error)) {
                        cancelPendingReads(pending, null)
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
                ensureNotCancelled()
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
            ensureNotCancelled()
            val bytes = decodeReadResponse(response, request.length)
            if (bytes.isEmpty() && offset < (length ?: readAheadEnd)) throw EOFException("SMB 文件读取提前结束")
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
                logPerformance("stream", started, current.generation, path, bytes = offset - initialOffset, count = 1)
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
        val resources: SmbResources,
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

    private class SmbResources(
        val client: SMBClient,
        val connection: Connection,
        val session: Session,
    ) {
        val readBufferSize = smbReadBufferSize(connection.negotiatedProtocol.maxReadSize)
        private val shares = ConcurrentHashMap<String, DiskShare>()

        fun diskShare(shareName: String): DiskShare {
            val cacheKey = shareName.lowercase(Locale.ROOT)
            shares[cacheKey]?.takeIf { it.isConnected }?.let { return it }
            val share = session.connectShare(shareName) as? DiskShare ?: error("不是磁盘共享：$shareName")
            val connected = if (share.isConnected) share else {
                runCatching { share.close() }
                session.connectShare(shareName) as? DiskShare ?: error("不是磁盘共享：$shareName")
            }
            shares[cacheKey] = connected
            return connected
        }

        fun isUsable() = connection.isConnected

        fun close() {
            shares.clear()
            runCatching { connection.close(true) }
            runCatching { client.close() }
        }
    }

    private companion object {
        const val TAG = "SmbFileSource"
        const val CONNECT_TIMEOUT_MS = 5_000
        const val READ_AHEAD_REQUESTS = 6
        const val READ_AHEAD_CHUNK_BYTES = 512 * 1024
        const val READ_AHEAD_MIN_BYTES = 256L * 1024
        const val REQUEST_TIMEOUT_SECONDS = 8L
    }

    private data class PendingRead(
        val offset: Long,
        val length: Int,
        val future: Future<SMB2ReadResponse>,
    )
}

private const val SMB_SHARE_TYPE_MASK = 0x3
