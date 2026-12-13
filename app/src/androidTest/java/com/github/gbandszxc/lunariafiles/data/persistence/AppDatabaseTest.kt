package com.github.gbandszxc.lunariafiles.data.persistence

import android.view.KeyEvent
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.gbandszxc.lunariafiles.data.CodeLanguage
import com.github.gbandszxc.lunariafiles.data.CodeReadingSettings
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.NovelPaper
import com.github.gbandszxc.lunariafiles.data.NovelReadingSettings
import com.github.gbandszxc.lunariafiles.data.PlainReadingSettings
import com.github.gbandszxc.lunariafiles.data.ReadingLocation
import com.github.gbandszxc.lunariafiles.data.ReadingMode
import com.github.gbandszxc.lunariafiles.data.ReadingOptions
import com.github.gbandszxc.lunariafiles.data.ReadingState
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.data.SmbConnectionInfo
import com.github.gbandszxc.lunariafiles.data.TextEncoding
import com.github.gbandszxc.lunariafiles.data.TextReadingSettings
import com.github.gbandszxc.lunariafiles.data.VideoDecoderPreference
import com.github.gbandszxc.lunariafiles.data.VideoPlayMode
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
    fun audio_display_edits_keep_timer_and_presets_keep_last_custom_duration() = runBlocking {
        val repository = AudioPreferencesRepository(database)
        val previous = repository.settings.first()
        repository.saveTimer(AudioSleepAction.ScreenOff, 95)
        val display = previous.copy(panel = LyricStyle(22, 130), fullscreen = LyricStyle(36, 160), keepScreenOn = false)
        repository.saveDisplay(display)
        assertEquals(
            display.copy(customMinutes = 95, sleepAction = AudioSleepAction.ScreenOff),
            AudioPreferencesRepository(database).settings.first(),
        )
        repository.saveTimer(AudioSleepAction.Exit, null)
        assertEquals(display.copy(customMinutes = 95, sleepAction = AudioSleepAction.Exit), repository.settings.first())
    }

    @Test
    fun video_decoder_preference_defaults_to_smart_and_preserves_explicit_choices() = runBlocking {
        val repository = PlaybackSettingsRepository(database)
        assertEquals(VideoDecoderPreference.Smart, repository.videoDecoderPreference.first())

        for ((stored, expected) in listOf("hardware" to VideoDecoderPreference.HardwareFirst, "software" to VideoDecoderPreference.SoftwareFirst)) {
            database.appPreferenceDao().put(AppPreferenceEntity(PlaybackSettingsRepository.VIDEO_DECODER_KEY, stored))
            assertEquals(expected, AppPreferencesSnapshotRepository(database).startupPreferences.first().videoDecoderPreference)
        }
        repository.setVideoDecoderPreference(VideoDecoderPreference.Smart)
        assertEquals("smart", database.appPreferenceDao().observeValue(PlaybackSettingsRepository.VIDEO_DECODER_KEY).first())

        database.appPreferenceDao().put(AppPreferenceEntity(PlaybackSettingsRepository.VIDEO_DECODER_KEY, "unknown"))
        assertEquals(VideoDecoderPreference.Smart, repository.videoDecoderPreference.first())
    }

    @Test
    fun video_play_mode_survives_reopening_and_defaults_to_off_for_missing_or_unknown_values() = runBlocking {
        suspend fun restoredMode() = AppPreferencesSnapshotRepository(database).startupPreferences.first().videoPlayMode
        assertEquals(VideoPlayMode.Off, restoredMode())

        val settings = PlaybackSettingsRepository(database)
        settings.setVideoPlayMode(VideoPlayMode.Sequential)
        assertEquals(VideoPlayMode.Sequential, restoredMode())
        settings.setVideoPlayMode(VideoPlayMode.RepeatOne)
        assertEquals(VideoPlayMode.RepeatOne, restoredMode())
        database.appPreferenceDao().put(AppPreferenceEntity(PlaybackSettingsRepository.VIDEO_PLAY_MODE_KEY, "unknown"))
        assertEquals(VideoPlayMode.Off, restoredMode())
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

        assertEquals(listOf("local"), history.entries.first().map { it.entry.sourceKey })
        assertEquals(0L, positions.positionFor(smbFile))
        assertEquals(35_000L, positions.positionFor(localFile))

        assertEquals(emptyList<SmbConnectionEntity>(), database.smbConnectionDao().observeAll().first())
        assertNull(database.browserNavigationDao().locationFor("smb:nas"))
        assertNull(database.browserNavigationDao().focusAnchorFor("smb:nas", ""))
    }

    @Test
    fun audioLibraryKeepsSourcesSeparateAndDoesNotRestoreClearedHistoryFromLateMetadata() = runBlocking {
        val sources = SmbConnectionRepository(database)
        sources.save(SmbConnectionInfo("nas", "NAS", "192.168.1.2", share = "media", username = "", password = ""))
        val remote = AudioTrack("smb:nas", "NAS", "Music/track.mp3", "track.mp3", 42L, 9L, "同名曲", "", "")
        val local = remote.copy(sourceKey = "local", sourceTitle = "本机")
        val library = AudioLibraryRepository(database)
        val id = library.createPlaylist("夜间", remote)
        assertTrue(library.add(id, local))
        assertTrue(library.toggleFavorite(remote))
        val playlists = library.summaries.first()
        assertEquals(listOf(1, 2), playlists.map { it.trackCount })
        assertEquals(listOf(remote, local), playlists.map { it.cover })
        assertTrue(library.memberships(local.asFileItem()).first().none { it == AudioPlaylist.favorites.id })
        val queue = listOf(remote.asFileItem(), remote.copy(path = "Music/next.mp3", name = "next.mp3").asFileItem())
        val saved = AudioResume(remote, "queue-1", 1_250L, "Shuffle")
        library.save(saved, queue, openedAtMillis = 123L)
        val tagged = saved.copy(track = remote.copy(artist = "Moonlight"), positionMs = 8_000L)
        library.save(tagged, queue)
        assertEquals(tagged to queue, library.restore())
        assertEquals(tagged.track, library.history("moOn").first().single().track)
        val history = FileOpenHistoryRepository(database)
        assertEquals(remote.path, history.entries.first().single().entry.path)
        history.clear()
        library.save(tagged.copy(track = tagged.track.copy(album = "Late tag")), queue)
        assertTrue(library.history("").first().isEmpty())
        assertTrue(history.entries.first().isEmpty())
        assertEquals(8_000L, library.restore()?.first?.positionMs)
        sources.delete("nas")
        library.save(tagged, queue, openedAtMillis = 999L)
        assertNull(library.restore())
        assertTrue(database.audioLibraryDao().queue().isEmpty())
        assertEquals(listOf(local), library.playlist(id).first().map { it.track })
        assertTrue(library.playlist(AudioPlaylist.favorites.id).first().isEmpty())
        assertNull(library.summaries.first().first().cover)
        library.deletePlaylist(id)
        assertTrue(library.memberships(local.asFileItem()).first().isEmpty())
    }

    @Test
    fun image_reading_is_scoped_by_directory_and_late_saves_respect_connection_deletion() = runBlocking {
        val connections = SmbConnectionRepository(database)
        connections.save(SmbConnectionInfo("books", "图书", "192.168.1.2", share = "books", username = "", password = ""))
        val repository = ImageReadingRepository(database)
        val first = FileHandle("smb:books", SourceKind.Smb, "漫画/01.jpg")
        val next = first.copy(path = "漫画/02.jpg")
        val local = first.copy(sourceKey = "local", sourceKind = SourceKind.Local)
        val rtl = ImageReadingOptions(doublePage = true, rightToLeft = true, pairFromPath = next.path)
        val ltr = ImageReadingOptions(doublePage = true, firstPageAlone = false)
        repository.save(first, rtl)
        repository.save(local, ltr)
        assertEquals(rtl, ImageReadingRepository(database).load(next))
        assertEquals(ImageReadingOptions(), repository.load(first.copy(path = "漫画/下卷/01.jpg")))

        connections.delete("books")
        repository.save(next, rtl)
        assertEquals(ImageReadingOptions(), repository.load(first))
        assertEquals(ltr, repository.load(local))
    }

    @Test
    fun document_reading_is_versioned_and_late_writes_cannot_restore_a_removed_source() = runBlocking {
        val connections = SmbConnectionRepository(database)
        connections.save(SmbConnectionInfo("nas", "NAS", "192.0.2.1", share = "books", username = "", password = ""))
        val book = FileItem("a.epub", FileHandle("smb:nas", SourceKind.Smb, "a.epub"), FileKind.Text, 42L, 100L)
        val local = book.copy(handle = FileHandle("local", SourceKind.Local, "a.epub"))
        val saved = ReadingState(
            ReadingOptions(mode = ReadingMode.Novel, encoding = TextEncoding.Utf8, language = CodeLanguage.Kotlin),
            ReadingLocation("content/ch01.xhtml", 130),
        )
        val reading = ReadingRepository(database)
        reading.save(book, saved)
        reading.save(local, saved.copy(location = ReadingLocation("content/preface.xhtml", 12)))
        assertEquals(saved, ReadingRepository(database).read(book))
        assertEquals(ReadingState(), reading.read(book.copy(size = 52L)))
        assertEquals(ReadingState(), reading.read(book.copy(modifiedAtMillis = 102L)))
        connections.delete("nas")
        reading.save(book, saved)
        assertEquals(ReadingState(), reading.read(book))
        assertEquals(12, reading.read(local).location.offset)
    }

    @Test
    fun text_reading_settings_persist_and_reset_by_mode_without_affecting_other_preferences() = runBlocking {
        database.appPreferenceDao().put(AppPreferenceEntity(DisplaySettingsRepository.FONT_SCALE_KEY, "1.15"))
        val repository = TextSettingsRepository(database)
        assertEquals(TextReadingSettings.Default, repository.read())

        val novel = NovelReadingSettings(fontSp = 28, lineHeightPercent = 175, paragraphGapDp = 12, widthPercent = 80, doublePage = false, paper = NovelPaper.Night)
        val code = CodeReadingSettings(fontSp = 22, wrapLines = false)
        val plain = PlainReadingSettings(fontSp = 25, showLineNumbers = true)
        repository.saveNovel(novel)
        repository.saveCode(code)
        repository.savePlain(plain)
        assertEquals(TextReadingSettings(novel, code, plain), TextSettingsRepository(database).settings.first())

        repository.resetCode()
        assertEquals(TextReadingSettings(novel, CodeReadingSettings.Default, plain), repository.read())

        repository.resetNovel()
        assertEquals(TextReadingSettings(NovelReadingSettings.Default, CodeReadingSettings.Default, plain), repository.read())

        repository.resetPlain()
        assertEquals(TextReadingSettings.Default, repository.read())

        repository.save(TextReadingSettings(novel, code, plain))
        repository.resetAll()
        assertEquals(TextReadingSettings.Default, repository.read())
        assertEquals("1.15", database.appPreferenceDao().observeValue(DisplaySettingsRepository.FONT_SCALE_KEY).first())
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
    fun open_history_keeps_200_distinct_paths_and_clears_independently_of_resume() = runBlocking {
        val repository = FileOpenHistoryRepository(database)
        fun clip(folder: Int) = FileItem(
            "clip.mp4", FileHandle("local", SourceKind.Local, "$folder/clip.mp4"), FileKind.Video, 500L, 42L,
        )
        repeat(201) { repository.record(clip(it), "Local", it.toLong()) }
        repository.record(clip(1), "Local", 201L)
        val positions = VideoPlaybackPositionRepository(database)
        positions.save(clip(1), 15_000L, 60_000L)
        val records = repository.entries.first()
        assertEquals((201L downTo 2L).toList(), records.map { it.entry.openedAtMillis })
        assertEquals(200, records.map { it.entry.path }.distinct().size)
        assertEquals(15_000L, records.first().positionMs)
        assertEquals(60_000L, records.first().durationMs)
        assertTrue(records.drop(1).all { it.positionMs == null })
        val settings = PlaybackSettingsRepository(database)
        settings.setRememberVideoPosition(false)
        assertNull(repository.entries.first().first().positionMs)
        settings.setRememberVideoPosition(true)
        repository.record(clip(1).copy(size = 501L), "Local", 202L)
        assertNull(repository.entries.first().first().positionMs)
        repository.clear()
        assertTrue(repository.entries.first().isEmpty())
        assertEquals(15_000L, positions.positionFor(clip(1)))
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

    @Test
    fun shortcut_settings_persist_handle_same_scope_conflicts_and_reset_atomically() = runBlocking {
        val shortcuts = ShortcutSettingsRepository(database)
        val snapshot = AppPreferencesSnapshotRepository(database)
        database.appPreferenceDao().put(AppPreferenceEntity(DisplaySettingsRepository.FONT_SCALE_KEY, "1.15"))

        assertEquals(ShortcutBindings.Default, shortcuts.bindings.first())
        assertEquals(ShortcutBindings.Default, snapshot.startupPreferences.first().shortcuts)

        assertEquals(
            ShortcutBindResult.Saved,
            shortcuts.bind(ShortcutAction.BrowserMenu, KeyEvent.KEYCODE_F3),
        )
        assertEquals(KeyEvent.KEYCODE_F3, snapshot.startupPreferences.first().shortcuts.keyCode(ShortcutAction.BrowserMenu))

        // 同作用域冲突且双方均允许互换时支持事务性互换
        val rejectBrowser = shortcuts.bind(ShortcutAction.BrowserHome, KeyEvent.KEYCODE_F3, ShortcutConflictResolution.Reject)
        assertEquals(ShortcutBindResult.Conflict(ShortcutAction.BrowserMenu, canSwap = true), rejectBrowser)
        assertEquals(
            ShortcutBindResult.Saved,
            shortcuts.bind(ShortcutAction.BrowserHome, KeyEvent.KEYCODE_F3, ShortcutConflictResolution.Swap),
        )
        val afterSwap = shortcuts.bindings.first()
        assertEquals(KeyEvent.KEYCODE_F3, afterSwap.keyCode(ShortcutAction.BrowserHome))
        assertEquals(KeyEvent.KEYCODE_MOVE_HOME, afterSwap.keyCode(ShortcutAction.BrowserMenu))

        // 不可接收方向键的目标发生冲突时不允许互换，仅支持覆盖并清空原绑定
        val rejectVideo = shortcuts.bind(ShortcutAction.VideoScreenshot, KeyEvent.KEYCODE_MENU, ShortcutConflictResolution.Reject)
        assertEquals(ShortcutBindResult.Conflict(ShortcutAction.VideoEpisodes, canSwap = false), rejectVideo)
        assertEquals(
            ShortcutBindResult.Conflict(ShortcutAction.VideoEpisodes, canSwap = false),
            shortcuts.bind(ShortcutAction.VideoScreenshot, KeyEvent.KEYCODE_MENU, ShortcutConflictResolution.Swap),
        )
        assertEquals(
            ShortcutBindResult.Saved,
            shortcuts.bind(ShortcutAction.VideoScreenshot, KeyEvent.KEYCODE_MENU, ShortcutConflictResolution.ReplaceAndClearConflict),
        )
        val afterReplace = shortcuts.bindings.first()
        assertEquals(KeyEvent.KEYCODE_MENU, afterReplace.keyCode(ShortcutAction.VideoScreenshot))
        assertNull(afterReplace.keyCode(ShortcutAction.VideoEpisodes))

        // 恢复默认时若原默认键已被占用，同样先报告冲突再通过覆盖清理冲突方
        assertEquals(
            ShortcutBindResult.Conflict(ShortcutAction.VideoScreenshot, canSwap = false),
            shortcuts.reset(ShortcutAction.VideoEpisodes, ShortcutConflictResolution.Reject),
        )
        assertEquals(
            ShortcutBindResult.Saved,
            shortcuts.reset(ShortcutAction.VideoEpisodes, ShortcutConflictResolution.ReplaceAndClearConflict),
        )
        val afterEpisodeReset = shortcuts.bindings.first()
        assertEquals(KeyEvent.KEYCODE_MENU, afterEpisodeReset.keyCode(ShortcutAction.VideoEpisodes))
        assertNull(afterEpisodeReset.keyCode(ShortcutAction.VideoScreenshot))

        shortcuts.clear(ShortcutAction.BrowserHome)
        assertNull(shortcuts.bindings.first().keyCode(ShortcutAction.BrowserHome))

        // 全部恢复默认仅删除 shortcut: 前缀行，保留其他应用偏好
        shortcuts.resetAll()
        assertEquals(ShortcutBindings.Default, shortcuts.bindings.first())
        assertEquals(1.15f, snapshot.startupPreferences.first().fontScale, 0.001f)
    }

    @Test
    fun image_preload_count_defaults_to_6_clamps_range_and_resets_cleanly() = runBlocking {
        database.appPreferenceDao().put(AppPreferenceEntity(DisplaySettingsRepository.FONT_SCALE_KEY, "1.1"))
        val repository = ImageSettingsRepository(database)
        val snapshot = AppPreferencesSnapshotRepository(database)

        assertEquals(6, repository.preloadCount.first())
        assertEquals(6, snapshot.startupPreferences.first().imagePreloadCount)

        repository.setPreloadCount(0)
        assertEquals(0, repository.preloadCount.first())
        assertEquals(0, snapshot.startupPreferences.first().imagePreloadCount)

        repository.setPreloadCount(99)
        assertEquals(20, repository.preloadCount.first())

        database.appPreferenceDao().put(AppPreferenceEntity(ImageSettingsRepository.PRELOAD_COUNT_KEY, "invalid"))
        assertEquals(6, repository.preloadCount.first())

        repository.setPreloadCount(12)
        assertEquals(12, repository.preloadCount.first())
        repository.resetPreloadCount()
        assertEquals(6, repository.preloadCount.first())
        assertEquals(1.1f, snapshot.startupPreferences.first().fontScale, 0.001f)
    }

    @Test
    fun deleting_connection_clears_browser_download_directory_for_that_source_only() = runBlocking {
        val connections = SmbConnectionRepository(database)
        val info = SmbConnectionInfo("nas", "NAS", "192.168.1.2", share = "media", username = "guest", password = "")
        connections.save(info)
        connections.save(info.copy(id = "nas-2"))

        val plugins = PluginRepository(database)
        plugins.enable(PluginRepository.BROWSER_ID, true)
        val browserRepo = WebBrowserRepository(database)
        val folder = ScreenshotDirectory("smb:nas-2", "Downloads/Browser")
        browserRepo.setDownloadDirectory(folder)

        connections.delete("nas")
        assertEquals(folder, browserRepo.options.first().downloadDirectory)

        connections.delete("nas-2")
        assertNull(browserRepo.options.first().downloadDirectory)

        val localDir = ScreenshotDirectory("local", "Download")
        browserRepo.setDownloadDirectory(localDir)
        assertEquals(localDir, browserRepo.options.first().downloadDirectory)
    }
}
