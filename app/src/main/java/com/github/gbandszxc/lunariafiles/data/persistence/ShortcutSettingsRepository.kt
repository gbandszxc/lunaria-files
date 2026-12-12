package com.github.gbandszxc.lunariafiles.data.persistence

import android.content.Context
import android.view.KeyEvent
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

enum class ShortcutScope(val title: String) {
    Browser("文件浏览"),
    Video("视频播放"),
    Image("图片预览"),
    Text("文本阅读"),
    Audio("音频播放"),
}

enum class ShortcutAction(
    val scope: ShortcutScope,
    val storageId: String,
    val title: String,
    val description: String,
    val defaultKeyCode: Int,
    val allowDpadDirection: Boolean = false,
    val defaultAliasKeyCode: Int? = null,
) {
    BrowserMenu(
        scope = ShortcutScope.Browser,
        storageId = "browser_menu",
        title = "快捷菜单 / 文件操作",
        description = "文件列表聚焦行时打开文件操作菜单，在其他浏览位置打开快捷菜单",
        defaultKeyCode = KeyEvent.KEYCODE_MENU,
    ),
    BrowserHome(
        scope = ShortcutScope.Browser,
        storageId = "browser_home",
        title = "回到列表顶部",
        description = "在目录列表或网格中聚焦第一项",
        defaultKeyCode = KeyEvent.KEYCODE_MOVE_HOME,
    ),
    BrowserPageUp(
        scope = ShortcutScope.Browser,
        storageId = "browser_page_up",
        title = "列表向上翻页",
        description = "目录浏览时按一页高度向上跳焦；保持默认时同时响应频道 + 键",
        defaultKeyCode = KeyEvent.KEYCODE_PAGE_UP,
        defaultAliasKeyCode = KeyEvent.KEYCODE_CHANNEL_UP,
    ),
    BrowserPageDown(
        scope = ShortcutScope.Browser,
        storageId = "browser_page_down",
        title = "列表向下翻页",
        description = "目录浏览时按一页高度向下跳焦；保持默认时同时响应频道 - 键",
        defaultKeyCode = KeyEvent.KEYCODE_PAGE_DOWN,
        defaultAliasKeyCode = KeyEvent.KEYCODE_CHANNEL_DOWN,
    ),
    VideoPlayPause(
        scope = ShortcutScope.Video,
        storageId = "video_play_pause",
        title = "播放 / 暂停",
        description = "控制栏隐藏时切换播放或暂停；保持默认时同时响应媒体播放 / 暂停键",
        defaultKeyCode = KeyEvent.KEYCODE_DPAD_UP,
        allowDpadDirection = true,
        defaultAliasKeyCode = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
    ),
    VideoScreenshot(
        scope = ShortcutScope.Video,
        storageId = "video_screenshot",
        title = "视频截图",
        description = "控制栏隐藏时截取当前播放画面",
        defaultKeyCode = KeyEvent.KEYCODE_DPAD_DOWN,
        allowDpadDirection = true,
    ),
    VideoRewind(
        scope = ShortcutScope.Video,
        storageId = "video_rewind",
        title = "视频快退",
        description = "控制栏隐藏或聚焦进度条时按快进快退步长后退",
        defaultKeyCode = KeyEvent.KEYCODE_DPAD_LEFT,
        allowDpadDirection = true,
    ),
    VideoFastForward(
        scope = ShortcutScope.Video,
        storageId = "video_fast_forward",
        title = "视频快进",
        description = "控制栏隐藏或聚焦进度条时按快进快退步长前进",
        defaultKeyCode = KeyEvent.KEYCODE_DPAD_RIGHT,
        allowDpadDirection = true,
    ),
    VideoEpisodes(
        scope = ShortcutScope.Video,
        storageId = "video_episodes",
        title = "选集列表",
        description = "打开或关闭同目录视频选集菜单",
        defaultKeyCode = KeyEvent.KEYCODE_MENU,
    ),
    ImagePrevious(
        scope = ShortcutScope.Image,
        storageId = "image_previous",
        title = "上一张图片",
        description = "隐藏控制栏后翻到上一张或上一组，双页默认按阅读方向翻页",
        defaultKeyCode = KeyEvent.KEYCODE_DPAD_LEFT,
        allowDpadDirection = true,
    ),
    ImageNext(
        scope = ShortcutScope.Image,
        storageId = "image_next",
        title = "下一张图片",
        description = "隐藏控制栏后翻到下一张或下一组，双页默认按阅读方向翻页",
        defaultKeyCode = KeyEvent.KEYCODE_DPAD_RIGHT,
        allowDpadDirection = true,
    ),
    ImageInfo(
        scope = ShortcutScope.Image,
        storageId = "image_info",
        title = "图片文件信息",
        description = "打开当前图片的文件属性详情窗",
        defaultKeyCode = KeyEvent.KEYCODE_MENU,
    ),
    TextPageUp(
        scope = ShortcutScope.Text,
        storageId = "text_page_up",
        title = "文本上一页",
        description = "聚焦正文时切换到上一页；保持默认时同时响应方向键左",
        defaultKeyCode = KeyEvent.KEYCODE_PAGE_UP,
        defaultAliasKeyCode = KeyEvent.KEYCODE_DPAD_LEFT,
    ),
    TextPageDown(
        scope = ShortcutScope.Text,
        storageId = "text_page_down",
        title = "文本下一页",
        description = "聚焦正文时切换到下一页；保持默认时同时响应方向键右",
        defaultKeyCode = KeyEvent.KEYCODE_PAGE_DOWN,
        defaultAliasKeyCode = KeyEvent.KEYCODE_DPAD_RIGHT,
    ),
    TextInfo(
        scope = ShortcutScope.Text,
        storageId = "text_info",
        title = "文本文件信息",
        description = "打开当前文本文件属性详情窗",
        defaultKeyCode = KeyEvent.KEYCODE_MENU,
    ),
    AudioQueue(
        scope = ShortcutScope.Audio,
        storageId = "audio_queue",
        title = "播放队列菜单",
        description = "打开或关闭当前音频播放队列菜单",
        defaultKeyCode = KeyEvent.KEYCODE_MENU,
    ),
}

