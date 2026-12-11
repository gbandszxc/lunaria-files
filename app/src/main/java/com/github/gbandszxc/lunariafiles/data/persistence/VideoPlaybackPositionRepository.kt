package com.github.gbandszxc.lunariafiles.data.persistence

import android.content.Context
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.withTransaction
import com.github.gbandszxc.lunariafiles.data.FileItem

@Entity(tableName = "video_playback_positions", primaryKeys = ["sourceKey", "path"])
data class VideoPlaybackPositionEntity(
    val sourceKey: String,
    val path: String,
    val size: Long?,
    val modifiedAtMillis: Long?,
    val positionMs: Long,
    val durationMs: Long? = null,
)

@Dao
interface VideoPlaybackPositionDao {
    @Query("SELECT * FROM video_playback_positions WHERE sourceKey = :sourceKey AND path = :path")
    suspend fun find(sourceKey: String, path: String): VideoPlaybackPositionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(position: VideoPlaybackPositionEntity)

    @Query("DELETE FROM video_playback_positions WHERE sourceKey = :sourceKey AND path = :path")
    suspend fun delete(sourceKey: String, path: String)

    @Query("DELETE FROM video_playback_positions WHERE sourceKey = :sourceKey")
    suspend fun deleteForSource(sourceKey: String)
}

internal class VideoPlaybackPositionRepository(private val database: AppDatabase) {
    constructor(context: Context) : this(AppDatabaseProvider.get(context))

    private val positions = database.videoPlaybackPositionDao()

    suspend fun positionFor(item: FileItem): Long =
        positions.find(item.handle.sourceKey, item.handle.path)
            ?.takeIf { it.size == item.size && it.modifiedAtMillis == item.modifiedAtMillis }
            ?.positionMs ?: 0L

    suspend fun save(item: FileItem, positionMs: Long, durationMs: Long? = null) {
        val (sourceKey, _, path) = item.handle
        if (positionMs <= 0) {
            positions.delete(sourceKey, path)
            return
        }

        database.withTransaction {
            if (sourceKey.startsWith("smb:") &&
                !database.smbConnectionDao().exists(sourceKey.removePrefix("smb:"))
            ) return@withTransaction

            positions.upsert(
                VideoPlaybackPositionEntity(
                    sourceKey, path, item.size, item.modifiedAtMillis, positionMs,
                    durationMs?.takeIf { it > 0L },
                ),
            )
        }
    }
}
