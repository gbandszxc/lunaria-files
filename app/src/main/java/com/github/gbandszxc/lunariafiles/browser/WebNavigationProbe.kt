package com.github.gbandszxc.lunariafiles.browser

import android.os.Looper
import android.webkit.WebView
import androidx.compose.runtime.Immutable
import org.json.JSONObject
import org.json.JSONTokener

/**
 * 网页内可交互 DOM 节点快照（坐标已换算为 WebView 视图像素）。
 */
@Immutable
internal data class WebInteractiveTarget(
    val leftPx: Float,
    val topPx: Float,
    val rightPx: Float,
    val bottomPx: Float,
    val centerX: Float,
    val centerY: Float,
    val label: String,
    val href: String?,
    val isEditable: Boolean,
    val tagName: String,
)

/**
 * 轻量低开销 DOM 探测、空间焦点跳跃与表单输入辅助器。
 *
 * 所有 JS 探针仅按需单次执行，避免长驻 `MutationObserver` 或全树样式遍历导致电视端掉帧。
 */
internal object WebNavigationProbe {
    const val DIRECTION_UP = 0
    const val DIRECTION_DOWN = 1
    const val DIRECTION_LEFT = 2
    const val DIRECTION_RIGHT = 3

    private const val REPROBE_DELAY_MS = 280L
    private var spatialMoveGeneration = 0L

    private const val INTERACTIVE_SELECTOR =
        "a[href], button, input:not([type=\"hidden\"]), textarea, select, video, summary, " +
            "[role=\"button\"], [role=\"link\"], [role=\"slider\"], [tabindex]:not([tabindex=\"-1\"]), [onclick]"

    private const val JS_SHARED_HELPERS = """
        var focusKey = Symbol.for('nav.focus');
        var SELECTOR = '$INTERACTIVE_SELECTOR';
        var vv = window.visualViewport;
        var iw = (vv && vv.width > 0) ? vv.width : (window.innerWidth || document.documentElement.clientWidth || 1);
        var ih = (vv && vv.height > 0) ? vv.height : (window.innerHeight || document.documentElement.clientHeight || 1);
        var vvL = vv ? (vv.offsetLeft || 0) : 0;
        var vvT = vv ? (vv.offsetTop || 0) : 0;
        var scaleX = vw / iw;
        var scaleY = vh / ih;

        var styleCache = typeof WeakMap !== 'undefined' ? new WeakMap() : null;
        function getStyle(el) {
            if (!el) return null;
            if (styleCache) {
                var cached = styleCache.get(el);
                if (cached !== undefined) return cached;
            }
            var st = window.getComputedStyle(el);
            if (styleCache && st) styleCache.set(el, st);
            return st;
        }

        function isHugeWrapper(r) {
            return r.width > iw * 0.92 && r.height > ih * 0.85;
        }

        function isEditableEl(el) {
            if (!el) return false;
            var tag = (el.tagName || '').toLowerCase();
            if (tag === 'textarea' || el.isContentEditable) return true;
            if (tag === 'input') {
                var tp = (el.type || 'text').toLowerCase();
                return !/^(button|submit|reset|checkbox|radio|file|image|hidden|range|color)$/.test(tp);
            }
            return false;
        }

        function isVisibleEl(el) {
            if (!el || el.nodeType !== 1 || el === document.body || el === document.documentElement) return false;
            if (el.disabled || el.getAttribute('aria-hidden') === 'true') return false;
            var r = el.getBoundingClientRect();
            if (r.width < 4 || r.height < 4 || isHugeWrapper(r)) return false;
            var st = getStyle(el);
            if (!st) return false;
            if (st.display === 'none' || st.visibility === 'hidden' || st.pointerEvents === 'none') return false;
            if (parseFloat(st.opacity) === 0) return false;
            return true;
        }

        function extractHref(el) {
            var raw = null;
            var tag = (el.tagName || '').toLowerCase();
            if (tag === 'a') {
                raw = typeof el.href === 'string'
                    ? el.href
                    : (el.href && el.href.baseVal ? el.href.baseVal : el.getAttribute('href'));
            } else if (el.hasAttribute('href')) {
                raw = el.getAttribute('href');
            }
            if (!raw) return null;
            var trimmed = raw.trim();
            if (!trimmed || trimmed === '#' || /^javascript:/i.test(trimmed)) return null;
            try {
                return new URL(trimmed, location.href).href;
            } catch (_) {
                return trimmed;
            }
        }

        function extractLabel(el) {
            var text = el.getAttribute('aria-label') ||
                el.getAttribute('title') ||
                el.innerText ||
                el.textContent ||
                el.value ||
                el.getAttribute('placeholder') ||
                el.getAttribute('alt') ||
                '';
            text = String(text).replace(/\s+/g, ' ').trim();
            if (!text && el.querySelector) {
                var img = el.querySelector('img[alt]');
                if (img) text = String(img.getAttribute('alt') || '').replace(/\s+/g, ' ').trim();
            }
            return text.slice(0, 80);
        }

        function toTarget(el) {
            var r = el.getBoundingClientRect();
            var relL = r.left - vvL;
            var relT = r.top - vvT;
            var relR = r.right - vvL;
            var relB = r.bottom - vvT;
            var visL = Math.max(0, Math.min(iw, relL));
            var visR = Math.max(0, Math.min(iw, relR));
            var visT = Math.max(0, Math.min(ih, relT));
            var visB = Math.max(0, Math.min(ih, relB));
            var cxCss = visR > visL ? (visL + visR) * 0.5 : (relL + relR) * 0.5;
            var cyCss = visB > visT ? (visT + visB) * 0.5 : (relT + relB) * 0.5;
            return {
                leftPx: relL * scaleX,
                topPx: relT * scaleY,
                rightPx: relR * scaleX,
                bottomPx: relB * scaleY,
                centerX: cxCss * scaleX,
                centerY: cyCss * scaleY,
                label: extractLabel(el),
                href: extractHref(el),
                isEditable: isEditableEl(el),
                tagName: (el.tagName || '').toLowerCase()
            };
        }
    """

