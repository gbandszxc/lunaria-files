package com.github.gbandszxc.lunariafiles.data.persistence

import android.content.Context
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.net.URLEncoder
import java.util.Locale

@Entity(tableName = "web_bookmarks")
data class WebBookmarkEntity(
    @PrimaryKey val url: String,
    val title: String,
    val createdAtMillis: Long,
    val sortOrder: Int = 0,
)

@Entity(tableName = "web_history")
data class WebHistoryEntity(
    @PrimaryKey val url: String,
    val title: String,
    val visitedAtMillis: Long,
    val visitCount: Int = 1,
)

@Entity(tableName = "web_site_preferences")
data class WebSitePreferenceEntity(
    @PrimaryKey val host: String,
    val userAgent: String? = null,
    val zoomPercent: Int? = null,
    val navMode: String? = null,
    val adBlockEnabled: Boolean? = null,
    val updatedAtMillis: Long = 0L,
)

@Dao
interface WebBrowserDao {
    @Query("SELECT * FROM web_bookmarks ORDER BY sortOrder ASC, createdAtMillis DESC")
    fun observeBookmarks(): Flow<List<WebBookmarkEntity>>

    @Query("SELECT * FROM web_bookmarks ORDER BY sortOrder ASC, createdAtMillis DESC")
    suspend fun allBookmarks(): List<WebBookmarkEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM web_bookmarks WHERE url = :url)")
    fun isBookmarked(url: String): Flow<Boolean>

    @Query("SELECT EXISTS(SELECT 1 FROM web_bookmarks WHERE url = :url)")
    suspend fun existsBookmark(url: String): Boolean

    @Query("SELECT MAX(sortOrder) FROM web_bookmarks")
    suspend fun maxBookmarkSortOrder(): Int?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBookmark(bookmark: WebBookmarkEntity)

    @Query("DELETE FROM web_bookmarks WHERE url = :url")
    suspend fun deleteBookmark(url: String)

    @Query("SELECT * FROM web_history ORDER BY visitedAtMillis DESC")
    fun observeHistory(): Flow<List<WebHistoryEntity>>

    @Query("SELECT * FROM web_history WHERE url = :url LIMIT 1")
    suspend fun findHistory(url: String): WebHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHistory(entry: WebHistoryEntity)

    @Query(
        "DELETE FROM web_history WHERE url NOT IN " +
            "(SELECT url FROM web_history ORDER BY visitedAtMillis DESC LIMIT :limit)",
    )
    suspend fun trimHistory(limit: Int)

    @Query("DELETE FROM web_history WHERE url = :url")
    suspend fun deleteHistory(url: String)

    @Query("DELETE FROM web_history")
    suspend fun clearHistory()

    @Query("SELECT * FROM web_site_preferences ORDER BY updatedAtMillis DESC")
    fun observeSitePreferences(): Flow<List<WebSitePreferenceEntity>>

    @Query("SELECT * FROM web_site_preferences WHERE host = :host LIMIT 1")
    fun observeSitePreference(host: String): Flow<WebSitePreferenceEntity?>

    @Query("SELECT * FROM web_site_preferences WHERE host = :host LIMIT 1")
    suspend fun sitePreferenceFor(host: String): WebSitePreferenceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSitePreference(preference: WebSitePreferenceEntity)

    @Query("DELETE FROM web_site_preferences WHERE host = :host")
    suspend fun deleteSitePreference(host: String)
}

enum class BrowserNavMode(val storageValue: String, val label: String) {
    MagneticCursor("cursor", "磁吸光标"),
    SpatialFocus("focus", "焦点跳跃"),
    ScrollReader("scroll", "滚屏阅读");

    companion object {
        fun fromStorage(raw: String?): BrowserNavMode =
            entries.firstOrNull { it.storageValue == raw } ?: MagneticCursor
    }
}

enum class BrowserUserAgent(val storageValue: String, val label: String) {
    Desktop("desktop", "桌面浏览器"),
    Mobile("mobile", "移动浏览器"),
    Tv("tv", "电视浏览器");

    companion object {
        fun fromStorage(raw: String?): BrowserUserAgent =
            entries.firstOrNull { it.storageValue == raw } ?: Desktop
    }
}

enum class BrowserSearchEngine(val storageValue: String, val label: String, val searchUrlTemplate: String) {
    Bing("bing", "Bing", "https://www.bing.com/search?q=%s"),
    Baidu("baidu", "百度", "https://www.baidu.com/s?wd=%s"),
    Google("google", "Google", "https://www.google.com/search?q=%s"),
    DuckDuckGo("duckduckgo", "DuckDuckGo", "https://duckduckgo.com/?q=%s");

    companion object {
        fun fromStorage(raw: String?): BrowserSearchEngine =
            entries.firstOrNull { it.storageValue == raw } ?: Bing
    }
}

