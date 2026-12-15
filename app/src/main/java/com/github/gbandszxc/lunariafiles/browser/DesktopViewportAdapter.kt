package com.github.gbandszxc.lunariafiles.browser

import com.github.gbandszxc.lunariafiles.data.persistence.BrowserPluginOptions
import com.github.gbandszxc.lunariafiles.data.persistence.BrowserUserAgent
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 桌面端网页视口适配规格。
 */
internal data class DesktopViewportSpec(
    val enabled: Boolean,
    val layoutWidthPx: Int,
    val initialScale: Float,
    val loadWithOverviewMode: Boolean,
    val allowAutoFitOverflow: Boolean,
    val textZoomPercent: Int,
    val screenDipWidth: Float,
)

/**
 * 桌面端网页视口与防裁切计算器（纯 Kotlin，无 Android 框架依赖）。
 *
 * 针对 TV / 高密横屏设备逻辑宽度不足（如 960dp / 792dp）导致 B 站等 PC 页面按 980px 回退
 * 并在右侧裁切的问题，计算合理的虚拟桌面布局宽度与初始缩放倍率，并生成可在 `document-start`
 * 及运行期执行的视口覆写脚本。
 */
internal object DesktopViewportAdapter {
    const val BASE_DESKTOP_WIDTH_PX = 1280
    const val MAX_DESKTOP_WIDTH_PX = 1920
    const val MAX_AUTO_FIT_SOURCE_WIDTH_PX = 2200
    const val MIN_SCALE = 0.25f
    const val MAX_SCALE = 3.0f

    fun computeSpec(
        viewportWidthPx: Int,
        density: Float,
        zoomPercent: Int,
        userAgent: BrowserUserAgent,
    ): DesktopViewportSpec {
        val safeDensity = density.coerceAtLeast(0.75f)
        val screenDipWidth = (viewportWidthPx / safeDensity).coerceAtLeast(320f)
        val clampedZoom = zoomPercent.coerceIn(BrowserPluginOptions.ZOOM_RANGE)

        if (userAgent != BrowserUserAgent.Desktop) {
            return DesktopViewportSpec(
                enabled = false,
                layoutWidthPx = screenDipWidth.roundToInt(),
                initialScale = 1f,
                loadWithOverviewMode = true,
                allowAutoFitOverflow = false,
                textZoomPercent = clampedZoom,
                screenDipWidth = screenDipWidth,
            )
        }

        val zoomFactor = clampedZoom / 100f
        return if (clampedZoom <= BrowserPluginOptions.DEFAULT_ZOOM_PERCENT) {
            val layoutWidthPx = maxOf(screenDipWidth, BASE_DESKTOP_WIDTH_PX / zoomFactor)
                .roundToInt()
                .coerceAtMost(MAX_DESKTOP_WIDTH_PX)
            val initialScale = (screenDipWidth / layoutWidthPx.toFloat()).coerceIn(MIN_SCALE, MAX_SCALE)
            DesktopViewportSpec(
                enabled = true,
                layoutWidthPx = layoutWidthPx,
                initialScale = initialScale,
                loadWithOverviewMode = true,
                allowAutoFitOverflow = true,
                textZoomPercent = BrowserPluginOptions.DEFAULT_ZOOM_PERCENT,
                screenDipWidth = screenDipWidth,
            )
        } else {
            val layoutWidthPx = maxOf(screenDipWidth, BASE_DESKTOP_WIDTH_PX.toFloat()).roundToInt()
            val initialScale = ((screenDipWidth / layoutWidthPx.toFloat()) * zoomFactor)
                .coerceIn(MIN_SCALE, MAX_SCALE)
            DesktopViewportSpec(
                enabled = true,
                layoutWidthPx = layoutWidthPx,
                initialScale = initialScale,
                loadWithOverviewMode = false,
                allowAutoFitOverflow = false,
                textZoomPercent = BrowserPluginOptions.DEFAULT_ZOOM_PERCENT,
                screenDipWidth = screenDipWidth,
            )
        }
    }