    /**
     * 在给定 View 像素坐标探测最近的可交互 DOM 节点；
     * 常规模式采用 12 点紧凑磁吸探针，精细模式仅在 ±5px 微环内精确探测。
     */
    internal fun probeInteractiveTargetAt(
        webView: WebView,
        viewX: Float,
        viewY: Float,
        viewportWidthPx: Int = webView.width,
        viewportHeightPx: Int = webView.height,
        precisionMode: Boolean = false,
        onResult: (WebInteractiveTarget?) -> Unit,
    ) {
        val vw = if (viewportWidthPx > 0) viewportWidthPx else webView.width
        val vh = if (viewportHeightPx > 0) viewportHeightPx else webView.height
        if (vw <= 0 || vh <= 0) {
            onResult(null)
            return
        }

        val script = """
            (function() {
                var vw = $vw;
                var vh = $vh;
                var vx = $viewX;
                var vy = $viewY;
                var isPrecision = $precisionMode;
                $JS_SHARED_HELPERS
                var cssX = vvL + (vx / scaleX);
                var cssY = vvT + (vy / scaleY);

                function collectElementsFromPoint(root, px, py, depth, out) {
                    if (!root || !root.elementsFromPoint || depth > 3) return;
                    var list = root.elementsFromPoint(px, py);
                    if (!list) return;
                    for (var i = 0; i < list.length; i++) {
                        var node = list[i];
                        if (node && node.shadowRoot && node.shadowRoot !== root) {
                            collectElementsFromPoint(node.shadowRoot, px, py, depth + 1, out);
                        }
                        out.push(node);
                    }
                }

                function resolveInteractiveAt(px, py) {
                    if (px < vvL || py < vvT || px > vvL + iw || py > vvT + ih) return null;
                    var stack = [];
                    collectElementsFromPoint(document, px, py, 0, stack);
                    for (var i = 0; i < stack.length; i++) {
                        var node = stack[i];
                        if (!node || node === document.body || node === document.documentElement) continue;
                        var cur = node;
                        var pointerCandidate = null;
                        while (cur && cur.nodeType === 1 && cur !== document.body && cur !== document.documentElement) {
                            var tag = (cur.tagName || '').toLowerCase();
                            var isInlineLeaf = tag === 'svg' || tag === 'path' || tag === 'use' || tag === 'g' ||
                                tag === 'circle' || tag === 'rect' || tag === 'polygon' ||
                                tag === 'i' || tag === 'em' || tag === 'strong' || tag === 'b';
                            if (cur.matches && cur.matches(SELECTOR) && isVisibleEl(cur)) {
                                if (pointerCandidate && isVisibleEl(pointerCandidate)) {
                                    var pRect = pointerCandidate.getBoundingClientRect();
                                    var sRect = cur.getBoundingClientRect();
                                    if (pRect.width <= 120 && pRect.height <= 120 &&
                                        pRect.width * pRect.height * 2 < sRect.width * sRect.height) {
                                        return pointerCandidate;
                                    }
                                }
                                return cur;
                            }
                            if (!isInlineLeaf) {
                                var st = getStyle(cur);
                                var pst = cur.parentElement ? getStyle(cur.parentElement) : null;
                                if (st && st.cursor === 'pointer' && (!pst || pst.cursor !== 'pointer')) {
                                    var pr = cur.getBoundingClientRect();
                                    if (!isHugeWrapper(pr)) {
                                        if (!pointerCandidate) pointerCandidate = cur;
                                    } else {
                                        break;
                                    }
                                }
                            }
                            cur = cur.parentElement;
                        }
                        if (pointerCandidate && isVisibleEl(pointerCandidate)) return pointerCandidate;
                    }
                    return null;
                }

                var direct = resolveInteractiveAt(cssX, cssY);
                if (direct) return toTarget(direct);

                var offsets = isPrecision
                    ? [[0, -5], [5, 0], [0, 5], [-5, 0]]
                    : [
                        [0, -8], [8, 0], [0, 8], [-8, 0],
                        [-14, 0], [14, 0], [0, -14], [0, 14],
                        [-10, -10], [10, -10], [-10, 10], [10, 10]
                    ];
                var best = null;
                var bestDist = Infinity;
                for (var k = 0; k < offsets.length; k++) {
                    var ox = Math.max(vvL, Math.min(vvL + iw - 1, cssX + offsets[k][0]));
                    var oy = Math.max(vvT, Math.min(vvT + ih - 1, cssY + offsets[k][1]));
                    var cand = resolveInteractiveAt(ox, oy);
                    if (!cand) continue;
                    var r = cand.getBoundingClientRect();
                    var dx = cssX < r.left ? r.left - cssX : (cssX > r.right ? cssX - r.right : 0);
                    var dy = cssY < r.top ? r.top - cssY : (cssY > r.bottom ? cssY - r.bottom : 0);
                    var d2 = dx * dx + dy * dy;
                    if (d2 < bestDist) {
                        bestDist = d2;
                        best = cand;
                    }
                }
                return best ? toTarget(best) : null;
            })();
        """.trimIndent()

        evaluateOnMain(webView, script) { raw ->
            onResult(parseTargetJson(raw))
        }
    }

