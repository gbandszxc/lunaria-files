package com.github.gbandszxc.lunariafiles.data.persistence

import android.content.Context
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.withTransaction
import com.github.gbandszxc.lunariafiles.data.FileItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

@Entity(tableName = "file_open_history")
data class FileOpenHistoryEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourceKey: String,
    val sourceTitle: String,
    val path: String,
    val name: String,
    val kind: String,
    val openedAtMillis: Long,
    val size: Long? = null,
    val modifiedAtMillis: Long? = null,
)

data class HistoryRecord(
    @Embedded val entry: FileOpenHistoryEntry,
    val positionMs: Long? = null,
    val durationMs: Long? = null,
)

@Dao
interface FileOpenHistoryDao {
    // 升级前的记录没有文件元数据，实际打开时仍由播放器校验来源和文件版本。
    @Query(
        """
        SELECT h.*, p.positionMs, p.durationMs
        FROM file_open_history h
        LEFT JOIN video_playback_positions p
          ON h.kind = 'Video' AND h.sourceKey = p.sourceKey AND h.path = p.path
          AND ((h.size IS NULL AND h.modifiedAtMillis IS NULL)
            OR (h.size IS p.size AND h.modifiedAtMillis IS p.modifiedAtMillis))
        ORDER BY h.id DESC
        """,
    )
    fun observeAll(): Flow<List<HistoryRecord>>

    @Query("DELETE FROM file_open_history WHERE sourceKey = :sourceKey AND path = :path")
    suspend fun deleteFile(sourceKey: String, path: String)

    @Insert
    suspend fun insert(entry: FileOpenHistoryEntry)

    @Query("DELETE FROM file_open_history WHERE id <= (SELECT id FROM file_open_history ORDER BY id DESC LIMIT 1 OFFSET :limit)")
    suspend fun trim(limit: Int)

    @Query("DELETE FROM file_open_history")
    suspend fun clear()

    @Query("DELETE FROM file_open_history WHERE sourceKey = :sourceKey")
    suspend fun deleteForSource(sourceKey: String)
}

class FileOpenHistoryRepository internal constructor(private val database: AppDatabase) {
    constructor(context: Context) : this(AppDatabaseProvider.get(context))

    private val history = database.fileOpenHistoryDao()
    val entries: Flow<List<HistoryRecord>> = combine(
        history.observeAll(),
        PlaybackSettingsRepository(database).rememberVideoPosition,
    ) { records, rememberPosition ->
        if (rememberPosition) records else records.map { HistoryRecord(it.entry) }
    }

    suspend fun record(item: FileItem, sourceTitle: String, openedAtMillis: Long) {
        val sourceKey = item.handle.sourceKey
        database.withTransaction {
            if (sourceKey.startsWith("smb:") &&
                !database.smbConnectionDao().exists(sourceKey.removePrefix("smb:"))
            ) return@withTransaction

            history.deleteFile(sourceKey, item.handle.path)
            history.insert(
                FileOpenHistoryEntry(
                    sourceKey = sourceKey,
                    sourceTitle = sourceTitle,
                    path = item.handle.path,
                    name = item.name,
                    kind = item.kind.name,
                    openedAtMillis = openedAtMillis,
                    size = item.size,
                    modifiedAtMillis = item.modifiedAtMillis,
                ),
            )
            history.trim(200)
        }
    }

    suspend fun clear() = database.withTransaction {
        history.clear()
        database.audioLibraryDao().clearHistory()
    }
}
