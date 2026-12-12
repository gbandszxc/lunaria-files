package com.github.gbandszxc.lunariafiles.data.persistence

import android.content.Context
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

internal enum class AudioSleepAction(val storageValue: String, val label: String) {
    Stop("stop", "停止播放"),
    Exit("exit", "停止并退出"),
    ScreenOff("screen_off", "退出并息屏"),
}

internal data class LyricStyle(val fontSp: Int, val lineHeightPercent: Int) {
    fun normalized() = LyricStyle(fontSp.coerceIn(fontRange), lineHeightPercent.coerceIn(lineHeightRange))

    companion object {
        val fontRange = 14..56
        val lineHeightRange = 100..300
    }
}

internal data class AudioPreferences(
    val panel: LyricStyle = LyricStyle(24, 120),
    val fullscreen: LyricStyle = LyricStyle(32, 150),
    val keepScreenOn: Boolean = true,
    val customMinutes: Int = 30,
    val sleepAction: AudioSleepAction = AudioSleepAction.Stop,
)

/** 播放版面和定时分别提交，调节歌词时不会覆盖正在使用的定时设置。 */
internal class AudioPreferencesRepository(private val database: AppDatabase) {
    constructor(context: Context) : this(AppDatabaseProvider.get(context))

    private val preferences = database.appPreferenceDao()

    val settings: Flow<AudioPreferences> = preferences.observeAll().map { entries ->
        val values = entries.associate { it.key to it.value }
        val defaults = AudioPreferences()
        fun readStyle(fontKey: String, heightKey: String, fallback: LyricStyle) = LyricStyle(
            values[fontKey]?.toIntOrNull() ?: fallback.fontSp,
            values[heightKey]?.toIntOrNull() ?: fallback.lineHeightPercent,
        ).normalized()
        AudioPreferences(
            panel = readStyle(PANEL_FONT, PANEL_HEIGHT, defaults.panel),
            fullscreen = readStyle(FULL_FONT, FULL_HEIGHT, defaults.fullscreen),
            keepScreenOn = values[KEEP_SCREEN]?.toBooleanStrictOrNull() ?: defaults.keepScreenOn,
            customMinutes = values[CUSTOM_MINUTES]?.toIntOrNull()?.takeIf { it in 1..1439 } ?: defaults.customMinutes,
            sleepAction = AudioSleepAction.entries.firstOrNull { it.storageValue == values[SLEEP_ACTION] }
                ?: defaults.sleepAction,
        )
    }.distinctUntilChanged()

    suspend fun saveDisplay(settings: AudioPreferences) {
        val panel = settings.panel.normalized()
        val fullscreen = settings.fullscreen.normalized()
        database.withTransaction {
            preferences.put(AppPreferenceEntity(PANEL_FONT, panel.fontSp.toString()))
            preferences.put(AppPreferenceEntity(PANEL_HEIGHT, panel.lineHeightPercent.toString()))
            preferences.put(AppPreferenceEntity(FULL_FONT, fullscreen.fontSp.toString()))
            preferences.put(AppPreferenceEntity(FULL_HEIGHT, fullscreen.lineHeightPercent.toString()))
            preferences.put(AppPreferenceEntity(KEEP_SCREEN, settings.keepScreenOn.toString()))
        }
    }

    suspend fun saveTimer(action: AudioSleepAction, customMinutes: Int?) {
        require(customMinutes == null || customMinutes in 1..1439)
        database.withTransaction {
            preferences.put(AppPreferenceEntity(SLEEP_ACTION, action.storageValue))
            if (customMinutes != null) {
                preferences.put(AppPreferenceEntity(CUSTOM_MINUTES, customMinutes.toString()))
            }
        }
    }

    private companion object {
        const val PANEL_FONT = "audio_panel_font"
        const val PANEL_HEIGHT = "audio_panel_line_height"
        const val FULL_FONT = "audio_fullscreen_font"
        const val FULL_HEIGHT = "audio_fullscreen_line_height"
        const val KEEP_SCREEN = "audio_keep_screen_on"
        const val CUSTOM_MINUTES = "audio_timer_custom_minutes"
        const val SLEEP_ACTION = "audio_timer_action"
    }
}
