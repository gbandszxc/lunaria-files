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
 * 返回键组合与长按精细模式决策结果。
 */
internal enum class BackKeyResult {
    Consumed,
    TriggerNormalBack,
}

/**
 * 纯 Kotlin 返回键组合 / 长按精细减速状态机：
 * - 短按并抬起返回键：触发 [BackKeyResult.TriggerNormalBack]；
 * - 按住返回键的同时按下方向键或确认键：进入瞬间组合微调（`Chord`），松开返回键后恢复常速且不触发返回；
 * - 单独按住返回键超过长按阈值（550ms）：锁定精细慢速模式（`Locked`），适配单键红外遥控器，再按一次返回键恢复。
 */
internal class BackPrecisionChordTracker(
    private val onStateChanged: (CursorPrecisionState) -> Unit = {},
    private val onHint: (String) -> Unit = {},
) {
    private var backHeld = false
    private var backChordUsed = false
    private var backLongPressArmed = false
    private var precisionLocked = false
    private var backDownUnlocking = false
    private val heldModifiers = mutableSetOf<Int>()

    val currentState: CursorPrecisionState
        get() = when {
            precisionLocked -> CursorPrecisionState.Locked
            heldModifiers.isNotEmpty() || (backHeld && (backChordUsed || backLongPressArmed)) -> CursorPrecisionState.Chord
            else -> CursorPrecisionState.Off
        }

    fun shouldSchedulePreviewTimer(): Boolean = backHeld && !backDownUnlocking && !precisionLocked

    fun onBackDown(repeatCount: Int): BackKeyResult {
        if (repeatCount > 0) return BackKeyResult.Consumed
        if (precisionLocked) {
            backHeld = true
            backDownUnlocking = true
            backChordUsed = false
            backLongPressArmed = false
            return BackKeyResult.Consumed
        }
        backHeld = true
        backDownUnlocking = false
        backChordUsed = false
        backLongPressArmed = false
        syncState()
        return BackKeyResult.Consumed
    }

    fun onBackPreviewTimer(): Boolean {
        if (!backHeld || backDownUnlocking || backChordUsed || precisionLocked) return false
        backLongPressArmed = true
        syncState()
        return true
    }

    fun onBackLockTimer(): Boolean {
        if (!backHeld || backDownUnlocking || backChordUsed || precisionLocked) return false
        backLongPressArmed = true
        precisionLocked = true
        syncState()
        onHint("已锁定精细光标，再按返回键恢复")
        return true
    }

    fun onDpadOrConfirmWhileActive() {
        if (backHeld && !backDownUnlocking) {
            backChordUsed = true
            backLongPressArmed = false
            // 若本次长按刚自动触发了锁定，但用户随后仍在按住期间推动了方向键，则转为瞬间组合微调，松开即恢复。
            precisionLocked = false
            syncState()
        }
    }

    fun onBackUp(isCanceled: Boolean): BackKeyResult {
        val wasHeld = backHeld
        val wasUnlocking = backDownUnlocking
        val wasChord = backChordUsed
        val wasLockedByTimer = precisionLocked && !wasUnlocking
        backHeld = false
        backDownUnlocking = false
        backChordUsed = false
        backLongPressArmed = false

        if (wasUnlocking) {
            precisionLocked = false
            syncState()
            return BackKeyResult.Consumed
        }
        if (wasLockedByTimer) {
            syncState()
            return BackKeyResult.Consumed
        }
        syncState()
        if (!wasHeld || isCanceled || wasChord) {
            return BackKeyResult.Consumed
        }
        return BackKeyResult.TriggerNormalBack
    }

    fun onModifierKey(keyCode: Int, isDown: Boolean): Boolean {
        val changed = if (isDown) heldModifiers.add(keyCode) else heldModifiers.remove(keyCode)
        if (changed) syncState()
        return true
    }

    fun clearPrecisionLock() {
        if (precisionLocked || backLongPressArmed) {
            precisionLocked = false
            backLongPressArmed = false
            syncState()
        }
    }

    fun reset() {
        val hadAny = backHeld || backChordUsed || backLongPressArmed || precisionLocked || backDownUnlocking || heldModifiers.isNotEmpty()
        backHeld = false
        backChordUsed = false
        backLongPressArmed = false
        precisionLocked = false
        backDownUnlocking = false
        heldModifiers.clear()
        if (hadAny) syncState()
    }

    private fun syncState() {
        onStateChanged(currentState)
    }
}

/**
 * 网页浏览舞台遥控器按键路由器：
 * 当控制栏、弹窗、全屏视频与主页均未遮挡时，按当前导航模式分派方向键、确认键、翻页键、媒体键与返回精细减速组合键。
 */
