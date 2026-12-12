package com.github.gbandszxc.lunariafiles.ui.preview

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** 同一串遥控按键只从首次播放位置起算，后续旧进度回调不应抢走预览位置。 */
internal class AudioSeekController {
    var previewMs by mutableStateOf<Long?>(null)
        private set
    private var committedMs: Long? = null
    private var commitTimeMs = 0L

    fun step(
        forward: Boolean,
        repeatCount: Int,
        positionMs: Long,
        durationMs: Long,
        eventTimeMs: Long,
    ): Long? {
        if (durationMs <= 0L) return null
        val jump = when {
            repeatCount < 5 -> 5_000L
            repeatCount < 12 -> 10_000L
            repeatCount < 25 -> 30_000L
            repeatCount < 40 -> 60_000L
            else -> 90_000L
        }
        val base = previewMs ?: positionMs
        val target = (base + if (forward) jump else -jump).coerceIn(0L, durationMs)
        previewMs = target
        if (committedMs != null && (target == committedMs || eventTimeMs - commitTimeMs < COMMIT_INTERVAL_MS)) {
            return null
        }
        committedMs = target
        commitTimeMs = eventTimeMs
        return target
    }

    /** 松手和按键中断走同一出口，已提交过的末次目标不用再刷新解码器。 */
    fun finish(): Long? {
        val target = previewMs?.takeUnless { it == committedMs }
        previewMs = null
        committedMs = null
        return target
    }

    companion object {
        private const val COMMIT_INTERVAL_MS = 250L
        const val IDLE_COMMIT_MS = 180L
    }
}
