package com.github.gbandszxc.lunariafiles.browser

import kotlin.test.Test
import kotlin.test.assertEquals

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
}
