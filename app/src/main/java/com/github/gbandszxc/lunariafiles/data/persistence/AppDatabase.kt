package com.github.gbandszxc.lunariafiles.data.persistence

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.DeleteColumn
import androidx.room.DeleteTable
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.AutoMigrationSpec
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import com.github.gbandszxc.lunariafiles.data.SmbConnectionInfo
import com.github.gbandszxc.lunariafiles.data.VideoDecoderPreference
import com.github.gbandszxc.lunariafiles.data.VideoPlayMode
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

@Entity(tableName = "smb_connections")
data class SmbConnectionEntity(
    @PrimaryKey val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val share: String,
    val username: String,
    @ColumnInfo(name = "password") val encryptedPassword: String,
    val domain: String?,
)

@Entity(tableName = "app_preferences")
data class AppPreferenceEntity(
    @PrimaryKey val key: String,
    val value: String,
)

@Entity(tableName = "browser_locations")
data class BrowserLocationEntity(
    @PrimaryKey val sourceKey: String,
    val path: String,
    val updatedAtMillis: Long,
)

@Entity(tableName = "browser_focus_anchors", primaryKeys = ["sourceKey", "parentPath"])
data class BrowserFocusAnchorEntity(
    val sourceKey: String,
    val parentPath: String,
    val childPath: String,
    val updatedAtMillis: Long,
)

@Dao
interface SmbConnectionDao {
    @Query("SELECT * FROM smb_connections ORDER BY lower(name), id")
    fun observeAll(): Flow<List<SmbConnectionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(connection: SmbConnectionEntity)

    @Query("DELETE FROM smb_connections WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("SELECT EXISTS(SELECT 1 FROM smb_connections WHERE id = :id)")
    suspend fun exists(id: String): Boolean
}

@Dao
interface AppPreferenceDao {
    @Query("SELECT value FROM app_preferences WHERE key = :key LIMIT 1")
    fun observeValue(key: String): Flow<String?>

    @Query("SELECT * FROM app_preferences")
    fun observeAll(): Flow<List<AppPreferenceEntity>>

    @Query("SELECT * FROM app_preferences")
    suspend fun all(): List<AppPreferenceEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(preference: AppPreferenceEntity)

    @Query("DELETE FROM app_preferences WHERE key = :key AND (:prefix IS NULL OR instr(value, :prefix) = 1)")
    suspend fun delete(key: String, prefix: String? = null)

    @Query("DELETE FROM app_preferences WHERE instr(key, :prefix) = 1")
    suspend fun deleteByKeyPrefix(prefix: String)
}

@Dao
interface BrowserNavigationDao {
    @Query("SELECT * FROM browser_locations WHERE sourceKey = :sourceKey LIMIT 1")
    suspend fun locationFor(sourceKey: String): BrowserLocationEntity?

    @Query("SELECT * FROM browser_locations WHERE sourceKey LIKE 'smb:%' ORDER BY updatedAtMillis DESC LIMIT 1")
    suspend fun lastNetworkLocation(): BrowserLocationEntity?

    @Query("SELECT * FROM browser_focus_anchors WHERE sourceKey = :sourceKey AND parentPath = :parentPath LIMIT 1")
    suspend fun focusAnchorFor(sourceKey: String, parentPath: String): BrowserFocusAnchorEntity?

    @Query("SELECT * FROM browser_locations")
    suspend fun locations(): List<BrowserLocationEntity>

