package com.github.gbandszxc.lunariafiles.data.persistence

import android.content.Context
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.withTransaction
import com.github.gbandszxc.lunariafiles.data.FileHandle
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class ImageReadingOptions(
    val doublePage: Boolean = false,
    val rightToLeft: Boolean = false,
    val firstPageAlone: Boolean = true,
    val pairFromPath: String? = null,
)

@Entity(tableName = "image_reading_options", primaryKeys = ["sourceKey", "parentPath"])
data class ImageReadingEntity(
    val sourceKey: String,
    val parentPath: String,
    @Embedded val options: ImageReadingOptions,
)

@Dao
interface ImageReadingDao {
    @Query("SELECT * FROM image_reading_options WHERE sourceKey = :sourceKey AND parentPath = :parentPath")
    suspend fun find(sourceKey: String, parentPath: String): ImageReadingEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(row: ImageReadingEntity)

    @Query("DELETE FROM image_reading_options WHERE sourceKey = :sourceKey")
    suspend fun deleteForSource(sourceKey: String)
}

/** 图片以所在目录为单位记忆，手动配对用路径标识，以免增删图片后下标指向另一页。 */
internal class ImageReadingRepository(private val database: AppDatabase) {
    constructor(context: Context) : this(AppDatabaseProvider.get(context))

    private val dao = database.imageReadingDao()
    private val changes = Mutex()

    suspend fun load(file: FileHandle): ImageReadingOptions = changes.withLock {
        dao.find(file.sourceKey, file.path.substringBeforeLast('/', ""))?.options ?: ImageReadingOptions()
    }

    suspend fun save(file: FileHandle, options: ImageReadingOptions) = changes.withLock {
        val source = file.sourceKey
        database.withTransaction {
            // 避免连接删除后，尚在队列里的读图操作重新写回孤立记录。
            if (source.startsWith("smb:") &&
                !database.smbConnectionDao().exists(source.removePrefix("smb:"))
            ) return@withTransaction
            dao.put(ImageReadingEntity(source, file.path.substringBeforeLast('/', ""), options))
        }
    }
}