sealed interface ShortcutKeyValidation {
    data object Valid : ShortcutKeyValidation
    data class Invalid(val reason: String) : ShortcutKeyValidation
}

enum class ShortcutConflictResolution {
    Reject,
    Swap,
    ReplaceAndClearConflict,
}

sealed interface ShortcutBindResult {
    data object Saved : ShortcutBindResult
    data class InvalidKey(val reason: String) : ShortcutBindResult
    data class Conflict(val conflictingAction: ShortcutAction, val canSwap: Boolean) : ShortcutBindResult
}

data class ShortcutBindings(
    val overrides: Map<ShortcutAction, Int?> = emptyMap(),
) {
    fun keyCode(action: ShortcutAction): Int? =
        if (overrides.containsKey(action)) overrides[action] else action.defaultKeyCode

    fun isDefault(action: ShortcutAction): Boolean = !overrides.containsKey(action)

    fun isBound(action: ShortcutAction): Boolean = keyCode(action) != null

    fun hasCustomizations(): Boolean = overrides.isNotEmpty()

    fun findConflict(action: ShortcutAction, candidateKeyCode: Int): ShortcutAction? =
        ShortcutAction.entries.firstOrNull { other ->
            other != action && other.scope == action.scope && keyCode(other) == candidateKeyCode
        }

    fun matches(action: ShortcutAction, pressedKeyCode: Int): Boolean {
        if (pressedKeyCode <= 0) return false
        val primary = keyCode(action) ?: return false
        if (primary == pressedKeyCode) return true
        val alias = action.defaultAliasKeyCode ?: return false
        if (primary != action.defaultKeyCode || pressedKeyCode != alias) return false
        return findConflict(action, alias) == null
    }

    fun badgeText(action: ShortcutAction): String = shortcutKeyLabel(keyCode(action))

    companion object {
        val Default = ShortcutBindings()
    }
}

private val BACK_KEY_CODES = setOf(
    KeyEvent.KEYCODE_BACK,
    KeyEvent.KEYCODE_ESCAPE,
)