internal data class BrowserPluginOptions(
    val showTopBarEntry: Boolean = false,
    val showLauncherIcon: Boolean = false,
    val defaultNavMode: BrowserNavMode = BrowserNavMode.MagneticCursor,
    val defaultUserAgent: BrowserUserAgent = BrowserUserAgent.Desktop,
    val adBlockEnabled: Boolean = true,
    val defaultZoomPercent: Int = DEFAULT_ZOOM_PERCENT,
    val searchEngine: BrowserSearchEngine = BrowserSearchEngine.Bing,
    val videoSniffEnabled: Boolean = true,
    val downloadDirectory: ScreenshotDirectory? = null,
) {
    companion object {
        const val DEFAULT_ZOOM_PERCENT = 100
        val ZOOM_RANGE = 75..200

        fun fromMap(values: Map<String, String>): BrowserPluginOptions = BrowserPluginOptions(
            showTopBarEntry = values[WebBrowserRepository.KEY_SHOW_TOP_BAR_ENTRY] == "true",
            showLauncherIcon = values[WebBrowserRepository.KEY_SHOW_LAUNCHER_ICON] == "true",
            defaultNavMode = BrowserNavMode.fromStorage(values[WebBrowserRepository.KEY_NAV_MODE]),
            defaultUserAgent = BrowserUserAgent.fromStorage(values[WebBrowserRepository.KEY_USER_AGENT]),
            adBlockEnabled = values[WebBrowserRepository.KEY_AD_BLOCK] != "false",
            defaultZoomPercent = values[WebBrowserRepository.KEY_PAGE_ZOOM]
                ?.toIntOrNull()
                ?.coerceIn(ZOOM_RANGE)
                ?: DEFAULT_ZOOM_PERCENT,
            searchEngine = BrowserSearchEngine.fromStorage(values[WebBrowserRepository.KEY_SEARCH_ENGINE]),
            videoSniffEnabled = values[WebBrowserRepository.KEY_VIDEO_SNIFF] != "false",
            downloadDirectory = parseDirectory(values[WebBrowserRepository.DOWNLOAD_DIRECTORY_KEY]),
        )

        internal fun parseDirectory(raw: String?): ScreenshotDirectory? =
            raw?.takeIf { '/' in it }?.let {
                ScreenshotDirectory(it.substringBefore('/'), it.substringAfter('/'))
            }

        internal fun serializeDirectory(directory: ScreenshotDirectory): String =
            "${directory.sourceKey}/${directory.path}"
    }
}

class WebBrowserRepository internal constructor(private val db: AppDatabase) {
    constructor(context: Context) : this(AppDatabaseProvider.get(context))

    private val dao = db.webBrowserDao()
    private val plugins = PluginRepository(db)

    val pluginEnabled: Flow<Boolean> = plugins.observeEnabled(PluginRepository.BROWSER_ID)

    internal val options: Flow<BrowserPluginOptions> =
        plugins.options(PluginRepository.BROWSER_ID).map(BrowserPluginOptions::fromMap)

    val bookmarks: Flow<List<WebBookmarkEntity>> = dao.observeBookmarks()
    val history: Flow<List<WebHistoryEntity>> = dao.observeHistory()
    val sitePreferences: Flow<List<WebSitePreferenceEntity>> = dao.observeSitePreferences()

    fun isBookmarked(url: String): Flow<Boolean> = dao.isBookmarked(url)

    fun observeSitePreference(host: String): Flow<WebSitePreferenceEntity?> =
        dao.observeSitePreference(host.lowercase(Locale.ROOT))

    suspend fun sitePreferenceFor(host: String): WebSitePreferenceEntity? =
        dao.sitePreferenceFor(host.lowercase(Locale.ROOT))

    suspend fun saveSitePreference(preference: WebSitePreferenceEntity) {
        val normalized = preference.copy(
            host = preference.host.lowercase(Locale.ROOT),
            zoomPercent = preference.zoomPercent?.coerceIn(BrowserPluginOptions.ZOOM_RANGE),
            updatedAtMillis = System.currentTimeMillis(),
        )
        dao.upsertSitePreference(normalized)
    }

    suspend fun clearSitePreference(host: String) {
        dao.deleteSitePreference(host.lowercase(Locale.ROOT))
    }

    suspend fun toggleBookmark(url: String, title: String): Boolean = db.withTransaction {
        val trimmedUrl = url.trim()
        if (trimmedUrl.isBlank()) return@withTransaction false
        if (dao.existsBookmark(trimmedUrl)) {
            dao.deleteBookmark(trimmedUrl)
            false
        } else {
            val nextOrder = (dao.maxBookmarkSortOrder() ?: -1) + 1
            dao.upsertBookmark(
                WebBookmarkEntity(
                    url = trimmedUrl,
                    title = title.trim().ifBlank { trimmedUrl },
                    createdAtMillis = System.currentTimeMillis(),
                    sortOrder = nextOrder,
                ),
            )
            true
        }
    }

