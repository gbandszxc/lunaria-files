package com.github.gbandszxc.lunariafiles.browser

import android.view.KeyEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OpticalCursorTapTest {

    @Test
    fun `cursor inside wide seekbar preserves exact tap coordinates`() {
        val seekbar = WebInteractiveTarget(
            leftPx = 100f,
            topPx = 1000f,
            rightPx = 1820f,
            bottomPx = 1040f,
            centerX = 960f,
            centerY = 1020f,
            label = "进度条",
            href = null,
            isEditable = false,
            tagName = "div",
        )

        val (tapX, tapY) = resolveCursorTapPoint(
            cursorX = 460f,
            cursorY = 1018f,
            snappedTarget = seekbar,
            marginPx = 56f,
            maxWidth = 1920f,
            maxHeight = 1080f,
            smallTargetMaxSizePx = 360f,
        )

        assertEquals(460f, tapX)
        assertEquals(1018f, tapY)
    }

    @Test
    fun `cursor near small button edge snaps to button center`() {
        val button = WebInteractiveTarget(
            leftPx = 1780f,
            topPx = 1000f,
            rightPx = 1860f,
            bottomPx = 1060f,
            centerX = 1820f,
            centerY = 1030f,
            label = "退出全屏",
            href = null,
            isEditable = false,
            tagName = "button",
        )

        val (tapX, tapY) = resolveCursorTapPoint(
            cursorX = 1760f,
            cursorY = 1010f,
            snappedTarget = button,
            marginPx = 56f,
            maxWidth = 1920f,
            maxHeight = 1080f,
            smallTargetMaxSizePx = 360f,
        )

        assertEquals(1820f, tapX)
        assertEquals(1030f, tapY)
    }

    @Test
    fun `cursor just outside wide seekbar clamps inside nearest edge without jumping to center`() {
        val seekbar = WebInteractiveTarget(
            leftPx = 100f,
            topPx = 1000f,
            rightPx = 1820f,
            bottomPx = 1040f,
            centerX = 960f,
            centerY = 1020f,
            label = "进度条",
            href = null,
            isEditable = false,
            tagName = "div",
        )

        val (tapX, tapY) = resolveCursorTapPoint(
            cursorX = 460f,
            cursorY = 980f,
            snappedTarget = seekbar,
            marginPx = 56f,
            maxWidth = 1920f,
            maxHeight = 1080f,
            smallTargetMaxSizePx = 360f,
        )

        assertEquals(460f, tapX)
        assertEquals(1004f, tapY)
    }

    @Test
    fun `cursor without target or outside margin uses viewport clamped cursor position`() {
        val farButton = WebInteractiveTarget(
            leftPx = 100f,
            topPx = 100f,
            rightPx = 180f,
            bottomPx = 160f,
            centerX = 140f,
            centerY = 130f,
            label = "播放",
            href = null,
            isEditable = false,
            tagName = "button",
        )

        val (tapX, tapY) = resolveCursorTapPoint(
            cursorX = 1950f,
            cursorY = 500f,
            snappedTarget = farButton,
            marginPx = 56f,
            maxWidth = 1920f,
            maxHeight = 1080f,
            smallTargetMaxSizePx = 360f,
        )

        assertEquals(1920f, tapX)
        assertEquals(500f, tapY)
    }

    @Test
    fun `cursor speed curve starts gentle, ramps smoothly, and slows sharply in precision mode`() {
        val normalStart = computeCursorSpeedDp(0f, precisionMode = false)
        val normalMid = computeCursorSpeedDp(0.18f, precisionMode = false)
        val normalFast = computeCursorSpeedDp(0.65f, precisionMode = false)

        assertEquals(115f, normalStart, 0.01f)
        assertEquals(280f, normalMid, 0.01f)
        assertEquals(1180f, normalFast, 0.01f)

        val precisionStart = computeCursorSpeedDp(0f, precisionMode = true)
        val precisionEnd = computeCursorSpeedDp(0.45f, precisionMode = true)
        assertEquals(42f, precisionStart, 0.01f)
        assertEquals(125f, precisionEnd, 0.01f)

        assertTrue(computeTapStepDp(precisionMode = true) < computeTapStepDp(precisionMode = false))
        assertTrue(computeTapMarginDp(precisionMode = true) < computeTapMarginDp(precisionMode = false))
    }

    @Test
    fun `clampTapHoldDurationMs enforces natural touch press window`() {
        assertEquals(DEFAULT_TAP_HOLD_MS, clampTapHoldDurationMs(0L))
        assertEquals(DEFAULT_TAP_HOLD_MS, clampTapHoldDurationMs(-25L))
        assertEquals(MIN_TAP_HOLD_MS, clampTapHoldDurationMs(10L))
        assertEquals(72L, clampTapHoldDurationMs(72L))
        assertEquals(MAX_TAP_HOLD_MS, clampTapHoldDurationMs(350L))
    }

    @Test
    fun `back precision chord tracker distinguishes quick back, momentary chord, confirm chord, and ir long-press lock`() {
        val states = mutableListOf<CursorPrecisionState>()
        val hints = mutableListOf<String>()
        val tracker = BackPrecisionChordTracker(
            onStateChanged = { states += it },
            onHint = { hints += it },
        )

        // 1. 短按返回 -> 正常返回
        assertEquals(BackKeyResult.Consumed, tracker.onBackDown(repeatCount = 0))
        assertEquals(CursorPrecisionState.Off, tracker.currentState)
        assertEquals(BackKeyResult.TriggerNormalBack, tracker.onBackUp(isCanceled = false))
        assertEquals(CursorPrecisionState.Off, tracker.currentState)

        // 2. 按住返回 + 方向键组合 -> 瞬间进入 Chord，松开返回恢复 Off 且不触发返回
        assertEquals(BackKeyResult.Consumed, tracker.onBackDown(repeatCount = 0))
        tracker.onDpadOrConfirmWhileActive()
        assertEquals(CursorPrecisionState.Chord, tracker.currentState)
        assertEquals(BackKeyResult.Consumed, tracker.onBackUp(isCanceled = false))
        assertEquals(CursorPrecisionState.Off, tracker.currentState)

        // 3. 按住返回 + 确认键点击 -> 抑制返回
        assertEquals(BackKeyResult.Consumed, tracker.onBackDown(repeatCount = 0))
        tracker.onBackPreviewTimer()
        assertEquals(CursorPrecisionState.Chord, tracker.currentState)
        tracker.onDpadOrConfirmWhileActive()
        assertEquals(BackKeyResult.Consumed, tracker.onBackUp(isCanceled = false))
        assertEquals(CursorPrecisionState.Off, tracker.currentState)

        // 4. 单键遥控器长按返回锁定 -> 抬起保持 Locked；再按一次返回解除 Locked 且不触发导航返回
        assertEquals(BackKeyResult.Consumed, tracker.onBackDown(repeatCount = 0))
        assertTrue(tracker.onBackPreviewTimer())
        assertEquals(CursorPrecisionState.Chord, tracker.currentState)
        assertTrue(tracker.onBackLockTimer())
        assertEquals(CursorPrecisionState.Locked, tracker.currentState)
        assertTrue(hints.isNotEmpty())
        assertEquals(BackKeyResult.Consumed, tracker.onBackUp(isCanceled = false))
        assertEquals(CursorPrecisionState.Locked, tracker.currentState)

        // 再次按下并抬起返回键 -> 解除锁定，不触发页面回退
        assertEquals(BackKeyResult.Consumed, tracker.onBackDown(repeatCount = 0))
        assertEquals(BackKeyResult.Consumed, tracker.onBackUp(isCanceled = false))
        assertEquals(CursorPrecisionState.Off, tracker.currentState)

        // 5. 修饰键（Shift / L1）按住期间进入 Chord，reset 清空全部状态
        tracker.onModifierKey(KeyEvent.KEYCODE_SHIFT_LEFT, isDown = true)
        assertEquals(CursorPrecisionState.Chord, tracker.currentState)
        tracker.reset()
        assertEquals(CursorPrecisionState.Off, tracker.currentState)
    }
}
