package com.github.gbandszxc.lunariafiles.browser

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.webkit.WebView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.gbandszxc.lunariafiles.browser.media.WebVideoSniffer
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserNavMode
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvActionTone
import com.github.gbandszxc.lunariafiles.ui.components.TvDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvMenuItem
import com.github.gbandszxc.lunariafiles.ui.theme.LocalTvMotionEnabled
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvMotion
import com.github.gbandszxc.lunariafiles.ui.theme.TvPillShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvRadius
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive

private const val CURSOR_SLOW_START_SPEED_DP = 115f
private const val CURSOR_BASE_SPEED_DP = 280f
private const val CURSOR_MAX_SPEED_DP = 1180f
private const val CURSOR_SLOW_PHASE_SEC = 0.18f
private const val CURSOR_RAMP_PHASE_SEC = 0.47f
private const val CURSOR_PRECISION_MIN_SPEED_DP = 42f
private const val CURSOR_PRECISION_MAX_SPEED_DP = 125f
private const val CURSOR_PRECISION_ACCEL_SEC = 0.45f
private const val EDGE_SCROLL_MARGIN_DP = 44f
private const val EDGE_SCROLL_MIN_SPEED_DP = 460f
private const val EDGE_SCROLL_MAX_SPEED_DP = 920f
private const val PROBE_DEBOUNCE_NANOS = 50_000_000L
private const val HOVER_SYNC_PRECISION_THROTTLE_NANOS = 24_000_000L
private const val HOVER_SYNC_THROTTLE_NANOS = 32_000_000L
private const val HOVER_SYNC_FAST_THROTTLE_NANOS = 55_000_000L
private const val JS_SCROLL_FALLBACK_COOLDOWN_NANOS = 90_000_000L
private const val PRESS_PULSE_MS = 130L
private const val DIAGONAL_INV_SQRT2 = 0.70710677f
private const val SMALL_TARGET_MAX_SIZE_DP = 180f
private const val SMALL_CURSOR_PULL_SIZE_DP = 56f
internal const val DEFAULT_TAP_HOLD_MS = 58L
internal const val MIN_TAP_HOLD_MS = 36L
internal const val MAX_TAP_HOLD_MS = 140L

/** 将遥控器确认键按压时长钳位到自然触摸点击窗口，避免 0ms 瞬发点击触发风控。 */
internal fun clampTapHoldDurationMs(rawDurationMs: Long): Long =
    if (rawDurationMs <= 0L) DEFAULT_TAP_HOLD_MS
    else rawDurationMs.coerceIn(MIN_TAP_HOLD_MS, MAX_TAP_HOLD_MS)

private val CURSOR_BOX_SIZE = 44.dp
private const val CURSOR_RING_NORMAL_DP = 12f
private const val CURSOR_RING_PRECISION_DP = 8f
private val TARGET_FRAME_PAD = 3.dp

/**
 * 磁吸光标精细减速状态。
 */
internal enum class CursorPrecisionState {
    /** 常规三段式平滑变速模式。 */
    Off,
    /** 按住返回键/修饰键组合微调中（松开即恢复常规速度）。 */
    Chord,
    /** 长按返回键已锁定精细慢速模式（单键红外遥控器兜底，再按返回恢复）。 */
    Locked,
}

/**
 * 计算磁吸光标实时移动速度（dp/s）：
 * - 精细模式：42 → 125 dp/s 柔和起落，便于瞄准大屏小图标；
 * - 常规模式：前 0.18s 保持 115 → 280 dp/s 温和起步，随后 0.47s 内平滑拉升至 1180 dp/s 跨屏巡航。
 */
internal fun computeCursorSpeedDp(holdDurationSec: Float, precisionMode: Boolean): Float {
    val safeHold = holdDurationSec.coerceAtLeast(0f)
    if (precisionMode) {
        val t = (safeHold / CURSOR_PRECISION_ACCEL_SEC).coerceIn(0f, 1f)
        val eased = t * t * (3f - 2f * t)
        return CURSOR_PRECISION_MIN_SPEED_DP +
            (CURSOR_PRECISION_MAX_SPEED_DP - CURSOR_PRECISION_MIN_SPEED_DP) * eased
    }
    if (safeHold <= CURSOR_SLOW_PHASE_SEC) {
        val t = (safeHold / CURSOR_SLOW_PHASE_SEC).coerceIn(0f, 1f)
        val eased = t * t * (3f - 2f * t)
        return CURSOR_SLOW_START_SPEED_DP +
            (CURSOR_BASE_SPEED_DP - CURSOR_SLOW_START_SPEED_DP) * eased
    }
    val t = ((safeHold - CURSOR_SLOW_PHASE_SEC) / CURSOR_RAMP_PHASE_SEC).coerceIn(0f, 1f)
    val eased = t * t * (3f - 2f * t)
    return CURSOR_BASE_SPEED_DP + (CURSOR_MAX_SPEED_DP - CURSOR_BASE_SPEED_DP) * eased
}

/** 计算单次轻点方向键的微调步进（dp）。 */
internal fun computeTapStepDp(precisionMode: Boolean): Float = if (precisionMode) 3.5f else 8f

/** 计算确认点击时的边缘磁吸容差（dp）；精细模式下收窄至 6dp 以防拉偏。 */
internal fun computeTapMarginDp(precisionMode: Boolean): Float = if (precisionMode) 6f else 28f

/**
 * 计算磁吸光标实际点击落点（纯 Kotlin）：
 * - 光标已处于目标矩形内时保留精确坐标，避免拖动或点按宽进度条时被拉向中心；
 * - 位于目标边缘容差内时，小按钮吸附中心，宽元素则钳位到矩形内最近点。
 */
