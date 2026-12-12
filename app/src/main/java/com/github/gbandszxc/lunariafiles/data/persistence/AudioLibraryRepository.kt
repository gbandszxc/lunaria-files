package com.github.gbandszxc.lunariafiles.data.persistence

import android.content.Context
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.withTransaction
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.SourceKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** 只保留来源标识和文件元数据。恢复播放时重新解析现有的文件源。 */
data class AudioTrack(
    val sourceKey: String,
    val sourceTitle: String,
    val path: String,
    val name: String,
    val size: Long?,
    val modifiedAtMillis: Long?,
    val title: String,
    val artist: String,
    val album: String,
) {
    fun asFileItem() = FileItem(
        name, FileHandle(sourceKey, if (sourceKey == "local") SourceKind.Local else SourceKind.Smb, path),
        FileKind.Audio, size, modifiedAtMillis,
    )

    fun matches(item: FileItem) = sourceKey == item.handle.sourceKey && path == item.handle.path &&
        size == item.size && modifiedAtMillis == item.modifiedAtMillis
}

@Entity(tableName = "audio_playlists", indices = [Index(value = ["name"], unique = true)])
data class AudioPlaylist(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
) {
    companion object {
        val favorites = AudioPlaylist(1, "收藏夹")
    }
}

@Entity(
    tableName = "audio_playlist_tracks",
    primaryKeys = ["playlistId", "sourceKey", "path"],
    foreignKeys = [ForeignKey(
        entity = AudioPlaylist::class, parentColumns = ["id"], childColumns = ["playlistId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index(value = ["sourceKey", "path"])],
)
data class PlaylistTrack(val playlistId: Long, @Embedded val track: AudioTrack, val addedAtMillis: Long)

data class PlaylistSummary(
    @Embedded(prefix = "list_") val playlist: AudioPlaylist,
    @Embedded val cover: AudioTrack?,
    val trackCount: Int,
)

@Entity(tableName = "audio_history", primaryKeys = ["sourceKey", "path"], indices = [Index("playedAtMillis")])
data class AudioHistoryEntry(@Embedded val track: AudioTrack, val playedAtMillis: Long)

@Entity(tableName = "audio_resume")
data class AudioResume(
    @Embedded val track: AudioTrack,
    val queueId: String,
    val positionMs: Long,
    val mode: String,
    @PrimaryKey val id: Int = 1,
)

@Entity(tableName = "audio_queue")
data class AudioQueueEntry(
    @PrimaryKey val ordinal: Int,
    val sourceKey: String,
    val path: String,
    val name: String,
    val size: Long?,
    val modifiedAtMillis: Long?,
) {
    fun asFileItem() = FileItem(
        name, FileHandle(sourceKey, if (sourceKey == "local") SourceKind.Local else SourceKind.Smb, path),
        FileKind.Audio, size, modifiedAtMillis,
    )
}

@Dao
interface AudioLibraryDao {
    @Query(
        """SELECT p.id AS list_id, p.name AS list_name, t.sourceKey, t.sourceTitle, t.path, t.name,
            t.size, t.modifiedAtMillis, t.title, t.artist, t.album,
            (SELECT COUNT(*) FROM audio_playlist_tracks WHERE playlistId = p.id) AS trackCount
        FROM audio_playlists p LEFT JOIN audio_playlist_tracks t ON t.rowid = (
            SELECT rowid FROM audio_playlist_tracks WHERE playlistId = p.id
            ORDER BY addedAtMillis DESC, rowid DESC LIMIT 1)
        ORDER BY p.id""",
    )
    fun playlists(): Flow<List<PlaylistSummary>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addPlaylist(playlist: AudioPlaylist): Long

    @Query("DELETE FROM audio_playlists WHERE id = :id")
    suspend fun deletePlaylist(id: Long)

    @Query("SELECT * FROM audio_playlist_tracks WHERE playlistId = :id ORDER BY addedAtMillis DESC, rowid DESC")
    fun playlist(id: Long): Flow<List<PlaylistTrack>>

    @Query("SELECT playlistId FROM audio_playlist_tracks WHERE sourceKey = :sourceKey AND path = :path")
    fun containing(sourceKey: String, path: String): Flow<List<Long>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addTrack(entry: PlaylistTrack): Long

    @Query("DELETE FROM audio_playlist_tracks WHERE playlistId = :id AND sourceKey = :sourceKey AND path = :path")
    suspend fun removeTrack(id: Long, sourceKey: String, path: String): Int

    @Query(
        """UPDATE audio_playlist_tracks SET title = :title, artist = :artist, album = :album,
            size = :size, modifiedAtMillis = :modifiedAtMillis
            WHERE sourceKey = :sourceKey AND path = :path""",
    )
    suspend fun updateTags(
        sourceKey: String, path: String, title: String, artist: String, album: String,
        size: Long?, modifiedAtMillis: Long?,
    )

    @Query(
        """SELECT * FROM audio_history
        WHERE :query = '' OR instr(lower(name),lower(:query)) > 0 OR instr(lower(title),lower(:query)) > 0
           OR instr(lower(artist),lower(:query)) > 0 OR instr(lower(album),lower(:query)) > 0
        ORDER BY playedAtMillis DESC, rowid DESC""",
    )
    fun history(query: String): Flow<List<AudioHistoryEntry>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun record(entry: AudioHistoryEntry)

    @Query("DELETE FROM audio_history WHERE rowid IN (SELECT rowid FROM audio_history ORDER BY playedAtMillis DESC, rowid DESC LIMIT -1 OFFSET 1000)")
    suspend fun trim()

    @Query("UPDATE audio_history SET title = :title, artist = :artist, album = :album WHERE sourceKey = :sourceKey AND path = :path")
    suspend fun updateHistoryTags(sourceKey: String, path: String, title: String, artist: String, album: String)

    @Query("DELETE FROM audio_history")
    suspend fun clearHistory()

    @Query("SELECT * FROM audio_resume WHERE id = 1")
    fun observeResume(): Flow<AudioResume?>

    @Query("SELECT * FROM audio_resume WHERE id = 1")
    suspend fun resume(): AudioResume?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveResume(resume: AudioResume)

    @Query("SELECT * FROM audio_queue ORDER BY ordinal")
    suspend fun queue(): List<AudioQueueEntry>

    @Query("DELETE FROM audio_queue")
    suspend fun clearQueue()

    @Insert
    suspend fun saveQueue(queue: List<AudioQueueEntry>)

    @Query("DELETE FROM audio_playlist_tracks WHERE sourceKey = :sourceKey")
    suspend fun removePlaylistSource(sourceKey: String)

    @Query("DELETE FROM audio_history WHERE sourceKey = :sourceKey")
    suspend fun removeHistorySource(sourceKey: String)

    @Query("DELETE FROM audio_queue WHERE sourceKey = :sourceKey")
    suspend fun removeQueueSource(sourceKey: String)

    @Query("DELETE FROM audio_resume WHERE sourceKey = :sourceKey")
    suspend fun removeResumeSource(sourceKey: String)
}

class AudioLibraryRepository internal constructor(private val database: AppDatabase) {
    constructor(context: Context) : this(AppDatabaseProvider.get(context))

    private val dao = database.audioLibraryDao()
    private val favorites = AudioPlaylist.favorites

    val summaries = dao.playlists().map { rows ->
        if (rows.any { it.playlist.id == favorites.id }) rows else listOf(PlaylistSummary(favorites, null, 0)) + rows
    }.distinctUntilChanged()

    val lastTrack = dao.observeResume().map { it?.track }.distinctUntilChanged()
    fun playlist(id: Long) = dao.playlist(id)
    fun history(query: String) = dao.history(query.trim())
    fun memberships(item: FileItem) = dao.containing(item.handle.sourceKey, item.handle.path).distinctUntilChanged()

    suspend fun createPlaylist(name: String, track: AudioTrack? = null): Long = database.withTransaction {
        val trimmed = name.trim()
        require(trimmed.isNotBlank() && trimmed.length <= 80)
        if (track != null) require(sourceExists(track.sourceKey))
        dao.addPlaylist(favorites)
        val id = dao.addPlaylist(AudioPlaylist(name = trimmed))
        if (id > 0 && track != null) dao.addTrack(PlaylistTrack(id, track, System.currentTimeMillis()))
        id
    }

    suspend fun deletePlaylist(id: Long) {
        require(id != favorites.id)
        dao.deletePlaylist(id)
    }

    suspend fun add(id: Long, track: AudioTrack): Boolean = database.withTransaction {
        require(sourceExists(track.sourceKey))
        if (id == favorites.id) dao.addPlaylist(favorites)
        dao.addTrack(PlaylistTrack(id, track, System.currentTimeMillis())) != -1L
    }

    suspend fun remove(id: Long, track: AudioTrack) {
        dao.removeTrack(id, track.sourceKey, track.path)
    }

    suspend fun toggleFavorite(track: AudioTrack): Boolean = database.withTransaction {
        if (dao.removeTrack(favorites.id, track.sourceKey, track.path) > 0) return@withTransaction false
        add(favorites.id, track)
    }

    /** 同曲目标签和续播进度可以迟到。它们不能重新插入已由用户清空的历史。 */
    suspend fun save(
        resume: AudioResume,
        queue: List<FileItem>,
        openedAtMillis: Long? = null,
    ) = database.withTransaction {
        val track = resume.track
        if (!sourceExists(track.sourceKey)) return@withTransaction
        val old = dao.resume()
        if (old?.queueId != resume.queueId) {
            require(queue.any { it.handle.path == track.path })
            dao.clearQueue()
            dao.saveQueue(queue.mapIndexed { ordinal, item ->
                require(item.handle.sourceKey == track.sourceKey && item.kind == FileKind.Audio)
                AudioQueueEntry(ordinal, track.sourceKey, item.handle.path, item.name, item.size, item.modifiedAtMillis)
            })
        }
        if (openedAtMillis != null) {
            dao.record(AudioHistoryEntry(track, openedAtMillis))
            dao.trim()
            FileOpenHistoryRepository(database).record(track.asFileItem(), track.sourceTitle, openedAtMillis)
        } else if (old?.track != track) {
            dao.updateHistoryTags(track.sourceKey, track.path, track.title, track.artist, track.album)
        }
        if (old?.track != track) {
            dao.updateTags(track.sourceKey, track.path, track.title, track.artist, track.album, track.size, track.modifiedAtMillis)
        }
        if (resume != old) dao.saveResume(resume)
    }

    suspend fun restore(): Pair<AudioResume, List<FileItem>>? = database.withTransaction {
        val snapshot = dao.resume() ?: return@withTransaction null
        snapshot to dao.queue().map(AudioQueueEntry::asFileItem)
    }

    private suspend fun sourceExists(key: String) = key == "local" ||
        (key.startsWith("smb:") && database.smbConnectionDao().exists(key.removePrefix("smb:")))
}
