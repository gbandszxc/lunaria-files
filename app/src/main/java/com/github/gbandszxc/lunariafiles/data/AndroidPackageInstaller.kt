package com.github.gbandszxc.lunariafiles.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipFile

private val packageExtensions = setOf("apk", "apks", "apkm", "xapk")
private const val PackageDownloadFile = "android-package-download.part"
private val packageDownloadLock = Mutex()

private val FileItem.packageExtension: String
    get() = name.substringAfterLast('.', "").lowercase()

internal fun FileItem.isAndroidPackage(): Boolean =
    kind != FileKind.Directory && !isReparsePoint && packageExtension in packageExtensions

internal class UnsupportedPackageContents(message: String) : IOException(message)

internal suspend fun cleanInterruptedPackageDownload(context: Context) {
    withContext(Dispatchers.IO) {
        packageDownloadLock.withLock { File(context.cacheDir, PackageDownloadFile).delete() }
    }
}

internal suspend fun installAndroidPackage(
    context: Context,
    source: FileSource,
    item: FileItem,
    onDownloadProgress: (Int) -> Unit,
    confirm: (Intent) -> Unit,
): Int {
    require(item.isAndroidPackage())
    val installJob = currentCoroutineContext()[Job]
    val installer = context.packageManager.packageInstaller
    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
    }
    val sessionId = installer.createSession(params)
    try {
        val action = "${context.packageName}.INSTALL_PACKAGE_RESULT"
        val result = CompletableDeferred<Int>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (installJob?.isActive == false) return
                if (intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1) != sessionId) return
                val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    try {
                        confirm(checkNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)))
                    } catch (error: RuntimeException) {
                        result.completeExceptionally(error)
                    }
                } else {
                    result.complete(status)
                }
            }
        }
        val callback = PendingIntent.getBroadcast(
            context, sessionId, Intent(action).setPackage(context.packageName),
            // PackageInstaller supplies the status and confirmation intent.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0,
        )
        try {
            ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
            try {
                withContext(Dispatchers.IO) {
                    installer.openSession(sessionId).use { session ->
                        session.writePackage(context, source, item, onDownloadProgress)
                        ensureActive()
                        session.commit(callback.intentSender)
                    }
                }
                return result.await()
            } finally {
                context.unregisterReceiver(receiver)
            }
        } finally {
            callback.cancel()
        }
    } finally {
        // This also discards a partial write or a session whose confirmation could not open.
        runCatching { installer.abandonSession(sessionId) }
    }
}

private suspend fun PackageInstaller.Session.writePackage(
    context: Context,
    source: FileSource,
    item: FileItem,
    onDownloadProgress: (Int) -> Unit,
) {
    val path = item.handle.path
    if (source is SmbFileSource) {
        packageDownloadLock.withLock {
            val cached = File(context.cacheDir, PackageDownloadFile)
            try {
                var lastPercent = -1
                val size = cached.outputStream().use { output ->
                    source.copyFileContents(path, item.size, output) { copied, total ->
                        val percent = if (total > 0) (100.0 * copied / total).toInt().coerceAtMost(99) else 0
                        if (percent != lastPercent) {
                            lastPercent = percent
                            onDownloadProgress(percent)
                        }
                    }
                }
                onDownloadProgress(100)
                if (item.packageExtension == "apk") {
                    cached.inputStream().use { writeApk("0.apk", it, size) }
                } else {
                    writeArchive(cached)
                }
            } finally {
                cached.delete()
            }
        }
    } else if (item.packageExtension == "apk") {
        source.openStream(path, item.size).use { writeApk("0.apk", it, item.size ?: -1L) }
    } else {
        writeArchive((source as LocalFileSource).mutationFile(path))
    }
}

private suspend fun PackageInstaller.Session.writeArchive(archive: File) {
    ZipFile(archive).use { zip ->
        val entries = zip.entries().asSequence().filterNot { it.isDirectory }.toList()
        if (entries.any { it.name.endsWith(".obb", ignoreCase = true) }) {
            throw UnsupportedPackageContents("该安装包含有 OBB 数据，请使用独立 APK 或专用安装工具")
        }
        val apks = entries.filter { it.name.endsWith(".apk", ignoreCase = true) }
        if (apks.isEmpty()) throw UnsupportedPackageContents("安装包中没有可安装的 APK")
        apks.forEachIndexed { index, entry ->
            zip.getInputStream(entry).use { writeApk("$index.apk", it, entry.size) }
        }
    }
}

private suspend fun PackageInstaller.Session.writeApk(name: String, input: InputStream, length: Long) {
    val coroutine = currentCoroutineContext()
    openWrite(name, 0L, length).use { output ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var written = 0L
        while (true) {
            coroutine.ensureActive()
            val count = input.read(buffer)
            if (count == -1) break
            written += count
            if (length >= 0 && written > length) throw IOException("安装包大小超过预期")
            output.write(buffer, 0, count)
        }
        if (length >= 0 && written != length) throw IOException("安装包不完整")
        fsync(output)
    }
}
