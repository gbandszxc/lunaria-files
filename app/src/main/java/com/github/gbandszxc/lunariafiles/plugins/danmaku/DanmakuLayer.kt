package com.github.gbandszxc.lunariafiles.plugins.danmaku

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.res.ResourcesCompat
import androidx.media3.common.Player
import com.github.gbandszxc.lunariafiles.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.max

internal data class PlacedComment(val cue: Comment, val width: Float, val baseline: Float, val end: Long)
internal data class DanmakuLayout(
    val cues: List<PlacedComment>, val textSize: Float, val pixelsPerMs: Float, val longest: Long,
)

internal fun layoutComments(cues: List<Comment>, options: DanmakuOptions, size: IntSize, font: Typeface?): DanmakuLayout {
    val textSize = size.height * (43.75f / 1080) * options.size / 100
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).also { it.textSize = textSize; it.typeface = font }
    val gap = textSize * 0.45f
    val lineHeight = paint.fontSpacing + textSize * 0.12f
    val lines = ((size.height * options.area / 100f - gap) / lineHeight).toInt().coerceIn(1, 32)
    val speed = size.width * options.speed / 100f / 7000f
    val minSpacingMs = 100_000L / options.speed
    val enter = LongArray(lines)
    val clear = LongArray(lines)
    val result = ArrayList<PlacedComment>()
    var longest = 0L
    for (cue in filterComments(cues, options)) {
        val scrolling = cue.mode == 1
        val times = if (scrolling) enter else clear
        var lane = -1
        if (cue.mode == 4) {
            for (l in lines - 1 downTo 0) {
                if (times[l] <= cue.time) {
                    lane = l
                    break
                }
            }
        } else {
            for (l in 0 until lines) {
                if (times[l] <= cue.time) {
                    lane = l
                    break
                }
            }
        }
        if (lane < 0) continue
        val width = paint.measureText(cue.text)
        val duration = if (scrolling) ceil((size.width + width + gap) / speed).toLong() else 400_000L / options.speed
        val end = cue.time + duration
        clear[lane] = end
        enter[lane] = if (scrolling) cue.time + max(minSpacingMs, ceil((width + gap) / speed).toLong()) else end
        result.add(PlacedComment(cue, width, gap + lane * lineHeight - paint.ascent(), end))
        longest = max(longest, duration)
    }
    return DanmakuLayout(result, textSize, speed, longest)
}

@Composable
internal fun DanmakuLayer(
    player: Player, comments: List<Comment>, shiftMs: Long, options: DanmakuOptions,
    onView: (View?) -> Unit,
) {
    val context = LocalContext.current
    var size by remember { mutableStateOf(IntSize.Zero) }
    val font = remember(context) { ResourcesCompat.getFont(context, R.font.misans_semibold) }
    val layout by produceState<DanmakuLayout?>(null, comments, options, size) {
        value = null
        if (size.width > 0 && size.height > 0) value = withContext(Dispatchers.Default) {
            layoutComments(comments, options, size, font)
        }
    }
    AndroidView(
        factory = { DanmakuView(it, font) },
        modifier = Modifier.fillMaxSize().onSizeChanged { size = it },
        onRelease = { it.detachPlayer(); onView(null) },
        update = {
            it.bind(player, layout, shiftMs, options.opacity)
            onView(it)
        },
    )
}

private class DanmakuView(context: Context, font: Typeface?) : View(context), Player.Listener {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { typeface = font }
    private var player: Player? = null
    private var layout: DanmakuLayout? = null
    private var shift = 0L
    private var opacity = 255
    private val active = ArrayList<PlacedComment>()
    private var next = 0
    private var previous = Long.MIN_VALUE
    private var sampledAt = 0L
    private var lastRaw = Long.MIN_VALUE
    private var baseTime = 0L
    private var basePosition = 0L

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO; isFocusable = false }

    fun bind(newPlayer: Player, newLayout: DanmakuLayout?, shiftMs: Long, alphaPercent: Int) {
        val alpha = alphaPercent * 255 / 100
        if (player === newPlayer && layout === newLayout && shift == shiftMs && opacity == alpha) return
        if (player !== newPlayer) {
            detachPlayer()
            player = newPlayer
            newPlayer.addListener(this)
        }
        layout = newLayout
        shift = shiftMs
        opacity = alpha
        paint.textSize = newLayout?.textSize ?: 1f
        paint.strokeWidth = max(1f, paint.textSize / 15)
        paint.strokeJoin = Paint.Join.ROUND
        previous = Long.MIN_VALUE
        invalidate()
    }

    fun detachPlayer() { player?.removeListener(this); player = null; active.clear() }

    override fun onEvents(player: Player, events: Player.Events) {
        if (events.containsAny(Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_IS_PLAYING_CHANGED,
                Player.EVENT_PLAYBACK_PARAMETERS_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED)) {
            lastRaw = Long.MIN_VALUE
            invalidate()
        }
    }

    private fun mediaTime(player: Player): Long {
        val now = SystemClock.uptimeMillis()
        val playing = player.isPlaying
        val speed = player.playbackParameters.speed
        if (lastRaw == Long.MIN_VALUE || !playing || now - sampledAt >= 100) {
            val raw = player.currentPosition
            sampledAt = now
            if (raw != lastRaw || !playing) {
                basePosition = raw
                baseTime = now
                lastRaw = raw
            }
        }
        return basePosition + if (playing) ((now - baseTime).coerceAtMost(250) * speed).toLong() else 0L
    }

    override fun onDraw(canvas: Canvas) {
        val player = player ?: return
        val timeline = layout ?: return
        val cues = timeline.cues
        val t = mediaTime(player) - shift
        if (previous == Long.MIN_VALUE || t < previous || t - previous > 500) {
            active.clear()
            var lo = 0
            var hi = cues.size
            val start = t - timeline.longest
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (cues[mid].cue.time < start) lo = mid + 1 else hi = mid
            }
            next = lo
        }
        previous = t
        while (next < cues.size && cues[next].cue.time <= t) {
            val cue = cues[next++]
            if (cue.end > t) active.add(cue)
        }
        for (i in active.lastIndex downTo 0) {
            val placed = active[i]
            if (placed.end <= t) {
                val last = active.lastIndex
                if (i != last) active[i] = active[last]
                active.removeAt(last)
                continue
            }
            val cue = placed.cue
            val x = if (cue.mode == 1) width - (t - cue.time) * timeline.pixelsPerMs else (width - placed.width) / 2f
            paint.color = opacity shl 24
            paint.style = Paint.Style.STROKE
            canvas.drawText(cue.text, x, placed.baseline, paint)
            paint.color = (opacity shl 24) or cue.rgb
            paint.style = Paint.Style.FILL
            canvas.drawText(cue.text, x, placed.baseline, paint)
        }
        if (!player.isPlaying) return
        if (active.isNotEmpty()) postInvalidateOnAnimation()
        else if (next < cues.size) postInvalidateDelayed(((cues[next].cue.time - t) / player.playbackParameters.speed).toLong().coerceIn(1, 1000))
    }
}