private val CONFIRM_KEY_CODES = setOf(
    KeyEvent.KEYCODE_DPAD_CENTER,
    KeyEvent.KEYCODE_ENTER,
    KeyEvent.KEYCODE_NUMPAD_ENTER,
)

private val VOLUME_KEY_CODES = setOf(
    KeyEvent.KEYCODE_VOLUME_UP,
    KeyEvent.KEYCODE_VOLUME_DOWN,
    KeyEvent.KEYCODE_VOLUME_MUTE,
)

private val SYSTEM_KEY_CODES = setOf(
    KeyEvent.KEYCODE_HOME,
    KeyEvent.KEYCODE_POWER,
    KeyEvent.KEYCODE_SLEEP,
    KeyEvent.KEYCODE_WAKEUP,
    KeyEvent.KEYCODE_APP_SWITCH,
    KeyEvent.KEYCODE_ASSIST,
    KeyEvent.KEYCODE_VOICE_ASSIST,
)

private val MODIFIER_KEY_CODES = setOf(
    KeyEvent.KEYCODE_SHIFT_LEFT,
    KeyEvent.KEYCODE_SHIFT_RIGHT,
    KeyEvent.KEYCODE_CTRL_LEFT,
    KeyEvent.KEYCODE_CTRL_RIGHT,
    KeyEvent.KEYCODE_ALT_LEFT,
    KeyEvent.KEYCODE_ALT_RIGHT,
    KeyEvent.KEYCODE_META_LEFT,
    KeyEvent.KEYCODE_META_RIGHT,
    KeyEvent.KEYCODE_CAPS_LOCK,
    KeyEvent.KEYCODE_NUM_LOCK,
    KeyEvent.KEYCODE_SCROLL_LOCK,
)

private val DPAD_DIRECTION_KEY_CODES = setOf(
    KeyEvent.KEYCODE_DPAD_UP,
    KeyEvent.KEYCODE_DPAD_DOWN,
    KeyEvent.KEYCODE_DPAD_LEFT,
    KeyEvent.KEYCODE_DPAD_RIGHT,
)

fun validateShortcutKey(action: ShortcutAction, keyCode: Int): ShortcutKeyValidation = when {
    keyCode <= 0 || keyCode == KeyEvent.KEYCODE_UNKNOWN ->
        ShortcutKeyValidation.Invalid("无法识别当前按键，请换用其他按键")
    keyCode in BACK_KEY_CODES ->
        ShortcutKeyValidation.Invalid("返回键与 Esc 保留用于返回和取消，不能重新绑定")
    keyCode in CONFIRM_KEY_CODES ->
        ShortcutKeyValidation.Invalid("确认键保留用于激活焦点项，不能重新绑定")
    keyCode in VOLUME_KEY_CODES ->
        ShortcutKeyValidation.Invalid("音量键保留给系统音量控制，不能重新绑定")
    keyCode in SYSTEM_KEY_CODES ->
        ShortcutKeyValidation.Invalid("系统功能键保留给电视系统，不能重新绑定")
    keyCode in MODIFIER_KEY_CODES ->
        ShortcutKeyValidation.Invalid("修饰键不能单独绑定为快捷键")
    keyCode in DPAD_DIRECTION_KEY_CODES && !action.allowDpadDirection ->
        ShortcutKeyValidation.Invalid("方向键仅可用于全屏播放控制或图片切换，避免影响页面焦点移动")
    else -> ShortcutKeyValidation.Valid
}

fun isBindableShortcutKey(action: ShortcutAction, keyCode: Int): Boolean =
    validateShortcutKey(action, keyCode) == ShortcutKeyValidation.Valid

