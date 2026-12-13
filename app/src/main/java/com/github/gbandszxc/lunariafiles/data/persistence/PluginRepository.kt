package com.github.gbandszxc.lunariafiles.data.persistence

import android.content.Context
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Entity(tableName = "plugins")
data class PluginEntry(
    @PrimaryKey val id: String,
    val name: String,
    val installed: Boolean = true,
    val enabled: Boolean = false,
)

@Entity(
    tableName = "plugin_options",
    primaryKeys = ["pluginId", "key"],
    foreignKeys = [ForeignKey(
        entity = PluginEntry::class, parentColumns = ["id"], childColumns = ["pluginId"],
        onDelete = ForeignKey.CASCADE,
    )],
)
data class PluginOption(val pluginId: String, val key: String, val value: String)

@Dao
interface PluginDao {
    @Query("SELECT * FROM plugins ORDER BY name, id")
    fun observeAll(): Flow<List<PluginEntry>>

    @Query("SELECT * FROM plugin_options WHERE pluginId = :id")
    fun options(id: String): Flow<List<PluginOption>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun add(entry: PluginEntry)

    @Query("UPDATE plugins SET installed = 1 WHERE id = :id")
    suspend fun install(id: String)

    @Query("UPDATE plugins SET enabled = :enabled WHERE id = :id AND installed = 1")
    suspend fun enable(id: String, enabled: Boolean)

    @Query("DELETE FROM plugins WHERE id = :id")
    suspend fun remove(id: String)

    @Query("SELECT EXISTS(SELECT 1 FROM plugins WHERE id = :id AND installed = 1)")
    suspend fun installed(id: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun set(option: PluginOption)

    @Query("DELETE FROM plugin_options WHERE pluginId = :pluginId AND key = :key")
    suspend fun deleteOption(pluginId: String, key: String)

    @Query("DELETE FROM plugin_options WHERE pluginId = :pluginId AND key = :key AND instr(value, :prefix) = 1")
    suspend fun deleteOptionWithPrefix(pluginId: String, key: String, prefix: String)
}

class PluginRepository internal constructor(private val db: AppDatabase) {
    constructor(context: Context) : this(AppDatabaseProvider.get(context))
    private val dao = db.pluginDao()

    val installed = dao.observeAll().map { rows ->
        val existingIds = rows.mapTo(HashSet(rows.size)) { it.id }
        val missingBuiltins = builtins.filter { it.id !in existingIds }
        (rows + missingBuiltins).filter { it.installed }
    }

    fun observeEnabled(id: String): Flow<Boolean> = installed.map { entries ->
        entries.any { it.id == id && it.enabled }
    }

    fun options(id: String) = dao.options(id).map { rows -> rows.associate { it.key to it.value } }

    suspend fun add(id: String, name: String) = db.withTransaction {
        dao.add(PluginEntry(id, name))
        dao.install(id)
    }

    suspend fun enable(id: String, enabled: Boolean) = db.withTransaction {
        builtinFor(id)?.let { dao.add(it) }
        dao.enable(id, enabled)
    }

    suspend fun remove(id: String) = db.withTransaction {
        dao.remove(id)
        // 记录用户移除了预装插件，重启后仍可从目录重新添加。
        builtinFor(id)?.let { dao.add(it.copy(installed = false)) }
    }

    suspend fun setOption(id: String, key: String, value: String) = db.withTransaction {
        builtinFor(id)?.let { dao.add(it) }
        if (dao.installed(id)) dao.set(PluginOption(id, key, value))
    }

    suspend fun clearOption(id: String, key: String) = db.withTransaction {
        dao.deleteOption(id, key)
    }

    private fun builtinFor(id: String): PluginEntry? = builtins.firstOrNull { it.id == id }

    companion object {
        const val DANMAKU_ID = "builtin.danmaku"
        const val BROWSER_ID = "builtin.browser"
        val builtin = PluginEntry(DANMAKU_ID, "动画弹幕")
        val builtinBrowser = PluginEntry(BROWSER_ID, "网页浏览器")
        val builtins = listOf(builtin, builtinBrowser)
    }
}
