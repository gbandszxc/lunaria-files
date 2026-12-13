package com.github.gbandszxc.lunariafiles.domain

import com.github.gbandszxc.lunariafiles.data.persistence.ImageSettingsRepository
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking

class ImagePreloadPlanTest {
    @Test
    fun `split budget balances forward and backward and overflows at boundaries`() {
        assertEquals(PreloadWindowBudget(0, 0), splitImagePreloadBudget(0, false, true, 10, 10))
        assertEquals(PreloadWindowBudget(4, 2), splitImagePreloadBudget(6, false, true, 10, 10))
        assertEquals(PreloadWindowBudget(2, 4), splitImagePreloadBudget(6, false, false, 10, 10))

        // 双页模式保证主方向完整组数和反方向偶数配额
        assertEquals(PreloadWindowBudget(2, 0), splitImagePreloadBudget(2, true, true, 10, 10))
        assertEquals(PreloadWindowBudget(2, 2), splitImagePreloadBudget(4, true, true, 10, 10))
        assertEquals(PreloadWindowBudget(4, 2), splitImagePreloadBudget(6, true, true, 10, 10))
        assertEquals(PreloadWindowBudget(8, 4), splitImagePreloadBudget(12, true, true, 20, 20))

        // 边界溢出到另一侧
        assertEquals(PreloadWindowBudget(6, 0), splitImagePreloadBudget(6, true, true, 10, 0))
        assertEquals(PreloadWindowBudget(1, 5), splitImagePreloadBudget(6, true, true, 1, 10))
        assertEquals(PreloadWindowBudget(0, 6), splitImagePreloadBudget(6, true, false, 0, 10))
    }

    @Test
    fun `double page predictions match step by step resolution without locking confirmed spreads`() = runBlocking {
        // 0: 封面(竖), 1..2: 竖+竖, 3: 横, 4..5: 竖+竖, 6..7: 竖+竖, 8: 横, 9..10: 竖+竖
        val ratios = listOf(.6f, .6f, .6f, 1.5f, .6f, .7f, .55f, .65f, 1.4f, .6f, .6f)
        var probes = 0
        val predictor = ImageSpreads(ratios.size, firstPageAlone = true) {
            probes++
            ratios[it]
        }
        val reference = ImageSpreads(ratios.size, firstPageAlone = true) { ratios[it] }

        assertNull(predictor.peekIfReady(1))
        val current = predictor.resolve(1)
        assertEquals(reference.resolve(1), current)
        assertEquals(ImageSpread(1, 2, .5f), current)

        val plannedForward = mutableListOf<PlannedPreloadPage>()
        val budget = splitImagePreloadBudget(6, doublePage = true, preferForward = true, availableForward = 8, availableBackward = 1)
        collectDoublePagePreloadSteps(current, predictor, budget, preferForward = true) { step ->
            plannedForward += step
            true
        }

        // 未锁定 confirmed：如果从远处 8 之前跳到 6，不会被之前的预测锁住
        assertNull(predictor.cached(3))
        assertNull(predictor.cached(4))
        assertNull(predictor.cached(6))
        assertNull(predictor.cached(0))

        // 一步步真实向下翻页，结果与预测每页权重一致且不再发起探测
        val probesBeforeTurn = probes
        val expectedFromTurn = mutableListOf<PlannedPreloadPage>()
        var forwardCursor = current.target(forward = true)
        while (forwardCursor in ratios.indices && expectedFromTurn.size < budget.forward) {
            val spread = reference.resolve(forwardCursor)
            val predicted = predictor.peekIfReady(forwardCursor)
            assertEquals(spread, predicted)
            assertEquals(spread, predictor.resolve(forwardCursor))
            for (idx in spread.first..spread.last) {
                if (expectedFromTurn.size >= budget.forward) break
                val weight = if (idx == spread.first) spread.firstWeight else 1f - spread.firstWeight
                expectedFromTurn += PlannedPreloadPage(idx, weight)
            }
            forwardCursor = spread.target(forward = true)
        }
        assertEquals(probesBeforeTurn, probes)
        assertEquals(expectedFromTurn, plannedForward.filter { it.index > current.last })
        assertTrue(plannedForward.any { it.index == 0 })

        // 另一组反向预测验证：从 9..10 回退预测 8, 7, 6
        val tailSpread = reference.resolve(9)
        assertEquals(ImageSpread(9, 10, .5f), tailSpread)
        val backPages = mutableListOf<PlannedPreloadPage>()
        val backPager = ImageSpreads(ratios.size, firstPageAlone = true) { ratios[it] }.apply { resolve(9) }
        val backBudget = splitImagePreloadBudget(6, doublePage = true, preferForward = false, availableForward = 0, availableBackward = 9)
        collectDoublePagePreloadSteps(tailSpread, backPager, backBudget, preferForward = false) { step ->
            backPages += step
            true
        }
        // 8 是横图独占；6..7 组成双页从 7 到 6；4..5 组成双页从 5 到 4；3 是横图
        assertEquals(listOf(8, 7, 6, 5, 4, 3), backPages.map { it.index })
    }

