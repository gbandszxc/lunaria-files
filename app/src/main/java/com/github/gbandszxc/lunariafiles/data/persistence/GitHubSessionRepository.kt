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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.withContext

@Entity(tableName = "danmaku_github_sessions", foreignKeys = [ForeignKey(
    entity = PluginEntry::class, parentColumns = ["id"], childColumns = ["pluginId"], onDelete = ForeignKey.CASCADE,
)])
data class GitHubSessionEntity(
    @PrimaryKey val pluginId: String,
    val userId: Long,
    val userName: String,
    val expiresAt: Long,
    val encryptedToken: String,
)

@Dao
interface GitHubSessionDao {
    @Query("SELECT * FROM danmaku_github_sessions WHERE pluginId = :id")
    fun observe(id: String): Flow<GitHubSessionEntity?>

    @Query("SELECT * FROM danmaku_github_sessions WHERE pluginId = :id")
    suspend fun current(id: String): GitHubSessionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(entry: GitHubSessionEntity)

    @Query("DELETE FROM danmaku_github_sessions WHERE pluginId = :id AND encryptedToken = :expected")
    suspend fun clear(id: String, expected: String)
}

internal data class GitHubAccount(val userId: Long, val userName: String, val expiresAt: Long, internal val revision: String = "")

internal class GitHubAccess(val account: GitHubAccount, val token: String)

internal class GitHubSessionRepository(
    private val db: AppDatabase,
    private val cipher: KeystoreCredentialCipher = KeystoreCredentialCipher("lunaria_danmaku_github_session_v1", "GitHub 弹幕会话"),
) {
    constructor(context: Context) : this(AppDatabaseProvider.get(context))
    private val id = PluginRepository.DANMAKU_ID
    private val dao = db.gitHubSessionDao()

    @OptIn(ExperimentalCoroutinesApi::class)
    val account: Flow<GitHubAccount?> = dao.observe(id).transformLatest { entry ->
        if (entry != null) {
            val remaining = entry.expiresAt - System.currentTimeMillis()
            if (remaining > 0) {
                emit(entry.account())
                delay(remaining)
            }
        }
        emit(null)
    }

    suspend fun access(): GitHubAccess? = withContext(Dispatchers.IO) {
        val row = dao.current(id) ?: return@withContext null
        if (row.expiresAt > System.currentTimeMillis()) {
            try {
                return@withContext GitHubAccess(row.account(), cipher.decrypt(row.userId.toString(), row.encryptedToken))
            } catch (_: IllegalStateException) { /* 还原应用备份后，设备密钥可能已经更换。 */ }
        }
        dao.clear(id, row.encryptedToken)
        null
    }

    suspend fun save(account: GitHubAccount, token: String) = withContext(Dispatchers.IO) {
        require(account.userId > 0 && account.userName.isNotBlank() && account.expiresAt > System.currentTimeMillis()) { "服务返回的账号无效" }
        require(token.length in 1..1024 && token.all { it.code in 33..126 }) { "服务返回的登录凭据无效" }
        val encrypted = cipher.encrypt(account.userId.toString(), token)
        db.withTransaction {
            val plugins = db.pluginDao()
            plugins.add(PluginRepository.builtin)
            check(plugins.installed(id)) { "动画弹幕插件已移除" }
            dao.save(GitHubSessionEntity(id, account.userId, account.userName, account.expiresAt, encrypted))
        }
    }

    suspend fun clear(access: GitHubAccess) = dao.clear(id, access.account.revision)

    private fun GitHubSessionEntity.account() = GitHubAccount(userId, userName, expiresAt, encryptedToken)
}