    fun buildViewportMetaContent(
        layoutWidthPx: Int,
        initialScale: Float,
    ): String =
        "width=$layoutWidthPx, initial-scale=${formatScale(initialScale)}, " +
            "minimum-scale=0.25, maximum-scale=5.0, user-scalable=yes"

    private const val JS_VIEWPORT_CORE_HELPERS = """
        function isHtmlDoc() {
            return !document.contentType || /html/i.test(document.contentType);
        }
        function isFs() {
            return !!(document.fullscreenElement || document.webkitFullscreenElement);
        }
        function formatScale(val) {
            var s = val.toFixed(4).replace(/0+$/, '');
            return s.charAt(s.length - 1) === '.' ? s + '0' : s;
        }
        function applyMeta(metaContent) {
            if (!isHtmlDoc() || isFs()) return;
            var metas = document.getElementsByTagName('meta');
            var primary = null;
            var extras = [];
            for (var i = 0; i < metas.length; i++) {
                var m = metas[i];
                var name = (m.getAttribute('name') || '').toLowerCase();
                if (name === 'viewport') {
                    if (!primary || (document.head && m.parentNode === document.head && primary.parentNode !== document.head)) {
                        if (primary) extras.push(primary);
                        primary = m;
                    } else {
                        extras.push(m);
                    }
                }
            }
            for (var j = 0; j < extras.length; j++) {
                var ex = extras[j];
                if (ex.parentNode) ex.parentNode.removeChild(ex);
            }
            if (!primary) {
                primary = document.createElement('meta');
                primary.setAttribute('name', 'viewport');
            }
            if (primary.getAttribute('content') !== metaContent) {
                primary.setAttribute('content', metaContent);
            }
            var host = document.head || document.documentElement;
            if (host && primary.parentNode !== host) {
                host.appendChild(primary);
            }
        }
        function fitOverflowIfNeeded() {
            var cfg = window.__lunariaVpTarget;
            if (!cfg || !isHtmlDoc() || isFs()) return;
            if (!cfg.allowOverflow) {
                applyMeta(cfg.content);
                return;
            }
            var docEl = document.documentElement;
            var body = document.body;
            var sw = Math.max(docEl ? (docEl.scrollWidth || 0) : 0, body ? (body.scrollWidth || 0) : 0);
            if (sw > cfg.layoutWidth + 24 && sw <= $MAX_AUTO_FIT_SOURCE_WIDTH_PX) {
                var fittedW = Math.min(Math.ceil(sw), $MAX_DESKTOP_WIDTH_PX);
                var fittedScale = Math.max($MIN_SCALE, Math.min($MAX_SCALE, cfg.screenDip / fittedW));
                applyMeta('width=' + fittedW + ', initial-scale=' + formatScale(fittedScale) + ', minimum-scale=0.25, maximum-scale=5.0, user-scalable=yes');
            } else {
                applyMeta(cfg.content);
            }
        }
    """

