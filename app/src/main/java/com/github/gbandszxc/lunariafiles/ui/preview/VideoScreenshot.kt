package com.github.gbandszxc.lunariafiles.ui.preview

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.gbandszxc.lunariafiles.ui.theme.LocalTvMotionEnabled
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvControlShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvMotion
import com.github.gbandszxc.lunariafiles.ui.theme.TvSizes
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvThumbShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal const val SCREENSHOT_TOAST_DURATION_MS = 2_500L

internal sealed interface ScreenshotToastContent {
    data class Success(
        val preview: ImageBitmap,
        val title: String,
        val detail: String,
    ) : ScreenshotToastContent

    data class Failure(
        val message: String,
    ) : ScreenshotToastContent

    /** 无预览图的结果提示，供插件等场景复用同一右下角通知位。 */
    data class Info(
        val title: String,
        val detail: String? = null,
    ) : ScreenshotToastContent
}

@Stable
internal class VideoScreenshotToastState {
    var current by mutableStateOf<ScreenshotToastContent?>(null)
        private set

    internal var revision by mutableIntStateOf(0)
        private set

    fun showSuccess(preview: ImageBitmap, detail: String, title: String = "截图已保存") {
        current = ScreenshotToastContent.Success(preview = preview, title = title, detail = detail)
        revision += 1
    }

    fun showFailure(message: String) {
        current = ScreenshotToastContent.Failure(message = message)
        revision += 1
    }

    fun showInfo(title: String, detail: String? = null) {
        current = ScreenshotToastContent.Info(title = title, detail = detail)
        revision += 1
    }

    fun clear() {
        current = null
    }
}

internal fun createScreenshotPreview(source: Bitmap, maxEdgePx: Int = 320): ImageBitmap {
    val longest = maxOf(source.width, source.height).coerceAtLeast(1)
    val scale = minOf(1f, maxEdgePx.toFloat() / longest)
    val targetWidth = (source.width * scale).roundToInt().coerceAtLeast(1)
    val targetHeight = (source.height * scale).roundToInt().coerceAtLeast(1)
    // 小图时不能直接复用原 Bitmap，避免外层 recycle() 回收仍在预览窗中显示的图像。
    val previewBitmap = if (targetWidth != source.width || targetHeight != source.height) {
        Bitmap.createScaledBitmap(source, targetWidth, targetHeight, true)
    } else {
        checkNotNull(source.copy(Bitmap.Config.ARGB_8888, false))
    }
    return previewBitmap.asImageBitmap()
}

