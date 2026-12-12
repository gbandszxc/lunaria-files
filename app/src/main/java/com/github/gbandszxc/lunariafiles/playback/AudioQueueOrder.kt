package com.github.gbandszxc.lunariafiles.playback

import com.github.gbandszxc.lunariafiles.ui.preview.AudioPlayMode
import kotlin.random.Random

internal enum class QueueStep { Previous, Next, Ended }

/** 队列始终按用户选曲时的顺序存储。仅在随机播放时生成可逆、可从队列 ID 重建的顺序。 */
internal class AudioQueueOrder(private val size: Int, private val queueId: String) {
    private val shuffled by lazy(LazyThreadSafetyMode.NONE) {
        IntArray(size) { it }.apply { shuffle(Random(queueId.hashCode())) }
    }

    fun destination(index: Int, mode: AudioPlayMode, step: QueueStep): Int? {
        if (index !in 0 until size) return null
        val previous = step == QueueStep.Previous
        return when (mode) {
            AudioPlayMode.Shuffle -> shuffled[adjacent(shuffled.indexOf(index), previous)]
            AudioPlayMode.RepeatAll -> adjacent(index, previous)
            AudioPlayMode.RepeatOne, AudioPlayMode.Sequential -> when {
                mode == AudioPlayMode.RepeatOne && step == QueueStep.Ended -> index
                previous -> (index - 1).coerceAtLeast(0)
                else -> (index + 1).takeIf { it < size }
            }
        }
    }

    private fun adjacent(index: Int, previous: Boolean): Int =
        if (previous) (index - 1).takeIf { it >= 0 } ?: size - 1 else (index + 1) % size
}