    suspend fun saveBookmark(url: String, title: String) = db.withTransaction {
        val trimmedUrl = url.trim()
        if (trimmedUrl.isBlank()) return@withTransaction
        val existing = dao.allBookmarks().firstOrNull { it.url == trimmedUrl }
        val order = existing?.sortOrder ?: ((dao.maxBookmarkSortOrder() ?: -1) + 1)
        val created = existing?.createdAtMillis ?: System.currentTimeMillis()
        dao.upsertBookmark(
            WebBookmarkEntity(
                url = trimmedUrl,
                title = title.trim().ifBlank { trimmedUrl },
                createdAtMillis = created,
                sortOrder = order,
            ),
        )
    }

    suspend fun removeBookmark(url: String) {
        dao.deleteBookmark(url)
    }

    suspend fun recordHistory(
        url: String,
        title: String,
        visitedAtMillis: Long = System.currentTimeMillis(),
    ) {
        val trimmedUrl = url.trim()
        if (!shouldRecordUrl(trimmedUrl)) return
        db.withTransaction {
            val existing = dao.findHistory(trimmedUrl)
            val resolvedTitle = title.trim().ifBlank { existing?.title ?: trimmedUrl }
            dao.upsertHistory(
                WebHistoryEntity(
                    url = trimmedUrl,
                    title = resolvedTitle,
                    visitedAtMillis = visitedAtMillis,
                    visitCount = (existing?.visitCount ?: 0) + 1,
                ),
            )
            dao.trimHistory(MAX_HISTORY_COUNT)
        }
    }

    suspend fun deleteHistory(url: String) {
        dao.deleteHistory(url)
    }

    suspend fun clearHistory() {
        dao.clearHistory()
    }

    suspend fun setOption(key: String, value: String) {
        plugins.setOption(PluginRepository.BROWSER_ID, key, value)
    }

    internal suspend fun setDownloadDirectory(directory: ScreenshotDirectory?) {
        db.withTransaction {
            if (directory == null) {
                plugins.clearOption(PluginRepository.BROWSER_ID, DOWNLOAD_DIRECTORY_KEY)
            } else {
                require(
                    directory.sourceKey == "local" ||
                        (directory.sourceKey.startsWith("smb:") &&
                            db.smbConnectionDao().exists(directory.sourceKey.removePrefix("smb:"))),
                )
                plugins.setOption(
                    PluginRepository.BROWSER_ID,
                    DOWNLOAD_DIRECTORY_KEY,
                    BrowserPluginOptions.serializeDirectory(directory),
                )
            }
        }
    }

    companion object {
        const val KEY_SHOW_TOP_BAR_ENTRY = "show_top_bar_entry"
        const val KEY_SHOW_LAUNCHER_ICON = "show_launcher_icon"
        const val KEY_NAV_MODE = "nav_mode"
        const val KEY_USER_AGENT = "user_agent"
        const val KEY_AD_BLOCK = "ad_block"
        const val KEY_PAGE_ZOOM = "page_zoom"
        const val KEY_SEARCH_ENGINE = "search_engine"
        const val KEY_VIDEO_SNIFF = "video_sniff"
        const val DOWNLOAD_DIRECTORY_KEY = "download_directory"
        const val MAX_HISTORY_COUNT = 500

        internal fun shouldRecordUrl(url: String): Boolean {
            val lower = url.lowercase(Locale.ROOT)
            return (lower.startsWith("http://") || lower.startsWith("https://")) &&
                !lower.startsWith("http://127.0.0.1:") &&
                !lower.startsWith("http://localhost:")
        }

        internal fun buildNavigateTarget(raw: String, engine: BrowserSearchEngine): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return "about:blank"
            val lower = trimmed.lowercase(Locale.ROOT)
            if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("about:")) {
                return trimmed
            }
            if (' ' !in trimmed) {
                val hostPart = trimmed.substringBefore('/').substringBefore('?').substringBefore('#')
                val hostWithoutPort = hostPart.substringBefore(':')
                val isLocalHost = hostWithoutPort.equals("localhost", ignoreCase = true) ||
                    isPrivateOrLoopbackIp(hostWithoutPort)
                if (isLocalHost) return "http://$trimmed"
                if ('.' in hostWithoutPort && !hostWithoutPort.startsWith('.') && !hostWithoutPort.endsWith('.')) {
                    return "https://$trimmed"
                }
            }
            val encoded = URLEncoder.encode(trimmed, "UTF-8")
            return engine.searchUrlTemplate.replace("%s", encoded)
        }

        private fun isPrivateOrLoopbackIp(host: String): Boolean {
            val parts = host.split('.')
            if (parts.size != 4) return false
            val octets = parts.map { it.toIntOrNull() ?: return false }
            if (octets.any { it !in 0..255 }) return false
            return octets[0] == 127 ||
                octets[0] == 10 ||
                (octets[0] == 192 && octets[1] == 168) ||
                (octets[0] == 172 && octets[1] in 16..31)
        }
    }
}
