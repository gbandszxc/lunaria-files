package com.github.gbandszxc.lunariafiles.data.persistence

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.KeyStore
import java.util.UUID
import com.github.gbandszxc.lunariafiles.data.CodeLanguage
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.ReadingLocation
import com.github.gbandszxc.lunariafiles.data.ReadingMode
import com.github.gbandszxc.lunariafiles.data.ReadingOptions
import com.github.gbandszxc.lunariafiles.data.ReadingState
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.data.TextEncoding
import com.github.gbandszxc.lunariafiles.data.TextReadingSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppDatabaseMigrationTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val databaseName = "credential-migration-${UUID.randomUUID()}.db"
    private val alias = "lunaria_files_migration_test_${UUID.randomUUID()}"
    private val cipher = smbCredentialCipher(alias)
    private val migration = credentialMigration1To2(cipher)

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @After
    fun tearDown() {
        context.deleteDatabase(databaseName)
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)
    }

    @Test
    fun upgradingV10ReflowsOnlyOldDefaultsAndPreservesAnchorsAndCustomTypography() = runBlocking {
        helper.createDatabase(databaseName, 10).use { old ->
            for (width in listOf(85, 75)) {
                old.execSQL(
                    """INSERT INTO document_reading (sourceKey, path, size, modifiedAtMillis, resource, characterOffset,
                        mode, encoding, language, novelFontSp, lineHeightPercent, paragraphGapDp, widthPercent,
                        wrapCode, showLineNumbers)
                        VALUES ('local', ?, 42, 100, 'ch03.xhtml', 903, 'Novel', 'Auto', 'Auto', 23, 155, 6, ?, 1, 0)""",
                    arrayOf<Any>("$width.epub", width),
                )
            }
        }
        helper.runMigrationsAndValidate(databaseName, 11, true).use { v11 ->
            v11.query(
                "SELECT novelFontSp, paragraphGapDp, widthPercent, novelDoublePage, novelPaper FROM document_reading WHERE path = '85.epub'",
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(16, cursor.getInt(0))
                assertEquals(8, cursor.getInt(1))
                assertEquals(90, cursor.getInt(2))
                assertEquals(1, cursor.getInt(3))
                assertEquals("Green", cursor.getString(4))
            }
            v11.query(
                "SELECT novelFontSp, paragraphGapDp, widthPercent FROM document_reading WHERE path = '75.epub'",
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(23, cursor.getInt(0))
                assertEquals(6, cursor.getInt(1))
                assertEquals(75, cursor.getInt(2))
            }
        }
        helper.runMigrationsAndValidate(databaseName, 12, true).close()
        val db = Room.databaseBuilder(context, AppDatabase::class.java, databaseName).build()
        try {
            val reading = ReadingRepository(db)
            fun item(path: String) = FileItem(path, FileHandle("local", SourceKind.Local, path), FileKind.Text, 42L, 100L)
            val expected = ReadingState(ReadingOptions(mode = ReadingMode.Novel), ReadingLocation("ch03.xhtml", 903))
            assertEquals(expected, reading.read(item("85.epub")))
            assertEquals(expected, reading.read(item("75.epub")))
        } finally {
            db.close()
        }
    }

    @Test
    fun upgradingV11MovesReadingPreferencesToGlobalAndPreservesPerFileProgress() = runBlocking {
        helper.createDatabase(databaseName, 11).use { old ->
            old.execSQL(
                """INSERT INTO document_reading (sourceKey, path, size, modifiedAtMillis, resource, characterOffset,
                    mode, encoding, language, novelFontSp, lineHeightPercent, paragraphGapDp, widthPercent,
                    wrapCode, showLineNumbers, novelDoublePage, novelPaper)
                    VALUES ('local', 'note.kt', 42, 100, '0', 120, 'Code', 'Utf8', 'Kotlin', 28, 170, 12, 80, 0, 1, 0, 'Night')""",
            )
        }
        helper.runMigrationsAndValidate(databaseName, 12, true).use { v12 ->
            val columns = mutableSetOf<String>()
            v12.query("PRAGMA table_info(document_reading)").use { cursor ->
                val nameIndex = cursor.getColumnIndex("name")
                while (cursor.moveToNext()) columns += cursor.getString(nameIndex)
            }
            assertFalse("novelFontSp" in columns)
            assertFalse("wrapCode" in columns)
            assertFalse("showLineNumbers" in columns)
        }
        val db = Room.databaseBuilder(context, AppDatabase::class.java, databaseName).build()
        try {
            val item = FileItem("note.kt", FileHandle("local", SourceKind.Local, "note.kt"), FileKind.Text, 42L, 100L)
            assertEquals(
                ReadingState(
                    ReadingOptions(mode = ReadingMode.Code, encoding = TextEncoding.Utf8, language = CodeLanguage.Kotlin),
                    ReadingLocation("0", 120),
                ),
                ReadingRepository(db).read(item),
            )
            assertEquals(TextReadingSettings.Default, TextSettingsRepository(db).read())
        } finally {
            db.close()
        }
    }

    @Test
    fun upgradingV12CreatesWebBrowserTablesAndPreservesExistingData() = runBlocking {
        helper.createDatabase(databaseName, 12).use { old ->
            old.execSQL("INSERT INTO app_preferences (`key`, value) VALUES ('font_scale', '1.1')")
            old.execSQL("INSERT INTO plugins (id, name, installed, enabled) VALUES ('builtin.danmaku', '动画弹幕', 1, 1)")
            old.execSQL("INSERT INTO plugin_options (pluginId, `key`, value) VALUES ('builtin.danmaku', 'opacity', '80')")
        }
        helper.runMigrationsAndValidate(databaseName, 13, true).use { v13 ->
            val tables = mutableSetOf<String>()
            v13.query("SELECT name FROM sqlite_master WHERE type = 'table'").use { cursor ->
                while (cursor.moveToNext()) tables += cursor.getString(0)
            }
            assertTrue("web_bookmarks" in tables)
            assertTrue("web_history" in tables)
            assertTrue("web_site_preferences" in tables)
        }
        val db = Room.databaseBuilder(context, AppDatabase::class.java, databaseName).build()
        try {
            assertEquals("1.1", db.appPreferenceDao().observeValue("font_scale").first())
            val plugins = PluginRepository(db)
            assertEquals("80", plugins.options(PluginRepository.DANMAKU_ID).first()["opacity"])
            assertFalse(plugins.observeEnabled(PluginRepository.BROWSER_ID).first())

            val browserRepo = WebBrowserRepository(db)
            assertTrue(browserRepo.toggleBookmark("https://example.com/", "示例"))
            assertEquals(1, browserRepo.bookmarks.first().size)
            browserRepo.recordHistory("https://example.com/", "示例", 1_000L)
            assertEquals(1, browserRepo.history.first().single().visitCount)
        } finally {
            db.close()
        }
    }

    @Test
    fun upgradingV9RetainsAudioHistoryWithoutInventingResumeOrReplacingDisplayPreferences() = runBlocking {
        helper.createDatabase(databaseName, 9).use { old ->
            old.execSQL("INSERT INTO app_preferences (`key`, value) VALUES ('font_scale', '1.1')")
            old.execSQL(
                "INSERT INTO file_open_history (sourceKey,sourceTitle,path,name,kind,openedAtMillis) " +
                    "VALUES ('local','本机','Music/track.mp3','track.mp3','Audio',123)",
            )
        }
        helper.runMigrationsAndValidate(databaseName, 10, true).close()
        val db = Room.databaseBuilder(context, AppDatabase::class.java, databaseName).build()
        try {
            assertEquals("1.1", db.appPreferenceDao().observeValue("font_scale").first())
            assertEquals("Music/track.mp3", db.fileOpenHistoryDao().observeAll().first().single().entry.path)
            assertEquals("Music/track.mp3", AudioLibraryRepository(db).history("TRACK").first().single().track.path)
            assertTrue(AudioLibraryRepository(db).restore() == null)
        } finally {
            db.close()
        }
    }

    @Test
    fun upgradingV4KeepsPreferencesAndMakesBuiltinAvailableDisabled() = runBlocking {
        helper.createDatabase(databaseName, 4).use { old ->
            old.execSQL("INSERT INTO app_preferences (`key`, value) VALUES ('font_scale', '1.15')")
        }
        helper.runMigrationsAndValidate(databaseName, 5, true).close()
        val db = Room.databaseBuilder(context, AppDatabase::class.java, databaseName).build()
        try {
            assertEquals("1.15", db.appPreferenceDao().observeValue("font_scale").first())
            assertEquals(listOf(PluginRepository.builtin, PluginRepository.builtinBrowser), PluginRepository(db).installed.first())
        } finally { db.close() }
    }

    @Test
    fun upgradingV6RemovesDanmakuSessionsAndPreservesSmbCredentialsAndPluginSettings() = runBlocking {
        val smbPassword = "migration-fixture-password"
        helper.createDatabase(databaseName, 6).use { old ->
            old.execSQL("INSERT INTO plugins (id,name,installed,enabled) VALUES ('builtin.danmaku','动画弹幕',1,1)")
            old.execSQL("INSERT INTO plugin_options (pluginId,`key`,value) VALUES ('builtin.danmaku','opacity','70')")
            old.execSQL(
                "INSERT INTO danmaku_sessions (pluginId,userId,userName,expiresAt,encryptedToken) VALUES (?,?,?,?,?)",
                arrayOf<Any?>("builtin.danmaku", 17, "fixture", 12345, "old-encrypted-session"),
            )
            old.execSQL(
                "INSERT INTO smb_connections (id,name,host,port,share,username,password) VALUES (?,?,?,?,?,?,?)",
                arrayOf<Any?>("nas", "动画库", "192.0.2.1", 445, "media", "viewer", cipher.encrypt("nas", smbPassword)),
            )
        }
        helper.runMigrationsAndValidate(databaseName, 7, true).use { migrated ->
            migrated.query("SELECT name FROM sqlite_master WHERE type='table' AND name='danmaku_sessions'").use {
                assertFalse(it.moveToFirst())
            }
        }
        val db = Room.databaseBuilder(context, AppDatabase::class.java, databaseName).build()
        try {
            val plugins = PluginRepository(db)
            val entries = plugins.installed.first()
            assertTrue(entries.first { it.id == PluginRepository.DANMAKU_ID }.enabled)
            assertFalse(entries.first { it.id == PluginRepository.BROWSER_ID }.enabled)
            assertEquals("70", plugins.options(PluginRepository.DANMAKU_ID).first()["opacity"])
            assertEquals(null, GitHubSessionRepository(db).access())
            val smb = SmbConnectionRepository(db, cipher).all.first().single()
            assertEquals("nas", smb.id)
            assertEquals(smbPassword, smb.password)
        } finally { db.close() }
    }

    @Test
    fun upgradingV7KeepsGitHubSessionAndPreferencesAndEnablesVideoResume() = runBlocking {
        val sessionToken = "upgrade-fixture-session"
        helper.createDatabase(databaseName, 7).use { old ->
            old.execSQL("INSERT INTO app_preferences (`key`, value) VALUES ('font_scale', '1.15')")
            old.execSQL("INSERT INTO plugins (id,name,installed,enabled) VALUES ('builtin.danmaku','动画弹幕',1,1)")
            old.execSQL(
                "INSERT INTO danmaku_github_sessions (pluginId,userId,userName,expiresAt,encryptedToken) VALUES (?,?,?,?,?)",
                arrayOf<Any?>(PluginRepository.DANMAKU_ID, 17, "fixture", 12345L, cipher.encrypt("17", sessionToken)),
            )
        }
        helper.runMigrationsAndValidate(databaseName, 8, true).close()
        val db = Room.databaseBuilder(context, AppDatabase::class.java, databaseName).build()
        try {
            assertEquals(sessionToken, GitHubSessionRepository(db, cipher).access()?.token)
            val snapshot = AppPreferencesSnapshotRepository(db).startupPreferences.first()
            assertEquals(1.15f, snapshot.fontScale)
            assertTrue(snapshot.rememberVideoPosition)
            val item = FileItem("clip.mp4", FileHandle("local", SourceKind.Local, "clip.mp4"), FileKind.Video, null, null)
            val positions = VideoPlaybackPositionRepository(db)
            assertEquals(0L, positions.positionFor(item))
            positions.save(item, 10_000L)
            assertEquals(10_000L, positions.positionFor(item))
        } finally {
            db.close()
        }
    }

    @Test
    fun upgradingV8MergesOnlyMatchingSourceAndPathAndKeepsLegacyResume() = runBlocking {
        helper.createDatabase(databaseName, 8).use { old ->
            listOf("local", "smb:nas", "local").forEachIndexed { index, source ->
                old.execSQL(
                    "INSERT INTO file_open_history (sourceKey,sourceTitle,path,name,kind,openedAtMillis) " +
                        "VALUES (?,?,'Movies/a.mp4','a.mp4','Video',?)",
                    arrayOf<Any>(source, source, index.toLong()),
                )
            }
            old.execSQL(
                "INSERT INTO video_playback_positions (sourceKey,path,size,modifiedAtMillis,positionMs) " +
                    "VALUES ('local','Movies/a.mp4',8800,100,25000)",
            )
        }
        helper.runMigrationsAndValidate(databaseName, 9, true).close()
        val db = Room.databaseBuilder(context, AppDatabase::class.java, databaseName).build()
        try {
            val records = FileOpenHistoryRepository(db).entries.first()
            assertEquals(listOf(2L, 1L), records.map { it.entry.openedAtMillis })
            assertEquals(listOf(25_000L, null), records.map { it.positionMs })
            assertTrue(records.all { it.durationMs == null })
        } finally {
            db.close()
        }
    }

    @Test
    fun plaintext_credentials_are_migrated_and_old_bytes_are_removed() {
        val legacyPassword = "legacy-secret-旧密码-8472"
        helper.createDatabase(databaseName, 1).apply {
            execSQL(
                """
                INSERT INTO smb_connections
                    (id, name, host, port, share, username, password, domain)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                arrayOf<Any?>("nas", "NAS", "192.168.1.2", 445, "media", "user", legacyPassword, null),
            )
            execSQL("INSERT INTO app_preferences (`key`, value) VALUES ('font_scale', '1.15')")
            execSQL(
                "INSERT INTO browser_locations (sourceKey, path, updatedAtMillis) VALUES ('smb:nas', 'Movies', 10)",
            )
            close()
        }

        helper.runMigrationsAndValidate(databaseName, 2, true, migration).apply {
            query("SELECT password FROM smb_connections WHERE id = 'nas'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                val stored = cursor.getString(0)
                assertTrue(stored.startsWith("v1:"))
                assertFalse(stored.contains(legacyPassword))
            }
            query("SELECT value FROM app_preferences WHERE `key` = 'font_scale'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("1.15", cursor.getString(0))
            }
            close()
        }

        val database = Room.databaseBuilder(context, AppDatabase::class.java, databaseName)
            .addMigrations(migration)
            .addCallback(SmbCredentialMigrationCleanup)
            .build()
        val restored = runBlocking {
            SmbConnectionRepository(database, cipher).all.first().single()
        }
        assertEquals(legacyPassword, restored.password)
        assertEquals("Movies", runBlocking {
            database.browserNavigationDao().locationFor("smb:nas")
        }?.path)
        runBlocking {
            val history = FileOpenHistoryRepository(database)
            assertTrue(history.entries.first().isEmpty())
            assertTrue(database.recycledFileDao().entries().isEmpty())
            val item = FileItem("notes.txt", FileHandle("local", SourceKind.Local, "notes.txt"), FileKind.Text, null, null)
            history.record(item, "Local", 12L)
            assertEquals("notes.txt", history.entries.first().single().entry.name)
        }
        database.close()

        val secretBytes = legacyPassword.toByteArray(Charsets.UTF_8)
        databaseFiles(databaseName).forEach { file ->
            assertFalse("${file.name} 不应残留旧明文", file.readBytes().containsSequence(secretBytes))
        }
    }

    private fun databaseFiles(name: String): List<File> {
        val database = context.getDatabasePath(name)
        return listOf(database, File("${database.path}-wal"), File("${database.path}-shm")).filter(File::exists)
    }

    private fun ByteArray.containsSequence(sequence: ByteArray): Boolean =
        indices.any { start ->
            start + sequence.size <= size && sequence.indices.all { offset ->
                this[start + offset] == sequence[offset]
            }
        }
}
