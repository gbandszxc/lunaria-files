package com.github.gbandszxc.lunariafiles.ui.preview

import android.app.ActivityManager
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.maxBitmapSize
import coil3.size.Precision
import coil3.size.Scale
import coil3.size.Size
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileSource
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.domain.ImageFormatException
import com.github.gbandszxc.lunariafiles.domain.ImageModel
import com.github.gbandszxc.lunariafiles.domain.ImageSpread
import com.github.gbandszxc.lunariafiles.ui.components.TvSpinner
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvPillShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass
import com.github.gbandszxc.lunariafiles.viewmodel.MainViewModel
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay

internal class ImageStageState {
    private val failures = mutableStateMapOf<Int, String>()
    private val attempts = mutableStateMapOf<Int, Int>()
    val hasFailure get() = failures.isNotEmpty()
    fun attempt(index: Int) = attempts[index] ?: 0
    fun error(index: Int) = failures[index]

    fun fail(index: Int, item: FileItem, cause: Throwable) {
        val format = item.name.substringAfterLast('.', "").uppercase().take(12)
        failures[index] = when {
            cause is ImageFormatException -> cause.message ?: "无法解码此图片"
            cause is OutOfMemoryError -> "图片过大，内存不足"
            cause is FileNotFoundException -> "图片不存在或已移动"
            cause is SecurityException -> "没有权限读取这张图片"
            cause is IOException && item.handle.sourceKind == SourceKind.Smb -> "网络图片读取失败"
            else -> "$format 图片损坏或设备不支持"
        }
    }

    fun retryFailures() {
        failures.keys.forEach { index -> attempts[index] = attempt(index) + 1 }
        failures.clear()
    }
}

private class ImageBudget(context: Context) {
    private val manager = context.getSystemService(ActivityManager::class.java)
    private val lowMemory = manager?.isLowRamDevice == true || (manager?.memoryClass ?: 128) <= 128
    private val maxPixels = minOf(
        if (lowMemory) 1920L * 1080 else 3840L * 2160,
        (manager?.memoryClass ?: 128) * 1024L * 1024 / 6 / 4,
    ).toInt()
    val dispatcher = Dispatchers.IO.limitedParallelism(if (lowMemory) 1 else 2)

    fun scale(width: Int, height: Int): Float =
        sqrt(maxPixels.toFloat() / width / height).coerceAtMost(1f)
}

/** 每页独立取样和显示。宽度按宽高比分配，使两页保持等高且都贴向中缝。 */
@Composable
internal fun ImageStage(
    source: FileSource,
    images: List<FileItem>,
    thumbnails: Map<String, File>,
    spread: ImageSpread,
    ready: Boolean,
    rightToLeft: Boolean,
    state: ImageStageState,
    controlsVisible: Boolean,
    onInfo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val budget = remember(context) { ImageBudget(context) }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val width = constraints.maxWidth.coerceAtLeast(1)
        val height = constraints.maxHeight.coerceAtLeast(1)
        val scale = budget.scale(width, height)
        val targetHeight = (height * scale).roundToInt().coerceAtLeast(1)
        val indices = spread.first..spread.last
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(Modifier.fillMaxSize()) {
                for (index in if (rightToLeft) indices.reversed() else indices) {
                    val item = images[index]
                    val first = index == spread.first
                    // 极长条页或异常 SVG 的比例可能让较小一侧舍入到 0。
                    val weight = (if (first) spread.firstWeight else 1f - spread.firstWeight)
                        .coerceAtLeast(1f / width)
                    val alignment = when {
                        !spread.isPair -> Alignment.Center
                        first != rightToLeft -> Alignment.CenterEnd
                        else -> Alignment.CenterStart
                    }
                    key(item.handle) {
                        val targetWidth = (width * weight * scale).roundToInt().coerceAtLeast(1)
                        Box(Modifier.weight(weight).fillMaxHeight(), contentAlignment = Alignment.Center) {
                            val attempt = state.attempt(index)
                            val failure = state.error(index)
                            key(attempt) {
                                ImagePage(
                                    model = remember(source, item) { ImageModel(source, item) },
                                    thumbnail = thumbnails[MainViewModel.thumbKey(item)],
                                    ready = ready,
                                    budget = budget,
                                    targetWidth = targetWidth,
                                    targetHeight = targetHeight,
                                    alignment = alignment,
                                    failed = failure != null,
                                    onFailure = { state.fail(index, item, it) },
                                )
                            }
                            if (failure != null && !controlsVisible) {
                                PreviewErrorPanel(
                                    message = failure,
                                    onInfo = onInfo.takeUnless { spread.isPair },
                                    onRetry = state::retryFailures,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ImagePage(
    model: ImageModel,
    thumbnail: File?,
    ready: Boolean,
    budget: ImageBudget,
    targetWidth: Int,
    targetHeight: Int,
    alignment: Alignment,
    failed: Boolean,
    onFailure: (Throwable) -> Unit,
) {
    val context = LocalContext.current
    val request = remember(context, model, targetWidth, targetHeight) {
        ImageRequest.Builder(context)
            .data(model)
            .size(targetWidth, targetHeight)
            .maxBitmapSize(Size(targetWidth, targetHeight))
            .precision(Precision.INEXACT)
            .scale(Scale.FIT)
            .memoryCachePolicy(CachePolicy.DISABLED)
            .allowHardware(false)
            .fetcherCoroutineContext(budget.dispatcher)
            .decoderCoroutineContext(budget.dispatcher)
            .build()
    }
    var loaded by remember(request) { mutableStateOf(false) }
    var showWhileResolving by remember(request) { mutableStateOf(false) }
    if (!ready && !loaded) LaunchedEffect(request) {
        // 网络尺寸探测较慢时先展示指定页，不能让邻页一直阻塞当前页。
        delay(180)
        showWhileResolving = true
    }
    if (!loaded && thumbnail != null) {
        AsyncImage(
            model = thumbnail,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            alignment = alignment,
            contentScale = ContentScale.Fit,
        )
    }
    if (!loaded && thumbnail == null && !failed) {
        Box(
            Modifier.tvLiquidGlass(TvPillShape, TvColors.GlassOverlay, elevationShadow = true)
                .padding(TvSpacing.md),
        ) { TvSpinner(size = PreviewSpinnerSize) }
    }
    if ((ready || showWhileResolving || loaded) && !failed) {
        AsyncImage(
            model = request,
            contentDescription = model.item.name,
            modifier = Modifier.fillMaxSize().alpha(if (loaded) 1f else 0f),
            alignment = alignment,
            contentScale = ContentScale.Fit,
            onSuccess = { loaded = true },
            onError = { onFailure(it.result.throwable) },
        )
    }
}
