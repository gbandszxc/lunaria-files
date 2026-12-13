package com.github.gbandszxc.lunariafiles.data.persistence

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.net.URLEncoder
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WebBrowserRepositoryTest {
    private lateinit var database: AppDatabase
    private lateinit var repository: WebBrowserRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java,
        ).allowMainThreadQueries().build()
        repository = WebBrowserRepository(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun bookmarks_toggle_edit_title_keeps_sort_order_and_remove() = runBlocking {
        assertFalse(repository.toggleBookmark("   ", "无效书签"))
        assertTrue(repository.bookmarks.first().isEmpty())

        assertTrue(repository.toggleBookmark("https://one.example/page", "站点一"))
        assertTrue(repository.isBookmarked("https://one.example/page").first())

        repository.saveBookmark("https://two.example/news", "站点二")
        repository.saveBookmark("https://three.example/docs", "   ")

        val beforeEdit = repository.bookmarks.first()
        assertEquals(
            listOf("https://one.example/page", "https://two.example/news", "https://three.example/docs"),
            beforeEdit.map { it.url },
        )
        assertEquals(listOf(0, 1, 2), beforeEdit.map { it.sortOrder })
        assertEquals("https://three.example/docs", beforeEdit[2].title)

        val originalTwo = beforeEdit[1]
        repository.saveBookmark("https://two.example/news", "站点二（更新）")

        val afterEdit = repository.bookmarks.first()
        assertEquals(beforeEdit.map { it.url }, afterEdit.map { it.url })
        assertEquals(originalTwo.sortOrder, afterEdit[1].sortOrder)
        assertEquals(originalTwo.createdAtMillis, afterEdit[1].createdAtMillis)
        assertEquals("站点二（更新）", afterEdit[1].title)

        assertFalse(repository.toggleBookmark("https://one.example/page", "站点一"))
        assertFalse(repository.isBookmarked("https://one.example/page").first())

        repository.removeBookmark("https://two.example/news")
        assertEquals(listOf("https://three.example/docs"), repository.bookmarks.first().map { it.url })
    }

    @Test
    fun history_ignores_special_urls_tracks_visits_and_trims_to_max_count() = runBlocking {
        repository.recordHistory("about:blank", "空白页", visitedAtMillis = 100L)
        repository.recordHistory("http://127.0.0.1:8080/token/index.html", "本地代理", visitedAtMillis = 200L)
        repository.recordHistory("http://localhost:3000/", "本地端口", visitedAtMillis = 300L)
        assertTrue(repository.history.first().isEmpty())

        val trackedUrl = "https://example.com/guide"
        repository.recordHistory(trackedUrl, "使用指南", visitedAtMillis = 1_000L)
        var entry = repository.history.first().single()
        assertEquals(1, entry.visitCount)
        assertEquals(1_000L, entry.visitedAtMillis)
        assertEquals("使用指南", entry.title)

        repository.recordHistory(trackedUrl, "", visitedAtMillis = 2_000L)
        entry = repository.history.first().single()
        assertEquals(2, entry.visitCount)
        assertEquals(2_000L, entry.visitedAtMillis)
        assertEquals("使用指南", entry.title)

        repository.recordHistory(trackedUrl, "最新指南", visitedAtMillis = 3_000L)
        entry = repository.history.first().single()
        assertEquals(3, entry.visitCount)
        assertEquals(3_000L, entry.visitedAtMillis)
        assertEquals("最新指南", entry.title)

        repository.clearHistory()
        assertTrue(repository.history.first().isEmpty())

        val totalToInsert = WebBrowserRepository.MAX_HISTORY_COUNT + 5
        for (i in 1..totalToInsert) {
            repository.recordHistory(
                url = "https://history.example/$i",
                title = "页面 $i",
                visitedAtMillis = 10_000L + i,
            )
        }

        val retained = repository.history.first()
        assertEquals(WebBrowserRepository.MAX_HISTORY_COUNT, retained.size)
        assertEquals("https://history.example/$totalToInsert", retained.first().url)
        assertEquals("https://history.example/6", retained.last().url)
        val retainedUrls = retained.map { it.url }.toSet()
        for (trimmedIndex in 1..5) {
            assertFalse("https://history.example/$trimmedIndex" in retainedUrls)
        }

        repository.deleteHistory("https://history.example/$totalToInsert")
        val afterSingleDelete = repository.history.first()
        assertEquals(WebBrowserRepository.MAX_HISTORY_COUNT - 1, afterSingleDelete.size)
        assertEquals("https://history.example/${totalToInsert - 1}", afterSingleDelete.first().url)

        repository.clearHistory()
        assertTrue(repository.history.first().isEmpty())
    }

    @Test
    fun site_preferences_normalize_host_clamp_zoom_and_clear_single_host() = runBlocking {
        repository.saveSitePreference(
            WebSitePreferenceEntity(
                host = "Example.COM",
                userAgent = BrowserUserAgent.Tv.storageValue,
                zoomPercent = 280,
                navMode = BrowserNavMode.SpatialFocus.storageValue,
                adBlockEnabled = false,
            ),
        )
        repository.saveSitePreference(
            WebSitePreferenceEntity(
                host = "Sub.Example.ORG",
                zoomPercent = 30,
            ),
        )

        val upperLookup = repository.sitePreferenceFor("EXAMPLE.com")
        val flowLookup = repository.observeSitePreference("example.com").first()
        assertNotNull(upperLookup)
        assertEquals(upperLookup, flowLookup)
        assertEquals("example.com", upperLookup!!.host)
        assertEquals(BrowserPluginOptions.ZOOM_RANGE.last, upperLookup.zoomPercent)
        assertEquals(BrowserUserAgent.Tv.storageValue, upperLookup.userAgent)
        assertEquals(BrowserNavMode.SpatialFocus.storageValue, upperLookup.navMode)
        assertEquals(false, upperLookup.adBlockEnabled)
        assertTrue(upperLookup.updatedAtMillis > 0L)

        val clampedLow = repository.sitePreferenceFor("sub.example.org")
        assertNotNull(clampedLow)
        assertEquals(BrowserPluginOptions.ZOOM_RANGE.first, clampedLow!!.zoomPercent)

        repository.clearSitePreference("EXAMPLE.COM")
        assertNull(repository.sitePreferenceFor("example.com"))
        assertNotNull(repository.sitePreferenceFor("sub.example.org"))
    }

    @Test
    fun build_navigate_target_handles_urls_ports_domains_and_chinese_search() {
        assertEquals("about:blank", WebBrowserRepository.buildNavigateTarget("   ", BrowserSearchEngine.Bing))
        assertEquals(
            "https://lunaria.example/watch?id=42",
            WebBrowserRepository.buildNavigateTarget("  https://lunaria.example/watch?id=42  ", BrowserSearchEngine.Bing),
        )
        assertEquals(
            "http://plain.example/test",
            WebBrowserRepository.buildNavigateTarget("http://plain.example/test", BrowserSearchEngine.Bing),
        )
        assertEquals(
            "about:blank",
            WebBrowserRepository.buildNavigateTarget("about:blank", BrowserSearchEngine.Bing),
        )

        assertEquals(
            "http://192.168.1.50:8080",
            WebBrowserRepository.buildNavigateTarget("192.168.1.50:8080", BrowserSearchEngine.Bing),
        )
        assertEquals(
            "http://localhost:3000",
            WebBrowserRepository.buildNavigateTarget("localhost:3000", BrowserSearchEngine.Bing),
        )
        assertEquals(
            "https://example.com/a",
            WebBrowserRepository.buildNavigateTarget("example.com/a", BrowserSearchEngine.Bing),
        )

        val query = "电视浏览器 测试"
        val encoded = URLEncoder.encode(query, "UTF-8")
        assertEquals(
            "https://www.bing.com/search?q=$encoded",
            WebBrowserRepository.buildNavigateTarget(query, BrowserSearchEngine.Bing),
        )
        assertEquals(
            "https://www.baidu.com/s?wd=$encoded",
            WebBrowserRepository.buildNavigateTarget(query, BrowserSearchEngine.Baidu),
        )
    }
}
