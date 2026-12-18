package com.github.gbandszxc.lunariafiles.browser.download

import android.app.Service
import android.content.Intent
import android.media.MediaScannerConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import com.github.gbandszxc.lunariafiles.browser.BrowserContracts
import com.github.gbandszxc.lunariafiles.browser.BrowserUserAgentPolicy
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.data.SmbFileSource
import com.github.gbandszxc.lunariafiles.data.WritableFileSource
import com.github.gbandszxc.lunariafiles.data.childPath
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserUserAgent
import com.github.gbandszxc.lunariafiles.data.persistence.SmbConnectionRepository
import com.github.gbandszxc.lunariafiles.data.stagedOutput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.EOFException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.util.Locale
import java.util.UUID

/**
 * 运行于主进程的浏览器下载服务：
 * - 统一承接 `:browser` 进程发起的 HTTP/HTTPS 下载请求并写入本机存储或已保存的 SMB 网络共享；
 * - 通过受锁保护的会话注册表维护最新优先任务列表与协程作业，并通过显式包内广播同步状态。
 */
class BrowserDownloadService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            BrowserContracts.ACTION_ENQUEUE_DOWNLOAD -> enqueueFromIntent(intent)
            BrowserContracts.ACTION_CANCEL_DOWNLOAD -> {
                val taskId = intent.getStringExtra(BrowserContracts.EXTRA_DOWNLOAD_ID)?.trim().orEmpty()
                if (taskId.isNotEmpty()) {
                    cancelTask(taskId)
                } else {
                    scheduleStopIfIdle()
                }
            }
            BrowserContracts.ACTION_REQUEST_DOWNLOADS_SYNC -> {
                broadcastState()
                scheduleStopIfIdle()
            }
            else -> scheduleStopIfIdle()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        synchronized(lock) {
            activeJobs.values.forEach { it.cancel() }
            activeJobs.clear()
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun enqueueFromIntent(intent: Intent) {
        val url = intent.getStringExtra(BrowserContracts.EXTRA_URL)?.trim().orEmpty()
        if (url.isEmpty()) {
            scheduleStopIfIdle()
            return
        }

        val taskId = intent.getStringExtra(BrowserContracts.EXTRA_DOWNLOAD_ID)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: UUID.randomUUID().toString()
        val rawSuggestedName = intent.getStringExtra(BrowserContracts.EXTRA_SUGGESTED_NAME)?.trim().orEmpty()
        val mimeType = intent.getStringExtra(BrowserContracts.EXTRA_MIME_TYPE)?.trim().orEmpty()
        val userAgent = intent.getStringExtra(BrowserContracts.EXTRA_USER_AGENT)?.trim().orEmpty()
        val referer = intent.getStringExtra(BrowserContracts.EXTRA_REFERER)?.trim().orEmpty()
        val cookie = intent.getStringExtra(BrowserContracts.EXTRA_COOKIE)?.trim().orEmpty()
        val rawDestinationLabel = intent.getStringExtra(BrowserContracts.EXTRA_TITLE)?.trim().orEmpty()
        val destination = resolveDestination(
            rawSourceKey = intent.getStringExtra(BrowserContracts.EXTRA_TARGET_SOURCE_KEY),
            rawDirectoryPath = intent.getStringExtra(BrowserContracts.EXTRA_TARGET_PATH),
            rawLabel = rawDestinationLabel,
        )

        val initialFileName = if (rawSuggestedName.isNotEmpty()) {
            BrowserDownloadNaming.sanitizeFileName(rawSuggestedName)
        } else {
            BrowserDownloadNaming.suggestFileName(url, contentDisposition = null, mimeType = mimeType)
        }

        val initialTask = BrowserDownloadTask(
            id = taskId,
            url = url,
            fileName = initialFileName,
            mimeType = mimeType,
            targetSourceKey = destination.sourceKey,
            targetDirectoryPath = destination.directoryPath,
            targetLabel = destination.label,
            status = BrowserDownloadStatus.Queued,
            createdAtMillis = System.currentTimeMillis(),
        )

        val lazyJob = synchronized(lock) {
            if (activeJobs[taskId]?.isActive == true) return
            tasks.removeAll { it.id == taskId }
            tasks.add(0, initialTask)
            serviceScope.launch(start = CoroutineStart.LAZY) {
                runDownloadTask(
                    taskId = taskId,
                    rawUrl = url,
                    hasExplicitSuggestedName = rawSuggestedName.isNotEmpty(),
                    initialFileName = initialFileName,
                    initialMimeType = mimeType,
                    userAgent = userAgent,
                    referer = referer,
                    cookie = cookie,
                    destination = destination,
                    hasCustomLabel = rawDestinationLabel.isNotEmpty(),
                )
            }.also { activeJobs[taskId] = it }
        }

        broadcastState()
        lazyJob.start()
    }

    private suspend fun runDownloadTask(
        taskId: String,
        rawUrl: String,
        hasExplicitSuggestedName: Boolean,
        initialFileName: String,
        initialMimeType: String,
        userAgent: String,
        referer: String,
        cookie: String,
        destination: DownloadDestination,
        hasCustomLabel: Boolean,
    ) {
        val currentJob = currentCoroutineContext()[Job]
        var activeConnection: HttpURLConnection? = null
        val cancellationHandle = currentJob?.invokeOnCompletion { cause ->
            if (cause != null) {
                runCatching { activeConnection?.disconnect() }
            }
        }
        try {
            updateTask(taskId) {
                if (it.status == BrowserDownloadStatus.Cancelled) it
                else it.copy(status = BrowserDownloadStatus.Downloading, errorMessage = null)
            }
            broadcastState()

            val opened = openHttpConnection(
                rawUrl = rawUrl,
                userAgent = userAgent,
                referer = referer,
                cookie = cookie,
                onConnectionOpened = { activeConnection = it },
            )
            activeConnection = opened.connection
            val conn = opened.connection
            try {
                val responseMime = conn.contentType
                    ?.substringBefore(';')
                    ?.trim()
                    .orEmpty()
                val resolvedMime = initialMimeType.ifBlank { responseMime }
                val contentDisposition = conn.getHeaderField("Content-Disposition")
                val isIdentityEncoding = conn.contentEncoding.isNullOrBlank() ||
                    conn.contentEncoding.equals("identity", ignoreCase = true)
                val totalBytes = if (isIdentityEncoding) conn.contentLengthLong else -1L
                val resolvedName = if (hasExplicitSuggestedName) {
                    initialFileName
                } else {
                    BrowserDownloadNaming.suggestFileName(
                        url = opened.finalUrl,
                        contentDisposition = contentDisposition,
                        mimeType = resolvedMime,
                    )
                }

                withDestinationSource(
                    taskId = taskId,
                    destination = destination,
                    hasCustomLabel = hasCustomLabel,
                ) { source, resolvedLabel ->
                    val existingOnDisk = runCatching {
                        source.list(destination.directoryPath).map { it.name }.toSet()
                    }.getOrDefault(emptySet())
                    val reservedByPeers = synchronized(lock) {
                        tasks.asSequence()
                            .filter {
                                it.id != taskId &&
                                    it.targetSourceKey == destination.sourceKey &&
                                    it.targetDirectoryPath == destination.directoryPath &&
                                    (it.status == BrowserDownloadStatus.Queued || it.status == BrowserDownloadStatus.Downloading)
                            }
                            .map { it.fileName }
                            .toSet()
                    }
                    val uniqueFileName = BrowserDownloadNaming.deduplicateFileName(
                        desiredName = resolvedName,
                        existingNames = existingOnDisk + reservedByPeers,
                    )
                    val targetPath = childPath(destination.directoryPath, uniqueFileName)

                    updateTask(taskId) {
                        it.copy(
                            fileName = uniqueFileName,
                            mimeType = resolvedMime,
                            targetLabel = resolvedLabel,
                            totalBytes = totalBytes,
                            status = BrowserDownloadStatus.Downloading,
                        )
                    }
                    broadcastState()

                    var downloadedBytes = 0L
                    stagedOutput(
                        destination = source,
                        parent = destination.directoryPath,
                        target = targetPath,
                        directory = false,
                    ) { stagePath ->
                        source.writeNew(stagePath) { output ->
                            val coroutine = currentCoroutineContext()
                            val buffer = ByteArray(STREAM_BUFFER_BYTES)
                            var lastBroadcastMs = SystemClock.elapsedRealtime()
                            var lastBroadcastPercent = -1
                            conn.inputStream.use { input ->
                                while (true) {
                                    coroutine.ensureActive()
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    if (count > 0) {
                                        output.write(buffer, 0, count)
                                        downloadedBytes += count
                                        val now = SystemClock.elapsedRealtime()
                                        val percent = if (totalBytes > 0L) {
                                            ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                        } else {
                                            -1
                                        }
                                        val percentJump = percent >= 0 &&
                                            (lastBroadcastPercent < 0 || percent - lastBroadcastPercent >= PROGRESS_STEP_PERCENT)
                                        val timeElapsed = now - lastBroadcastMs >= PROGRESS_INTERVAL_MS
                                        if (percentJump || timeElapsed) {
                                            lastBroadcastMs = now
                                            if (percent >= 0) lastBroadcastPercent = percent
                                            updateTask(taskId) {
                                                if (it.status == BrowserDownloadStatus.Cancelled) it
                                                else it.copy(
                                                    downloadedBytes = downloadedBytes,
                                                    totalBytes = totalBytes,
                                                    status = BrowserDownloadStatus.Downloading,
                                                )
                                            }
                                            broadcastState()
                                        }
                                    }
                                }
                            }
                            output.flush()
                            if (totalBytes > 0L && downloadedBytes < totalBytes) {
                                throw EOFException("下载连接提前中断")
                            }
                        }
                    }

                    if (source is LocalFileSource) {
                        val savedFile = source.resolveExistingFile(targetPath)
                        MediaScannerConnection.scanFile(
                            applicationContext,
                            arrayOf(savedFile.path),
                            null,
                            null,
                        )
                    }

                    val finalTotal = if (totalBytes > 0L) totalBytes else downloadedBytes
                    updateTask(taskId) {
                        it.copy(
                            fileName = uniqueFileName,
                            mimeType = resolvedMime,
                            savedFilePath = targetPath,
                            targetLabel = resolvedLabel,
                            totalBytes = finalTotal,
                            downloadedBytes = downloadedBytes,
                            status = BrowserDownloadStatus.Completed,
                            errorMessage = null,
                        )
                    }
                }
            } finally {
                runCatching { conn.disconnect() }
            }
        } catch (_: CancellationException) {
            updateTask(taskId) { task ->
                if (task.status == BrowserDownloadStatus.Cancelled) task
                else task.copy(status = BrowserDownloadStatus.Cancelled, errorMessage = null)
            }
        } catch (error: Throwable) {
            val message = error.message?.takeIf { it.isNotBlank() } ?: "下载失败"
            updateTask(taskId) { task ->
                if (task.status == BrowserDownloadStatus.Cancelled) task
                else task.copy(status = BrowserDownloadStatus.Failed, errorMessage = message)
            }
        } finally {
            cancellationHandle?.dispose()
            synchronized(lock) {
                if (activeJobs[taskId] === currentJob) {
                    activeJobs.remove(taskId)
                }
            }
            broadcastState()
            scheduleStopIfIdle()
        }
    }

    private suspend fun openHttpConnection(
        rawUrl: String,
        userAgent: String,
        referer: String,
        cookie: String,
        onConnectionOpened: (HttpURLConnection) -> Unit,
    ): OpenedHttpConnection {
        var currentUrl = rawUrl
        var redirects = 0
        val coroutine = currentCoroutineContext()
        while (true) {
            coroutine.ensureActive()
            val parsedUri = runCatching { URI(currentUrl) }.getOrNull()
                ?: throw IllegalArgumentException("无效的下载链接")
            val scheme = parsedUri.scheme?.lowercase(Locale.ROOT).orEmpty()
            require(scheme == "http" || scheme == "https") { "仅支持 HTTP/HTTPS 下载链接" }

            val conn = (parsedUri.toURL().openConnection() as? HttpURLConnection)
                ?: throw IOException("无法建立 HTTP 连接")
            onConnectionOpened(conn)
            conn.instanceFollowRedirects = false
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.requestMethod = "GET"
            val effectiveUa = userAgent.ifBlank {
                BrowserUserAgentPolicy.buildUserAgent(
                    mode = BrowserUserAgent.Desktop,
                    engineVersion = BrowserUserAgentPolicy.defaultFallbackEngineVersion(),
                )
            }
            conn.setRequestProperty("User-Agent", effectiveUa)
            conn.setRequestProperty("Accept", "*/*")
            val langTag = Locale.getDefault().toLanguageTag().takeIf { it.isNotBlank() && it != "und" } ?: "en-US"
            val acceptLanguage = if (langTag.startsWith("en", ignoreCase = true)) {
                langTag
            } else {
                "$langTag,en-US;q=0.9,en;q=0.8"
            }
            conn.setRequestProperty("Accept-Language", acceptLanguage)
            if (referer.isNotBlank()) conn.setRequestProperty("Referer", referer)
            if (cookie.isNotBlank()) conn.setRequestProperty("Cookie", cookie)

            val code = conn.responseCode
            if (code in REDIRECT_STATUS_CODES) {
                val location = conn.getHeaderField("Location")?.trim().orEmpty()
                conn.disconnect()
                check(location.isNotEmpty()) { "重定向目标为空" }
                check(redirects < MAX_REDIRECT_HOPS) { "重定向次数过多" }
                currentUrl = runCatching { parsedUri.resolve(location).toString() }
                    .getOrElse { throw IllegalArgumentException("重定向地址无效") }
                redirects++
                continue
            }
            if (code !in 200..299) {
                conn.disconnect()
                throw IOException("服务器返回错误 ($code)")
            }
            return OpenedHttpConnection(connection = conn, finalUrl = currentUrl)
        }
    }

    private suspend fun withDestinationSource(
        taskId: String,
        destination: DownloadDestination,
        hasCustomLabel: Boolean,
        block: suspend (source: WritableFileSource, resolvedLabel: String) -> Unit,
    ) {
        if (destination.sourceKey == LOCAL_SOURCE_KEY) {
            val localSource = LocalFileSource()
            val folder = localSource.mutationFile(destination.directoryPath)
            check(folder.isDirectory || folder.mkdirs() || folder.isDirectory) {
                "无法创建下载目录：${destination.directoryPath}"
            }
            block(localSource, destination.label)
            return
        }

        if (destination.sourceKey.startsWith(SMB_SOURCE_PREFIX)) {
            val connectionId = destination.sourceKey.removePrefix(SMB_SOURCE_PREFIX)
            val connection = SmbConnectionRepository(applicationContext).all.first()
                .firstOrNull { it.id == connectionId }
                ?: throw IllegalStateException("找不到目标网络共享连接")
            val resolvedLabel = if (hasCustomLabel) {
                destination.label
            } else if (destination.directoryPath.isEmpty()) {
                connection.name
            } else {
                "${connection.name} / ${destination.directoryPath}"
            }
            if (!hasCustomLabel) {
                updateTask(taskId) { it.copy(targetLabel = resolvedLabel) }
            }
            SmbFileSource(connection).use { smbSource ->
                block(smbSource, resolvedLabel)
            }
            return
        }

        throw IllegalStateException("不支持的保存位置：${destination.sourceKey}")
    }

    private fun cancelTask(taskId: String) {
        val jobToCancel: Job?
        val changed: Boolean
        synchronized(lock) {
            jobToCancel = activeJobs.remove(taskId)
            val idx = tasks.indexOfFirst { it.id == taskId }
            if (idx >= 0) {
                val current = tasks[idx]
                if (current.status == BrowserDownloadStatus.Queued ||
                    current.status == BrowserDownloadStatus.Downloading
                ) {
                    tasks[idx] = current.copy(status = BrowserDownloadStatus.Cancelled, errorMessage = null)
                    changed = true
                } else {
                    changed = false
                }
            } else {
                changed = false
            }
        }
        jobToCancel?.cancel()
        if (changed) {
            broadcastState()
        }
        scheduleStopIfIdle()
    }

    private fun updateTask(taskId: String, transform: (BrowserDownloadTask) -> BrowserDownloadTask) {
        synchronized(lock) {
            val idx = tasks.indexOfFirst { it.id == taskId }
            if (idx >= 0) {
                tasks[idx] = transform(tasks[idx])
            }
        }
    }

    private fun broadcastState() {
        val snapshot = synchronized(lock) { tasks.toList() }
        val encoded = BrowserDownloadStore.encodeTasks(snapshot)
        val intent = Intent(BrowserContracts.ACTION_DOWNLOAD_STATE_CHANGED)
            .setPackage(packageName)
            .putExtra(BrowserContracts.EXTRA_DOWNLOADS_JSON, encoded)
        sendBroadcast(intent)
    }

    private fun scheduleStopIfIdle() {
        mainHandler.post {
            val hasPending = synchronized(lock) {
                tasks.any {
                    it.status == BrowserDownloadStatus.Queued || it.status == BrowserDownloadStatus.Downloading
                }
            }
            if (!hasPending) {
                stopSelf()
            }
        }
    }

    private fun resolveDestination(
        rawSourceKey: String?,
        rawDirectoryPath: String?,
        rawLabel: String?,
    ): DownloadDestination {
        val sourceKey = rawSourceKey?.trim().orEmpty().ifBlank { LOCAL_SOURCE_KEY }
        val directoryPath = rawDirectoryPath?.trim().orEmpty().replace('\\', '/').trim('/')
        val customLabel = rawLabel?.trim().orEmpty()

        if (sourceKey == LOCAL_SOURCE_KEY && directoryPath.isEmpty()) {
            return DownloadDestination(
                sourceKey = LOCAL_SOURCE_KEY,
                directoryPath = DEFAULT_LOCAL_DIR,
                label = customLabel.ifBlank { DEFAULT_LOCAL_LABEL },
            )
        }

        val fallbackLabel = when {
            sourceKey == LOCAL_SOURCE_KEY -> "本机 / $directoryPath"
            directoryPath.isEmpty() -> "网络共享"
            else -> "网络共享 / $directoryPath"
        }
        return DownloadDestination(
            sourceKey = sourceKey,
            directoryPath = directoryPath,
            label = customLabel.ifBlank { fallbackLabel },
        )
    }

    private data class DownloadDestination(
        val sourceKey: String,
        val directoryPath: String,
        val label: String,
    )

    private data class OpenedHttpConnection(
        val connection: HttpURLConnection,
        val finalUrl: String,
    )

    private companion object {
        val lock = Any()
        val tasks = ArrayList<BrowserDownloadTask>()
        val activeJobs = HashMap<String, Job>()

        const val LOCAL_SOURCE_KEY = "local"
        const val SMB_SOURCE_PREFIX = "smb:"
        const val DEFAULT_LOCAL_DIR = "Download/LunariaBrowser"
        const val DEFAULT_LOCAL_LABEL = "本机 / Download/LunariaBrowser"
        const val CONNECT_TIMEOUT_MS = 20_000
        const val READ_TIMEOUT_MS = 30_000
        const val MAX_REDIRECT_HOPS = 5
        const val STREAM_BUFFER_BYTES = 64 * 1024
        const val PROGRESS_INTERVAL_MS = 250L
        const val PROGRESS_STEP_PERCENT = 2
        val REDIRECT_STATUS_CODES = setOf(301, 302, 303, 307, 308)
    }
}