internal class BrowserKeyRouter(
    private val cursorController: OpticalCursorController,
    private val onOpenControls: () -> Unit,
    private val onLongPressTarget: (WebInteractiveTarget?) -> Unit,
    private val onNavigateBack: () -> Unit,
    private val onNavigateForward: () -> Unit,
    private val onMediaPlayPause: (() -> Unit)? = null,
    private val onStageBack: () -> Unit = onNavigateBack,
    private val onPrecisionHint: (String) -> Unit = {},
) {
    private enum class EdgeNavAction { Back, Forward }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val scrollInterpolator = DecelerateInterpolator()

    private var okPressActive = false
    private var okDownTimeMs = 0L
    private var longPressFired = false
    private var okPressNavMode = BrowserNavMode.MagneticCursor
    private var pendingEdgeNav: EdgeNavAction? = null
    private var lastSpatialMoveMs = 0L
    private var activeScrollAnimator: ValueAnimator? = null

    private val chordTracker = BackPrecisionChordTracker(
        onStateChanged = { state -> cursorController.setPrecisionState(state) },
        onHint = onPrecisionHint,
    )
    private val backPreviewRunnable = Runnable { chordTracker.onBackPreviewTimer() }
    private val backLockRunnable = Runnable { chordTracker.onBackLockTimer() }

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
        allowBackPrecision: Boolean = navMode == BrowserNavMode.MagneticCursor,
        onStageBackOverride: (() -> Unit)? = null,
    ): Boolean {
        if (!isStageActive) {
            reset()
            return false
        }

        val keyCode = event.keyCode
        if (keyCode == AndroidKeyEvent.KEYCODE_MENU ||
            shortcuts.matches(ShortcutAction.BrowserMenu, keyCode)
        ) {
            cancelLongPress()
            cancelBackTimers()
            cursorController.clearHeldDirections()
            chordTracker.reset()
            return false
        }

        if (keyCode == AndroidKeyEvent.KEYCODE_BACK) {
            if (navMode == BrowserNavMode.MagneticCursor && allowBackPrecision) {
                return handleBackPrecisionKey(event, onStageBackOverride ?: onStageBack)
            }
            cancelLongPress()
            cancelBackTimers()
            cursorController.clearHeldDirections()
            chordTracker.reset()
            return false
        }

        if (navMode == BrowserNavMode.MagneticCursor && allowBackPrecision && isPrecisionModifierKey(keyCode)) {
            if (event.action == AndroidKeyEvent.ACTION_DOWN) {
                if (event.repeatCount == 0) chordTracker.onModifierKey(keyCode, isDown = true)
            } else if (event.action == AndroidKeyEvent.ACTION_UP) {
                chordTracker.onModifierKey(keyCode, isDown = false)
            }
            return true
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
            if (navMode == BrowserNavMode.MagneticCursor && event.action == AndroidKeyEvent.ACTION_DOWN) {
                cancelBackTimers()
                chordTracker.onDpadOrConfirmWhileActive()
            }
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
        if (navMode == BrowserNavMode.MagneticCursor && event.action == AndroidKeyEvent.ACTION_DOWN) {
            cancelBackTimers()
            chordTracker.onDpadOrConfirmWhileActive()
        }
        return handleDirectionKey(event, webView, navMode, direction)
    }

    /** 仅清除长按锁定的精细减速状态，不影响当前按住中的返回组合键。 */
    fun clearPrecisionLock() {
        chordTracker.clearPrecisionLock()
    }

    /** 清理按压计时、滚动动画、精细状态与残留方向状态（离开舞台或弹出浮层时调用）。 */
    fun reset() {
        cancelLongPress()
        cancelBackTimers()
        pendingEdgeNav = null
        activeScrollAnimator?.cancel()
        activeScrollAnimator = null
        cursorController.clearHeldDirections()
        cursorController.flushPendingTapUp()
        chordTracker.reset()
    }

    private fun handleBackPrecisionKey(
        event: AndroidKeyEvent,
        backAction: () -> Unit,
    ): Boolean = when (event.action) {
        AndroidKeyEvent.ACTION_DOWN -> {
            val result = chordTracker.onBackDown(event.repeatCount)
            if (event.repeatCount == 0 && chordTracker.shouldSchedulePreviewTimer()) {
                cancelBackTimers()
                mainHandler.postDelayed(backPreviewRunnable, BACK_PRECISION_PREVIEW_MS)
                mainHandler.postDelayed(backLockRunnable, BACK_PRECISION_LOCK_MS)
            }
            result == BackKeyResult.Consumed
        }
        AndroidKeyEvent.ACTION_UP -> {
            cancelBackTimers()
            if (chordTracker.onBackUp(event.isCanceled) == BackKeyResult.TriggerNormalBack) {
                backAction()
            }
            true
        }
        else -> true
    }

    private fun cancelBackTimers() {
        mainHandler.removeCallbacks(backPreviewRunnable)
        mainHandler.removeCallbacks(backLockRunnable)
    }

    private fun isPrecisionModifierKey(keyCode: Int): Boolean =
        keyCode == AndroidKeyEvent.KEYCODE_SHIFT_LEFT ||
            keyCode == AndroidKeyEvent.KEYCODE_SHIFT_RIGHT ||
            keyCode == AndroidKeyEvent.KEYCODE_BUTTON_L1 ||
            keyCode == AndroidKeyEvent.KEYCODE_BUTTON_R1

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
                    okDownTimeMs = event.eventTime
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
                val downTimeMs = okDownTimeMs
                val alreadyFired = longPressFired
                val pressMode = okPressNavMode
                okPressActive = false
                okDownTimeMs = 0L
                longPressFired = false
                if (!event.isCanceled && wasActive && !alreadyFired) {
                    val holdMs = clampTapHoldDurationMs(
                        if (downTimeMs > 0L) event.eventTime - downTimeMs else 0L,
                    )
                    when (pressMode) {
                        BrowserNavMode.MagneticCursor -> cursorController.clickAtCursor(
                            inputTargetView = inputTargetView ?: webView,
                            holdDurationMs = holdMs,
                        )
                        BrowserNavMode.SpatialFocus -> cursorController.clickTarget(
                            webView = webView,
                            target = cursorController.snappedTarget,
                            inputTargetView = inputTargetView ?: webView,
                            holdDurationMs = holdMs,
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
        okDownTimeMs = 0L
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
        private const val BACK_PRECISION_PREVIEW_MS = 220L
        private const val BACK_PRECISION_LOCK_MS = 550L
    }
}
