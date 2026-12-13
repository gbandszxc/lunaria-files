package com.github.gbandszxc.lunariafiles.browser

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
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

private const val CURSOR_BASE_SPEED_DP = 280f
private const val CURSOR_MAX_SPEED_DP = 1150f
private const val CURSOR_ACCEL_SEC = 0.55f
private const val EDGE_SCROLL_MARGIN_DP = 44f
private const val EDGE_SCROLL_MIN_SPEED_DP = 460f
private const val EDGE_SCROLL_MAX_SPEED_DP = 920f
private const val PROBE_DEBOUNCE_NANOS = 50_000_000L
private const val JS_SCROLL_FALLBACK_COOLDOWN_NANOS = 90_000_000L
private const val PRESS_PULSE_MS = 130L
private const val DIAGONAL_INV_SQRT2 = 0.70710677f

private val CURSOR_BOX_SIZE = 36.dp
private val CURSOR_RING_RADIUS = 12.dp
private val TARGET_FRAME_PAD = 3.dp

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

    val heldDirections: MutableSet<Int> = mutableSetOf()

    var snappedTarget: WebInteractiveTarget? by mutableStateOf(null)
        private set

    internal var density: Float = 2f

    private var cursorInitialized = false
    private var movedSinceDown = false
    private var lastMoveNanos = 0L
    private var lastJsScrollFallbackNanos = 0L
    private var probePending = false
    private var probeGeneration = 0L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val releasePressRunnable = Runnable { pressed = false }
    private val wakeSignal = Channel<Unit>(Channel.CONFLATED)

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
            movedSinceDown = false
            wakeSignal.trySend(Unit)
        }
    }

    /** 方向键抬起：若期间未赶上首帧则补足单次微调步进，并在停止后排期 DOM 探测。 */
    fun onDirectionUp(direction: Int) {
        if (heldDirections.remove(direction) && heldDirections.isEmpty()) {
            if (!movedSinceDown && viewportWidth > 0f && viewportHeight > 0f) {
                val stepPx = 18f * density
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
            probePending = true
            wakeSignal.trySend(Unit)
        }
    }

    /** 清理全部按住方向（弹窗、控制栏或模式切换时调用，防止按键粘滞）。 */
    fun clearHeldDirections() {
        heldDirections.clear()
    }

    /** 直接由触控板或外部指针增量驱动光标位移，零重组更新位置并在停顿后探测可点目标。 */
    fun moveByDelta(dxPx: Float, dyPx: Float, webView: WebView?) {
        if (viewportWidth <= 0f || viewportHeight <= 0f) return
        val nextX = (_cursorX.floatValue + dxPx).coerceIn(0f, viewportWidth)
        val nextY = (_cursorY.floatValue + dyPx).coerceIn(0f, viewportHeight)
        if (nextX == _cursorX.floatValue && nextY == _cursorY.floatValue) return
        _cursorX.floatValue = nextX
        _cursorY.floatValue = nextY
        clearTargetIfFar(nextX, nextY)
        if (webView != null) {
            lastMoveNanos = System.nanoTime()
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
        isMagneticMode: () -> Boolean,
    ) {
        var lastFrameNanos = 0L
        var holdDurationSec = 0f

        while (coroutineContext.isActive) {
            if (heldDirections.isEmpty() && !probePending) {
                lastFrameNanos = 0L
                holdDurationSec = 0f
                wakeSignal.receive()
                continue
            }

            withFrameNanos { frameNanos ->
                if (!isMagneticMode()) {
                    holdDurationSec = 0f
                    lastFrameNanos = 0L
                    probePending = false
                    return@withFrameNanos
                }

                val dt = if (lastFrameNanos == 0L) {
                    0.016f
                } else {
                    ((frameNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                }
                lastFrameNanos = frameNanos

                if (heldDirections.isNotEmpty()) {
                    movedSinceDown = true
                    holdDurationSec += dt
                    val t = (holdDurationSec / CURSOR_ACCEL_SEC).coerceIn(0f, 1f)
                    val eased = t * t * (3f - 2f * t)
                    val speedPx = (CURSOR_BASE_SPEED_DP + (CURSOR_MAX_SPEED_DP - CURSOR_BASE_SPEED_DP) * eased) * density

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
                        handleEdgeAutoScroll(
                            webView = webViewProvider(),
                            vx = vx,
                            vy = vy,
                            eased = eased,
                            dt = dt,
                            frameNanos = frameNanos,
                        )
                    }
                    lastMoveNanos = frameNanos
                    probePending = true
                    probeGeneration++
                } else {
                    holdDurationSec = 0f
                    if (probePending && frameNanos - lastMoveNanos >= PROBE_DEBOUNCE_NANOS) {
                        probePending = false
                        val webView = webViewProvider()
                        if (webView != null) {
                            probeAtCurrentCursor(webView)
                        }
                    }
                }
            }
        }
    }

    /** 在当前光标位置（若已吸附且光标仍在目标邻域内则取目标中心）合成触摸点击并触发按压脉冲。 */
    fun clickAtCursor(webView: WebView?) {
        if (webView == null) return
        val marginPx = 28f * density
        val maxW = viewportWidth.coerceAtLeast(webView.width.toFloat()).coerceAtLeast(1f)
        val maxH = viewportHeight.coerceAtLeast(webView.height.toFloat()).coerceAtLeast(1f)
        val nearTarget = snappedTarget?.takeIf { target ->
            _cursorX.floatValue in (target.leftPx - marginPx)..(target.rightPx + marginPx) &&
                _cursorY.floatValue in (target.topPx - marginPx)..(target.bottomPx + marginPx)
        }

        val tapX = (nearTarget?.centerX ?: _cursorX.floatValue).coerceIn(0f, maxW)
        val tapY = (nearTarget?.centerY ?: _cursorY.floatValue).coerceIn(0f, maxH)
        dispatchTouchTap(webView, tapX, tapY)
    }

    /** 点击空间焦点目标（优先坐标触摸以保留手势激活状态，坐标不可见时回退 JS `.click()`）。 */
    fun clickTarget(webView: WebView?, target: WebInteractiveTarget?) {
        if (webView == null) return
        if (target == null) {
            triggerPressPulse()
            WebNavigationProbe.clickFocusedElement(webView)
            return
        }
        val vw = webView.width.toFloat()
        val vh = webView.height.toFloat()
        if (vw > 0f && vh > 0f && target.centerX in 0f..vw && target.centerY in 0f..vh) {
            dispatchTouchTap(webView, target.centerX, target.centerY)
        } else {
            triggerPressPulse()
            WebNavigationProbe.clickFocusedElement(webView)
        }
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
        probePending = false
        probeGeneration++
        snappedTarget = null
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

    private fun probeAtCurrentCursor(webView: WebView) {
        val gen = ++probeGeneration
        val x = _cursorX.floatValue
        val y = _cursorY.floatValue
        WebNavigationProbe.probeInteractiveTargetAt(webView, x, y) { target ->
            if (gen != probeGeneration || heldDirections.isNotEmpty()) return@probeInteractiveTargetAt
            snappedTarget = target
            if (target != null && viewportWidth > 0f && viewportHeight > 0f) {
                val w = target.rightPx - target.leftPx
                val h = target.bottomPx - target.topPx
                if (w > 6f && h > 6f) {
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

    private fun dispatchTouchTap(webView: WebView, x: Float, y: Float) {
        triggerPressPulse()
        val downTime = SystemClock.uptimeMillis()
        val downEvent = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }
        val upEvent = MotionEvent.obtain(downTime, downTime + 45L, MotionEvent.ACTION_UP, x, y, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }
        webView.dispatchTouchEvent(downEvent)
        webView.dispatchTouchEvent(upEvent)
        downEvent.recycle()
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
    visible: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current.density
    controller.density = density

    val latestWebViewProvider by rememberUpdatedState(webViewProvider)
    val latestNavMode by rememberUpdatedState(navMode)
    val latestVisible by rememberUpdatedState(visible)

    LaunchedEffect(controller) {
        controller.runLoop(
            webViewProvider = { latestWebViewProvider() },
            isMagneticMode = { latestVisible && latestNavMode == BrowserNavMode.MagneticCursor },
        )
    }

    LaunchedEffect(visible, navMode) {
        if (!visible) {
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
            },
    ) {
        if (!visible) return@Box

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
            OpticalCursorRing(
                controller = controller,
                isSnapped = snapped != null,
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
) {
    val motionEnabled = LocalTvMotionEnabled.current
    val pressScaleState = animateFloatAsState(
        targetValue = if (controller.pressed) 0.85f else 1f,
        animationSpec = TvMotion.pressSpring(motionEnabled),
        label = "optical-cursor-press",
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
        val radius = CURSOR_RING_RADIUS.toPx()

        drawCircle(
            color = TvColors.OnFocus.copy(alpha = 0.52f),
            radius = radius,
            center = center,
            style = Stroke(width = 3.5.dp.toPx()),
        )
        drawCircle(
            color = if (isSnapped) TvColors.AccentSoft else TvColors.Focus.copy(alpha = 0.16f),
            radius = radius,
            center = center,
        )
        drawCircle(
            color = TvColors.FocusRing,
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
            color = if (isSnapped) TvColors.Accent else TvColors.FocusRing,
            radius = 2.2.dp.toPx(),
            center = center,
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