fun shortcutKeyLabel(keyCode: Int?): String {
    if (keyCode == null) return "未绑定"
    return when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP -> "方向键 上"
        KeyEvent.KEYCODE_DPAD_DOWN -> "方向键 下"
        KeyEvent.KEYCODE_DPAD_LEFT -> "方向键 左"
        KeyEvent.KEYCODE_DPAD_RIGHT -> "方向键 右"
        KeyEvent.KEYCODE_DPAD_CENTER -> "确认键"
        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> "Enter"
        KeyEvent.KEYCODE_BACK -> "返回键"
        KeyEvent.KEYCODE_ESCAPE -> "Esc"
        KeyEvent.KEYCODE_MENU -> "菜单键"
        KeyEvent.KEYCODE_MOVE_HOME -> "Home 首页键"
        KeyEvent.KEYCODE_MOVE_END -> "End 键"
        KeyEvent.KEYCODE_PAGE_UP -> "上一页"
        KeyEvent.KEYCODE_PAGE_DOWN -> "下一页"
        KeyEvent.KEYCODE_CHANNEL_UP -> "频道 +"
        KeyEvent.KEYCODE_CHANNEL_DOWN -> "频道 -"
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> "播放 / 暂停键"
        KeyEvent.KEYCODE_MEDIA_PLAY -> "播放键"
        KeyEvent.KEYCODE_MEDIA_PAUSE -> "暂停键"
        KeyEvent.KEYCODE_MEDIA_STOP -> "停止键"
        KeyEvent.KEYCODE_MEDIA_NEXT -> "下一曲 / 集"
        KeyEvent.KEYCODE_MEDIA_PREVIOUS -> "上一曲 / 集"
        KeyEvent.KEYCODE_MEDIA_REWIND -> "快退键"
        KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> "快进键"
        KeyEvent.KEYCODE_INFO -> "信息键"
        KeyEvent.KEYCODE_GUIDE -> "导视键"
        KeyEvent.KEYCODE_BOOKMARK -> "收藏键"
        KeyEvent.KEYCODE_CAPTIONS -> "字幕键"
        KeyEvent.KEYCODE_SETTINGS -> "设置键"
        KeyEvent.KEYCODE_SEARCH -> "搜索键"
        KeyEvent.KEYCODE_MUTE -> "静音键"
        KeyEvent.KEYCODE_PROG_RED -> "红键"
        KeyEvent.KEYCODE_PROG_GREEN -> "绿键"
        KeyEvent.KEYCODE_PROG_YELLOW -> "黄键"
        KeyEvent.KEYCODE_PROG_BLUE -> "蓝键"
        KeyEvent.KEYCODE_SPACE -> "Space"
        KeyEvent.KEYCODE_TAB -> "Tab"
        KeyEvent.KEYCODE_DEL -> "Backspace"
        KeyEvent.KEYCODE_FORWARD_DEL -> "Delete"
        KeyEvent.KEYCODE_INSERT -> "Insert"
        KeyEvent.KEYCODE_COMMA -> ","
        KeyEvent.KEYCODE_PERIOD -> "."
        KeyEvent.KEYCODE_SLASH -> "/"
        KeyEvent.KEYCODE_BACKSLASH -> "\\"
        KeyEvent.KEYCODE_SEMICOLON -> ";"
        KeyEvent.KEYCODE_APOSTROPHE -> "'"
        KeyEvent.KEYCODE_MINUS -> "-"
        KeyEvent.KEYCODE_EQUALS -> "="
        KeyEvent.KEYCODE_LEFT_BRACKET -> "["
        KeyEvent.KEYCODE_RIGHT_BRACKET -> "]"
        KeyEvent.KEYCODE_GRAVE -> "`"
        KeyEvent.KEYCODE_BUTTON_A -> "A"
        KeyEvent.KEYCODE_BUTTON_B -> "B"
        KeyEvent.KEYCODE_BUTTON_X -> "X"
        KeyEvent.KEYCODE_BUTTON_Y -> "Y"
        KeyEvent.KEYCODE_BUTTON_L1 -> "L1"
        KeyEvent.KEYCODE_BUTTON_R1 -> "R1"
        KeyEvent.KEYCODE_BUTTON_L2 -> "L2"
        KeyEvent.KEYCODE_BUTTON_R2 -> "R2"
        KeyEvent.KEYCODE_BUTTON_START -> "Start"
        KeyEvent.KEYCODE_BUTTON_SELECT -> "Select"
        KeyEvent.KEYCODE_BUTTON_THUMBL -> "L3"
        KeyEvent.KEYCODE_BUTTON_THUMBR -> "R3"
        in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> ('A' + (keyCode - KeyEvent.KEYCODE_A)).toString()
        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> ('0' + (keyCode - KeyEvent.KEYCODE_0)).toString()
        in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> "Num ${keyCode - KeyEvent.KEYCODE_NUMPAD_0}"
        in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> "F${keyCode - KeyEvent.KEYCODE_F1 + 1}"
        else -> runCatching { KeyEvent.keyCodeToString(keyCode) }
            .getOrNull()
            ?.removePrefix("KEYCODE_")
            ?.takeIf { it.isNotBlank() && it != keyCode.toString() }
            ?: "按键 #$keyCode"
    }
}

