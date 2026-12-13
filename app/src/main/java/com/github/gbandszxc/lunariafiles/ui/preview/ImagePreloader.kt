package com.github.gbandszxc.lunariafiles.ui.preview

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import coil3.Image
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.request.maxBitmapSize
import coil3.size.Precision
import coil3.size.Scale
import coil3.size.Size
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileSource
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.data.cacheKey
import com.github.gbandszxc.lunariafiles.domain.CachedImageValue
import com.github.gbandszxc.lunariafiles.domain.ImageModel
import com.github.gbandszxc.lunariafiles.domain.ImagePageKey
import com.github.gbandszxc.lunariafiles.domain.ImagePreloadCache
import com.github.gbandszxc.lunariafiles.domain.ImageSpread
import com.github.gbandszxc.lunariafiles.domain.ImageSpreads
import com.github.gbandszxc.lunariafiles.domain.buildSinglePagePreloadOrder
import com.github.gbandszxc.lunariafiles.domain.collectDoublePagePreloadSteps
import com.github.gbandszxc.lunariafiles.domain.splitImagePreloadBudget
import java.io.FileNotFoundException
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal data class ImageTargetSize(val width: Int, val height: Int)

internal fun pageTargetSize(
    viewportWidth: Int,
    viewportHeight: Int,
    weight: Float,
    scale: Float,
): ImageTargetSize = ImageTargetSize(
    width = (viewportWidth * weight * scale).roundToInt().coerceAtLeast(1),
    height = (viewportHeight * scale).roundToInt().coerceAtLeast(1),
)

internal fun computeMaxPreloadBytes(
    isLowRamDevice: Boolean,
    memoryClassMiB: Int,
    maxHeapBytes: Long,
): Long {
    val mib = 1024L * 1024L
    val heapBytes = maxOf(memoryClassMiB.coerceAtLeast(64) * mib, maxHeapBytes)
    return if (isLowRamDevice || memoryClassMiB <= 128) {
        (heapBytes / 3L).coerceIn(24L * mib, 48L * mib)
    } else {
        (heapBytes / 2L).coerceIn(64L * mib, 256L * mib)
    }
}