internal fun resolveCursorTapPoint(
    cursorX: Float,
    cursorY: Float,
    snappedTarget: WebInteractiveTarget?,
    marginPx: Float,
    maxWidth: Float,
    maxHeight: Float,
    smallTargetMaxSizePx: Float = 360f,
): Pair<Float, Float> {
    val safeMaxW = maxWidth.coerceAtLeast(1f)
    val safeMaxH = maxHeight.coerceAtLeast(1f)
    if (snappedTarget == null) {
        return cursorX.coerceIn(0f, safeMaxW) to cursorY.coerceIn(0f, safeMaxH)
    }
    val inside = cursorX in snappedTarget.leftPx..snappedTarget.rightPx &&
        cursorY in snappedTarget.topPx..snappedTarget.bottomPx
    if (inside) {
        return cursorX.coerceIn(0f, safeMaxW) to cursorY.coerceIn(0f, safeMaxH)
    }
    val nearTarget = cursorX in (snappedTarget.leftPx - marginPx)..(snappedTarget.rightPx + marginPx) &&
        cursorY in (snappedTarget.topPx - marginPx)..(snappedTarget.bottomPx + marginPx)
    if (!nearTarget) {
        return cursorX.coerceIn(0f, safeMaxW) to cursorY.coerceIn(0f, safeMaxH)
    }
    val targetW = (snappedTarget.rightPx - snappedTarget.leftPx).coerceAtLeast(0f)
    val targetH = (snappedTarget.bottomPx - snappedTarget.topPx).coerceAtLeast(0f)
    if (targetW <= smallTargetMaxSizePx && targetH <= smallTargetMaxSizePx) {
        return snappedTarget.centerX.coerceIn(0f, safeMaxW) to snappedTarget.centerY.coerceIn(0f, safeMaxH)
    }
    val insetX = minOf(4f, targetW * 0.25f)
    val insetY = minOf(4f, targetH * 0.25f)
    val clampedX = cursorX.coerceIn(snappedTarget.leftPx + insetX, snappedTarget.rightPx - insetX)
    val clampedY = cursorY.coerceIn(snappedTarget.topPx + insetY, snappedTarget.bottomPx - insetY)
    return clampedX.coerceIn(0f, safeMaxW) to clampedY.coerceIn(0f, safeMaxH)
}

/**
 * 光学磁吸光标控制器：
 * - 以 Compose `MutableFloatState` 保存光标坐标，配合 `graphicsLayer` 实现 60fps 零重组 GPU 位移；
 * - 方向键连续按住时按非线性曲线（280dp/s → 1150dp/s）加速并支持 8 向斜向移动；
 * - 距屏幕边缘 ≤ 44dp 自动平滑滚动页面，停止移动 ~50ms 后触发轻量单次 DOM 吸附探针。
 */
internal class OpticalCursorController {
    private val _cursorX = mutableFloatStateOf(0f)
    private val _cursorY = mutableFloatStateOf(0f)

    val cursorX: Float get() = _cursorX.floatValue
    val cursorY: Float get() = _cursorY.floatValue

    var viewportWidth: Float = 0f
        private set
    var viewportHeight: Float = 0f
        private set

    var pressed: Boolean by mutableStateOf(false)
        private set

    var isMoving: Boolean by mutableStateOf(false)
        private set

    private val _precisionState = mutableStateOf(CursorPrecisionState.Off)
    val precisionState: CursorPrecisionState
        get() = _precisionState.value

    val isPrecisionMode: Boolean
        get() = _precisionState.value != CursorPrecisionState.Off

    val heldDirections: MutableSet<Int> = mutableSetOf()

    var snappedTarget: WebInteractiveTarget? by mutableStateOf(null)
        private set

    internal var density: Float = 2f

    private var cursorInitialized = false
    private var movedSinceDown = false
    private var lastMoveNanos = 0L
    private var lastHoverSyncNanos = 0L
    private var pendingHoverSync = false
    private var lastJsScrollFallbackNanos = 0L
    private var probePending = false
    private var probeGeneration = 0L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val releasePressRunnable = Runnable { pressed = false }
    private val wakeSignal = Channel<Unit>(Channel.CONFLATED)

