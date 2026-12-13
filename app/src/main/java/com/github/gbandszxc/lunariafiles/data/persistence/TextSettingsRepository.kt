package com.github.gbandszxc.lunariafiles.data.persistence

import android.content.Context
import androidx.room.withTransaction
import com.github.gbandszxc.lunariafiles.data.CodeReadingSettings
import com.github.gbandszxc.lunariafiles.data.NovelPaper
import com.github.gbandszxc.lunariafiles.data.NovelReadingSettings
import com.github.gbandszxc.lunariafiles.data.PlainReadingSettings
import com.github.gbandszxc.lunariafiles.data.TextReadingSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * 全局文本阅读设置仓库，按小说、代码和纯文本分前缀复用 `app_preferences`，
 * 支持单模式或全部设置的原子重置，并在阅读页与应用设置页间实时同步。
 */
internal class TextSettingsRepository(private val database: AppDatabase) {
    constructor(context: Context) : this(AppDatabaseProvider.get(context))

    private val preferences = database.appPreferenceDao()

    val settings: Flow<TextReadingSettings> = preferences.observeAll()
        .map { entries -> parseSettings(entries.associate { it.key to it.value }) }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    suspend fun read(): TextReadingSettings = withContext(Dispatchers.IO) {
        parseSettings(preferences.all().associate { it.key to it.value })
    }

    suspend fun saveNovel(novel: NovelReadingSettings) {
        database.withTransaction {
            writeNovel(novel)
        }
    }

    suspend fun saveCode(code: CodeReadingSettings) {
        database.withTransaction {
            writeCode(code)
        }
    }

    suspend fun savePlain(plain: PlainReadingSettings) {
        database.withTransaction {
            writePlain(plain)
        }
    }

    suspend fun save(settings: TextReadingSettings) {
        database.withTransaction {
            writeNovel(settings.novel)
            writeCode(settings.code)
            writePlain(settings.plain)
        }
    }

    suspend fun resetNovel() {
        database.withTransaction {
            preferences.deleteByKeyPrefix(KEY_PREFIX_NOVEL)
        }
    }

    suspend fun resetCode() {
        database.withTransaction {
            preferences.deleteByKeyPrefix(KEY_PREFIX_CODE)
        }
    }

    suspend fun resetPlain() {
        database.withTransaction {
            preferences.deleteByKeyPrefix(KEY_PREFIX_PLAIN)
        }
    }

    suspend fun resetAll() {
        database.withTransaction {
            preferences.deleteByKeyPrefix(KEY_PREFIX)
        }
    }

    private suspend fun writeNovel(novel: NovelReadingSettings) {
        val normalized = novel.normalized()
        preferences.put(AppPreferenceEntity(NOVEL_FONT_SP, normalized.fontSp.toString()))
        preferences.put(AppPreferenceEntity(NOVEL_LINE_HEIGHT, normalized.lineHeightPercent.toString()))
        preferences.put(AppPreferenceEntity(NOVEL_PARAGRAPH_GAP, normalized.paragraphGapDp.toString()))
        preferences.put(AppPreferenceEntity(NOVEL_WIDTH_PERCENT, normalized.widthPercent.toString()))
        preferences.put(AppPreferenceEntity(NOVEL_DOUBLE_PAGE, normalized.doublePage.toString()))
        preferences.put(AppPreferenceEntity(NOVEL_PAPER, normalized.paper.name))
    }

    private suspend fun writeCode(code: CodeReadingSettings) {
        val normalized = code.normalized()
        preferences.put(AppPreferenceEntity(CODE_FONT_SP, normalized.fontSp.toString()))
        preferences.put(AppPreferenceEntity(CODE_WRAP, normalized.wrapLines.toString()))
    }

    private suspend fun writePlain(plain: PlainReadingSettings) {
        val normalized = plain.normalized()
        preferences.put(AppPreferenceEntity(PLAIN_FONT_SP, normalized.fontSp.toString()))
        preferences.put(AppPreferenceEntity(PLAIN_LINE_NUMBERS, normalized.showLineNumbers.toString()))
    }

    companion object {
        const val KEY_PREFIX = "text_reading_"
        const val KEY_PREFIX_NOVEL = "${KEY_PREFIX}novel_"
        const val KEY_PREFIX_CODE = "${KEY_PREFIX}code_"
        const val KEY_PREFIX_PLAIN = "${KEY_PREFIX}plain_"

        internal const val NOVEL_FONT_SP = "${KEY_PREFIX_NOVEL}font_sp"
        internal const val NOVEL_LINE_HEIGHT = "${KEY_PREFIX_NOVEL}line_height"
        internal const val NOVEL_PARAGRAPH_GAP = "${KEY_PREFIX_NOVEL}paragraph_gap"
        internal const val NOVEL_WIDTH_PERCENT = "${KEY_PREFIX_NOVEL}width_percent"
        internal const val NOVEL_DOUBLE_PAGE = "${KEY_PREFIX_NOVEL}double_page"
        internal const val NOVEL_PAPER = "${KEY_PREFIX_NOVEL}paper"

        internal const val CODE_FONT_SP = "${KEY_PREFIX_CODE}font_sp"
        internal const val CODE_WRAP = "${KEY_PREFIX_CODE}wrap"

        internal const val PLAIN_FONT_SP = "${KEY_PREFIX_PLAIN}font_sp"
        internal const val PLAIN_LINE_NUMBERS = "${KEY_PREFIX_PLAIN}line_numbers"

        internal fun parseSettings(values: Map<String, String>): TextReadingSettings {
            val novelDefault = NovelReadingSettings.Default
            val codeDefault = CodeReadingSettings.Default
            val plainDefault = PlainReadingSettings.Default
            return TextReadingSettings(
                novel = NovelReadingSettings(
                    fontSp = values[NOVEL_FONT_SP]?.toIntOrNull() ?: novelDefault.fontSp,
                    lineHeightPercent = values[NOVEL_LINE_HEIGHT]?.toIntOrNull() ?: novelDefault.lineHeightPercent,
                    paragraphGapDp = values[NOVEL_PARAGRAPH_GAP]?.toIntOrNull() ?: novelDefault.paragraphGapDp,
                    widthPercent = values[NOVEL_WIDTH_PERCENT]?.toIntOrNull() ?: novelDefault.widthPercent,
                    doublePage = values[NOVEL_DOUBLE_PAGE]?.toBooleanStrictOrNull() ?: novelDefault.doublePage,
                    paper = NovelPaper.entries.firstOrNull { it.name == values[NOVEL_PAPER] } ?: novelDefault.paper,
                ),
                code = CodeReadingSettings(
                    fontSp = values[CODE_FONT_SP]?.toIntOrNull() ?: codeDefault.fontSp,
                    wrapLines = values[CODE_WRAP]?.toBooleanStrictOrNull() ?: codeDefault.wrapLines,
                ),
                plain = PlainReadingSettings(
                    fontSp = values[PLAIN_FONT_SP]?.toIntOrNull() ?: plainDefault.fontSp,
                    showLineNumbers = values[PLAIN_LINE_NUMBERS]?.toBooleanStrictOrNull() ?: plainDefault.showLineNumbers,
                ),
            ).normalized()
        }
    }
}