    /**
     * 轻量空间焦点跳跃：沿指定方向（0=上, 1=下, 2=左, 3=右）寻找最佳可见可交互节点并聚焦。
     * 若上下方向无候选节点，则自动平滑滚动 40% 视口高度并重探。
     */
    internal fun performSpatialMove(
        webView: WebView,
        direction: Int,
        onResult: (WebInteractiveTarget?) -> Unit,
    ) {
        if (webView.width <= 0 || webView.height <= 0 || direction !in DIRECTION_UP..DIRECTION_RIGHT) {
            onResult(null)
            return
        }
        val gen = ++spatialMoveGeneration
        performSpatialMoveInternal(
            webView = webView,
            direction = direction,
            allowScroll = true,
            generation = gen,
            onResult = onResult,
        )
    }

    private fun performSpatialMoveInternal(
        webView: WebView,
        direction: Int,
        allowScroll: Boolean,
        generation: Long,
        onResult: (WebInteractiveTarget?) -> Unit,
    ) {
        val vw = webView.width
        val vh = webView.height
        if (vw <= 0 || vh <= 0 || generation != spatialMoveGeneration) {
            onResult(null)
            return
        }

        val script = """
            (function() {
                var vw = $vw;
                var vh = $vh;
                var dir = $direction;
                var allowScroll = $allowScroll;
                $JS_SHARED_HELPERS

                function inViewport(r, mTop, mBottom, mLeft, mRight) {
                    return (r.bottom - vvT) > -mTop &&
                        (r.top - vvT) < ih + mBottom &&
                        (r.right - vvL) > -mLeft &&
                        (r.left - vvL) < iw + mRight;
                }

                function collectInViewport(mTop, mBottom, mLeft, mRight) {
                    var list = document.querySelectorAll(SELECTOR);
                    var out = [];
                    for (var i = 0; i < list.length; i++) {
                        var el = list[i];
                        if (!isVisibleEl(el)) continue;
                        var r = el.getBoundingClientRect();
                        if (inViewport(r, mTop, mBottom, mLeft, mRight)) out.push(el);
                    }
                    return out;
                }

                function focusAndScroll(el) {
                    document[focusKey] = el;
                    try { el.focus({ preventScroll: true }); } catch (_) { try { el.focus(); } catch (__) {} }
                    var r = el.getBoundingClientRect();
                    var offscreen = (r.top - vvT) < 0 ||
                        (r.bottom - vvT) > ih ||
                        (r.left - vvL) < 0 ||
                        (r.right - vvL) > iw;
                    if (offscreen && el.scrollIntoView) {
                        try {
                            el.scrollIntoView({ block: 'nearest', inline: 'nearest', behavior: 'smooth' });
                        } catch (_) {
                            el.scrollIntoView(false);
                        }
                    }
                    return { target: toTarget(el), needsReprobe: offscreen };
                }

                var cur = document[focusKey];
                if (!cur || !cur.isConnected || !isVisibleEl(cur)) {
                    var ae = document.activeElement;
                    cur = (ae && ae !== document.body && ae !== document.documentElement && isVisibleEl(ae)) ? ae : null;
                }
                if (cur) {
                    var crCheck = cur.getBoundingClientRect();
                    if ((crCheck.bottom - vvT) < -ih * 0.5 || (crCheck.top - vvT) > ih * 1.5 ||
                        (crCheck.right - vvL) < -iw * 0.5 || (crCheck.left - vvL) > iw * 1.5) {
                        cur = null;
                    }
                }

                if (!cur) {
                    var initial = collectInViewport(0, 0, 0, 0);
                    if (initial.length > 0) {
                        var first = initial[0];
                        var firstScore = Infinity;
                        for (var i = 0; i < initial.length; i++) {
                            var ir = initial[i].getBoundingClientRect();
                            var sc = ir.top * 2 + ir.left;
                            if (sc < firstScore) {
                                firstScore = sc;
                                first = initial[i];
                            }
                        }
                        return focusAndScroll(first);
                    }
                }

                var best = null;
                var curRect = null;
                if (cur) {
                    curRect = cur.getBoundingClientRect();
                    var cx = (curRect.left + curRect.right) * 0.5;
                    var cy = (curRect.top + curRect.bottom) * 0.5;
                    var mTop = dir === 0 ? ih * 0.45 : 0;
                    var mBottom = dir === 1 ? ih * 0.45 : 0;
                    var mLeft = dir === 2 ? iw * 0.25 : 0;
                    var mRight = dir === 3 ? iw * 0.25 : 0;
                    var candidates = collectInViewport(mTop, mBottom, mLeft, mRight);

                    var bestScore = Infinity;
                    for (var j = 0; j < candidates.length; j++) {
                        var el = candidates[j];
                        if (el === cur || cur.contains(el) || el.contains(cur)) continue;
                        var r = el.getBoundingClientRect();
                        var tx = (r.left + r.right) * 0.5;
                        var ty = (r.top + r.bottom) * 0.5;

                        var primary = 0;
                        var orthoGap = 0;
                        var centerOrtho = 0;
                        if (dir === 0) {
                            if (ty >= cy - 2) continue;
                            primary = cy - ty;
                            centerOrtho = Math.abs(tx - cx);
                            orthoGap = Math.max(0, Math.max(r.left - curRect.right, curRect.left - r.right));
                            if (orthoGap > primary * 3.0 + 120) continue;
                        } else if (dir === 1) {
                            if (ty <= cy + 2) continue;
                            primary = ty - cy;
                            centerOrtho = Math.abs(tx - cx);
                            orthoGap = Math.max(0, Math.max(r.left - curRect.right, curRect.left - r.right));
                            if (orthoGap > primary * 3.0 + 120) continue;
                        } else if (dir === 2) {
                            if (tx >= cx - 2) continue;
                            primary = cx - tx;
                            centerOrtho = Math.abs(ty - cy);
                            orthoGap = Math.max(0, Math.max(r.top - curRect.bottom, curRect.top - r.bottom));
                            if (orthoGap > primary * 2.2 + 48) continue;
                        } else {
                            if (tx <= cx + 2) continue;
                            primary = tx - cx;
                            centerOrtho = Math.abs(ty - cy);
                            orthoGap = Math.max(0, Math.max(r.top - curRect.bottom, curRect.top - r.bottom));
                            if (orthoGap > primary * 2.2 + 48) continue;
                        }

                        var dist = Math.hypot(primary, centerOrtho);
                        var score = dist + orthoGap * 2.2 + centerOrtho * 0.35;
                        if (score < bestScore) {
                            bestScore = score;
                            best = el;
                        }
                    }
                }

                if (best) return focusAndScroll(best);

                if (allowScroll && (dir === 0 || dir === 1)) {
                    var step = Math.round(ih * 0.4) * (dir === 1 ? 1 : -1);
                    var se = document.scrollingElement || document.documentElement;
                    var canPageScroll = se && (dir === 1
                        ? (se.scrollTop + ih < se.scrollHeight - 2)
                        : (se.scrollTop > 2));
                    if (canPageScroll) {
                        window.scrollBy({ top: step, behavior: 'smooth' });
                        return { scrolled: true };
                    }
                    var p = cur ? cur.parentElement : document.elementFromPoint(iw * 0.5, ih * 0.5);
                    while (p && p !== document.documentElement) {
                        var st = window.getComputedStyle(p);
                        if (st && (st.overflowY === 'auto' || st.overflowY === 'scroll') &&
                            p.scrollHeight > p.clientHeight + 2) {
                            var canInner = dir === 1
                                ? (p.scrollTop + p.clientHeight < p.scrollHeight - 2)
                                : (p.scrollTop > 2);
                            if (canInner) {
                                p.scrollBy({ top: step, behavior: 'smooth' });
                                return { scrolled: true };
                            }
                        }
                        p = p.parentElement;
                    }
                }

                if (!cur || !curRect) return { target: null };
                return inViewport(curRect, 0, 0, 0, 0) ? { target: toTarget(cur), needsReprobe: false } : { target: null };
            })();
        """.trimIndent()

        evaluateOnMain(webView, script) { raw ->
            if (generation != spatialMoveGeneration) return@evaluateOnMain
            val json = parseJsonObject(raw)
            if (json == null) {
                onResult(null)
                return@evaluateOnMain
            }
            if (json.optBoolean("scrolled", false) && allowScroll) {
                webView.postDelayed(
                    {
                        performSpatialMoveInternal(
                            webView = webView,
                            direction = direction,
                            allowScroll = false,
                            generation = generation,
                            onResult = onResult,
                        )
                    },
                    REPROBE_DELAY_MS,
                )
                return@evaluateOnMain
            }
            val target = json.optJSONObject("target")?.let(::targetFromJson)
            onResult(target)
            if (target != null && json.optBoolean("needsReprobe", false)) {
                webView.postDelayed(
                    {
                        if (generation == spatialMoveGeneration) {
                            queryCurrentSpatialTarget(webView) { refreshed ->
                                if (generation == spatialMoveGeneration && refreshed != null) {
                                    onResult(refreshed)
                                }
                            }
                        }
                    },
                    REPROBE_DELAY_MS,
                )
            }
        }
    }