    private val hoverPointerProps = arrayOf(
        MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_MOUSE
        },
    )
    private val hoverPointerCoords = arrayOf(
        MotionEvent.PointerCoords().apply {
            pressure = 0f
            size = 0f
        },
    )
    private val touchPointerProps = arrayOf(
        MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_FINGER
        },
    )
    private val touchPointerCoords = arrayOf(
        MotionEvent.PointerCoords().apply {
            pressure = 1.0f
            size = 0.04f
            touchMajor = 18f
            touchMinor = 18f
        },
    )

    private var pendingTapTarget: View? = null
    private var pendingTapDownTime: Long = 0L
    private var pendingTapX: Float = 0f
    private var pendingTapY: Float = 0f
    private val releaseTouchTapRunnable = Runnable { dispatchPendingTapUp() }

    /** 更新舞台视口尺寸；首次非零时自动将光标置于屏幕中心。 */
    fun updateViewportSize(widthPx: Float, heightPx: Float) {
        if (widthPx <= 0f || heightPx <= 0f) return
        viewportWidth = widthPx
        viewportHeight = heightPx
        if (!cursorInitialized) {
            cursorInitialized = true
            _cursorX.floatValue = widthPx * 0.5f
            _cursorY.floatValue = heightPx * 0.5f
        } else {
            _cursorX.floatValue = _cursorX.floatValue.coerceIn(0f, widthPx)
            _cursorY.floatValue = _cursorY.floatValue.coerceIn(0f, heightPx)
        }
    }

    /** 方向键按下：加入持续移动集合并唤醒帧循环。 */
    fun onDirectionDown(direction: Int) {
        if (direction !in WebNavigationProbe.DIRECTION_UP..WebNavigationProbe.DIRECTION_RIGHT) return
        if (heldDirections.add(direction)) {
            isMoving = true
            movedSinceDown = false
            wakeSignal.trySend(Unit)
        }
    }

    /** 方向键抬起：若期间未赶上首帧则补足单次微调步进，并在停止后排期 DOM 探测。 */
    fun onDirectionUp(direction: Int) {
        if (heldDirections.remove(direction) && heldDirections.isEmpty()) {
            isMoving = false
            if (!movedSinceDown && viewportWidth > 0f && viewportHeight > 0f) {
                val stepPx = computeTapStepDp(isPrecisionMode) * density
                val dx = when (direction) {
                    WebNavigationProbe.DIRECTION_RIGHT -> stepPx
                    WebNavigationProbe.DIRECTION_LEFT -> -stepPx
                    else -> 0f
                }
                val dy = when (direction) {
                    WebNavigationProbe.DIRECTION_DOWN -> stepPx
                    WebNavigationProbe.DIRECTION_UP -> -stepPx
                    else -> 0f
                }
                val nextX = (_cursorX.floatValue + dx).coerceIn(0f, viewportWidth)
                val nextY = (_cursorY.floatValue + dy).coerceIn(0f, viewportHeight)
                _cursorX.floatValue = nextX
                _cursorY.floatValue = nextY
                clearTargetIfFar(nextX, nextY)
                probeGeneration++
            }
            lastMoveNanos = System.nanoTime()
            pendingHoverSync = true
            probePending = true
            wakeSignal.trySend(Unit)
        }
    }

    /** 更新精细减速模式状态，并在按键移动中无缝重置加速计时。 */
    fun setPrecisionState(state: CursorPrecisionState) {
        if (_precisionState.value != state) {
            _precisionState.value = state
            if (heldDirections.isNotEmpty() || probePending) {
                wakeSignal.trySend(Unit)
            }
        }
    }

    /** 退出精细减速模式并恢复常规速度曲线。 */
    fun clearPrecisionMode() {
        setPrecisionState(CursorPrecisionState.Off)
    }

    /** 清理全部按住方向（弹窗、控制栏或模式切换时调用，防止按键粘滞）。 */
    fun clearHeldDirections() {
        heldDirections.clear()
        isMoving = false
    }

    /** 直接由触控板或外部指针增量驱动光标位移，零重组更新位置并在停顿后探测可点目标。 */
    fun moveByDelta(
        dxPx: Float,
        dyPx: Float,
        webView: WebView?,
        inputTargetView: View? = webView,
    ) {
        if (viewportWidth <= 0f || viewportHeight <= 0f) return
        val nextX = (_cursorX.floatValue + dxPx).coerceIn(0f, viewportWidth)
        val nextY = (_cursorY.floatValue + dyPx).coerceIn(0f, viewportHeight)
        if (nextX == _cursorX.floatValue && nextY == _cursorY.floatValue) return
        _cursorX.floatValue = nextX
        _cursorY.floatValue = nextY
        clearTargetIfFar(nextX, nextY)
        val nowNanos = System.nanoTime()
        val hoverTarget = inputTargetView ?: webView
        if (nowNanos - lastHoverSyncNanos >= HOVER_SYNC_THROTTLE_NANOS) {
            lastHoverSyncNanos = nowNanos
            dispatchGenericHover(hoverTarget, SystemClock.uptimeMillis(), MotionEvent.ACTION_HOVER_MOVE, nextX, nextY)
        }
        if (webView != null) {
            lastMoveNanos = nowNanos
            pendingHoverSync = true
            probePending = true
            probeGeneration++
            wakeSignal.trySend(Unit)
        }
    }

    /**
     * 运行光标帧循环；空闲时挂起在唤醒信号上不消耗帧预算。
     */
    suspend fun runLoop(
        webViewProvider: () -> WebView?,
        inputTargetProvider: () -> View? = webViewProvider,
        isMagneticMode: () -> Boolean,
        onCursorActivity: () -> Unit = {},
    ) {
        var lastFrameNanos = 0L
        var holdDurationSec = 0f
        var lastLoopPrecision = isPrecisionMode

        while (coroutineContext.isActive) {
            if (heldDirections.isEmpty() && !probePending && !pendingHoverSync) {
                lastFrameNanos = 0L
                holdDurationSec = 0f
                lastLoopPrecision = isPrecisionMode
                wakeSignal.receive()
                continue
            }

            withFrameNanos { frameNanos ->
                if (!isMagneticMode()) {
                    holdDurationSec = 0f
                    lastFrameNanos = 0L
                    probePending = false
                    pendingHoverSync = false
                    isMoving = false
                    return@withFrameNanos
                }

                val currentPrecision = isPrecisionMode
                if (currentPrecision != lastLoopPrecision) {
                    holdDurationSec = 0f
                    lastLoopPrecision = currentPrecision
                }

                val dt = if (lastFrameNanos == 0L) {
                    0.016f
                } else {
                    ((frameNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                }
                lastFrameNanos = frameNanos

                val inputTarget = inputTargetProvider() ?: webViewProvider()

                if (heldDirections.isNotEmpty()) {
                    movedSinceDown = true
                    holdDurationSec += dt
                    val speedDp = computeCursorSpeedDp(holdDurationSec, currentPrecision)
                    val speedPx = speedDp * density

                    var vx = (if (WebNavigationProbe.DIRECTION_RIGHT in heldDirections) 1f else 0f) -
                        (if (WebNavigationProbe.DIRECTION_LEFT in heldDirections) 1f else 0f)
                    var vy = (if (WebNavigationProbe.DIRECTION_DOWN in heldDirections) 1f else 0f) -
                        (if (WebNavigationProbe.DIRECTION_UP in heldDirections) 1f else 0f)
                    if (vx != 0f && vy != 0f) {
                        vx *= DIAGONAL_INV_SQRT2
                        vy *= DIAGONAL_INV_SQRT2
                    }

                    if (viewportWidth > 0f && viewportHeight > 0f) {
                        val nextX = (_cursorX.floatValue + vx * speedPx * dt).coerceIn(0f, viewportWidth)
                        val nextY = (_cursorY.floatValue + vy * speedPx * dt).coerceIn(0f, viewportHeight)
                        _cursorX.floatValue = nextX
                        _cursorY.floatValue = nextY
                        clearTargetIfFar(nextX, nextY)
                        val hoverThrottleNanos = when {
                            currentPrecision -> HOVER_SYNC_PRECISION_THROTTLE_NANOS
                            speedDp > 400f -> HOVER_SYNC_FAST_THROTTLE_NANOS
                            else -> HOVER_SYNC_THROTTLE_NANOS
                        }
                        if (frameNanos - lastHoverSyncNanos >= hoverThrottleNanos) {
                            lastHoverSyncNanos = frameNanos
                            dispatchGenericHover(
                                targetView = inputTarget,
                                eventTime = SystemClock.uptimeMillis(),
                                action = MotionEvent.ACTION_HOVER_MOVE,
                                x = nextX,
                                y = nextY,
                            )
                        }
                        if (!currentPrecision) {
                            val edgeEased = ((speedDp - CURSOR_BASE_SPEED_DP) / (CURSOR_MAX_SPEED_DP - CURSOR_BASE_SPEED_DP))
                                .coerceIn(0f, 1f)
                            handleEdgeAutoScroll(
                                webView = webViewProvider(),
                                vx = vx,
                                vy = vy,
                                eased = edgeEased,
                                dt = dt,
                                frameNanos = frameNanos,
                            )
                        }
                        onCursorActivity()
                    }
                    lastMoveNanos = frameNanos
                    pendingHoverSync = true
                    probePending = true
                    probeGeneration++
                } else {
                    holdDurationSec = 0f
                    if (pendingHoverSync) {
                        pendingHoverSync = false
                        lastHoverSyncNanos = frameNanos
                        dispatchGenericHover(
                            targetView = inputTarget,
                            eventTime = SystemClock.uptimeMillis(),
                            action = MotionEvent.ACTION_HOVER_MOVE,
                            x = _cursorX.floatValue,
                            y = _cursorY.floatValue,
                        )
                        onCursorActivity()
                    }
                    if (probePending && frameNanos - lastMoveNanos >= PROBE_DEBOUNCE_NANOS) {
                        probePending = false
                        val webView = webViewProvider()
                        if (webView != null) {
                            probeAtCurrentCursor(webView, inputTarget, currentPrecision)
                        }
                    }
                }
            }
        }
    }

    /** 在当前光标位置（小目标吸中心、宽目标保留准确 X/Y；精细模式收窄容差防拉偏）合成触摸点击并触发按压脉冲。 */
    fun clickAtCursor(
        inputTargetView: View?,
        holdDurationMs: Long = DEFAULT_TAP_HOLD_MS,
    ) {
        if (inputTargetView == null) return
        val marginPx = computeTapMarginDp(isPrecisionMode) * density
        val maxW = viewportWidth.coerceAtLeast(inputTargetView.width.toFloat()).coerceAtLeast(1f)
        val maxH = viewportHeight.coerceAtLeast(inputTargetView.height.toFloat()).coerceAtLeast(1f)
        val (tapX, tapY) = resolveCursorTapPoint(
            cursorX = _cursorX.floatValue,
            cursorY = _cursorY.floatValue,
            snappedTarget = snappedTarget,
            marginPx = marginPx,
            maxWidth = maxW,
            maxHeight = maxH,
            smallTargetMaxSizePx = SMALL_TARGET_MAX_SIZE_DP * density,
        )
        dispatchTouchTap(inputTargetView, tapX, tapY, holdDurationMs)
    }

    /** 点击空间焦点目标（优先坐标触摸以保留手势激活状态，坐标不可见时回退 JS `.click()`）。 */
    fun clickTarget(
        webView: WebView?,
        target: WebInteractiveTarget?,
        inputTargetView: View? = webView,
        holdDurationMs: Long = DEFAULT_TAP_HOLD_MS,
    ) {
        val touchView = inputTargetView ?: webView ?: return
        if (target == null) {
            triggerPressPulse()
            if (webView != null) WebNavigationProbe.clickFocusedElement(webView)
            return
        }
        val vw = touchView.width.toFloat()
        val vh = touchView.height.toFloat()
        if (vw > 0f && vh > 0f && target.centerX in 0f..vw && target.centerY in 0f..vh) {
            dispatchTouchTap(touchView, target.centerX, target.centerY, holdDurationMs)
        } else {
            triggerPressPulse()
            if (webView != null) WebNavigationProbe.clickFocusedElement(webView)
        }
    }

    /** 释放指针悬停与焦点状态，避免进入全屏或光标隐藏后播放器控制条粘滞不消。 */
    fun dismissHover(targetView: View?, webView: WebView? = null) {
        val resolvedTarget = targetView ?: webView
        if (resolvedTarget != null && resolvedTarget.isAttachedToWindow &&
            resolvedTarget.width > 0 && resolvedTarget.height > 0
        ) {
            val cx = resolvedTarget.width * 0.5f
            val cy = resolvedTarget.height * 0.5f
            val now = SystemClock.uptimeMillis()
            dispatchGenericHover(resolvedTarget, now, MotionEvent.ACTION_HOVER_MOVE, cx, cy)
            dispatchGenericHover(resolvedTarget, now + 4L, MotionEvent.ACTION_HOVER_EXIT, cx, cy)
        }
        webView?.evaluateJavascript(WebVideoSniffer.clearFullscreenHoverJs(), null)
    }

    /** 滚动 WebView；优先使用原生 `scrollBy`，无法滚动时自动降级到 JS 容器滚动。 */
    fun scrollWebView(webView: WebView?, dxPx: Float, dyPx: Float) {
        if (webView == null) return
        val ix = dxPx.roundToInt()
        val iy = dyPx.roundToInt()
        if (ix == 0 && iy == 0) return

        val actualDx = if (ix != 0 && webView.canScrollHorizontally(if (ix > 0) 1 else -1)) ix else 0
        val actualDy = if (iy != 0 && webView.canScrollVertically(if (iy > 0) 1 else -1)) iy else 0
        if (actualDx != 0 || actualDy != 0) {
            webView.scrollBy(actualDx, actualDy)
        } else {
            WebNavigationProbe.smoothScrollByJs(webView, dxPx, dyPx, smooth = false)
        }
    }

    /** 由空间焦点跳跃模式更新当前高亮目标，并同步记录位置以便切换回光标模式时无缝衔接。 */
    fun setFocusedTarget(target: WebInteractiveTarget?) {
        snappedTarget = target
        if (target != null && viewportWidth > 0f && viewportHeight > 0f) {
            _cursorX.floatValue = target.centerX.coerceIn(0f, viewportWidth)
            _cursorY.floatValue = target.centerY.coerceIn(0f, viewportHeight)
        }
    }

    fun clearTarget() {
        flushPendingTapUp()
        probePending = false
        probeGeneration++
        snappedTarget = null
    }

    /** 立即完成尚未落下的异步触摸抬起事件并释放目标视图引用，防止模式切换或退出时粘滞或泄漏。 */
    fun flushPendingTapUp() {
        mainHandler.removeCallbacks(releaseTouchTapRunnable)
        dispatchPendingTapUp()
    }

    fun resetToCenter() {
        probePending = false
        probeGeneration++
        snappedTarget = null
        if (viewportWidth > 0f && viewportHeight > 0f) {
            cursorInitialized = true
            _cursorX.floatValue = viewportWidth * 0.5f
            _cursorY.floatValue = viewportHeight * 0.5f
        }
    }

    private fun handleEdgeAutoScroll(
        webView: WebView?,
        vx: Float,
        vy: Float,
        eased: Float,
        dt: Float,
        frameNanos: Long,
    ) {
        if (webView == null) return
        val edgePx = EDGE_SCROLL_MARGIN_DP * density
        val scrollSpeed = (EDGE_SCROLL_MIN_SPEED_DP + (EDGE_SCROLL_MAX_SPEED_DP - EDGE_SCROLL_MIN_SPEED_DP) * eased) * density
        var dx = 0f
        var dy = 0f

        if (vx < 0f && _cursorX.floatValue <= edgePx) dx = -scrollSpeed * dt
        else if (vx > 0f && _cursorX.floatValue >= viewportWidth - edgePx) dx = scrollSpeed * dt

        if (vy < 0f && _cursorY.floatValue <= edgePx) dy = -scrollSpeed * dt
        else if (vy > 0f && _cursorY.floatValue >= viewportHeight - edgePx) dy = scrollSpeed * dt

        val ix = dx.roundToInt()
        val iy = dy.roundToInt()
        if (ix == 0 && iy == 0) return

        val canX = ix != 0 && webView.canScrollHorizontally(if (ix > 0) 1 else -1)
        val canY = iy != 0 && webView.canScrollVertically(if (iy > 0) 1 else -1)
        if (canX || canY) {
            webView.scrollBy(if (canX) ix else 0, if (canY) iy else 0)
        } else if (frameNanos - lastJsScrollFallbackNanos >= JS_SCROLL_FALLBACK_COOLDOWN_NANOS) {
            lastJsScrollFallbackNanos = frameNanos
            WebNavigationProbe.smoothScrollByJs(webView, dx * 3f, dy * 3f, smooth = false)
        }
    }

    private fun probeAtCurrentCursor(
        webView: WebView,
        inputTargetView: View? = webView,
        precisionMode: Boolean = isPrecisionMode,
    ) {
        val gen = ++probeGeneration
        val x = _cursorX.floatValue
        val y = _cursorY.floatValue
        val vw = inputTargetView?.width?.takeIf { it > 0 }
            ?: viewportWidth.roundToInt().takeIf { it > 0 }
            ?: webView.width
        val vh = inputTargetView?.height?.takeIf { it > 0 }
            ?: viewportHeight.roundToInt().takeIf { it > 0 }
            ?: webView.height
        WebNavigationProbe.probeInteractiveTargetAt(
            webView = webView,
            viewX = x,
            viewY = y,
            viewportWidthPx = vw,
            viewportHeightPx = vh,
            precisionMode = precisionMode,
        ) { target ->
            if (gen != probeGeneration || heldDirections.isNotEmpty()) return@probeInteractiveTargetAt
            snappedTarget = target
            if (target != null && !isPrecisionMode && viewportWidth > 0f && viewportHeight > 0f) {
                val w = target.rightPx - target.leftPx
                val h = target.bottomPx - target.topPx
                val smallThreshold = SMALL_CURSOR_PULL_SIZE_DP * density
                if (w in 4f..smallThreshold && h in 4f..smallThreshold) {
                    if (x !in target.leftPx..target.rightPx || y !in target.topPx..target.bottomPx) {
                        _cursorX.floatValue = target.centerX.coerceIn(0f, viewportWidth)
                        _cursorY.floatValue = target.centerY.coerceIn(0f, viewportHeight)
                    }
                } else if (w > 6f && h > 6f) {
                    val clampedX = x.coerceIn(target.leftPx + 2f, target.rightPx - 2f)
                    val clampedY = y.coerceIn(target.topPx + 2f, target.bottomPx - 2f)
                    if (clampedX != x || clampedY != y) {
                        _cursorX.floatValue = clampedX.coerceIn(0f, viewportWidth)
                        _cursorY.floatValue = clampedY.coerceIn(0f, viewportHeight)
                    }
                }
            }
        }
    }

    private fun clearTargetIfFar(x: Float, y: Float) {
        val target = snappedTarget ?: return
        val slackPx = 16f * density
        if (x !in (target.leftPx - slackPx)..(target.rightPx + slackPx) ||
            y !in (target.topPx - slackPx)..(target.bottomPx + slackPx)
        ) {
            snappedTarget = null
        }
    }

    private fun dispatchGenericHover(
        targetView: View?,
        eventTime: Long,
        action: Int,
        x: Float,
        y: Float,
    ) {
        if (targetView == null || !targetView.isAttachedToWindow ||
            targetView.width <= 0 || targetView.height <= 0
        ) {
            return
        }
        val clampedX = x.coerceIn(0f, (targetView.width - 1).coerceAtLeast(0).toFloat())
        val clampedY = y.coerceIn(0f, (targetView.height - 1).coerceAtLeast(0).toFloat())
        hoverPointerCoords[0].apply {
            this.x = clampedX
            this.y = clampedY
            pressure = 0f
            size = 0f
        }
        val event = MotionEvent.obtain(
            eventTime,
            eventTime,
            action,
            1,
            hoverPointerProps,
            hoverPointerCoords,
            0,
            0,
            1.0f,
            1.0f,
            0,
            0,
            InputDevice.SOURCE_MOUSE,
            0,
        )
        targetView.dispatchGenericMotionEvent(event)
        event.recycle()
    }

    private fun dispatchTouchTap(
        targetView: View,
        x: Float,
        y: Float,
        holdDurationMs: Long,
    ) {
        if (!targetView.isAttachedToWindow || targetView.width <= 0 || targetView.height <= 0) return
        flushPendingTapUp()
        triggerPressPulse()
        val clampedX = x.coerceIn(0f, (targetView.width - 1).coerceAtLeast(0).toFloat())
        val clampedY = y.coerceIn(0f, (targetView.height - 1).coerceAtLeast(0).toFloat())
        val downTime = SystemClock.uptimeMillis()
        touchPointerCoords[0].apply {
            this.x = clampedX
            this.y = clampedY
            pressure = 1.0f
            size = 0.04f
            touchMajor = 18f
            touchMinor = 18f
        }
        val downEvent = MotionEvent.obtain(
            downTime,
            downTime,
            MotionEvent.ACTION_DOWN,
            1,
            touchPointerProps,
            touchPointerCoords,
            0,
            0,
            1.0f,
            1.0f,
            0,
            0,
            InputDevice.SOURCE_TOUCHSCREEN,
            0,
        )
        targetView.dispatchTouchEvent(downEvent)
        downEvent.recycle()

        pendingTapTarget = targetView
        pendingTapDownTime = downTime
        pendingTapX = clampedX
        pendingTapY = clampedY
        mainHandler.postDelayed(releaseTouchTapRunnable, clampTapHoldDurationMs(holdDurationMs))
    }

    private fun dispatchPendingTapUp() {
        val target = pendingTapTarget ?: return
        val downTime = pendingTapDownTime
        val x = pendingTapX
        val y = pendingTapY
        pendingTapTarget = null
        pendingTapDownTime = 0L
        if (!target.isAttachedToWindow || target.width <= 0 || target.height <= 0) return
        val clampedX = x.coerceIn(0f, (target.width - 1).coerceAtLeast(0).toFloat())
        val clampedY = y.coerceIn(0f, (target.height - 1).coerceAtLeast(0).toFloat())
        val eventTime = SystemClock.uptimeMillis().coerceAtLeast(downTime + 1L)
        touchPointerCoords[0].apply {
            this.x = clampedX
            this.y = clampedY
            pressure = 0.0f
            size = 0.04f
            touchMajor = 18f
            touchMinor = 18f
        }
        val upEvent = MotionEvent.obtain(
            downTime,
            eventTime,
            MotionEvent.ACTION_UP,
            1,
            touchPointerProps,
            touchPointerCoords,
            0,
            0,
            1.0f,
            1.0f,
            0,
            0,
            InputDevice.SOURCE_TOUCHSCREEN,
            0,
        )
        target.dispatchTouchEvent(upEvent)
        upEvent.recycle()
    }

    private fun triggerPressPulse() {
        mainHandler.removeCallbacks(releasePressRunnable)
        pressed = true
        mainHandler.postDelayed(releasePressRunnable, PRESS_PULSE_MS)
    }
}

/**
 * 网页光学磁吸光标与目标高亮叠加层：
 * - 光标位移仅通过 `graphicsLayer { translationX / translationY }` 驱动，确保 60fps 移动零重组；
 * - 磁吸或焦点跳跃锁定目标时绘制 `OpticalFrame` 棱环并在左下角展示精简动作提示药丸。
 */
@Composable
internal fun OpticalCursorOverlay(
    controller: OpticalCursorController,
    navMode: BrowserNavMode,
    webViewProvider: () -> WebView?,
    inputTargetProvider: () -> View? = webViewProvider,
    inputActive: Boolean = true,
    visible: Boolean = true,
    onCursorActivity: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current.density
    controller.density = density

    val motionEnabled = LocalTvMotionEnabled.current
    val latestWebViewProvider by rememberUpdatedState(webViewProvider)
    val latestInputTargetProvider by rememberUpdatedState(inputTargetProvider)
    val latestNavMode by rememberUpdatedState(navMode)
    val latestInputActive by rememberUpdatedState(inputActive)
    val latestOnCursorActivity by rememberUpdatedState(onCursorActivity)

    val overlayAlpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = TvMotion.colorSpec(motionEnabled, durationMs = if (visible) 140 else 220),
        label = "optical-cursor-visibility",
    )

    LaunchedEffect(controller) {
        controller.runLoop(
            webViewProvider = { latestWebViewProvider() },
            inputTargetProvider = { latestInputTargetProvider() },
            isMagneticMode = { latestInputActive && latestNavMode == BrowserNavMode.MagneticCursor },
            onCursorActivity = { latestOnCursorActivity() },
        )
    }

    LaunchedEffect(inputActive, navMode) {
        if (!inputActive) {
            controller.clearHeldDirections()
        }
        if (navMode == BrowserNavMode.ScrollReader) {
            controller.clearHeldDirections()
            controller.clearTarget()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { size ->
                controller.updateViewportSize(size.width.toFloat(), size.height.toFloat())
            }
            .graphicsLayer { alpha = overlayAlpha },
    ) {
        if (overlayAlpha <= 0.01f) return@Box

        val showTargetFrame = navMode == BrowserNavMode.MagneticCursor || navMode == BrowserNavMode.SpatialFocus
        val snapped = if (showTargetFrame) controller.snappedTarget else null

        if (snapped != null) {
            SnappedTargetHighlight(target = snapped)
            if (snapped.label.isNotBlank() || !snapped.href.isNullOrBlank()) {
                TargetHintPill(
                    target = snapped,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = TvSpacing.xl, bottom = TvSpacing.xl),
                )
            }
        }

        if (navMode == BrowserNavMode.MagneticCursor) {
            val precisionState = controller.precisionState
            if (precisionState != CursorPrecisionState.Off) {
                PrecisionModePill(
                    precisionState = precisionState,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = TvSpacing.xl, bottom = TvSpacing.xl),
                )
            }
            OpticalCursorRing(
                controller = controller,
                isSnapped = snapped != null,
                precisionMode = precisionState != CursorPrecisionState.Off,
            )
        }
    }
}