    fun buildDocumentStartScript(spec: DesktopViewportSpec): String {
        if (!spec.enabled) return "(function(){})();"
        val content = buildViewportMetaContent(spec.layoutWidthPx, spec.initialScale)
        val screenDip = formatScale(spec.screenDipWidth)
        return """
            (function() {
                if (window.top !== window.self) return;
                window.__lunariaVpTarget = {
                    content: '$content',
                    layoutWidth: ${spec.layoutWidthPx},
                    screenDip: $screenDip,
                    allowOverflow: ${spec.allowAutoFitOverflow}
                };
                $JS_VIEWPORT_CORE_HELPERS
                function scheduleFitOverflow(delayMs) {
                    if (window.__lunariaVpFitTimer) {
                        clearTimeout(window.__lunariaVpFitTimer);
                        window.__lunariaVpFitTimer = 0;
                    }
                    if (!delayMs) {
                        fitOverflowIfNeeded();
                    } else {
                        window.__lunariaVpFitTimer = setTimeout(function() {
                            window.__lunariaVpFitTimer = 0;
                            fitOverflowIfNeeded();
                        }, delayMs);
                    }
                }
                window.__lunariaApplyDesktopViewport = function(checkOverflow) {
                    var cfg = window.__lunariaVpTarget;
                    if (!cfg || !isHtmlDoc() || isFs()) return;
                    if (checkOverflow) {
                        scheduleFitOverflow(0);
                    } else {
                        applyMeta(cfg.content);
                    }
                };
                applyMeta(window.__lunariaVpTarget.content);
                if (typeof MutationObserver !== 'undefined' && document.documentElement) {
                    var headObs = null;
                    var docObs = null;
                    var attachHeadObserver = function(headEl) {
                        if (!headEl || headObs) return;
                        headObs = new MutationObserver(function(mutations) {
                            if (isFs()) return;
                            for (var i = 0; i < mutations.length; i++) {
                                var added = mutations[i].addedNodes;
                                for (var k = 0; k < added.length; k++) {
                                    var n = added[k];
                                    if (!n || n.nodeType !== 1) continue;
                                    if ((n.tagName || '').toUpperCase() === 'META' &&
                                        (n.getAttribute('name') || '').toLowerCase() === 'viewport') {
                                        var cfg = window.__lunariaVpTarget;
                                        if (cfg) applyMeta(cfg.content);
                                        return;
                                    }
                                }
                            }
                        });
                        headObs.observe(headEl, { childList: true });
                    };
                    if (document.head) {
                        attachHeadObserver(document.head);
                    } else {
                        docObs = new MutationObserver(function() {
                            if (document.head) {
                                try { docObs.disconnect(); } catch (_) {}
                                docObs = null;
                                var cfg = window.__lunariaVpTarget;
                                if (cfg && !isFs()) applyMeta(cfg.content);
                                attachHeadObserver(document.head);
                            }
                        });
                        docObs.observe(document.documentElement, { childList: true });
                    }
                    window.addEventListener('load', function() {
                        setTimeout(function() {
                            try { if (docObs) docObs.disconnect(); } catch (_) {}
                            try { if (headObs) headObs.disconnect(); } catch (_) {}
                        }, 2500);
                    }, { once: true });
                }
                document.addEventListener('DOMContentLoaded', function() {
                    var cfg = window.__lunariaVpTarget;
                    if (cfg) applyMeta(cfg.content);
                });
                window.addEventListener('load', function() {
                    scheduleFitOverflow(0);
                    scheduleFitOverflow(450);
                });
            })();
        """.trimIndent()
    }

    fun buildRuntimeApplyScript(
        spec: DesktopViewportSpec,
        checkOverflow: Boolean,
    ): String {
        if (!spec.enabled) return "(function(){})();"
        val content = buildViewportMetaContent(spec.layoutWidthPx, spec.initialScale)
        val screenDip = formatScale(spec.screenDipWidth)
        return """
            (function() {
                if (window.top !== window.self) return;
                if (document.fullscreenElement || document.webkitFullscreenElement) return;
                if (document.contentType && !/html/i.test(document.contentType)) return;
                window.__lunariaVpTarget = {
                    content: '$content',
                    layoutWidth: ${spec.layoutWidthPx},
                    screenDip: $screenDip,
                    allowOverflow: ${spec.allowAutoFitOverflow}
                };
                if (typeof window.__lunariaApplyDesktopViewport === 'function') {
                    window.__lunariaApplyDesktopViewport(${checkOverflow && spec.allowAutoFitOverflow});
                    return;
                }
                $JS_VIEWPORT_CORE_HELPERS
                if (${checkOverflow && spec.allowAutoFitOverflow}) {
                    fitOverflowIfNeeded();
                } else {
                    applyMeta(window.__lunariaVpTarget.content);
                }
            })();
        """.trimIndent()
    }

    private fun formatScale(value: Float): String {
        val raw = String.format(Locale.US, "%.4f", value).trimEnd('0')
        return if (raw.endsWith('.')) "${raw}0" else raw
    }
}