class ShortcutSettingsRepository internal constructor(private val database: AppDatabase) {
    constructor(context: Context) : this(AppDatabaseProvider.get(context))

    private val preferences = database.appPreferenceDao()

    val bindings: Flow<ShortcutBindings> = preferences.observeAll()
        .map { entries -> parseBindings(entries.associate { it.key to it.value }) }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    suspend fun bind(
        action: ShortcutAction,
        keyCode: Int,
        conflictResolution: ShortcutConflictResolution = ShortcutConflictResolution.Reject,
    ): ShortcutBindResult {
        val validation = validateShortcutKey(action, keyCode)
        if (validation is ShortcutKeyValidation.Invalid) {
            return ShortcutBindResult.InvalidKey(validation.reason)
        }
        return database.withTransaction {
            val current = parseBindings(preferences.all().associate { it.key to it.value })
            val conflict = current.findConflict(action, keyCode)
            if (conflict != null) {
                val previousKey = current.keyCode(action)
                val canSwap = previousKey != null && isBindableShortcutKey(conflict, previousKey)
                when (conflictResolution) {
                    ShortcutConflictResolution.Reject ->
                        return@withTransaction ShortcutBindResult.Conflict(conflict, canSwap)
                    ShortcutConflictResolution.Swap -> {
                        if (!canSwap) {
                            return@withTransaction ShortcutBindResult.Conflict(conflict, canSwap = false)
                        }
                        writeBinding(conflict, checkNotNull(previousKey))
                    }
                    ShortcutConflictResolution.ReplaceAndClearConflict -> {
                        preferences.put(AppPreferenceEntity(preferenceKey(conflict), NONE_VALUE))
                    }
                }
            }
            writeBinding(action, keyCode)
            ShortcutBindResult.Saved
        }
    }

    suspend fun clear(action: ShortcutAction) {
        database.withTransaction {
            preferences.put(AppPreferenceEntity(preferenceKey(action), NONE_VALUE))
        }
    }

    suspend fun reset(
        action: ShortcutAction,
        conflictResolution: ShortcutConflictResolution = ShortcutConflictResolution.Reject,
    ): ShortcutBindResult = bind(action, action.defaultKeyCode, conflictResolution)

    suspend fun resetAll() {
        database.withTransaction {
            preferences.deleteByKeyPrefix(KEY_PREFIX)
        }
    }

    private suspend fun writeBinding(action: ShortcutAction, keyCode: Int) {
        val key = preferenceKey(action)
        if (keyCode == action.defaultKeyCode) {
            preferences.delete(key)
        } else {
            preferences.put(AppPreferenceEntity(key, keyCode.toString()))
        }
    }

    companion object {
        const val KEY_PREFIX = "shortcut:"
        const val NONE_VALUE = "none"

        fun preferenceKey(action: ShortcutAction): String = "$KEY_PREFIX${action.storageId}"

        fun parseBindings(values: Map<String, String>): ShortcutBindings {
            val overrides = LinkedHashMap<ShortcutAction, Int?>()
            for (action in ShortcutAction.entries) {
                val raw = values[preferenceKey(action)] ?: continue
                if (raw == NONE_VALUE) {
                    overrides[action] = null
                    continue
                }
                val keyCode = raw.toIntOrNull() ?: continue
                if (keyCode != action.defaultKeyCode && isBindableShortcutKey(action, keyCode)) {
                    overrides[action] = keyCode
                }
            }
            return ShortcutBindings(overrides)
        }
    }
}