@Composable
private fun SnappedTargetHighlight(target: WebInteractiveTarget) {
    Canvas(Modifier.fillMaxSize()) {
        val pad = TARGET_FRAME_PAD.toPx()
        val corner = TvRadius.xs.toPx()
        val left = (target.leftPx - pad).coerceAtLeast(1f)
        val top = (target.topPx - pad).coerceAtLeast(1f)
        val right = (target.rightPx + pad).coerceAtMost(size.width - 1f)
        val bottom = (target.bottomPx + pad).coerceAtMost(size.height - 1f)
        val width = (right - left).coerceAtLeast(0f)
        val height = (bottom - top).coerceAtLeast(0f)
        if (width <= 2f || height <= 2f) return@Canvas

        val topLeft = Offset(left, top)
        val rectSize = Size(width, height)
        val cornerRadius = CornerRadius(corner, corner)

        drawRoundRect(
            color = TvColors.FocusGlow.copy(alpha = 0.10f),
            topLeft = topLeft,
            size = rectSize,
            cornerRadius = cornerRadius,
        )
        drawRoundRect(
            color = TvColors.FocusGlow,
            topLeft = topLeft,
            size = rectSize,
            cornerRadius = cornerRadius,
            style = Stroke(width = 6.dp.toPx()),
        )
        drawRoundRect(
            color = TvColors.FocusRing,
            topLeft = topLeft,
            size = rectSize,
            cornerRadius = cornerRadius,
            style = Stroke(width = 2.dp.toPx()),
        )
    }
}