    /**
     * 刷新当前空间焦点元素的最新视口位置（供平滑滚动结束后校正高亮框）。
     */
    private fun queryCurrentSpatialTarget(
        webView: WebView,
        onResult: (WebInteractiveTarget?) -> Unit,
    ) {
        val vw = webView.width
        val vh = webView.height
        if (vw <= 0 || vh <= 0) {
            onResult(null)
            return
        }
        val script = """
            (function() {
                var vw = $vw;
                var vh = $vh;
                $JS_SHARED_HELPERS
                var cur = document[focusKey];
                if (!cur || !cur.isConnected || !isVisibleEl(cur)) return null;
                return toTarget(cur);
            })();
        """.trimIndent()
        evaluateOnMain(webView, script) { raw ->
            onResult(parseTargetJson(raw))
        }
    }

    /**
     * 向当前可编辑的 `document.activeElement` 注入文本，并派发 `input`/`change` 及可选提交事件。
     */
    internal fun injectTextIntoActiveElement(
        webView: WebView,
        text: String,
        submit: Boolean,
        onResult: (Boolean) -> Unit,
    ) {
        val quotedText = JSONObject.quote(text)
        val script = """
            (function() {
                var el = document.activeElement;
                if (!el) return false;
                var tag = (el.tagName || '').toLowerCase();
                var isInput = tag === 'input' && !/^(button|submit|reset|checkbox|radio|file|image|hidden|range|color)$/.test((el.type || 'text').toLowerCase());
                var isTextArea = tag === 'textarea';
                var isCE = !!el.isContentEditable;
                if (!isInput && !isTextArea && !isCE) return false;
                var val = $quotedText;
                if (isCE) {
                    el.focus();
                    el.textContent = val;
                } else {
                    var proto = isTextArea ? window.HTMLTextAreaElement.prototype : window.HTMLInputElement.prototype;
                    var desc = proto ? Object.getOwnPropertyDescriptor(proto, 'value') : null;
                    if (desc && desc.set) {
                        desc.set.call(el, val);
                    } else {
                        el.value = val;
                    }
                }
                el.dispatchEvent(new Event('input', { bubbles: true, cancelable: true }));
                el.dispatchEvent(new Event('change', { bubbles: true, cancelable: true }));
                if ($submit) {
                    var enterInit = { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true };
                    el.dispatchEvent(new KeyboardEvent('keydown', enterInit));
                    el.dispatchEvent(new KeyboardEvent('keypress', enterInit));
                    el.dispatchEvent(new KeyboardEvent('keyup', enterInit));
                    if (el.form) {
                        if (typeof el.form.requestSubmit === 'function') {
                            el.form.requestSubmit();
                        } else {
                            el.form.submit();
                        }
                    }
                }
                return true;
            })();
        """.trimIndent()

        evaluateOnMain(webView, script) { raw ->
            onResult(raw?.trim() == "true")
        }
    }

