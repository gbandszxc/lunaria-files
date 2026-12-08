package com.github.gbandszxc.lunariafiles.ui.preview

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.math.roundToInt

internal suspend fun captureVideoScreenshot(
    surface: View,
    viewport: Rect,
    overlays: List<View>,
    subtitle: GraphicsLayer?,
    subtitlePosition: Offset,
): Bitmap {
    check(!viewport.isEmpty && surface.isAttachedToWindow && surface.width > 0 && surface.height > 0)
    val video = surface.boundsInWindow()
    val scale = minOf(1f, viewport.width().toFloat() / video.width(), viewport.height().toFloat() / video.height())
    val width = (video.width() * scale).roundToInt().coerceAtLeast(1)
    val height = (video.height() * scale).roundToInt().coerceAtLeast(1)
    val frame = when {
        surface is TextureView && surface.isAvailable -> checkNotNull(surface.getBitmap(width, height))
        surface is SurfaceView && Build.VERSION.SDK_INT >= 24 -> copyVideoSurface(surface, width, height)
        else -> error("无法读取视频画面")
    }
    video.offset(-viewport.left, -viewport.top)
    if (overlays.isEmpty() && subtitle == null && video == Rect(0, 0, frame.width, frame.height)) return frame
    try {
        val result = Bitmap.createBitmap(viewport.width(), viewport.height(), Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(result)
            canvas.drawColor(Color.BLACK)
            canvas.drawBitmap(frame, null, video, Paint(Paint.FILTER_BITMAP_FLAG))
            for (overlay in overlays) {
                if (!overlay.isAttachedToWindow || overlay.width <= 0 || overlay.height <= 0) continue
                val bounds = overlay.boundsInWindow()
                bounds.offset(-viewport.left, -viewport.top)
                if (overlay is TextureView) {
                    if (!overlay.isAvailable) continue
                    overlay.getBitmap(minOf(bounds.width(), viewport.width()), minOf(bounds.height(), viewport.height()))?.let {
                        try {
                            canvas.drawBitmap(it, null, bounds, null)
                        } finally {
                            it.recycle()
                        }
                    }
                } else {
                    val count = canvas.save()
                    canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
                    overlay.draw(canvas)
                    canvas.restoreToCount(count)
                }
            }
            if (subtitle != null) {
                val image = subtitle.toImageBitmap().asAndroidBitmap()
                val bitmap = if (Build.VERSION.SDK_INT >= 26 && image.config == Bitmap.Config.HARDWARE) {
                    try {
                        checkNotNull(image.copy(Bitmap.Config.ARGB_8888, false))
                    } finally {
                        image.recycle()
                    }
                } else image
                try {
                    canvas.drawBitmap(bitmap, subtitlePosition.x - viewport.left, subtitlePosition.y - viewport.top, null)
                } finally {
                    bitmap.recycle()
                }
            }
            return result
        } catch (failure: Throwable) {
            result.recycle()
            throw failure
        }
    } finally {
        frame.recycle()
    }
}

private fun View.boundsInWindow(): Rect {
    val location = IntArray(2)
    getLocationInWindow(location)
    return Rect(location[0], location[1], location[0] + width, location[1] + height)
}

@RequiresApi(24)
private suspend fun copyVideoSurface(view: SurfaceView, width: Int, height: Int): Bitmap {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    // PixelCopy may still write into the bitmap after the player leaves the composition.
    val status = try {
        suspendCancellableCoroutine<Int> { continuation ->
            PixelCopy.request(view, bitmap, { result ->
                continuation.resume(result) { _, _, _ -> bitmap.recycle() }
            }, Handler(Looper.getMainLooper()))
        }
    } catch (error: IllegalArgumentException) {
        bitmap.recycle()
        throw error
    }
    if (status != PixelCopy.SUCCESS) {
        bitmap.recycle()
        error("无法读取视频画面")
    }
    return bitmap
}