@Composable
private fun OpticalCursorRing(
    controller: OpticalCursorController,
    isSnapped: Boolean,
    precisionMode: Boolean,
) {
    val motionEnabled = LocalTvMotionEnabled.current
    val pressScaleState = animateFloatAsState(
        targetValue = if (controller.pressed) 0.85f else 1f,
        animationSpec = TvMotion.pressSpring(motionEnabled),
        label = "optical-cursor-press",
    )
    val ringRadiusDpState = animateFloatAsState(
        targetValue = if (precisionMode) CURSOR_RING_PRECISION_DP else CURSOR_RING_NORMAL_DP,
        animationSpec = TvMotion.focusSpring(motionEnabled),
        label = "optical-cursor-precision-radius",
    )

    Canvas(
        modifier = Modifier
            .size(CURSOR_BOX_SIZE)
            .graphicsLayer {
                val half = size.width * 0.5f
                translationX = controller.cursorX - half
                translationY = controller.cursorY - half
                val scale = pressScaleState.value
                scaleX = scale
                scaleY = scale
            },
    ) {
        val center = Offset(size.width * 0.5f, size.height * 0.5f)
        val radius = ringRadiusDpState.value.dp.toPx()

        if (precisionMode) {
            val tickInner = radius + 1.5.dp.toPx()
            val tickOuter = radius + 5.5.dp.toPx()
            val outlineStroke = 2.8.dp.toPx()
            val innerStroke = 1.4.dp.toPx()
            val tickColor = if (isSnapped) TvColors.FocusRing else TvColors.Accent
            val tickDark = TvColors.OnFocus.copy(alpha = 0.72f)
            val dirs = arrayOf(
                Offset(0f, -1f),
                Offset(0f, 1f),
                Offset(-1f, 0f),
                Offset(1f, 0f),
            )
            for (d in dirs) {
                val p1 = Offset(center.x + d.x * tickInner, center.y + d.y * tickInner)
                val p2 = Offset(center.x + d.x * tickOuter, center.y + d.y * tickOuter)
                drawLine(color = tickDark, start = p1, end = p2, strokeWidth = outlineStroke)
                drawLine(color = tickColor, start = p1, end = p2, strokeWidth = innerStroke)
            }
        }

        drawCircle(
            color = TvColors.OnFocus.copy(alpha = 0.52f),
            radius = radius,
            center = center,
            style = Stroke(width = 3.5.dp.toPx()),
        )
        drawCircle(
            color = when {
                isSnapped -> TvColors.AccentSoft
                precisionMode -> TvColors.Accent.copy(alpha = 0.14f)
                else -> TvColors.Focus.copy(alpha = 0.16f)
            },
            radius = radius,
            center = center,
        )
        drawCircle(
            color = if (precisionMode) TvColors.Accent else TvColors.FocusRing,
            radius = radius,
            center = center,
            style = Stroke(width = 2.dp.toPx()),
        )
        drawCircle(
            color = TvColors.OnFocus.copy(alpha = 0.65f),
            radius = 3.2.dp.toPx(),
            center = center,
        )
        drawCircle(
            color = if (isSnapped || precisionMode) TvColors.Accent else TvColors.FocusRing,
            radius = 2.2.dp.toPx(),
            center = center,
        )
    }
}

