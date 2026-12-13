package com.github.gbandszxc.lunariafiles.ui.preview

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import coil3.compose.AsyncImage
import coil3.compose.asPainter
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileSource
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.data.cacheKey
import com.github.gbandszxc.lunariafiles.domain.ImageFormatException
import com.github.gbandszxc.lunariafiles.domain.ImageModel
import com.github.gbandszxc.lunariafiles.domain.ImagePageKey
import com.github.gbandszxc.lunariafiles.domain.ImageSpread
import com.github.gbandszxc.lunariafiles.domain.ImageSpreads
import com.github.gbandszxc.lunariafiles.domain.keepWindowIndices
import com.github.gbandszxc.lunariafiles.domain.splitImagePreloadBudget
import com.github.gbandszxc.lunariafiles.ui.components.TvSpinner
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvPillShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass
import com.github.gbandszxc.lunariafiles.viewmodel.MainViewModel
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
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

internal class ImageBudget(context: Context) {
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
    pager: ImageSpreads?,
    spreadReady: Boolean,
    allowNetworkLoad: Boolean,
    rightToLeft: Boolean,
    doublePage: Boolean,
    preloadCount: Int,
    preferForward: Boolean,
    state: ImageStageState,
    controlsVisible: Boolean,
    onInfo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val budget = remember(context) { ImageBudget(context) }
    val preloader = remember(context, source) { ImagePreloader(context, source, budget) }
    DisposableEffect(preloader) {
        val appContext = context.applicationContext
        val callbacks = object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) = preloader.onTrimMemory(level)
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = preloader.onLowMemory()
        }
        appContext.registerComponentCallbacks(callbacks)
        onDispose {
            appContext.unregisterComponentCallbacks(callbacks)
            preloader.close()
        }
    }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val width = constraints.maxWidth.coerceAtLeast(1)
        val height = constraints.maxHeight.coerceAtLeast(1)
        val scale = budget.scale(width, height)
        val targetHeight = pageTargetSize(width, height, 1f, scale).height
        val indices = spread.first..spread.last

        if (spreadReady) {
            val windowBudget = splitImagePreloadBudget(
                preloadCount = preloadCount,
                doublePage = doublePage,
                preferForward = preferForward,
                availableForward = (images.size - 1 - spread.last).coerceAtLeast(0),
                availableBackward = spread.first.coerceAtLeast(0),
            )
            val visibleKeys = buildSet {
                for (index in indices) {
                    val item = images[index]
                    val first = index == spread.first
                    val weight = (if (first) spread.firstWeight else 1f - spread.firstWeight)
                        .coerceAtLeast(1f / width)
                    val size = pageTargetSize(width, height, weight, scale)
                    add(ImagePageKey(item.cacheKey(), size.width, size.height))
                }
            }
            val keepRange = keepWindowIndices(images.size, spread, windowBudget)
            val keepItems = buildList {
                for (index in indices) add(images[index])
                for (index in keepRange) if (index !in indices) add(images[index])
            }
            val priorityOrder = buildList {
                val maxDistance = maxOf(windowBudget.forward, windowBudget.backward)
                for (distance in 1..maxDistance) {
                    if (preferForward) {
                        if (distance <= windowBudget.forward) images.getOrNull(spread.last + distance)?.let { add(it.cacheKey()) }
                        if (distance <= windowBudget.backward) images.getOrNull(spread.first - distance)?.let { add(it.cacheKey()) }
                    } else {
                        if (distance <= windowBudget.backward) images.getOrNull(spread.first - distance)?.let { add(it.cacheKey()) }
                        if (distance <= windowBudget.forward) images.getOrNull(spread.last + distance)?.let { add(it.cacheKey()) }
                    }
                }
            }
            SideEffect {
                preloader.setPaused(!allowNetworkLoad)
                preloader.syncWindow(visibleKeys, keepItems, priorityOrder, preloadCount)
            }
        } else {
            SideEffect { preloader.setPaused(true) }
        }

        LaunchedEffect(preloader, images, spread, spreadReady, width, height, preloadCount, preferForward, doublePage, pager) {
            if (!spreadReady || preloadCount <= 0) return@LaunchedEffect
            preloader.schedulePreload(
                images = images,
                spread = spread,
                pager = pager,
                viewportWidth = width,
                viewportHeight = height,
                scale = scale,
                preloadCount = preloadCount,
                preferForward = preferForward,
                doublePage = doublePage,
            )
        }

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
                        val targetWidth = pageTargetSize(width, height, weight, scale).width
                        Box(Modifier.weight(weight).fillMaxHeight(), contentAlignment = Alignment.Center) {
                            val attempt = state.attempt(index)
                            val failure = state.error(index)
                            key(attempt) {
                                ImagePage(
                                    preloader = preloader,
                                    model = remember(source, item) { ImageModel(source, item) },
                                    thumbnail = thumbnails[MainViewModel.thumbKey(item)],
                                    spreadReady = spreadReady,
                                    allowNetworkLoad = allowNetworkLoad,
                                    targetWidth = targetWidth,
                                    targetHeight = targetHeight,
                                    alignment = alignment,
                                    attempt = attempt,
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
    preloader: ImagePreloader,
    model: ImageModel,
    thumbnail: File?,
    spreadReady: Boolean,
    allowNetworkLoad: Boolean,
    targetWidth: Int,
    targetHeight: Int,
    alignment: Alignment,
    attempt: Int,
    failed: Boolean,
    onFailure: (Throwable) -> Unit,
) {
    val context = LocalContext.current
    val pageKey = remember(model.cacheKey, targetWidth, targetHeight) {
        ImagePageKey(model.cacheKey, targetWidth, targetHeight)
    }
    val cached = if (attempt == 0 && spreadReady) preloader.peek(pageKey) else null
    var loadedImage by remember(preloader, pageKey, attempt) { mutableStateOf(cached) }
    if (loadedImage == null && cached != null) {
        loadedImage = cached
    }
    val isInFlight = spreadReady && preloader.isInFlight(pageKey)
    var showWhileResolving by remember(preloader, pageKey, attempt) { mutableStateOf(false) }
    if (!allowNetworkLoad && loadedImage == null && !failed) {
        LaunchedEffect(preloader, pageKey, attempt) {
            // 网络尺寸探测较慢时先展示指定页，不能让邻页一直阻塞当前页。
            delay(180)
            showWhileResolving = true
        }
    }
    val shouldLoad = loadedImage == null && !failed &&
        (allowNetworkLoad || showWhileResolving || (spreadReady && isInFlight))
    if (shouldLoad) {
        LaunchedEffect(preloader, pageKey, attempt) {
            try {
                loadedImage = preloader.loadForeground(pageKey, model, forceReload = attempt > 0)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                onFailure(error)
            } catch (oom: OutOfMemoryError) {
                preloader.onLowMemory()
                onFailure(oom)
            }
        }
    }
    val currentLoaded = loadedImage
    if (currentLoaded != null && !currentLoaded.shareable) {
        DisposableEffect(preloader, pageKey, currentLoaded) {
            onDispose { preloader.releaseNonShareable(pageKey, currentLoaded) }
        }
    }
    if (currentLoaded == null && thumbnail != null) {
        AsyncImage(
            model = thumbnail,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            alignment = alignment,
            contentScale = ContentScale.Fit,
        )
    }
    if (currentLoaded == null && thumbnail == null && !failed) {
        Box(
            Modifier.tvLiquidGlass(TvPillShape, TvColors.GlassOverlay, elevationShadow = true)
                .padding(TvSpacing.md),
        ) { TvSpinner(size = PreviewSpinnerSize) }
    }
    if (currentLoaded != null && !failed) {
        val painter = remember(currentLoaded, context) { currentLoaded.asPainter(context) }
        Image(
            painter = painter,
            contentDescription = model.item.name,
            modifier = Modifier.fillMaxSize(),
            alignment = alignment,
            contentScale = ContentScale.Fit,
        )
    }
}