@Composable
internal fun VideoScreenshotToastHost(
    state: VideoScreenshotToastState,
    modifier: Modifier = Modifier,
    durationMs: Long = SCREENSHOT_TOAST_DURATION_MS,
) {
    val motionEnabled = LocalTvMotionEnabled.current
    val density = LocalDensity.current
    var lastContent by remember { mutableStateOf<ScreenshotToastContent?>(null) }
    val content = state.current

    LaunchedEffect(content, state.revision) {
        if (content != null) {
            lastContent = content
            delay(durationMs.coerceAtMost(3_000L))
            state.clear()
        }
    }

    val slidePx = with(density) { 14.dp.roundToPx() }
    val rendered = content ?: lastContent

    Box(modifier = modifier, contentAlignment = Alignment.BottomEnd) {
        AnimatedVisibility(
            visible = content != null,
            enter = fadeIn(animationSpec = TvMotion.panelSpring(motionEnabled)) +
                slideInVertically(
                    animationSpec = TvMotion.panelSpring(motionEnabled),
                    initialOffsetY = { slidePx },
                ),
            exit = fadeOut(animationSpec = TvMotion.colorSpec(motionEnabled)) +
                slideOutVertically(
                    animationSpec = TvMotion.colorSpec(motionEnabled),
                    targetOffsetY = { slidePx },
                ),
        ) {
            when (rendered) {
                is ScreenshotToastContent.Success -> Row(
                    modifier = Modifier
                        .widthIn(max = 312.dp)
                        .testTag("video-screenshot-toast")
                        .tvLiquidGlass(TvControlShape, TvColors.GlassOverlay, elevationShadow = true)
                        .padding(start = 6.dp, top = 6.dp, bottom = 6.dp, end = TvSpacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 88.dp, height = 50.dp)
                            .clip(TvThumbShape)
                            .background(ComposeColor.Black)
                            .border(0.75.dp, TvColors.OutlineVariant, TvThumbShape),
                    ) {
                        Image(
                            bitmap = rendered.preview,
                            contentDescription = "截图预览",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(TvSpacing.xs),
                        ) {
                            Icon(
                                imageVector = TvIcons.Check,
                                contentDescription = null,
                                tint = TvColors.Accent,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = rendered.title,
                                color = TvColors.TextPrimary,
                                style = TvType.label,
                                maxLines = 1,
                            )
                        }
                        Text(
                            text = rendered.detail,
                            color = TvColors.TextSecondary,
                            style = TvType.caption,
                            maxLines = 1,
                            overflow = TextOverflow.MiddleEllipsis,
                        )
                    }
                }
                is ScreenshotToastContent.Failure -> Row(
                    modifier = Modifier
                        .widthIn(max = 340.dp)
                        .testTag("video-screenshot-toast")
                        .tvLiquidGlass(
                            shape = TvControlShape,
                            tint = TvColors.GlassOverlay,
                            rimColor = TvColors.GlassRedRim,
                            elevationShadow = true,
                        )
                        .padding(horizontal = TvSpacing.md, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
                ) {
                    Icon(
                        imageVector = TvIcons.AlertTriangle,
                        contentDescription = null,
                        tint = TvColors.Error,
                        modifier = Modifier.size(TvSizes.icon),
                    )
                    Text(
                        text = rendered.message,
                        modifier = Modifier.weight(1f, fill = false),
                        color = TvColors.TextPrimary,
                        style = TvType.label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                is ScreenshotToastContent.Info -> Row(
                    modifier = Modifier
                        .widthIn(max = 312.dp)
                        .tvLiquidGlass(TvControlShape, TvColors.GlassOverlay, elevationShadow = true)
                        .padding(horizontal = TvSpacing.md, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
                ) {
                    Icon(
                        imageVector = TvIcons.Check,
                        contentDescription = null,
                        tint = TvColors.Accent,
                        modifier = Modifier.size(16.dp),
                    )
                    Column(
                        modifier = Modifier.weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = rendered.title,
                            color = TvColors.TextPrimary,
                            style = TvType.label,
                            maxLines = 1,
                        )
                        rendered.detail?.let {
                            Text(
                                text = it,
                                color = TvColors.TextSecondary,
                                style = TvType.caption,
                                maxLines = 1,
                                overflow = TextOverflow.MiddleEllipsis,
                            )
                        }
                    }
                }
                null -> Unit
            }
        }
    }
}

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
        surface is SurfaceView -> copyVideoSurface(surface, width, height)
        else -> error("无法读取视频画面")
    }
    video.offset(-viewport.left, -viewport.top)
    if (overlays.isEmpty() && subtitle == null && video == Rect(0, 0, frame.width, frame.height)) return frame

    val textureOverlays = ArrayList<Pair<Bitmap, Rect>>()
    val canvasOverlays = ArrayList<Pair<View, Rect>>()
    var subtitleImage: Bitmap? = null
    try {
        for (overlay in overlays) {
            if (!overlay.isAttachedToWindow || overlay.width <= 0 || overlay.height <= 0) continue
            val bounds = overlay.boundsInWindow()
            bounds.offset(-viewport.left, -viewport.top)
            if (overlay is TextureView) {
                if (!overlay.isAvailable) continue
                overlay.getBitmap(minOf(bounds.width(), viewport.width()), minOf(bounds.height(), viewport.height()))?.let {
                    textureOverlays += it to bounds
                }
            } else {
                canvasOverlays += overlay to bounds
            }
        }
        if (subtitle != null) {
            subtitleImage = subtitle.toImageBitmap().asAndroidBitmap()
        }

        val result = withContext(Dispatchers.Default) {
            val out = Bitmap.createBitmap(viewport.width(), viewport.height(), Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(out)
                canvas.drawColor(Color.BLACK)
                canvas.drawBitmap(frame, null, video, Paint(Paint.FILTER_BITMAP_FLAG))
                for ((overlayBitmap, bounds) in textureOverlays) {
                    canvas.drawBitmap(overlayBitmap, null, bounds, null)
                }
                subtitleImage?.let { image ->
                    val software = if (image.config == Bitmap.Config.HARDWARE) {
                        checkNotNull(image.copy(Bitmap.Config.ARGB_8888, false))
                    } else {
                        image
                    }
                    try {
                        canvas.drawBitmap(software, subtitlePosition.x - viewport.left, subtitlePosition.y - viewport.top, null)
                    } finally {
                        if (software !== image) software.recycle()
                    }
                }
                out
            } catch (failure: Throwable) {
                out.recycle()
                throw failure
            }
        }
        if (canvasOverlays.isNotEmpty()) {
            val canvas = Canvas(result)
            for ((overlay, bounds) in canvasOverlays) {
                val count = canvas.save()
                canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
                overlay.draw(canvas)
                canvas.restoreToCount(count)
            }
        }
        return result
    } finally {
        frame.recycle()
        textureOverlays.forEach { (bmp, _) -> bmp.recycle() }
        subtitleImage?.recycle()
    }
}

private fun View.boundsInWindow(): Rect {
    val location = IntArray(2)
    getLocationInWindow(location)
    return Rect(location[0], location[1], location[0] + width, location[1] + height)
}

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