@Composable
private fun PrecisionModePill(
    precisionState: CursorPrecisionState,
    modifier: Modifier = Modifier,
) {
    val label = when (precisionState) {
        CursorPrecisionState.Chord -> "精细微调 · 松开返回恢复"
        CursorPrecisionState.Locked -> "精细光标 · 按返回恢复"
        CursorPrecisionState.Off -> return
    }
    Row(
        modifier = modifier
            .tvLiquidGlass(TvPillShape, tint = TvColors.GlassOverlay, elevationShadow = true)
            .padding(horizontal = TvSpacing.lg, vertical = TvSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
    ) {
        Canvas(modifier = Modifier.size(8.dp)) {
            drawCircle(color = TvColors.Accent)
        }
        Text(
            text = label,
            color = TvColors.TextPrimary,
            style = TvType.label,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun TargetHintPill(
    target: WebInteractiveTarget,
    modifier: Modifier = Modifier,
) {
    val primaryText = target.label.ifBlank { target.href.orEmpty() }
    val actionHint = if (target.isEditable) "确认后可扫码输入" else "确认点击 · 长按菜单"

    Row(
        modifier = modifier
            .widthIn(max = 560.dp)
            .tvLiquidGlass(TvPillShape, tint = TvColors.GlassOverlay, elevationShadow = true)
            .padding(horizontal = TvSpacing.lg, vertical = TvSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
    ) {
        Text(
            text = primaryText,
            color = TvColors.TextPrimary,
            style = TvType.label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Text(
            text = "·",
            color = TvColors.TextSecondary,
            style = TvType.meta,
        )
        Text(
            text = actionHint,
            color = TvColors.TextSecondary,
            style = TvType.meta,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * 长按确认键唤起的网页链接/元素上下文操作玻璃弹窗。
 */
@Composable
internal fun LinkContextMenuDialog(
    target: WebInteractiveTarget?,
    onDismissRequest: () -> Unit,
    onOpenInCurrentTab: (String) -> Unit,
    onOpenInNewTab: (String) -> Unit,
    onAddBookmark: (url: String, title: String) -> Unit,
    onDownloadLink: (String) -> Unit,
    onOpenInPhone: (String) -> Unit,
    fallbackPageUrl: String = "",
    fallbackPageTitle: String = "",
    onCopied: (() -> Unit)? = null,
) {
    if (target == null) return

    val context = LocalContext.current
    val firstFocusRequester = remember { FocusRequester() }
    val linkHref = target.href?.takeIf { it.isNotBlank() }
    val actionUrl = linkHref ?: fallbackPageUrl.takeIf { it.isNotBlank() }
    val title = target.label.ifBlank { linkHref ?: fallbackPageTitle.ifBlank { "链接操作" } }
    val bookmarkTitle = target.label.ifBlank { fallbackPageTitle.ifBlank { actionUrl.orEmpty() } }

    LaunchedEffect(target) {
        runCatching { firstFocusRequester.requestFocus() }
    }

    TvDialog(
        visible = true,
        onDismissRequest = onDismissRequest,
        title = title,
        icon = TvIcons.Link,
        width = 460.dp,
        titleMaxLines = 2,
        content = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(TvSpacing.xs),
            ) {
                if (linkHref != null) {
                    TvMenuItem(
                        icon = TvIcons.ArrowRight,
                        label = "当前页打开",
                        focusRequester = firstFocusRequester,
                        onClick = {
                            onDismissRequest()
                            onOpenInCurrentTab(linkHref)
                        },
                    )
                    TvMenuItem(
                        icon = TvIcons.ExternalLink,
                        label = "新标签打开",
                        onClick = {
                            onDismissRequest()
                            onOpenInNewTab(linkHref)
                        },
                    )
                }
                if (actionUrl != null) {
                    TvMenuItem(
                        icon = TvIcons.Copy,
                        label = "复制链接地址",
                        focusRequester = if (linkHref == null) firstFocusRequester else null,
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            clipboard?.setPrimaryClip(ClipData.newPlainText("url", actionUrl))
                            onCopied?.invoke()
                            onDismissRequest()
                        },
                    )
                    TvMenuItem(
                        icon = TvIcons.Bookmark,
                        label = "加入书签",
                        onClick = {
                            onDismissRequest()
                            onAddBookmark(actionUrl, bookmarkTitle)
                        },
                    )
                    TvMenuItem(
                        icon = TvIcons.Download,
                        label = "下载此链接",
                        onClick = {
                            onDismissRequest()
                            onDownloadLink(actionUrl)
                        },
                    )
                    TvMenuItem(
                        icon = TvIcons.Smartphone,
                        label = "手机扫码打开",
                        onClick = {
                            onDismissRequest()
                            onOpenInPhone(actionUrl)
                        },
                    )
                } else {
                    Text(
                        text = "当前聚焦元素未包含可操作的链接地址",
                        color = TvColors.TextSecondary,
                        style = TvType.body,
                        modifier = Modifier.padding(vertical = TvSpacing.sm),
                    )
                }
            }
        },
        actions = {
            TvActionButton(
                icon = null,
                label = "取消",
                onClick = onDismissRequest,
                tone = TvActionTone.Neutral,
            )
        },
    )
}