    @Test
    fun `image settings repository parses and normalizes preload count`() {
        assertEquals(6, ImageSettingsRepository.DEFAULT_PRELOAD_COUNT)
        assertEquals(6, ImageSettingsRepository.parsePreloadCount(null))
        assertEquals(6, ImageSettingsRepository.parsePreloadCount("invalid"))
        assertEquals(0, ImageSettingsRepository.parsePreloadCount("0"))
        assertEquals(0, ImageSettingsRepository.parsePreloadCount("-5"))
        assertEquals(20, ImageSettingsRepository.parsePreloadCount("99"))
        assertEquals(12, ImageSettingsRepository.parsePreloadCount("12"))
        assertEquals(0, ImageSettingsRepository.normalizePreloadCount(-1))
        assertEquals(20, ImageSettingsRepository.normalizePreloadCount(30))
    }

    @Test
    fun `cache deduplicates foreground join, keeps in-window work, preempts stale background, and evicts by distance`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val gates = mutableMapOf<String, CompletableDeferred<String>>()
            val decodeCalls = mutableMapOf<String, Int>()
            val cancelledKeys = mutableListOf<String>()
            val cache = ImagePreloadCache<String>(scope, maxPreloadBytes = 25L * 1024L * 1024L) { key ->
                decodeCalls[key.cacheKey] = (decodeCalls[key.cacheKey] ?: 0) + 1
                val gate = gates.getOrPut(key.cacheKey) { CompletableDeferred() }
                try {
                    CachedImageValue(gate.await(), bytes = 10L * 1024L * 1024L, shareable = key.cacheKey != "gif")
                } catch (cancelled: CancellationException) {
                    cancelledKeys += key.cacheKey
                    throw cancelled
                }
            }

            fun pageKey(name: String) = ImagePageKey(name, 1000, 1000)

            // 1. 窗口在 p0，同步窗口并开始预加载 p1, p2, p3
            cache.syncWindow(
                visible = setOf(pageKey("p0")),
                keepCacheKeys = setOf("p0", "p1", "p2", "p3"),
                priorityOrder = listOf("p0", "p1", "p2", "p3"),
                preloadCount = 3,
            )
            val p1Gate = CompletableDeferred<String>().also { gates["p1"] = it }
            val p2Gate = CompletableDeferred<String>().also { gates["p2"] = it }
            val p1Preload = async { cache.preloadOne(pageKey("p1"), priorityRank = 0) }
            while (!cache.isInFlight(pageKey("p1"))) {
                kotlinx.coroutines.yield()
            }