    @Query("SELECT * FROM browser_focus_anchors")
    suspend fun focusAnchors(): List<BrowserFocusAnchorEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLocation(location: BrowserLocationEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFocusAnchor(anchor: BrowserFocusAnchorEntity)

    @Query("DELETE FROM browser_locations WHERE sourceKey = :sourceKey")
    suspend fun deleteLocationsForSource(sourceKey: String)

    @Query("DELETE FROM browser_focus_anchors WHERE sourceKey = :sourceKey")
    suspend fun deleteFocusAnchorsForSource(sourceKey: String)
}

@Database(
    entities = [
        SmbConnectionEntity::class, AppPreferenceEntity::class, BrowserLocationEntity::class,
        BrowserFocusAnchorEntity::class, FileOpenHistoryEntry::class, RecycledFile::class,
        PluginEntry::class, PluginOption::class, GitHubSessionEntity::class, VideoPlaybackPositionEntity::class,
        AudioPlaylist::class, PlaylistTrack::class, AudioHistoryEntry::class, AudioResume::class, AudioQueueEntry::class,
        ImageReadingEntity::class,
        DocumentReadingEntity::class,
        WebBookmarkEntity::class,
        WebHistoryEntity::class,
        WebSitePreferenceEntity::class,
    ],
    version = 13,
    autoMigrations = [
        AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5), AutoMigration(from = 5, to = 6),
        AutoMigration(from = 6, to = 7, spec = AppDatabase.RemoveDanmakuSessions::class),
        AutoMigration(from = 7, to = 8),
        AutoMigration(from = 8, to = 9, spec = AppDatabase.MergeHistory::class),
        AutoMigration(from = 9, to = 10, spec = AppDatabase.ImportAudioHistory::class),
        AutoMigration(from = 10, to = 11, spec = AppDatabase.UpdateNovelDefaults::class),
        AutoMigration(from = 11, to = 12, spec = AppDatabase.MoveReadingPreferencesToGlobal::class),
        AutoMigration(from = 12, to = 13),
    ],
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    @DeleteTable(tableName = "danmaku_sessions")
    class RemoveDanmakuSessions : AutoMigrationSpec

    @DeleteColumn.Entries(
        DeleteColumn(tableName = "document_reading", columnName = "novelFontSp"),
        DeleteColumn(tableName = "document_reading", columnName = "lineHeightPercent"),
        DeleteColumn(tableName = "document_reading", columnName = "paragraphGapDp"),
        DeleteColumn(tableName = "document_reading", columnName = "widthPercent"),
        DeleteColumn(tableName = "document_reading", columnName = "wrapCode"),
        DeleteColumn(tableName = "document_reading", columnName = "showLineNumbers"),
        DeleteColumn(tableName = "document_reading", columnName = "novelDoublePage"),
        DeleteColumn(tableName = "document_reading", columnName = "novelPaper"),
    )
    class MoveReadingPreferencesToGlobal : AutoMigrationSpec

    class UpdateNovelDefaults : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            // 旧版每次打开文件都会写入全部默认值。只替换整套旧默认，保留调过的排版。
            db.execSQL(
                """UPDATE document_reading SET novelFontSp = 16, paragraphGapDp = 8, widthPercent = 90
                    WHERE novelFontSp = 23 AND lineHeightPercent = 155 AND paragraphGapDp = 6 AND widthPercent = 85""",
            )
        }
    }

    class ImportAudioHistory : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """INSERT OR IGNORE INTO audio_history
                    (sourceKey, sourceTitle, path, name, size, modifiedAtMillis, title, artist, album, playedAtMillis)
                    SELECT sourceKey, sourceTitle, path, name, size, modifiedAtMillis, name, '', '', openedAtMillis
                    FROM file_open_history WHERE kind = 'Audio' ORDER BY id""",
            )
        }
    }

    class MergeHistory : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "DELETE FROM file_open_history WHERE id NOT IN " +
                    "(SELECT MAX(id) FROM file_open_history GROUP BY sourceKey, path)",
            )
        }
    }

    abstract fun smbConnectionDao(): SmbConnectionDao
    abstract fun appPreferenceDao(): AppPreferenceDao
    abstract fun browserNavigationDao(): BrowserNavigationDao
    abstract fun fileOpenHistoryDao(): FileOpenHistoryDao
    abstract fun recycledFileDao(): RecycledFileDao
    abstract fun pluginDao(): PluginDao
    abstract fun gitHubSessionDao(): GitHubSessionDao
    abstract fun videoPlaybackPositionDao(): VideoPlaybackPositionDao
    abstract fun audioLibraryDao(): AudioLibraryDao
    abstract fun imageReadingDao(): ImageReadingDao
    abstract fun documentReadingDao(): DocumentReadingDao
    abstract fun webBrowserDao(): WebBrowserDao
}

