package com.github.gbandszxc.lunariafiles.data.persistence

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.withTransaction
import com.github.gbandszxc.lunariafiles.data.CodeLanguage
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.NovelPaper
import com.github.gbandszxc.lunariafiles.data.ReadingLocation
import com.github.gbandszxc.lunariafiles.data.ReadingMode
import com.github.gbandszxc.lunariafiles.data.ReadingOptions
import com.github.gbandszxc.lunariafiles.data.ReadingState
import com.github.gbandszxc.lunariafiles.data.TextEncoding

@Entity(tableName = "document_reading", primaryKeys = ["sourceKey", "path"])
data class DocumentReadingEntity(
    val sourceKey: String,
    val path: String,
    val size: Long?,
    val modifiedAtMillis: Long?,
    val resource: String,
    val characterOffset: Int,
    val mode: String,
    val encoding: String,
    val language: String,
    val novelFontSp: Int,
    val lineHeightPercent: Int,
    val paragraphGapDp: Int,
    val widthPercent: Int,
    val wrapCode: Boolean,
    val showLineNumbers: Boolean,
    @ColumnInfo(defaultValue = "1") val novelDoublePage: Boolean,
    @ColumnInfo(defaultValue = "'Green'") val novelPaper: String,
)

@Dao
interface DocumentReadingDao {
    @Query("SELECT * FROM document_reading WHERE sourceKey = :sourceKey AND path = :path")
    suspend fun find(sourceKey: String, path: String): DocumentReadingEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: DocumentReadingEntity)

    @Query("DELETE FROM document_reading WHERE sourceKey = :sourceKey")
    suspend fun deleteForSource(sourceKey: String)
}

internal class ReadingRepository(private val database: AppDatabase) {
    constructor(context: Context) : this(AppDatabaseProvider.get(context))

    private val documents = database.documentReadingDao()

    suspend fun read(item: FileItem): ReadingState {
        val saved = documents.find(item.handle.sourceKey, item.handle.path)
            ?.takeIf { it.size == item.size && it.modifiedAtMillis == item.modifiedAtMillis }
            ?: return ReadingState()
        return ReadingState(
            ReadingOptions(
                mode = ReadingMode.entries.find { it.name == saved.mode } ?: ReadingMode.Auto,
                encoding = TextEncoding.entries.find { it.name == saved.encoding } ?: TextEncoding.Auto,
                language = CodeLanguage.entries.find { it.name == saved.language } ?: CodeLanguage.Auto,
                novelFontSp = saved.novelFontSp,
                lineHeightPercent = saved.lineHeightPercent,
                paragraphGapDp = saved.paragraphGapDp,
                widthPercent = saved.widthPercent,
                wrapCode = saved.wrapCode,
                showLineNumbers = saved.showLineNumbers,
                novelDoublePage = saved.novelDoublePage,
                novelPaper = NovelPaper.entries.find { it.name == saved.novelPaper } ?: NovelPaper.Green,
            ).normalized(),
            ReadingLocation(saved.resource, saved.characterOffset.coerceAtLeast(0)),
        )
    }

    suspend fun save(item: FileItem, state: ReadingState) = database.withTransaction {
        val (source, _, path) = item.handle
        // 离开阅读页后的最后一次落盘可能晚于删除 SMB 连接。
        if (source.startsWith("smb:") && !database.smbConnectionDao().exists(source.removePrefix("smb:"))) {
            return@withTransaction
        }
        val settings = state.options.normalized()
        documents.upsert(
            DocumentReadingEntity(
                source, path, item.size, item.modifiedAtMillis,
                state.location.resource, state.location.offset.coerceAtLeast(0),
                settings.mode.name, settings.encoding.name, settings.language.name,
                settings.novelFontSp, settings.lineHeightPercent, settings.paragraphGapDp,
                settings.widthPercent, settings.wrapCode, settings.showLineNumbers,
                settings.novelDoublePage, settings.novelPaper.name,
            ),
        )
    }
}
