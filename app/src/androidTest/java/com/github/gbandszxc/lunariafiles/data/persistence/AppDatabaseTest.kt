package com.github.gbandszxc.lunariafiles.data.persistence

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.data.SmbConnectionInfo
import com.github.gbandszxc.lunariafiles.data.VideoDecoderPreference
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppDatabaseTest {
    private lateinit var database: AppDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java,
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun preferences_and_navigation_records_round_trip() = runBlocking {
        database.appPreferenceDao().put(AppPreferenceEntity("font_scale", "1.15"))
        database.browserNavigationDao().upsertLocation(BrowserLocationEntity("smb:nas", "Shows", 10L))
        database.browserNavigationDao().upsertFocusAnchor(BrowserFocusAnchorEntity("smb:nas", "Shows", "Shows/Season 1", 11L))

        assertEquals("1.15", database.appPreferenceDao().observeValue("font_scale").first())
        assertEquals("Shows", database.browserNavigationDao().locationFor("smb:nas")?.path)
        assertEquals("Shows/Season 1", database.browserNavigationDao().focusAnchorFor("smb:nas", "Shows")?.childPath)
    }

    @Test
    fun video_decoder_preference_defaults_to_hardware_and_persists_software() = runBlocking {
        val repository = PlaybackSettingsRepository(database)
        assertEquals(VideoDecoderPreference.HardwareFirst, repository.videoDecoderPreference.first())

        repository.setVideoDecoderPreference(VideoDecoderPreference.SoftwareFirst)
        assertEquals(VideoDecoderPreference.SoftwareFirst, PlaybackSettingsRepository(database).videoDecoderPreference.first())

        database.appPreferenceDao().put(AppPreferenceEntity(PlaybackSettingsRepository.VIDEO_DECODER_KEY, "unknown"))
        assertEquals(VideoDecoderPreference.HardwareFirst, repository.videoDecoderPreference.first())
    }

    @Test
    fun deleting_connection_removes_its_navigation_history_and_playback_positions() = runBlocking {
        val repository = SmbConnectionRepository(database)
        repository.save(SmbConnectionInfo("nas", "NAS", "192.168.1.2", share = "media", username = "guest", password = ""))
        database.browserNavigationDao().upsertLocation(BrowserLocationEntity("smb:nas", "Movies", 10L))
        database.browserNavigationDao().upsertFocusAnchor(BrowserFocusAnchorEntity("smb:nas", "", "Movies", 11L))

        val history = FileOpenHistoryRepository(database)
        val smbFile = FileItem("video.mp4", FileHandle("smb:nas", SourceKind.Smb, "Movies/video.mp4"), FileKind.Video, null, null)
        val localFile = smbFile.copy(handle = FileHandle("local", SourceKind.Local, "video.mp4"))
        history.record(smbFile, "NAS", 10L)
        history.record(localFile, "Local", 11L)
        assertEquals(2, history.entries.first().size)
        val positions = VideoPlaybackPositionRepository(database)
        positions.save(smbFile, 23_000L)
        positions.save(localFile, 35_000L)
        assertEquals(23_000L, positions.positionFor(smbFile))

        repository.delete("nas")
        history.record(smbFile, "NAS", 12L)
        positions.save(smbFile, 25_000L)

        assertEquals(listOf("local"), history.entries.first().map { it.sourceKey })
        assertEquals(0L, positions.positionFor(smbFile))
        assertEquals(35_000L, positions.positionFor(localFile))

        assertEquals(emptyList<SmbConnectionEntity>(), database.smbConnectionDao().observeAll().first())
        assertNull(database.browserNavigationDao().locationFor("smb:nas"))
        assertNull(database.browserNavigationDao().focusAnchorFor("smb:nas", ""))
    }

    @Test
    fun playback_position_is_specific_to_the_file_version_and_removed_at_completion() = runBlocking {
        val positions = VideoPlaybackPositionRepository(database)
        val video = FileItem("clip.mp4", FileHandle("local", SourceKind.Local, "Movies/clip.mp4"), FileKind.Video, 10L, 20L)
        val other = video.copy(handle = video.handle.copy(path = "Downloads/clip.mp4"))
        positions.save(video, 8_000L)
        positions.save(other, 12_000L)

        assertEquals(8_000L, positions.positionFor(video))
        assertEquals(0L, positions.positionFor(video.copy(modifiedAtMillis = 21L)))
        assertEquals(0L, positions.positionFor(video.copy(size = 11L)))
        assertEquals(12_000L, positions.positionFor(other))

        positions.save(video, 0L)
        assertEquals(0L, positions.positionFor(video))
        assertEquals(12_000L, positions.positionFor(other))
    }

    @Test
    fun video_resume_defaults_to_enabled_and_startup_snapshot_reads_disabled_setting() = runBlocking {
        val repository = PlaybackSettingsRepository(database)
        assertTrue(repository.rememberVideoPosition.first())
        repository.setRememberVideoPosition(false)
        assertEquals(false, AppPreferencesSnapshotRepository(database).startupPreferences.first().rememberVideoPosition)
    }

    @Test
    fun screenshot_directory_reverts_to_downloads_only_when_its_connection_is_removed() = runBlocking {
        val playback = PlaybackSettingsRepository(database)
        assertEquals(
            VideoScreenshotSettings(includeExternalSubtitles = true, directory = null, format = ScreenshotFormat.Jpg),
            playback.videoScreenshot.first(),
        )
        val connections = SmbConnectionRepository(database)
        val connection = SmbConnectionInfo("nas", "NAS", "192.168.1.2", share = "media", username = "guest", password = "")
        connections.save(connection)
        connections.save(connection.copy(id = "nas-2"))
        val folder = ScreenshotDirectory("smb:nas-2", "视频/截图")
        playback.setScreenshotSubtitles(false)
        playback.setScreenshotFormat(ScreenshotFormat.Png)
        playback.setScreenshotDirectory(folder)

        connections.delete("nas")
        assertEquals(
            VideoScreenshotSettings(false, folder, ScreenshotFormat.Png),
            PlaybackSettingsRepository(database).videoScreenshot.first(),
        )
        connections.delete("nas-2")
        assertEquals(VideoScreenshotSettings(false, format = ScreenshotFormat.Png), playback.videoScreenshot.first())
        val localRoot = ScreenshotDirectory("local", "")
        playback.setScreenshotDirectory(localRoot)
        assertEquals(localRoot, playback.videoScreenshot.first().directory)
        playback.setScreenshotDirectory(null)
        assertNull(playback.videoScreenshot.first().directory)
    }

    @Test
    fun open_history_keeps_latest_200_events_and_can_be_cleared() = runBlocking {
        val repository = FileOpenHistoryRepository(database)
        val item = FileItem("clip.mp4", FileHandle("local", SourceKind.Local, "clip.mp4"), FileKind.Video, null, null)

        repeat(202) { repository.record(item, "Local", it.toLong()) }

        val entries = repository.entries.first()
        assertEquals((201L downTo 2L).toList(), entries.map { it.openedAtMillis })
        assertTrue(entries.all { it.name == "clip.mp4" && it.kind == "Video" })

        repository.clear()

        assertTrue(repository.entries.first().isEmpty())
    }

    @Test
    fun smb_credentials_are_encrypted_at_rest_and_decrypted_by_repository() = runBlocking {
        val repository = SmbConnectionRepository(database)
        val info = SmbConnectionInfo(
            id = "nas",
            name = "家庭 NAS",
            host = "192.168.1.2",
            share = "媒体",
            username = "用户",
            password = "密碼-Secret-123",
        )

        repository.save(info)

        val stored = database.smbConnectionDao().observeAll().first().single()
        assertNotEquals(info.password, stored.encryptedPassword)
        assertTrue(stored.encryptedPassword.startsWith("v1:"))
        assertEquals(info, repository.all.first().single())
    }
}
