package com.github.gbandszxc.lunariafiles.data.persistence

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * 全局图片浏览预加载配置仓库，复用 `app_preferences` 存储预加载张数（0 表示关闭）。
 */
internal class ImageSettingsRepository(database: AppDatabase) {
    constructor(context: Context) : this(AppDatabaseProvider.get(context))

    private val preferences = database.appPreferenceDao()

    val preloadCount: Flow<Int> = preferences.observeValue(PRELOAD_COUNT_KEY)
        .map(::parsePreloadCount)
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    suspend fun setPreloadCount(count: Int) {
        preferences.put(AppPreferenceEntity(PRELOAD_COUNT_KEY, normalizePreloadCount(count).toString()))
    }

    suspend fun resetPreloadCount() {
        preferences.delete(PRELOAD_COUNT_KEY)
    }

    companion object {
        internal const val PRELOAD_COUNT_KEY = "image_preload_count"
        const val DEFAULT_PRELOAD_COUNT = 6
        val PRELOAD_COUNT_RANGE = 0..20

        internal fun normalizePreloadCount(value: Int): Int = value.coerceIn(PRELOAD_COUNT_RANGE)

        internal fun parsePreloadCount(value: String?): Int =
            value?.toIntOrNull()?.coerceIn(PRELOAD_COUNT_RANGE) ?: DEFAULT_PRELOAD_COUNT
    }
}