    /**
     * 查询当前 `document.activeElement` 是否为可文本输入控件。
     */
    internal fun queryActiveEditableState(
        webView: WebView,
        onResult: (Boolean) -> Unit,
    ) {
        val script = """
            (function() {
                var el = document.activeElement;
                if (!el) return false;
                var tag = (el.tagName || '').toLowerCase();
                if (tag === 'textarea' || el.isContentEditable) return true;
                if (tag === 'input') {
                    return !/^(button|submit|reset|checkbox|radio|file|image|hidden|range|color)$/.test((el.type || 'text').toLowerCase());
                }
                return false;
            })();
        """.trimIndent()

        evaluateOnMain(webView, script) { raw ->
            onResult(raw?.trim() == "true")
        }
    }

    /**
     * 兜底触发当前空间焦点元素的 JS 点击（当目标元素坐标暂时不在可视区内时使用）。
     */
    internal fun clickFocusedElement(
        webView: WebView,
        onResult: ((Boolean) -> Unit)? = null,
    ) {
        val script = """
            (function() {
                var focusKey = Symbol.for('nav.focus');
                var el = document[focusKey] || document.activeElement;
                if (!el || el === document.body || el === document.documentElement) return false;
                if (typeof el.click === 'function') {
                    el.click();
                    return true;
                }
                return false;
            })();
        """.trimIndent()
        evaluateOnMain(webView, script) { raw ->
            onResult?.invoke(raw?.trim() == "true")
        }
    }