            // 2. 切到 p1 时，p1 正在后台加载，前台直接复用而不重复 decode
            cache.syncWindow(
                visible = setOf(pageKey("p1")),
                keepCacheKeys = setOf("p0", "p1", "p2", "p3"),
                priorityOrder = listOf("p1", "p2", "p3", "p0"),
                preloadCount = 3,
            )
            val p1Foreground = async { cache.loadForeground(pageKey("p1")) }
            p1Gate.complete("decoded-p1")
            assertEquals("decoded-p1", p1Foreground.await())
            assertTrue(p1Preload.await())
            assertEquals(1, decodeCalls["p1"])
            assertEquals("decoded-p1", cache.peek(pageKey("p1")))

            // 3. 启动 p2 后台，切去未缓存的 p10：p2 不在新窗口会被取消且未命中前台也会抢占后台
            val p2Preload = async { cache.preloadOne(pageKey("p2"), priorityRank = 0) }
            while (!cache.isInFlight(pageKey("p2"))) {
                kotlinx.coroutines.yield()
            }
            cache.syncWindow(
                visible = setOf(pageKey("p10")),
                keepCacheKeys = setOf("p10", "p11", "p12"),
                priorityOrder = listOf("p10", "p11", "p12"),
                preloadCount = 2,
            )
            gates["p10"] = CompletableDeferred("decoded-p10")
            assertEquals("decoded-p10", cache.loadForeground(pageKey("p10")))
            assertFalse(p2Preload.await())
            assertTrue("p2" in cancelledKeys)
            assertFalse(p2Gate.isCancelled)

            // 4. 字节上限测试（maxPreloadBytes = 250，每张 100）：最多留 2 张非可见高优先级图，第 3 张停止预加载
            gates["p11"] = CompletableDeferred("decoded-p11")
            gates["p12"] = CompletableDeferred("decoded-p12")
            gates["p13"] = CompletableDeferred("decoded-p13")
            cache.syncWindow(
                visible = setOf(pageKey("p10")),
                keepCacheKeys = setOf("p10", "p11", "p12", "p13"),
                priorityOrder = listOf("p10", "p11", "p12", "p13"),
                preloadCount = 3,
            )
            assertTrue(cache.preloadOne(pageKey("p11"), priorityRank = 0))
            assertTrue(cache.preloadOne(pageKey("p12"), priorityRank = 1))
            assertFalse(cache.preloadOne(pageKey("p13"), priorityRank = 2))
            assertNotNull(cache.peek(pageKey("p10")))
            assertNotNull(cache.peek(pageKey("p11")))
            assertNotNull(cache.peek(pageKey("p12")))
            assertNull(cache.peek(pageKey("p13")))

            // 5. preloadCount = 0 立即清理全部非可见缓存，保留当前可见页
            cache.syncWindow(
                visible = setOf(pageKey("p10")),
                keepCacheKeys = setOf("p10"),
                priorityOrder = listOf("p10"),
                preloadCount = 0,
            )
            assertNotNull(cache.peek(pageKey("p10")))
            assertNull(cache.peek(pageKey("p11")))
            assertNull(cache.peek(pageKey("p12")))

            // 6. 非共享动图离屏后 releaseNonShareable 清理
            gates["gif"] = CompletableDeferred("decoded-gif")
            cache.syncWindow(
                visible = setOf(pageKey("gif")),
                keepCacheKeys = setOf("gif", "p10"),
                priorityOrder = listOf("gif", "p10"),
                preloadCount = 6,
            )
            assertEquals("decoded-gif", cache.loadForeground(pageKey("gif")))
            cache.syncWindow(
                visible = setOf(pageKey("p10")),
                keepCacheKeys = setOf("gif", "p10"),
                priorityOrder = listOf("p10", "gif"),
                preloadCount = 6,
            )
            cache.releaseNonShareable(pageKey("gif"), "decoded-gif")
            assertNull(cache.peek(pageKey("gif")))

            cache.close()
            assertNull(cache.peek(pageKey("p10")))
        } finally {
            scope.cancel()
        }
    }
}
