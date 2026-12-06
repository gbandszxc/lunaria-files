package com.github.gbandszxc.lunariafiles.domain

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.UUID

class CacheRepository(context: Context) {
    private val cacheDir = context.cacheDir
    private val danmakuDir = File(cacheDir, "danmaku")
    suspend fun sizeBytes(): Long = withContext(Dispatchers.IO) { cacheDir.walkTopDown().filter(File::isFile).sumOf(File::length) }
    suspend fun danmakuSize(): Long = withContext(Dispatchers.IO) { danmakuDir.listFiles().orEmpty().sumOf(File::length) }

    suspend fun clearDanmaku() = withContext(Dispatchers.IO) {
        synchronized(cacheLock) {
            generation++
            check(danmakuDir.deleteRecursively()) { "清理弹幕缓存失败" }
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        synchronized(cacheLock) {
            generation++
            cacheDir.listFiles().orEmpty().forEach { check(it.deleteRecursively()) { "清理缓存失败" } }
        }
    }

    suspend fun <T> readDanmaku(
        key: String, open: suspend () -> InputStream, maxAgeMs: Long = 6 * 3_600_000L, decode: (InputStream) -> T,
    ): T =
        withContext(Dispatchers.IO) {
            val hash = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
            val target = File(danmakuDir, hash)
            val revision = synchronized(cacheLock) { generation }
            if (target.isFile && System.currentTimeMillis() - target.lastModified() in 0 until maxAgeMs) {
                try {
                    return@withContext target.inputStream().buffered().use(decode)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // 中断写入或系统回收缓存后，可重新从来源取得弹幕。
                }
            }
            val (part, staging) = synchronized(cacheLock) {
                danmakuDir.mkdirs()
                // 回收上次进程退出时遗留的文件，保留本进程内并行下载的临时文件。
                danmakuDir.listFiles { file -> file.extension == "part" && !file.name.startsWith(downloadPrefix) }
                    ?.forEach(File::delete)
                val file = File.createTempFile(downloadPrefix, ".part", danmakuDir)
                file to RandomAccessFile(file, "rw")
            }
            try {
                val parsed = staging.use { staged ->
                    open().use { input ->
                        val buffer = ByteArray(32 * 1024)
                        var size = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            size += read
                            require(size <= 16 * 1024 * 1024) { "弹幕文件超过 16 MiB" }
                            staged.write(buffer, 0, read)
                        }
                    }
                    // 清理缓存可以立即移除目录项，已打开的描述符仍能完成当前播放请求。
                    staged.seek(0)
                    FileInputStream(staged.fd).buffered().use(decode)
                }
                currentCoroutineContext().ensureActive()
                synchronized(cacheLock) {
                    if (revision == generation && part.renameTo(target)) {
                        val files = danmakuDir.listFiles().orEmpty().filterNot { it.name.endsWith(".part") }
                        var used = files.sumOf(File::length)
                        for (file in files.sortedBy(File::lastModified)) {
                            if (used <= 64L * 1024 * 1024) break
                            val bytes = file.length()
                            if (file.delete()) used -= bytes
                        }
                    }
                }
                parsed
            } finally {
                part.delete()
            }
        }

    internal companion object {
        val cacheLock = Any()
        val downloadPrefix = "download-${UUID.randomUUID()}-"
        @Volatile var generation = 0L

        fun currentGeneration(): Long = generation
    }
}