object AppDatabaseProvider {
    @Volatile private var instance: AppDatabase? = null

    fun get(context: Context): AppDatabase = instance ?: synchronized(this) {
        instance ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "lunaria_files.db")
            .addMigrations(MIGRATION_1_2)
            .addCallback(SmbCredentialMigrationCleanup)
            .enableMultiInstanceInvalidation()
            .build()
            .also { instance = it }
    }
}

class SmbConnectionRepository internal constructor(
    private val database: AppDatabase,
    private val credentialCipher: KeystoreCredentialCipher = smbCredentialCipher(),
) {
    constructor(context: Context) : this(AppDatabaseProvider.get(context))
    private val connections = database.smbConnectionDao()
    private val navigation = database.browserNavigationDao()

    val all: Flow<List<SmbConnectionInfo>> = connections.observeAll().map { items ->
        items.map { it.toModel(credentialCipher) }
    }.flowOn(Dispatchers.IO)

    suspend fun save(info: SmbConnectionInfo) {
        val fixed = info.copy(id = info.id.ifBlank { UUID.randomUUID().toString() })
        withContext(Dispatchers.IO) {
            connections.upsert(fixed.toEntity(credentialCipher))
        }
    }

    suspend fun delete(id: String) {
        database.withTransaction {
            connections.deleteById(id)
            navigation.deleteLocationsForSource("smb:$id")
            navigation.deleteFocusAnchorsForSource("smb:$id")
            database.fileOpenHistoryDao().deleteForSource("smb:$id")
            database.videoPlaybackPositionDao().deleteForSource("smb:$id")
            database.audioLibraryDao().apply {
                removePlaylistSource("smb:$id")
                removeHistorySource("smb:$id")
                removeQueueSource("smb:$id")
                removeResumeSource("smb:$id")
            }
            database.imageReadingDao().deleteForSource("smb:$id")
            database.documentReadingDao().deleteForSource("smb:$id")
            database.appPreferenceDao().delete(PlaybackSettingsRepository.SCREENSHOT_DIRECTORY_KEY, "smb:$id/")
            database.pluginDao().deleteOptionWithPrefix(
                PluginRepository.BROWSER_ID,
                WebBrowserRepository.DOWNLOAD_DIRECTORY_KEY,
                "smb:$id/",
            )
        }
    }
}

class DisplaySettingsRepository internal constructor(database: AppDatabase) {
    constructor(context: Context) : this(AppDatabaseProvider.get(context))

    private val preferences = database.appPreferenceDao()

    val fontScale: Flow<Float> = preferences.observeValue(FONT_SCALE_KEY).map(::parseFontScale)

    suspend fun setFontScale(value: Float) {
        preferences.put(AppPreferenceEntity(FONT_SCALE_KEY, value.coerceIn(0.8f, 1.2f).toString()))
    }

    internal companion object {
        const val FONT_SCALE_KEY = "font_scale"
        fun parseFontScale(value: String?): Float = value?.toFloatOrNull()?.coerceIn(0.8f, 1.2f) ?: 1f
    }
}

internal data class ScreenshotDirectory(val sourceKey: String, val path: String)

internal enum class ScreenshotFormat(val extension: String, val mimeType: String) {
    Jpg("jpg", "image/jpeg"),
    Png("png", "image/png"),
}

internal data class VideoScreenshotSettings(
    val includeExternalSubtitles: Boolean = true,
    val directory: ScreenshotDirectory? = null,
    val format: ScreenshotFormat = ScreenshotFormat.Jpg,
)

class PlaybackSettingsRepository internal constructor(private val database: AppDatabase) {
    constructor(context: Context) : this(AppDatabaseProvider.get(context))

    private val preferences = database.appPreferenceDao()

