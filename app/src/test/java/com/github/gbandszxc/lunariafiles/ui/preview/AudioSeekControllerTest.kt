package com.github.gbandszxc.lunariafiles.ui.preview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AudioSeekControllerTest {
    @Test
    fun repeatsAccumulateOverStalePlaybackCallbacksAndOnlyCommitTheLastPendingTarget() {
        val seek = AudioSeekController()
        fun press(time: Long, count: Int, forward: Boolean = true) =
            seek.step(forward, count, positionMs = 10_000, durationMs = 120_000, eventTimeMs = time)

        assertEquals(15_000L, press(1000, 0))
        assertNull(press(1100, 1))
        assertNull(press(1200, 5))
        assertEquals(30_000L, seek.previewMs)
        assertEquals(60_000L, press(1250, 12))
        assertNull(press(1300, 25))
        assertEquals(120_000L, seek.previewMs)
        assertNull(press(1350, 40, forward = false))
        assertEquals(30_000L, seek.finish())
        assertNull(seek.previewMs)
        assertNull(seek.finish())
        assertEquals(5_000L, press(1400, 0, forward = false))
        assertNull(seek.finish())
    }
}
