package com.github.gbandszxc.lunariafiles.domain

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

internal data class ImagePageKey(
    val cacheKey: String,
    val width: Int,
    val height: Int,
)

internal data class CachedImageValue<T>(
    val value: T,
    val bytes: Long,
    val shareable: Boolean,
)

/**
 * 会话级图片预加载内存缓存与并发调度器：
 * - 前台优先并支持与进行中后台任务的去重复用；
 * - 按窗口位置与距离优先淘汰远端条目，固定当前可见页；
 * - 响应内存压力动态下调非可见缓存上限。
 */
internal class ImagePreloadCache<T>(
    parentScope: CoroutineScope,
    maxPreloadBytes: Long,
    private val decode: suspend (ImagePageKey) -> CachedImageValue<T>,
) {
    private class InFlight<T>(
        val key: ImagePageKey,
        val deferred: Deferred<T>,
        var foregroundWaiters: Int = 0,
        @Volatile var cancelledByPreempt: Boolean = false,
    )

    private val job = SupervisorJob(parentScope.coroutineContext[Job])
    private val scope = CoroutineScope(parentScope.coroutineContext + job)
    private val lock = Any()
    private val cache = LinkedHashMap<ImagePageKey, CachedImageValue<T>>()
    private val inFlight = mutableMapOf<ImagePageKey, InFlight<T>>()
    private var visibleKeys: Set<ImagePageKey> = emptySet()
    private var keepCacheKeys: Set<String> = emptySet()
    private var priorityByCacheKey: Map<String, Int> = emptyMap()
    private val activePreloadRanks = mutableMapOf<String, Int>()
    private var maxPreloadCount: Int = 0
    private var dynamicMaxBytes: Long = maxPreloadBytes.coerceAtLeast(MIN_PRELOAD_BYTES)
    private var closed = false
    private val activeForegroundCount = MutableStateFlow(0)

    fun peek(key: ImagePageKey): T? = synchronized(lock) {
        if (closed) null else cache[key]?.value
    }

    fun isInFlight(key: ImagePageKey): Boolean = synchronized(lock) {
        !closed && inFlight[key]?.deferred?.isActive == true
    }

    suspend fun awaitForegroundIdle() {
        activeForegroundCount.first { it == 0 }
    }

    fun syncWindow(
        visible: Set<ImagePageKey>,
        keepCacheKeys: Set<String>,
        priorityOrder: List<String>,
        preloadCount: Int,
    ) {
        val toCancel = mutableListOf<Deferred<T>>()
        synchronized(lock) {
            if (closed) return
            this.visibleKeys = visible
            this.keepCacheKeys = if (preloadCount > 0) keepCacheKeys else emptySet()
            this.priorityByCacheKey = priorityOrder.withIndex().associate { (index, key) -> key to index }
            this.maxPreloadCount = preloadCount
            if (preloadCount <= 0) {
                activePreloadRanks.clear()
            } else {
                activePreloadRanks.keys.retainAll(this.keepCacheKeys)
            }

            val cacheIterator = cache.entries.iterator()
            while (cacheIterator.hasNext()) {
                val entry = cacheIterator.next()
                if (entry.key !in visible && entry.key.cacheKey !in this.keepCacheKeys) {
                    cacheIterator.remove()
                }
            }

            val inFlightIterator = inFlight.entries.iterator()
            while (inFlightIterator.hasNext()) {
                val entry = inFlightIterator.next()
                val item = entry.value
                if (!item.deferred.isActive) {
                    inFlightIterator.remove()
                } else if (item.foregroundWaiters == 0 && entry.key.cacheKey !in this.keepCacheKeys) {
                    inFlightIterator.remove()
                    toCancel += item.deferred
                }
            }

            trimCacheLocked()
        }
        toCancel.forEach { it.cancel() }
    }

    suspend fun loadForeground(key: ImagePageKey, forceReload: Boolean = false): T {
        val toCancel = mutableListOf<Deferred<T>>()
        val entry = synchronized(lock) {
            if (closed) throw CancellationException("ImagePreloadCache closed")
            if (forceReload) {
                removeSameCacheKeyLocked(key.cacheKey, preserveVisible = false)
                inFlight[key]?.let { existing ->
                    if (existing.foregroundWaiters == 0) {
                        inFlight.remove(key)
                        toCancel += existing.deferred
                    }
                }
            }
            cache[key]?.let { cached ->
                if (!forceReload) return cached.value
            }
            val inFlightIterator = inFlight.entries.iterator()
            while (inFlightIterator.hasNext()) {
                val current = inFlightIterator.next()
                if (current.key != key && current.value.foregroundWaiters == 0) {
                    current.value.cancelledByPreempt = true
                    inFlightIterator.remove()
                    toCancel += current.value.deferred
                }
            }
            val existing = inFlight[key]?.takeIf { it.deferred.isActive }
            val target = existing ?: createInFlightLocked(key)
            target.foregroundWaiters++
            updateActiveForegroundLocked()
            target
        }
        toCancel.forEach { it.cancel() }
        return try {
            entry.deferred.await()
        } finally {
            var cancelOrphan: Deferred<T>? = null
            synchronized(lock) {
                entry.foregroundWaiters = (entry.foregroundWaiters - 1).coerceAtLeast(0)
                if (entry.foregroundWaiters == 0 && entry.deferred.isActive &&
                    (closed || (key !in visibleKeys && key.cacheKey !in keepCacheKeys))
                ) {
                    if (inFlight[key] === entry) inFlight.remove(key)
                    cancelOrphan = entry.deferred
                }
                updateActiveForegroundLocked()
            }
            cancelOrphan?.cancel()
        }
    }

    /**
     * 预加载指定页面；返回 false 表示当前窗口已无需求或字节预算已满，调用方应停止后续预加载。
     */
    suspend fun preloadOne(key: ImagePageKey, priorityRank: Int): Boolean {
        while (true) {
            activeForegroundCount.first { it == 0 }
            currentCoroutineContext().ensureActive()

            var entry: InFlight<T>? = null
            var decision = 0 // 0=run, 1=alreadyCached, -1=stop
            synchronized(lock) {
                if (priorityRank == 0) activePreloadRanks.clear()
                when {
                    closed || maxPreloadCount <= 0 || key.cacheKey !in keepCacheKeys -> decision = -1
                    cache.containsKey(key) -> {
                        activePreloadRanks[key.cacheKey] = priorityRank
                        decision = 1
                    }
                    !canAcceptPreloadLocked(priorityRank) -> decision = -1
                    else -> {
                        activePreloadRanks[key.cacheKey] = priorityRank
                        val existing = inFlight[key]?.takeIf { it.deferred.isActive }
                        entry = existing ?: createInFlightLocked(key)
                    }
                }
            }
            if (decision == 1) return true
            if (decision < 0) return false

            val activeEntry = checkNotNull(entry)
            try {
                activeEntry.deferred.await()
                return synchronized(lock) { !closed && cache.containsKey(key) }
            } catch (cancelled: CancellationException) {
                currentCoroutineContext().ensureActive()
                if (activeEntry.cancelledByPreempt) {
                    continue
                }
                return false
            } catch (_: OutOfMemoryError) {
                onMemoryPressure(severe = true)
                return false
            } catch (_: Throwable) {
                return true
            }
        }
    }

    fun releaseNonShareable(key: ImagePageKey, value: T) {
        synchronized(lock) {
            val current = cache[key]
            if (current != null && !current.shareable && current.value === value && key !in visibleKeys) {
                cache.remove(key)
            }
        }
    }

    fun onMemoryPressure(severe: Boolean) {
        val toCancel = mutableListOf<Deferred<T>>()
        synchronized(lock) {
            if (severe) {
                dynamicMaxBytes = maxOf(MIN_PRELOAD_BYTES, dynamicMaxBytes / 2L)
            }
            val iterator = cache.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (entry.key !in visibleKeys) {
                    iterator.remove()
                }
            }
            if (severe) {
                val inFlightIterator = inFlight.entries.iterator()
                while (inFlightIterator.hasNext()) {
                    val item = inFlightIterator.next().value
                    if (item.foregroundWaiters == 0) {
                        inFlightIterator.remove()
                        toCancel += item.deferred
                    }
                }
            }
        }
        toCancel.forEach { it.cancel() }
    }

    fun close() {
        val toCancel: List<Deferred<T>>
        synchronized(lock) {
            if (closed) return
            closed = true
            visibleKeys = emptySet()
            keepCacheKeys = emptySet()
            priorityByCacheKey = emptyMap()
            activePreloadRanks.clear()
            cache.clear()
            toCancel = inFlight.values.map { it.deferred }
            inFlight.clear()
            activeForegroundCount.value = 0
        }
        toCancel.forEach { it.cancel() }
        job.cancel()
    }

    internal fun snapshotCacheKeys(): Set<ImagePageKey> = synchronized(lock) { cache.keys.toSet() }

    private fun createInFlightLocked(key: ImagePageKey): InFlight<T> {
        lateinit var holder: InFlight<T>
        val deferred = scope.async(start = CoroutineStart.LAZY) {
            try {
                val decoded = decode(key)
                synchronized(lock) {
                    if (inFlight[key] === holder) inFlight.remove(key)
                    if (!closed && (key in visibleKeys || (maxPreloadCount > 0 && key.cacheKey in keepCacheKeys))) {
                        removeSameCacheKeyLocked(key.cacheKey, preserveVisible = true)
                        if (key in visibleKeys || decoded.bytes <= dynamicMaxBytes) {
                            cache[key] = decoded
                            trimCacheLocked()
                        }
                    }
                }
                decoded.value
            } catch (error: Throwable) {
                synchronized(lock) {
                    if (inFlight[key] === holder) inFlight.remove(key)
                }
                throw error
            }
        }
        holder = InFlight(key = key, deferred = deferred)
        inFlight[key] = holder
        return holder
    }

    private fun removeSameCacheKeyLocked(cacheKey: String, preserveVisible: Boolean) {
        val iterator = cache.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key.cacheKey == cacheKey && (!preserveVisible || entry.key !in visibleKeys)) {
                iterator.remove()
            }
        }
    }

    private fun effectiveRankLocked(cacheKey: String): Int =
        activePreloadRanks[cacheKey] ?: priorityByCacheKey[cacheKey] ?: Int.MAX_VALUE

    private fun canAcceptPreloadLocked(priorityRank: Int): Boolean {
        var higherPriorityBytes = 0L
        for ((key, value) in cache) {
            if (key in visibleKeys) continue
            if (effectiveRankLocked(key.cacheKey) < priorityRank) {
                higherPriorityBytes += value.bytes
            }
        }
        return higherPriorityBytes < dynamicMaxBytes
    }

    private fun trimCacheLocked() {
        var nonVisibleBytes = 0L
        for ((key, value) in cache) {
            if (key !in visibleKeys) nonVisibleBytes += value.bytes
        }
        while (nonVisibleBytes > dynamicMaxBytes) {
            val victim = cache.entries
                .asSequence()
                .filter { it.key !in visibleKeys }
                .maxWithOrNull(
                    compareBy<Map.Entry<ImagePageKey, CachedImageValue<T>>> { it.key.cacheKey !in keepCacheKeys }
                        .thenBy { effectiveRankLocked(it.key.cacheKey) },
                ) ?: break
            cache.remove(victim.key)
            nonVisibleBytes -= victim.value.bytes
        }
    }

    private fun updateActiveForegroundLocked() {
        activeForegroundCount.value = inFlight.values.sumOf { it.foregroundWaiters }
    }

    companion object {
        const val MIN_PRELOAD_BYTES = 16L * 1024L * 1024L
    }
}