    val seekStepSeconds: Flow<Int> = preferences.observeValue(SEEK_STEP_KEY).map(::parseSeekStepSeconds)

    suspend fun setSeekStepSeconds(seconds: Int) {
        val valid = if (seconds in SUPPORTED_SEEK_STEPS) seconds else DEFAULT_SEEK_STEP_SECONDS
        preferences.put(AppPreferenceEntity(SEEK_STEP_KEY, valid.toString()))
    }

    val videoDecoderPreference: Flow<VideoDecoderPreference> = preferences.observeValue(VIDEO_DECODER_KEY).map(::parseVideoDecoderPreference)

    suspend fun setVideoDecoderPreference(preference: VideoDecoderPreference) {
        preferences.put(AppPreferenceEntity(VIDEO_DECODER_KEY, preference.storageValue))
    }

    suspend fun setVideoPlayMode(mode: VideoPlayMode) {
        preferences.put(AppPreferenceEntity(VIDEO_PLAY_MODE_KEY, mode.storageValue))
    }

    val rememberVideoPosition: Flow<Boolean> =
        preferences.observeValue(REMEMBER_VIDEO_POSITION_KEY).map { it != "false" }

    suspend fun setRememberVideoPosition(enabled: Boolean) {
        preferences.put(AppPreferenceEntity(REMEMBER_VIDEO_POSITION_KEY, enabled.toString()))
    }

    internal val videoScreenshot: Flow<VideoScreenshotSettings> = preferences.observeAll().map { entries ->
        val values = entries.associate { it.key to it.value }
        val directory = values[SCREENSHOT_DIRECTORY_KEY]?.takeIf { '/' in it }?.let {
            ScreenshotDirectory(it.substringBefore('/'), it.substringAfter('/'))
        }
        val format = ScreenshotFormat.entries.firstOrNull { it.extension == values[SCREENSHOT_FORMAT_KEY] }
            ?: ScreenshotFormat.Jpg
        VideoScreenshotSettings(values[SCREENSHOT_SUBTITLES_KEY] != "false", directory, format)
    }.distinctUntilChanged()

    internal suspend fun setScreenshotSubtitles(enabled: Boolean) {
        preferences.put(AppPreferenceEntity(SCREENSHOT_SUBTITLES_KEY, enabled.toString()))
    }

    internal suspend fun setScreenshotFormat(format: ScreenshotFormat) {
        preferences.put(AppPreferenceEntity(SCREENSHOT_FORMAT_KEY, format.extension))
    }

    internal suspend fun setScreenshotDirectory(directory: ScreenshotDirectory?) {
        database.withTransaction {
            if (directory == null) {
                preferences.delete(SCREENSHOT_DIRECTORY_KEY)
            } else {
                require(directory.sourceKey == "local" || directory.sourceKey.startsWith("smb:") &&
                    database.smbConnectionDao().exists(directory.sourceKey.removePrefix("smb:")))
                preferences.put(AppPreferenceEntity(SCREENSHOT_DIRECTORY_KEY, "${directory.sourceKey}/${directory.path}"))
            }
        }
    }

    companion object {
        const val SEEK_STEP_KEY = "playback_seek_step_seconds"
        internal const val VIDEO_DECODER_KEY = "playback_video_decoder"
        internal const val VIDEO_PLAY_MODE_KEY = "playback_video_play_mode"
        internal const val REMEMBER_VIDEO_POSITION_KEY = "playback_remember_video_position"
        internal const val SCREENSHOT_DIRECTORY_KEY = "playback_screenshot_directory"
        private const val SCREENSHOT_SUBTITLES_KEY = "playback_screenshot_subtitles"
        private const val SCREENSHOT_FORMAT_KEY = "playback_screenshot_format"
        const val DEFAULT_SEEK_STEP_SECONDS = 10
        val SUPPORTED_SEEK_STEPS = listOf(5, 10, 15, 30)

        internal fun parseSeekStepSeconds(value: String?): Int =
            value?.toIntOrNull()?.takeIf { it in SUPPORTED_SEEK_STEPS } ?: DEFAULT_SEEK_STEP_SECONDS

        internal fun parseVideoDecoderPreference(value: String?): VideoDecoderPreference =
            VideoDecoderPreference.entries.firstOrNull { it.storageValue == value } ?: VideoDecoderPreference.Smart
    }
}

