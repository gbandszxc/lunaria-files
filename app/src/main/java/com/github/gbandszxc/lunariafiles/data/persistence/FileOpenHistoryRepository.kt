package com.github.gbandszxc.lunariafiles.data.persistence

import android.content.Context
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.withTransaction
import com.github.gbandszxc.lunariafiles.data.FileItem
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "file_open_history")
data class FileOpenHistoryEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourceKey: String,
    val sourceTitle: String,
    val path: String,
    val name: String,
    val kind: String,
    val openedAtMillis: Long,
)

@Dao
interface FileOpenHistoryDao {
    @Query("SELECT * FROM file_open_history ORDER BY id DESC")
    fun observeAll(): Flow<List<FileOpenHistoryEntry>>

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
    val entries: Flow<List<FileOpenHistoryEntry>> = history.observeAll()

    suspend fun record(item: FileItem, sourceTitle: String, openedAtMillis: Long) {
        val sourceKey = item.handle.sourceKey
        database.withTransaction {
            if (sourceKey.startsWith("smb:") &&
                !database.smbConnectionDao().exists(sourceKey.removePrefix("smb:"))
            ) return@withTransaction

            history.insert(
                FileOpenHistoryEntry(
                    sourceKey = sourceKey,
                    sourceTitle = sourceTitle,
                    path = item.handle.path,
                    name = item.name,
                    kind = item.kind.name,
                    openedAtMillis = openedAtMillis,
                ),
            )
            history.trim(200)
        }
    }

    suspend fun clear() = history.clear()
}
