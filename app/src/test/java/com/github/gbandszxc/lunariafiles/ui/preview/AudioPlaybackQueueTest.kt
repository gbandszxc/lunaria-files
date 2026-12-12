package com.github.gbandszxc.lunariafiles.ui.preview

import com.github.gbandszxc.lunariafiles.playback.AudioQueueOrder
import com.github.gbandszxc.lunariafiles.playback.QueueStep
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AudioPlaybackQueueTest {
    private val order = AudioQueueOrder(3, "queue")

    @Test
    fun sequentialStopsAtEndAndRepeatOneOnlyRepeatsOnNaturalCompletion() {
        for (mode in listOf(AudioPlayMode.Sequential, AudioPlayMode.RepeatOne)) {
            assertEquals(1, order.destination(0, mode, QueueStep.Next))
            assertEquals(0, order.destination(1, mode, QueueStep.Previous))
            assertEquals(0, order.destination(0, mode, QueueStep.Previous))
            assertNull(order.destination(2, mode, QueueStep.Next))
        }
        assertEquals(1, order.destination(0, AudioPlayMode.Sequential, QueueStep.Ended))
        assertNull(order.destination(2, AudioPlayMode.Sequential, QueueStep.Ended))
        assertEquals(0, order.destination(0, AudioPlayMode.RepeatOne, QueueStep.Ended))
        assertEquals(2, order.destination(2, AudioPlayMode.RepeatOne, QueueStep.Ended))
    }

    @Test
    fun repeatAllWrapsInBothDirections() {
        val mode = AudioPlayMode.RepeatAll
        assertEquals(1, order.destination(0, mode, QueueStep.Next))
        assertEquals(0, order.destination(2, mode, QueueStep.Next))
        assertEquals(0, order.destination(2, mode, QueueStep.Ended))
        assertEquals(2, order.destination(0, mode, QueueStep.Previous))
    }

    @Test
    fun shuffleCoversTheQueueOnceAndKeepsPreviousAndNextReversibleAcrossRestore() {
        val mode = AudioPlayMode.Shuffle
        for (size in listOf(1, 2, 5, 51)) {
            val original = AudioQueueOrder(size, "album")
            val restored = AudioQueueOrder(size, "album")
            val first = size / 2
            var current = first
            val visited = mutableListOf<Int>()
            repeat(size) {
                visited += current
                val next = requireNotNull(original.destination(current, mode, QueueStep.Ended))
                assertEquals(next, restored.destination(current, mode, QueueStep.Next))
                assertEquals(current, restored.destination(next, mode, QueueStep.Previous))
                current = next
            }
            assertEquals((0 until size).toList(), visited.sorted())
            assertEquals(first, current)
        }
    }

    @Test
    fun missingTracksCannotTriggerNavigation() {
        for (mode in AudioPlayMode.entries) for (step in QueueStep.entries) {
            assertNull(AudioQueueOrder(0, "").destination(0, mode, step))
            assertNull(order.destination(-1, mode, step))
            assertNull(order.destination(3, mode, step))
        }
    }

    @Test
    fun `play mode cycles through every mode and wraps around`() {
        var mode = AudioPlayMode.Sequential
        val visited = List(AudioPlayMode.entries.size) {
            mode.also { mode = mode.next() }
        }
        assertEquals(AudioPlayMode.entries.toList(), visited)
        assertEquals(AudioPlayMode.Sequential, mode)
    }
}