internal data class StartupPreferencesSnapshot(
    val fontScale: Float,
    val seekStepSeconds: Int,
    val videoDecoderPreference: VideoDecoderPreference,
    val videoPlayMode: VideoPlayMode,
    val rememberVideoPosition: Boolean,
    val imagePreloadCount: Int = ImageSettingsRepository.DEFAULT_PRELOAD_COUNT,
    val shortcuts: ShortcutBindings = ShortcutBindings.Default,
)

internal class AppPreferencesSnapshotRepository internal constructor(database: AppDatabase) {
    constructor(context: Context) : this(AppDatabaseProvider.get(context))

    private val preferences = database.appPreferenceDao()

    val startupPreferences: Flow<StartupPreferencesSnapshot> = preferences.observeAll().map { entries ->
        val values = entries.associate { it.key to it.value }
        StartupPreferencesSnapshot(
            fontScale = DisplaySettingsRepository.parseFontScale(values[DisplaySettingsRepository.FONT_SCALE_KEY]),
            seekStepSeconds = PlaybackSettingsRepository.parseSeekStepSeconds(values[PlaybackSettingsRepository.SEEK_STEP_KEY]),
            videoDecoderPreference = PlaybackSettingsRepository.parseVideoDecoderPreference(values[PlaybackSettingsRepository.VIDEO_DECODER_KEY]),
            videoPlayMode = VideoPlayMode.entries.firstOrNull {
                it.storageValue == values[PlaybackSettingsRepository.VIDEO_PLAY_MODE_KEY]
            } ?: VideoPlayMode.Off,
            rememberVideoPosition = values[PlaybackSettingsRepository.REMEMBER_VIDEO_POSITION_KEY] != "false",
            imagePreloadCount = ImageSettingsRepository.parsePreloadCount(values[ImageSettingsRepository.PRELOAD_COUNT_KEY]),
            shortcuts = ShortcutSettingsRepository.parseBindings(values),
        )
    }.distinctUntilChanged().flowOn(Dispatchers.IO)
}


class BrowserNavigationRepository(context: Context) {
    private val navigation = AppDatabaseProvider.get(context).browserNavigationDao()

    suspend fun locationFor(sourceKey: String): BrowserLocationEntity? = navigation.locationFor(sourceKey)

    suspend fun lastNetworkLocation(): BrowserLocationEntity? = navigation.lastNetworkLocation()

    suspend fun focusAnchorFor(sourceKey: String, parentPath: String): String? =
        navigation.focusAnchorFor(sourceKey, parentPath)?.childPath

    suspend fun recordLocation(sourceKey: String, path: String, updatedAtMillis: Long) {
        navigation.upsertLocation(BrowserLocationEntity(sourceKey, path, updatedAtMillis))
    }

    suspend fun recordFocusAnchor(sourceKey: String, parentPath: String, childPath: String, updatedAtMillis: Long) {
        navigation.upsertFocusAnchor(BrowserFocusAnchorEntity(sourceKey, parentPath, childPath, updatedAtMillis))
    }
}

private fun SmbConnectionEntity.toModel(credentialCipher: KeystoreCredentialCipher): SmbConnectionInfo = SmbConnectionInfo(
    id = id,
    name = name,
    host = host,
    port = port,
    share = share,
    username = username,
    password = credentialCipher.decrypt(id, encryptedPassword),
    domain = domain,
)

private fun SmbConnectionInfo.toEntity(credentialCipher: KeystoreCredentialCipher): SmbConnectionEntity = SmbConnectionEntity(
    id = id,
    name = name,
    host = host,
    port = port,
    share = share,
    username = username,
    encryptedPassword = credentialCipher.encrypt(id, password),
    domain = domain,
)
