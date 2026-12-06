package com.github.gbandszxc.lunariafiles.data.persistence

import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

private const val DEFAULT_SMB_ALIAS = "lunaria_files_smb_credentials_v1"
private val defaultSmbCredentialCipher by lazy {
    KeystoreCredentialCipher(DEFAULT_SMB_ALIAS, "SMB 凭据")
}

internal fun smbCredentialCipher(alias: String = DEFAULT_SMB_ALIAS) =
    if (alias == DEFAULT_SMB_ALIAS) defaultSmbCredentialCipher
    else KeystoreCredentialCipher(alias, "SMB 凭据")

internal fun credentialMigration1To2(
    cipher: KeystoreCredentialCipher,
): Migration = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.query("PRAGMA secure_delete = ON").use { cursor ->
            check(cursor.moveToFirst() && cursor.getInt(0) == 1) { "无法启用数据库安全删除" }
        }
        val credentials = buildList {
            db.query("SELECT id, password FROM smb_connections").use { cursor ->
                while (cursor.moveToNext()) {
                    add(cursor.getString(0) to cursor.getString(1))
                }
            }
        }
        db.compileStatement("UPDATE smb_connections SET password = ? WHERE id = ?").use { statement ->
            credentials.forEach { (id, password) ->
                statement.clearBindings()
                statement.bindString(1, cipher.encrypt(id, password))
                statement.bindString(2, id)
                statement.executeUpdateDelete()
            }
        }
        db.compileStatement(
            "INSERT OR REPLACE INTO app_preferences (`key`, value) VALUES (?, '1')",
        ).use { statement ->
            statement.bindString(1, MIGRATION_CLEANUP_KEY)
            statement.executeInsert()
        }
    }
}

internal val MIGRATION_1_2: Migration = credentialMigration1To2(smbCredentialCipher())

internal object SmbCredentialMigrationCleanup : RoomDatabase.Callback() {
    override fun onOpen(db: SupportSQLiteDatabase) {
        super.onOpen(db)
        val cleanupPending = db.query(
            "SELECT 1 FROM app_preferences WHERE `key` = '$MIGRATION_CLEANUP_KEY' LIMIT 1",
        ).use { it.moveToFirst() }
        if (!cleanupPending) return

        checkpoint(db, "FULL")
        db.execSQL("VACUUM")
        db.execSQL("DELETE FROM app_preferences WHERE `key` = '$MIGRATION_CLEANUP_KEY'")
        checkpoint(db, "TRUNCATE")
    }

    private fun checkpoint(database: SupportSQLiteDatabase, mode: String) {
        database.query("PRAGMA wal_checkpoint($mode)").use { cursor ->
            check(cursor.moveToFirst() && cursor.getInt(0) == 0) { "无法清理数据库日志" }
        }
    }
}

private const val MIGRATION_CLEANUP_KEY = "__smb_credentials_v2_cleanup_pending"
