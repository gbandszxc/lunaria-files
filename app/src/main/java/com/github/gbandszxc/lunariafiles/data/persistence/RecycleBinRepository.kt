package com.github.gbandszxc.lunariafiles.data.persistence

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import androidx.core.content.ContextCompat
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.data.availablePath
import com.github.gbandszxc.lunariafiles.data.deleteLocalFile
import com.github.gbandszxc.lunariafiles.data.moveLocalFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

@Entity(tableName = "recycled_files")
data class RecycledFile(
    @PrimaryKey val id: String,
    val originalPath: String,
    val directory: Boolean,
    val deletedAtMillis: Long,
) {
    val name: String get() = originalPath.substringAfterLast('/')
}

@Dao
interface RecycledFileDao {
    @Query("SELECT * FROM recycled_files ORDER BY deletedAtMillis DESC, id")
    suspend fun entries(): List<RecycledFile>

    @Query("SELECT * FROM recycled_files WHERE id = :id")
    suspend fun find(id: String): RecycledFile?

    @Insert
    suspend fun insert(entry: RecycledFile)

    @Query("DELETE FROM recycled_files WHERE id = :id")
    suspend fun remove(id: String)
}

internal data class RecycleSettings(val enabled: Boolean = true, val days: Int = 15) {
    val retainDeletedFiles: Boolean get() = enabled && days > 0
}

internal class RecycleBinRepository internal constructor(
    database: AppDatabase,
    private val local: LocalFileSource,
    private val hasAccess: () -> Boolean,
) {
    constructor(context: Context) : this(
        AppDatabaseProvider.get(context),
        LocalFileSource(),
        { canManageLocalFiles(context) },
    )

    private val dao = database.recycledFileDao()
    private val preferences = database.appPreferenceDao()

    val settings = preferences.observeValue(KEY).map { value ->
        val parts = value.orEmpty().split(':')
        RecycleSettings(
            enabled = parts.first().toBooleanStrictOrNull() ?: true,
            days = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 90) ?: 15,
        )
    }

    suspend fun save(settings: RecycleSettings) {
        preferences.put(AppPreferenceEntity(KEY, "${settings.enabled}:${settings.days.coerceIn(0, 90)}"))
        entries()
    }

    suspend fun entries(now: Long = System.currentTimeMillis()): List<RecycledFile> = withContext(Dispatchers.IO) {
        if (!hasAccess()) return@withContext emptyList()
        val cutoff = now - TimeUnit.DAYS.toMillis(settings.first().days.toLong())
        lock.withLock {
            dao.entries().filter { entry ->
                val payload = payload(entry)
                when {
                    !payload.exists() -> {
                        dao.remove(entry.id)
                        false
                    }
                    entry.deletedAtMillis <= cutoff -> {
                        val deleted = runCatching { deleteLocalFile(payload) }.isSuccess
                        if (deleted) dao.remove(entry.id)
                        !deleted
                    }
                    else -> true
                }
            }
        }
    }

    suspend fun recycle(item: FileItem) = withContext(Dispatchers.IO) {
        require(item.handle.sourceKey == local.key) { "回收站只支持本机文件" }
        check(hasAccess()) { "请先授权访问所有文件" }
        lock.withLock {
            withContext(NonCancellable) {
                val original = local.mutationFile(item.handle.path)
                val entry = RecycledFile(UUID.randomUUID().toString(), item.handle.path, item.kind == FileKind.Directory,
                    System.currentTimeMillis())
                val directory = local.recycleDirectory
                check(directory == directory.canonicalFile && (directory.isDirectory || directory.mkdir())) { "无法创建回收站" }
                // 先记录原路径。若进程在移动前退出，下次读取时会清理没有文件的记录。
                dao.insert(entry)
                try {
                    moveLocalFile(original, payload(entry))
                } catch (error: Exception) {
                    if (!payload(entry).exists()) dao.remove(entry.id)
                    throw error
                }
            }
        }
    }

    suspend fun restore(id: String): String = updateEntry(id) { entry, stored ->
        val parent = entry.originalPath.substringBeforeLast('/', "")
        if (parent.isNotEmpty()) {
            val directory = local.mutationFile(parent)
            check(directory.isDirectory || directory.mkdirs()) { "无法重建原目录：$parent" }
        }
        val target = availablePath(local, parent, entry.name, entry.directory)
        moveLocalFile(stored, local.mutationFile(target))
        target
    }

    suspend fun delete(id: String) = updateEntry(id) { _, stored -> deleteLocalFile(stored) }

    private suspend fun <T> updateEntry(id: String, action: suspend (RecycledFile, File) -> T): T =
        withContext(Dispatchers.IO) {
            check(hasAccess()) { "请先授权访问所有文件" }
            lock.withLock {
                withContext(NonCancellable) {
                    val entry = checkNotNull(dao.find(id)) { "文件已不在回收站" }
                    action(entry, payload(entry)).also { dao.remove(id) }
                }
            }
        }

    private fun payload(entry: RecycledFile): File {
        val directory = local.recycleDirectory
        require(directory == directory.canonicalFile && runCatching { UUID.fromString(entry.id).toString() == entry.id }.getOrDefault(false)) {
            "回收站路径无效"
        }
        return File(directory, entry.id)
    }

    private companion object {
        const val KEY = "file_recycle_settings"
        val lock = Mutex()
    }
}

internal fun canManageLocalFiles(context: Context): Boolean =
    if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
    else ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