internal class ImagePreloader(
    context: Context,
    private val source: FileSource,
    private val budget: ImageBudget,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val itemsByCacheKey = ConcurrentHashMap<String, FileItem>()
    private val paused = MutableStateFlow(false)
    private var scheduleJob: Job? = null

    private val cache: ImagePreloadCache<Image> = ImagePreloadCache(
        parentScope = scope,
        maxPreloadBytes = resolveMaxPreloadBytes(appContext),
        decode = { key -> decodePage(key) },
    )

    fun peek(key: ImagePageKey): Image? = cache.peek(key)

    fun isInFlight(key: ImagePageKey): Boolean = cache.isInFlight(key)

    fun setPaused(paused: Boolean) {
        this.paused.value = paused
    }

    fun syncWindow(
        visible: Set<ImagePageKey>,
        keepItems: List<FileItem>,
        priorityOrder: List<String>,
        preloadCount: Int,
    ) {
        val keepKeys = HashSet<String>(keepItems.size)
        for (item in keepItems) {
            val cacheKey = item.cacheKey()
            itemsByCacheKey[cacheKey] = item
            keepKeys += cacheKey
        }
        cache.syncWindow(visible, keepKeys, priorityOrder, preloadCount)
    }

    suspend fun loadForeground(
        key: ImagePageKey,
        model: ImageModel,
        forceReload: Boolean = false,
    ): Image {
        itemsByCacheKey[key.cacheKey] = model.item
        return cache.loadForeground(key, forceReload = forceReload)
    }

    fun schedulePreload(
        images: List<FileItem>,
        spread: ImageSpread,
        pager: ImageSpreads?,
        viewportWidth: Int,
        viewportHeight: Int,
        scale: Float,
        preloadCount: Int,
        preferForward: Boolean,
        doublePage: Boolean,
    ) {
        scheduleJob?.cancel()
        if (preloadCount <= 0 || images.isEmpty()) return
        scheduleJob = scope.launch {
            paused.first { !it }
            if (source.kind == SourceKind.Smb) delay(65)
            cache.awaitForegroundIdle()
            val windowBudget = splitImagePreloadBudget(
                preloadCount = preloadCount,
                doublePage = doublePage,
                preferForward = preferForward,
                availableForward = (images.size - 1 - spread.last).coerceAtLeast(0),
                availableBackward = spread.first.coerceAtLeast(0),
            )
            if (windowBudget.forward <= 0 && windowBudget.backward <= 0) return@launch
            var rank = 0
            if (doublePage && pager != null) {
                collectDoublePagePreloadSteps(
                    current = spread,
                    pager = pager,
                    budget = windowBudget,
                    preferForward = preferForward,
                ) { planned ->
                    paused.first { !it }
                    val item = images.getOrNull(planned.index) ?: return@collectDoublePagePreloadSteps true
                    val weight = planned.weight.coerceAtLeast(1f / viewportWidth)
                    val target = pageTargetSize(viewportWidth, viewportHeight, weight, scale)
                    val key = ImagePageKey(item.cacheKey(), target.width, target.height)
                    itemsByCacheKey[key.cacheKey] = item
                    cache.preloadOne(key, priorityRank = rank++)
                }
            } else {
                val order = buildSinglePagePreloadOrder(
                    totalCount = images.size,
                    currentIndex = spread.first,
                    budget = windowBudget,
                    preferForward = preferForward,
                )
                for (planned in order) {
                    paused.first { !it }
                    val item = images.getOrNull(planned.index) ?: continue
                    val target = pageTargetSize(viewportWidth, viewportHeight, 1f, scale)
                    val key = ImagePageKey(item.cacheKey(), target.width, target.height)
                    itemsByCacheKey[key.cacheKey] = item
                    if (!cache.preloadOne(key, priorityRank = rank++)) break
                }
            }
        }
    }

    fun releaseNonShareable(key: ImagePageKey, image: Image) {
        cache.releaseNonShareable(key, image)
    }

    fun onTrimMemory(level: Int) {
        @Suppress("DEPRECATION")
        val severe = level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        @Suppress("DEPRECATION")
        if (severe || level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            cache.onMemoryPressure(severe = severe)
        }
    }

    fun onLowMemory() {
        cache.onMemoryPressure(severe = true)
    }

    fun close() {
        scheduleJob?.cancel()
        cache.close()
        scope.cancel()
        itemsByCacheKey.clear()
    }

    private suspend fun decodePage(key: ImagePageKey): CachedImageValue<Image> {
        val item = itemsByCacheKey[key.cacheKey] ?: throw FileNotFoundException("图片项已失效")
        val request = ImageRequest.Builder(appContext)
            .data(ImageModel(source, item))
            .size(key.width, key.height)
            .maxBitmapSize(Size(key.width, key.height))
            .precision(Precision.INEXACT)
            .scale(Scale.FIT)
            .memoryCachePolicy(CachePolicy.DISABLED)
            .allowHardware(false)
            .fetcherCoroutineContext(budget.dispatcher)
            .decoderCoroutineContext(budget.dispatcher)
            .build()
        return when (val result = SingletonImageLoader.get(appContext).execute(request)) {
            is SuccessResult -> {
                val image = result.image
                val bytes = image.size.takeIf { it > 0L } ?: (key.width.toLong() * key.height * 4L)
                CachedImageValue(image, bytes, image.shareable)
            }
            is ErrorResult -> throw result.throwable
        }
    }

    private companion object {
        fun resolveMaxPreloadBytes(context: Context): Long {
            val manager = context.getSystemService(ActivityManager::class.java)
            return computeMaxPreloadBytes(
                isLowRamDevice = manager?.isLowRamDevice == true,
                memoryClassMiB = manager?.memoryClass ?: 128,
                maxHeapBytes = Runtime.getRuntime().maxMemory(),
            )
        }
    }
}
