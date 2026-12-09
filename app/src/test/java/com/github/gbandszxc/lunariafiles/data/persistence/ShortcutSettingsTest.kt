package com.github.gbandszxc.lunariafiles.data.persistence

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutSettingsTest {
    @Test
    fun validateShortcutKey_blocksForbiddenKeysAndRestrictsDpadToFullscreenMedia() {
        val forbiddenKeys = listOf(
            -1,
            0,
            KeyEvent.KEYCODE_UNKNOWN,
            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_ESCAPE,
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_HOME,
            KeyEvent.KEYCODE_POWER,
            KeyEvent.KEYCODE_SLEEP,
            KeyEvent.KEYCODE_WAKEUP,
            KeyEvent.KEYCODE_APP_SWITCH,
            KeyEvent.KEYCODE_ASSIST,
            KeyEvent.KEYCODE_VOICE_ASSIST,
            KeyEvent.KEYCODE_VOLUME_UP,
            KeyEvent.KEYCODE_VOLUME_DOWN,
            KeyEvent.KEYCODE_VOLUME_MUTE,
            KeyEvent.KEYCODE_SHIFT_LEFT,
            KeyEvent.KEYCODE_CTRL_RIGHT,
            KeyEvent.KEYCODE_ALT_LEFT,
            KeyEvent.KEYCODE_META_LEFT,
            KeyEvent.KEYCODE_CAPS_LOCK,
            KeyEvent.KEYCODE_NUM_LOCK,
            KeyEvent.KEYCODE_SCROLL_LOCK,
        )
        for (action in ShortcutAction.entries) {
            for (key in forbiddenKeys) {
                assertTrue(
                    "Expected ${action.name} to reject key $key",
                    validateShortcutKey(action, key) is ShortcutKeyValidation.Invalid,
                )
            }
        }

        val dpadAllowedActions = setOf(
            ShortcutAction.VideoPlayPause,
            ShortcutAction.VideoScreenshot,
            ShortcutAction.VideoRewind,
            ShortcutAction.VideoFastForward,
            ShortcutAction.ImagePrevious,
            ShortcutAction.ImageNext,
        )
        val dpadKeys = listOf(
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
        )
        for (action in ShortcutAction.entries) {
            for (dpad in dpadKeys) {
                val allowed = action in dpadAllowedActions
                assertEquals(
                    "Unexpected D-pad permission for ${action.name} / $dpad",
                    allowed,
                    isBindableShortcutKey(action, dpad),
                )
            }
            assertTrue(isBindableShortcutKey(action, KeyEvent.KEYCODE_F2))
            assertTrue(isBindableShortcutKey(action, KeyEvent.KEYCODE_MENU))
        }
    }

    @Test
    fun matches_handlesDefaultAliasesOverridesClearAndCrossScopeReuse() {
        val defaults = ShortcutBindings.Default
        assertTrue(defaults.matches(ShortcutAction.BrowserPageUp, KeyEvent.KEYCODE_PAGE_UP))
        assertTrue(defaults.matches(ShortcutAction.BrowserPageUp, KeyEvent.KEYCODE_CHANNEL_UP))
        assertTrue(defaults.matches(ShortcutAction.TextPageDown, KeyEvent.KEYCODE_PAGE_DOWN))
        assertTrue(defaults.matches(ShortcutAction.TextPageDown, KeyEvent.KEYCODE_DPAD_RIGHT))
        assertTrue(defaults.matches(ShortcutAction.VideoPlayPause, KeyEvent.KEYCODE_DPAD_UP))
        assertTrue(defaults.matches(ShortcutAction.VideoPlayPause, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))

        // 改绑主键后不再沿用默认兼容别名，跨作用域也不冲突
        val customized = ShortcutBindings(
            mapOf(
                ShortcutAction.BrowserPageUp to KeyEvent.KEYCODE_F5,
                ShortcutAction.VideoPlayPause to KeyEvent.KEYCODE_SPACE,
                ShortcutAction.TextPageUp to null,
                ShortcutAction.VideoEpisodes to KeyEvent.KEYCODE_E,
            ),
        )
        assertTrue(customized.matches(ShortcutAction.BrowserPageUp, KeyEvent.KEYCODE_F5))
        assertFalse(customized.matches(ShortcutAction.BrowserPageUp, KeyEvent.KEYCODE_CHANNEL_UP))
        assertTrue(customized.matches(ShortcutAction.VideoPlayPause, KeyEvent.KEYCODE_SPACE))
        assertFalse(customized.matches(ShortcutAction.VideoPlayPause, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
        assertFalse(customized.matches(ShortcutAction.TextPageUp, KeyEvent.KEYCODE_PAGE_UP))
        assertFalse(customized.matches(ShortcutAction.TextPageUp, KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals(KeyEvent.KEYCODE_MENU, customized.keyCode(ShortcutAction.BrowserMenu))
        assertNull(customized.findConflict(ShortcutAction.BrowserMenu, KeyEvent.KEYCODE_E))

        // 同作用域另一动作占用了默认兼容键时，兼容别名让位给显式绑定
        val aliasTaken = ShortcutBindings(mapOf(ShortcutAction.BrowserMenu to KeyEvent.KEYCODE_CHANNEL_UP))
        assertTrue(aliasTaken.matches(ShortcutAction.BrowserMenu, KeyEvent.KEYCODE_CHANNEL_UP))
        assertFalse(aliasTaken.matches(ShortcutAction.BrowserPageUp, KeyEvent.KEYCODE_CHANNEL_UP))
        assertTrue(aliasTaken.matches(ShortcutAction.BrowserPageUp, KeyEvent.KEYCODE_PAGE_UP))
    }

    @Test
    fun parseBindings_and_keyLabels_handleValidInvalidAndUnboundEntries() {
        val parsed = ShortcutSettingsRepository.parseBindings(
            mapOf(
                ShortcutSettingsRepository.preferenceKey(ShortcutAction.BrowserMenu) to KeyEvent.KEYCODE_F2.toString(),
                ShortcutSettingsRepository.preferenceKey(ShortcutAction.BrowserHome) to ShortcutSettingsRepository.NONE_VALUE,
                ShortcutSettingsRepository.preferenceKey(ShortcutAction.VideoEpisodes) to KeyEvent.KEYCODE_MENU.toString(),
                ShortcutSettingsRepository.preferenceKey(ShortcutAction.TextInfo) to KeyEvent.KEYCODE_DPAD_DOWN.toString(),
                ShortcutSettingsRepository.preferenceKey(ShortcutAction.ImageInfo) to KeyEvent.KEYCODE_BACK.toString(),
                ShortcutSettingsRepository.preferenceKey(ShortcutAction.AudioQueue) to "not_a_number",
                "font_scale" to "1.1",
            ),
        )

        assertEquals(KeyEvent.KEYCODE_F2, parsed.keyCode(ShortcutAction.BrowserMenu))
        assertNull(parsed.keyCode(ShortcutAction.BrowserHome))
        assertTrue(parsed.isDefault(ShortcutAction.VideoEpisodes))
        assertTrue(parsed.isDefault(ShortcutAction.TextInfo))
        assertTrue(parsed.isDefault(ShortcutAction.ImageInfo))
        assertTrue(parsed.isDefault(ShortcutAction.AudioQueue))

        assertEquals("未绑定", shortcutKeyLabel(null))
        assertEquals("F2", shortcutKeyLabel(KeyEvent.KEYCODE_F2))
        assertEquals("方向键 下", shortcutKeyLabel(KeyEvent.KEYCODE_DPAD_DOWN))
        assertEquals("菜单键", shortcutKeyLabel(KeyEvent.KEYCODE_MENU))
        assertEquals("频道 +", shortcutKeyLabel(KeyEvent.KEYCODE_CHANNEL_UP))
    }
}
