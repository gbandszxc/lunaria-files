package com.github.gbandszxc.lunariafiles.ui.preview

import android.os.SystemClock
import android.view.KeyEvent as NativeKeyEvent
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.type
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutAction
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutBindings
import com.github.gbandszxc.lunariafiles.domain.TimedTextCue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal fun formatVideoTime(ms: Long): String {
    val total = ms.coerceAtLeast(0L) / 1_000L
    val minutes = total / 60L
    val seconds = (total % 60L).toInt()
    val minChars = minutes.toString()
    val buf = CharArray(maxOf(2, minChars.length) + 3)
    var pos = 0
    if (minChars.length < 2) {
        buf[pos++] = '0'
        buf[pos++] = minChars[0]
    } else {
        for (i in minChars.indices) buf[pos++] = minChars[i]
    }
    buf[pos++] = ':'
    buf[pos++] = '0' + (seconds / 10)
    buf[pos] = '0' + (seconds % 10)
    return String(buf)
}

/**
 * 在按 `startMs` 升序排列的字幕列表中，以 O(log N) 查找当前位置最后一条正在显示的字幕下标。
 */
internal fun findActiveSubtitleCueIndex(cues: List<TimedTextCue>, positionMs: Long): Int {
    if (cues.isEmpty()) return -1
    var low = 0
    var high = cues.lastIndex
    var candidate = -1
    while (low <= high) {
        val mid = (low + high) ushr 1
        if (cues[mid].startMs <= positionMs) {
            candidate = mid
            low = mid + 1
        } else {
            high = mid - 1
        }
    }
    for (index in candidate downTo 0) {
        if (positionMs < cues[index].endMs) return index
    }
    return -1
}

internal fun nextSubtitleWakeupDelayMs(
    cues: List<TimedTextCue>,
    activeIndex: Int,
    positionMs: Long,
    speed: Float,
): Long {
    if (cues.isEmpty()) return Long.MAX_VALUE
    val activeEnd = if (activeIndex in cues.indices) cues[activeIndex].endMs else Long.MAX_VALUE
    var low = if (activeIndex >= 0) activeIndex + 1 else 0
    var high = cues.lastIndex
    var nextStart = Long.MAX_VALUE
    while (low <= high) {
        val mid = (low + high) ushr 1
        val start = cues[mid].startMs
        if (start > positionMs) {
            nextStart = start
            high = mid - 1
        } else {
            low = mid + 1
        }
    }
    val nextEvent = minOf(activeEnd, nextStart)
    if (nextEvent == Long.MAX_VALUE) return Long.MAX_VALUE
    val deltaMs = (nextEvent - positionMs).coerceAtLeast(1L)
    val safeSpeed = speed.takeIf { it.isFinite() && it > 0f } ?: 1f
    return (deltaMs / safeSpeed).toLong().coerceAtLeast(16L)
}

internal interface SeekBackend {
    val currentPositionMs: Long
    val durationMs: Long
    val isSeekable: Boolean
    fun seekTo(positionMs: Long)
    fun scrubTo(positionMs: Long) = seekTo(positionMs)
    fun setScrubbing(enabled: Boolean) {}
}

internal data class SeekHudState(
    val deltaMs: Long,
    val targetMs: Long,
    val durationMs: Long,
)

/**
 * 视频快进/快退与长按拖拽协调器：
 * - 单次点击或点按立即提交 `seekTo`，同时维护乐观目标位置以支撑连续快按准确叠加不丢步；
 * - 250ms 内连按合并为 120ms 防抖单次提交，减少解码器连续 flush；
 * - 长按连发开启 Media3 Scrubbing Mode（libmpv 走关键帧定位），每 200ms 限流预览，松手精确提交。
 */
