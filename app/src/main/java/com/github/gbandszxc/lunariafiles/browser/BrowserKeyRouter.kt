package com.github.gbandszxc.lunariafiles.browser

import android.animation.ValueAnimator
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent as AndroidKeyEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.webkit.WebView
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserNavMode
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutAction
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutBindings
import kotlin.math.roundToInt

/**
 * 网页浏览舞台遥控器按键路由器：
 * 当控制栏、弹窗、全屏视频与主页均未遮挡时，按当前导航模式分派方向键、确认键、翻页键与媒体键。
 * 菜单键与返回键始终保留给外层 `BrowserActivity` 统一处理。
 */
internal class BrowserKeyRouter(
    private val cursorController: OpticalCursorController,
    private val onOpenControls: () -> Unit,
    private val onLongPressTarget: (WebInteractiveTarget?) -> Unit,
    private val onNavigateBack: () -> Unit,
    private val onNavigateForward: () -> Unit,
    private val onMediaPlayPause: (() -> Unit)? = null,
) {
    private enum class EdgeNavAction { Back, Forward }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val scrollInterpolator = DecelerateInterpolator()

    private var okPressActive = false
    private var longPressFired = false
    private var okPressNavMode = BrowserNavMode.MagneticCursor
    private var pendingEdgeNav: EdgeNavAction? = null
    private var lastSpatialMoveMs = 0L
    private var activeScrollAnimator: ValueAnimator? = null

    private val longPressRunnable = Runnable {
        if (!okPressActive) return@Runnable
        longPressFired = true
        okPressActive = false
        onLongPressTarget(cursorController.snappedTarget)
    }

    /**
     * 处理来自 `BrowserActivity.dispatchKeyEvent` 的底层按键事件；返回 `true` 表示事件已消费。
     */
    fun handleKeyEvent(
        event: AndroidKeyEvent,
        webView: WebView?,
        navMode: BrowserNavMode,
        shortcuts: ShortcutBindings = ShortcutBindings.Default,
        isStageActive: Boolean = true,
        inputTargetView: View? = webView,
        allowLongPress: Boolean = true,
    ): Boolean {
        if (!isStageActive) {
            reset()
            return false
        }

        val keyCode = event.keyCode
        if (keyCode == AndroidKeyEvent.KEYCODE_BACK ||
            keyCode == AndroidKeyEvent.KEYCODE_MENU ||
            shortcuts.matches(ShortcutAction.BrowserMenu, keyCode)
        ) {
            cancelLongPress()
            cursorController.clearHeldDirections()
            return false
        }

        if (keyCode == AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            val handler = onMediaPlayPause ?: return false
            if (event.action == AndroidKeyEvent.ACTION_DOWN) return true
            if (event.action == AndroidKeyEvent.ACTION_UP && !event.isCanceled) {
                handler()
                return true
            }
            return true
        }

        if (isConfirmKey(keyCode)) {
            return handleConfirmKey(event, webView, navMode, inputTargetView, allowLongPress)
        }

        if (keyCode == AndroidKeyEvent.KEYCODE_PAGE_UP || keyCode == AndroidKeyEvent.KEYCODE_PAGE_DOWN) {
            if (event.action == AndroidKeyEvent.ACTION_DOWN) {
                val fraction = if (keyCode == AndroidKeyEvent.KEYCODE_PAGE_UP) -PAGE_SCROLL_FRACTION else PAGE_SCROLL_FRACTION
                smoothScroll(webView, verticalFraction = fraction)
            }
            return true
        }

        val direction = mapDpadDirection(keyCode) ?: return false
        return handleDirectionKey(event, webView, navMode, direction)
    }

    /** 清理按压计时、滚动动画与残留方向状态（离开舞台或弹出浮层时调用）。 */
    fun reset() {
        cancelLongPress()
        pendingEdgeNav = null
        activeScrollAnimator?.cancel()
        activeScrollAnimator = null
        cursorController.clearHeldDirections()
    }

    private fun handleConfirmKey(
        event: AndroidKeyEvent,
        webView: WebView?,
        navMode: BrowserNavMode,
        inputTargetView: View?,
        allowLongPress: Boolean,
    ): Boolean {
        if (navMode == BrowserNavMode.ScrollReader) {
            cancelLongPress()
            if (event.action == AndroidKeyEvent.ACTION_UP && !event.isCanceled) {
                onOpenControls()
            }
            return true
        }

        return when (event.action) {
            AndroidKeyEvent.ACTION_DOWN -> {
                if (!okPressActive && event.repeatCount == 0) {
                    okPressActive = true
                    longPressFired = false
                    okPressNavMode = navMode
                    mainHandler.removeCallbacks(longPressRunnable)
                    if (allowLongPress) {
                        mainHandler.postDelayed(
                            longPressRunnable,
                            ViewConfiguration.getLongPressTimeout().toLong(),
                        )
                    }
                }
                true
            }
            AndroidKeyEvent.ACTION_UP -> {
                mainHandler.removeCallbacks(longPressRunnable)
                val wasActive = okPressActive
                val alreadyFired = longPressFired
                val pressMode = okPressNavMode
                okPressActive = false
                longPressFired = false
                if (!event.isCanceled && wasActive && !alreadyFired) {
                    when (pressMode) {
                        BrowserNavMode.MagneticCursor -> cursorController.clickAtCursor(inputTargetView ?: webView)
                        BrowserNavMode.SpatialFocus -> cursorController.clickTarget(
                            webView = webView,
                            target = cursorController.snappedTarget,
                            inputTargetView = inputTargetView ?: webView,
                        )
                        BrowserNavMode.ScrollReader -> onOpenControls()
                    }
                }
                true
            }
            else -> true
        }
    }

    private fun handleDirectionKey(
        event: AndroidKeyEvent,
        webView: WebView?,
        navMode: BrowserNavMode,
        direction: Int,
    ): Boolean = when (navMode) {
        BrowserNavMode.MagneticCursor -> {
            when (event.action) {
                AndroidKeyEvent.ACTION_DOWN -> cursorController.onDirectionDown(direction)
                AndroidKeyEvent.ACTION_UP -> cursorController.onDirectionUp(direction)
            }
            true
        }

        BrowserNavMode.SpatialFocus -> {
            if (event.action == AndroidKeyEvent.ACTION_DOWN) {
                val now = SystemClock.uptimeMillis()
                if (event.repeatCount == 0 || now - lastSpatialMoveMs >= SPATIAL_REPEAT_MIN_MS) {
                    lastSpatialMoveMs = now
                    if (webView != null) {
                        WebNavigationProbe.performSpatialMove(webView, direction) { target ->
                            cursorController.setFocusedTarget(target)
                        }
                    }
                }
            }
            true
        }

        BrowserNavMode.ScrollReader -> handleScrollReaderDirection(event, webView, direction)
    }

    private fun handleScrollReaderDirection(
        event: AndroidKeyEvent,
        webView: WebView?,
        direction: Int,
    ): Boolean {
        when (direction) {
            WebNavigationProbe.DIRECTION_UP -> {
                if (event.action == AndroidKeyEvent.ACTION_DOWN) {
                    smoothScroll(webView, verticalFraction = -PAGE_SCROLL_FRACTION)
                }
                return true
            }
            WebNavigationProbe.DIRECTION_DOWN -> {
                if (event.action == AndroidKeyEvent.ACTION_DOWN) {
                    smoothScroll(webView, verticalFraction = PAGE_SCROLL_FRACTION)
                }
                return true
            }
            WebNavigationProbe.DIRECTION_LEFT, WebNavigationProbe.DIRECTION_RIGHT -> {
                val isLeft = direction == WebNavigationProbe.DIRECTION_LEFT
                val sign = if (isLeft) -1 else 1
                val edgeAction = if (isLeft) EdgeNavAction.Back else EdgeNavAction.Forward
                when (event.action) {
                    AndroidKeyEvent.ACTION_DOWN -> {
                        if (webView != null && webView.canScrollHorizontally(sign)) {
                            pendingEdgeNav = null
                            smoothScroll(webView, horizontalFraction = sign * HORIZONTAL_SCROLL_FRACTION)
                        } else if (event.repeatCount == 0) {
                            pendingEdgeNav = edgeAction
                        }
                    }
                    AndroidKeyEvent.ACTION_UP -> {
                        val pending = pendingEdgeNav
                        pendingEdgeNav = null
                        if (!event.isCanceled && pending == edgeAction) {
                            if (isLeft) onNavigateBack() else onNavigateForward()
                        }
                    }
                }
                return true
            }
            else -> return false
        }
    }

    private fun smoothScroll(
        webView: WebView?,
        horizontalFraction: Float = 0f,
        verticalFraction: Float = 0f,
    ) {
        if (webView == null || webView.width <= 0 || webView.height <= 0) return
        val targetDx = (webView.width * horizontalFraction).roundToInt()
        val targetDy = (webView.height * verticalFraction).roundToInt()
        if (targetDx == 0 && targetDy == 0) return

        val canNativeX = targetDx != 0 && webView.canScrollHorizontally(if (targetDx > 0) 1 else -1)
        val canNativeY = targetDy != 0 && webView.canScrollVertically(if (targetDy > 0) 1 else -1)
        if (!canNativeX && !canNativeY) {
            WebNavigationProbe.smoothScrollByJs(webView, targetDx.toFloat(), targetDy.toFloat(), smooth = true)
            return
        }

        activeScrollAnimator?.cancel()
        var lastDx = 0
        var lastDy = 0
        activeScrollAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = SMOOTH_SCROLL_DURATION_MS
            interpolator = scrollInterpolator
            addUpdateListener { anim ->
                val p = anim.animatedFraction
                val curDx = if (canNativeX) (targetDx * p).roundToInt() else 0
                val curDy = if (canNativeY) (targetDy * p).roundToInt() else 0
                val stepX = curDx - lastDx
                val stepY = curDy - lastDy
                lastDx = curDx
                lastDy = curDy
                val scrollX = if (stepX != 0 && webView.canScrollHorizontally(if (stepX > 0) 1 else -1)) stepX else 0
                val scrollY = if (stepY != 0 && webView.canScrollVertically(if (stepY > 0) 1 else -1)) stepY else 0
                if (scrollX != 0 || scrollY != 0) {
                    webView.scrollBy(scrollX, scrollY)
                }
            }
            start()
        }
    }

    private fun cancelLongPress() {
        mainHandler.removeCallbacks(longPressRunnable)
        okPressActive = false
        longPressFired = false
    }

    private fun isConfirmKey(keyCode: Int): Boolean =
        keyCode == AndroidKeyEvent.KEYCODE_DPAD_CENTER ||
            keyCode == AndroidKeyEvent.KEYCODE_ENTER ||
            keyCode == AndroidKeyEvent.KEYCODE_NUMPAD_ENTER

    private fun mapDpadDirection(keyCode: Int): Int? = when (keyCode) {
        AndroidKeyEvent.KEYCODE_DPAD_UP -> WebNavigationProbe.DIRECTION_UP
        AndroidKeyEvent.KEYCODE_DPAD_DOWN -> WebNavigationProbe.DIRECTION_DOWN
        AndroidKeyEvent.KEYCODE_DPAD_LEFT -> WebNavigationProbe.DIRECTION_LEFT
        AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> WebNavigationProbe.DIRECTION_RIGHT
        else -> null
    }

    companion object {
        private const val PAGE_SCROLL_FRACTION = 0.75f
        private const val HORIZONTAL_SCROLL_FRACTION = 0.45f
        private const val SMOOTH_SCROLL_DURATION_MS = 240L
        private const val SPATIAL_REPEAT_MIN_MS = 110L
    }
}
