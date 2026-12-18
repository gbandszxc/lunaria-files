package com.github.gbandszxc.lunariafiles.browser

import com.github.gbandszxc.lunariafiles.data.persistence.BrowserUserAgent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopViewportAdapterTest {

    @Test
    fun `1080p and 4k tv devices compute 1280px desktop layout at 0_75 initial scale`() {
        val tv1080p = DesktopViewportAdapter.computeSpec(
            viewportWidthPx = 1920,
            density = 2.0f,
            zoomPercent = 100,
            userAgent = BrowserUserAgent.Desktop,
        )
        assertTrue(tv1080p.enabled)
        assertEquals(1280, tv1080p.layoutWidthPx)
        assertEquals(0.75f, tv1080p.initialScale, 0.0005f)
        assertTrue(tv1080p.loadWithOverviewMode)
        assertTrue(tv1080p.allowAutoFitOverflow)
        assertEquals(100, tv1080p.textZoomPercent)

        val tv4k = DesktopViewportAdapter.computeSpec(
            viewportWidthPx = 3840,
            density = 4.0f,
            zoomPercent = 100,
            userAgent = BrowserUserAgent.Desktop,
        )
        assertEquals(tv1080p, tv4k)
    }

    @Test
    fun `high density landscape phone computes exact unclipped scale and widescreen 1x uses native width`() {
        val phone = DesktopViewportAdapter.computeSpec(
            viewportWidthPx = 3168,
            density = 4.0f,
            zoomPercent = 100,
            userAgent = BrowserUserAgent.Desktop,
        )
        assertTrue(phone.enabled)
        assertEquals(1280, phone.layoutWidthPx)
        assertEquals(0.61875f, phone.initialScale, 0.0001f)
        assertTrue(
            DesktopViewportAdapter.buildViewportMetaContent(phone.layoutWidthPx, phone.initialScale)
                .contains("width=1280, initial-scale=0.6187"),
        )

        val widescreen = DesktopViewportAdapter.computeSpec(
            viewportWidthPx = 1920,
            density = 1.0f,
            zoomPercent = 100,
            userAgent = BrowserUserAgent.Desktop,
        )
        assertTrue(widescreen.enabled)
        assertEquals(1920, widescreen.layoutWidthPx)
        assertEquals(1.0f, widescreen.initialScale, 0.0005f)
    }

    @Test
    fun `zoom out widens layout while zoom in scales up without overview clamp`() {
        val zoomedOut = DesktopViewportAdapter.computeSpec(
            viewportWidthPx = 1920,
            density = 2.0f,
            zoomPercent = 80,
            userAgent = BrowserUserAgent.Desktop,
        )
        assertTrue(zoomedOut.enabled)
        assertEquals(1600, zoomedOut.layoutWidthPx)
        assertEquals(0.6f, zoomedOut.initialScale, 0.0005f)
        assertTrue(zoomedOut.loadWithOverviewMode)
        assertTrue(zoomedOut.allowAutoFitOverflow)

        val zoomedIn = DesktopViewportAdapter.computeSpec(
            viewportWidthPx = 1920,
            density = 2.0f,
            zoomPercent = 125,
            userAgent = BrowserUserAgent.Desktop,
        )
        assertTrue(zoomedIn.enabled)
        assertEquals(1280, zoomedIn.layoutWidthPx)
        assertEquals(0.9375f, zoomedIn.initialScale, 0.0005f)
        assertFalse(zoomedIn.loadWithOverviewMode)
        assertFalse(zoomedIn.allowAutoFitOverflow)
    }

    @Test
    fun `mobile and tv user agents disable desktop viewport override and keep textZoom`() {
        val mobile = DesktopViewportAdapter.computeSpec(
            viewportWidthPx = 1920,
            density = 2.0f,
            zoomPercent = 115,
            userAgent = BrowserUserAgent.Mobile,
        )
        assertFalse(mobile.enabled)
        assertTrue(mobile.loadWithOverviewMode)
        assertFalse(mobile.allowAutoFitOverflow)
        assertEquals(115, mobile.textZoomPercent)

        val tv = DesktopViewportAdapter.computeSpec(
            viewportWidthPx = 1920,
            density = 2.0f,
            zoomPercent = 90,
            userAgent = BrowserUserAgent.Tv,
        )
        assertFalse(tv.enabled)
        assertEquals(90, tv.textZoomPercent)
    }

    @Test
    fun `generated viewport scripts guard against iframes and fullscreen elements`() {
        val spec = DesktopViewportAdapter.computeSpec(
            viewportWidthPx = 1920,
            density = 2.0f,
            zoomPercent = 100,
            userAgent = BrowserUserAgent.Desktop,
        )
        val docStart = DesktopViewportAdapter.buildDocumentStartScript(spec)
        val runtime = DesktopViewportAdapter.buildRuntimeApplyScript(spec, checkOverflow = true)

        assertTrue(docStart.contains("window.top !== window.self"))
        assertTrue(docStart.contains("fullscreenElement"))
        assertTrue(docStart.contains("document.contentType"))
        assertTrue(docStart.contains("width=1280, initial-scale=0.75"))
        assertFalse(docStart.contains("subtree: true"))
        assertTrue(docStart.contains("attachHeadObserver"))
        assertTrue(runtime.contains("window.top !== window.self"))
        assertTrue(runtime.contains("fullscreenElement"))
        assertTrue(runtime.contains("document.contentType"))
        assertTrue(runtime.contains("fitOverflowIfNeeded"))
        assertFalse(docStart.contains("__lunaria"))
        assertFalse(runtime.contains("__lunaria"))
    }
}