@Stable
internal class VideoSeekCoordinator(
    private val backend: SeekBackend,
    private val scope: CoroutineScope,
    private val clockMs: () -> Long = SystemClock::elapsedRealtime,
) {
    var activeTargetMs by mutableStateOf<Long?>(null)
        private set

    var hudState by mutableStateOf<SeekHudState?>(null)
        private set

    private var originPositionMs = 0L
    private var lastStepAtMs = Long.MIN_VALUE
    private var lastScrubSeekAtMs = Long.MIN_VALUE
    private var scrubbing = false
    private var debounceCommitJob: Job? = null
    private var scrubFallbackJob: Job? = null
    private var hudClearJob: Job? = null

    fun activeTargetOr(actualPositionMs: Long): Long = activeTargetMs ?: actualPositionMs

    fun reset() {
        debounceCommitJob?.cancel()
        scrubFallbackJob?.cancel()
        hudClearJob?.cancel()
        if (scrubbing) {
            scrubbing = false
            backend.setScrubbing(false)
        }
        activeTargetMs = null
        hudState = null
        lastStepAtMs = Long.MIN_VALUE
        lastScrubSeekAtMs = Long.MIN_VALUE
    }

    fun stepSeek(deltaMs: Long, isLongPress: Boolean = false) {
        val total = backend.durationMs
        if (total <= 0L || !backend.isSeekable) return

        val now = clockMs()
        val hasActiveWindow = activeTargetMs != null &&
            lastStepAtMs != Long.MIN_VALUE &&
            (now - lastStepAtMs) <= BURST_WINDOW_MS
        if (!hasActiveWindow) {
            originPositionMs = backend.currentPositionMs.coerceIn(0L, total)
        }
        val base = if (hasActiveWindow) checkNotNull(activeTargetMs) else backend.currentPositionMs.coerceIn(0L, total)
        val target = (base + deltaMs).coerceIn(0L, total)

        activeTargetMs = target
        lastStepAtMs = now
        hudState = SeekHudState(
            deltaMs = target - originPositionMs,
            targetMs = target,
            durationMs = total,
        )
        scheduleHudClear()

        if (isLongPress) {
            debounceCommitJob?.cancel()
            if (!scrubbing) {
                scrubbing = true
                backend.setScrubbing(true)
            }
            if (lastScrubSeekAtMs == Long.MIN_VALUE || now - lastScrubSeekAtMs >= SCRUB_THROTTLE_MS) {
                lastScrubSeekAtMs = now
                backend.scrubTo(target)
            }
            scheduleScrubFallbackCommit()
        } else {
            if (!hasActiveWindow) {
                backend.seekTo(target)
            } else {
                debounceCommitJob?.cancel()
                debounceCommitJob = scope.launch {
                    delay(TAP_DEBOUNCE_MS)
                    commitPendingSeek()
                }
            }
        }
    }

    fun finishScrubbingOrKeyHold() {
        if (!scrubbing) return
        scrubFallbackJob?.cancel()
        scrubbing = false
        backend.setScrubbing(false)
        activeTargetMs?.let(backend::seekTo)
        scheduleHudClear()
    }

    fun handleSeekKey(
        event: KeyEvent,
        stepSeconds: Int,
        shortcuts: ShortcutBindings,
    ): Boolean {
        val keyCode = event.nativeKeyEvent.keyCode
        val direction = when {
            shortcuts.matches(ShortcutAction.VideoRewind, keyCode) -> -1
            shortcuts.matches(ShortcutAction.VideoFastForward, keyCode) -> 1
            else -> return false
        }
        if (event.type == KeyEventType.KeyUp) {
            finishScrubbingOrKeyHold()
            return true
        }
        if (event.type != KeyEventType.KeyDown) return false
        val nativeEvent = event.nativeKeyEvent
        val heldMs = nativeEvent.eventTime - nativeEvent.downTime
        val stepMs = stepSeconds * 1_000L
        val delta = when {
            nativeEvent.repeatCount == 0 || heldMs < 800L -> stepMs
            heldMs < 2_000L -> (stepMs * 2).coerceAtLeast(20_000L)
            heldMs < 4_000L -> 60_000L
            else -> 120_000L
        }
        stepSeek(direction * delta, isLongPress = nativeEvent.repeatCount > 0)
        return true
    }

    private fun commitPendingSeek() {
        val target = activeTargetMs ?: return
        backend.seekTo(target)
    }

    private fun scheduleScrubFallbackCommit() {
        scrubFallbackJob?.cancel()
        scrubFallbackJob = scope.launch {
            delay(SCRUB_KEYUP_FALLBACK_MS)
            finishScrubbingOrKeyHold()
        }
    }

    private fun scheduleHudClear() {
        hudClearJob?.cancel()
        hudClearJob = scope.launch {
            delay(HUD_AUTO_HIDE_MS)
            if (!scrubbing) {
                hudState = null
                activeTargetMs = null
            }
        }
    }

    private companion object {
        const val BURST_WINDOW_MS = 400L
        const val TAP_DEBOUNCE_MS = 120L
        const val SCRUB_THROTTLE_MS = 200L
        const val SCRUB_KEYUP_FALLBACK_MS = 220L
        const val HUD_AUTO_HIDE_MS = 900L
    }
}