    /**
     * 当原生 `WebView.scrollBy` 无法驱动页面内嵌滚动容器时，通过 JS 平滑滚动兜底。
     */
    internal fun smoothScrollByJs(
        webView: WebView,
        deltaViewXPx: Float,
        deltaViewYPx: Float,
        smooth: Boolean = true,
    ) {
        val vw = webView.width
        val vh = webView.height
        if (vw <= 0 || vh <= 0) return
        val behavior = if (smooth) "smooth" else "auto"
        val script = """
            (function() {
                var vw = $vw;
                var vh = $vh;
                var vv = window.visualViewport;
                var iw = (vv && vv.width > 0) ? vv.width : (window.innerWidth || document.documentElement.clientWidth || 1);
                var ih = (vv && vv.height > 0) ? vv.height : (window.innerHeight || document.documentElement.clientHeight || 1);
                var dx = ($deltaViewXPx) * (iw / vw);
                var dy = ($deltaViewYPx) * (ih / vh);
                var se = document.scrollingElement || document.documentElement;
                var canWinY = dy !== 0 && se && (dy > 0 ? se.scrollTop + ih < se.scrollHeight - 2 : se.scrollTop > 2);
                var canWinX = dx !== 0 && se && (dx > 0 ? se.scrollLeft + iw < se.scrollWidth - 2 : se.scrollLeft > 2);
                if (canWinY || canWinX) {
                    window.scrollBy({ left: dx, top: dy, behavior: '$behavior' });
                    return true;
                }
                var probeEl = document[Symbol.for('nav.focus')] || document.elementFromPoint(iw * 0.5, ih * 0.5);
                var p = probeEl;
                while (p && p !== document.documentElement) {
                    var st = window.getComputedStyle(p);
                    if (st && (
                        (dy !== 0 && (st.overflowY === 'auto' || st.overflowY === 'scroll') && p.scrollHeight > p.clientHeight + 2) ||
                        (dx !== 0 && (st.overflowX === 'auto' || st.overflowX === 'scroll') && p.scrollWidth > p.clientWidth + 2)
                    )) {
                        p.scrollBy({ left: dx, top: dy, behavior: '$behavior' });
                        return true;
                    }
                    p = p.parentElement;
                }
                window.scrollBy({ left: dx, top: dy, behavior: '$behavior' });
                return false;
            })();
        """.trimIndent()
        evaluateOnMain(webView, script) {}
    }

    private fun evaluateOnMain(
        webView: WebView,
        script: String,
        callback: (String?) -> Unit,
    ) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            webView.evaluateJavascript(script, callback)
        } else {
            webView.post { webView.evaluateJavascript(script, callback) }
        }
    }

    private fun parseTargetJson(raw: String?): WebInteractiveTarget? =
        parseJsonObject(raw)?.let(::targetFromJson)

    private fun parseJsonObject(raw: String?): JSONObject? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed == "null" || trimmed == "undefined") return null
        return runCatching {
            when (val parsed = JSONTokener(trimmed).nextValue()) {
                is JSONObject -> parsed
                is String -> {
                    val inner = parsed.trim()
                    if (inner.isEmpty() || inner == "null") null else JSONObject(inner)
                }
                else -> null
            }
        }.getOrNull()
    }

    private fun targetFromJson(obj: JSONObject): WebInteractiveTarget? {
        val left = obj.optDouble("leftPx", Double.NaN).toFloat()
        val top = obj.optDouble("topPx", Double.NaN).toFloat()
        val right = obj.optDouble("rightPx", Double.NaN).toFloat()
        val bottom = obj.optDouble("bottomPx", Double.NaN).toFloat()
        val centerX = obj.optDouble("centerX", Double.NaN).toFloat()
        val centerY = obj.optDouble("centerY", Double.NaN).toFloat()
        if (left.isNaN() || top.isNaN() || right.isNaN() || bottom.isNaN() ||
            centerX.isNaN() || centerY.isNaN()
        ) {
            return null
        }
        val rawHref = if (obj.isNull("href")) null else obj.optString("href").takeIf { it.isNotBlank() }
        return WebInteractiveTarget(
            leftPx = left,
            topPx = top,
            rightPx = right,
            bottomPx = bottom,
            centerX = centerX,
            centerY = centerY,
            label = obj.optString("label", "").trim(),
            href = rawHref,
            isEditable = obj.optBoolean("isEditable", false),
            tagName = obj.optString("tagName", ""),
        )
    }
}
