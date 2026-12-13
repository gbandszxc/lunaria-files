package com.github.gbandszxc.lunariafiles.domain

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.TreeMap

/** 页码按数字的有效位数、字典序比较，长文件名无需分配子串或转成整数。 */
internal object ComicNameOrder : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        var i = 0
        var j = 0
        var paddingOrder = 0
        while (i < a.length && j < b.length) {
            if (a[i] in '0'..'9' && b[j] in '0'..'9') {
                val aStart = i
                val bStart = j
                while (i < a.length && a[i] == '0') i++
                while (j < b.length && b[j] == '0') j++
                if (paddingOrder == 0) paddingOrder = (i - aStart).compareTo(j - bStart)
                val aDigits = i
                val bDigits = j
                while (i < a.length && a[i] in '0'..'9') i++
                while (j < b.length && b[j] in '0'..'9') j++
                val length = i - aDigits
                if (length != j - bDigits) return length.compareTo(j - bDigits)
                for (offset in 0 until length) {
                    val order = a[aDigits + offset].compareTo(b[bDigits + offset])
                    if (order != 0) return order
                }
            } else {
                val order = a[i++].lowercaseChar().compareTo(b[j++].lowercaseChar())
                if (order != 0) return order
            }
        }
        val remaining = (a.length - i).compareTo(b.length - j)
        return if (remaining != 0) remaining else paddingOrder
    }
}

/** 索引始终按阅读顺序。左右只影响画面位置和翻页按键。 */
internal data class ImageSpread(
    val first: Int,
    val last: Int = first,
    val firstWeight: Float = 1f,
) {
    fun target(forward: Boolean): Int = if (forward) last + 1 else first - 1
    val isPair: Boolean get() = first != last
}

/**
 * 一次阅读会话内按需配对。只锁定实际看过的组合，预热只缓存宽高。
 * 从中间打开按离它最近的已知分界估算单双页，最多探测当前及左右各一页，
 * 不为确认远处是否存在横页下载整个目录。由阅读页的协程顺序调用。
 */
internal class ImageSpreads(
    private val count: Int,
    firstPageAlone: Boolean,
    private val pairFrom: Int = -1,
    private val aspectRatio: suspend (Int) -> Float?,
) {
    private val start = if (firstPageAlone && pairFrom != 0) 1 else 0
    private val confirmed = TreeMap<Int, ImageSpread>()
    private val ratios = mutableMapOf<Int, Float?>()

    fun cached(index: Int): ImageSpread? = confirmed[index]

    /** 仅当所需比例均已在内存缓存时同步返回组合，不触发网络或磁盘读取，也不锁定已确认集合。 */
    fun peekIfReady(index: Int): ImageSpread? {
        if (index !in 0 until count) return null
        cached(index)?.let { return it }
        if (index < start) return ImageSpread(index)
        val lower = lowerBound(index)
        val upper = upperBound(index)
        if (upper - lower <= 1) return ImageSpread(index)
        if (!ratios.containsKey(index)) return null
        val own = portraitIfCached(index) ?: return ImageSpread(index)
        if ((index - lower) % 2 == 1) {
            if (!ratios.containsKey(index - 1)) return null
            val previous = portraitIfCached(index - 1)
            if (previous != null) return ImageSpread(index - 1, index, previous / (previous + own))
        }
        if (index + 1 >= upper) return ImageSpread(index)
        if (!ratios.containsKey(index + 1)) return null
        val next = portraitIfCached(index + 1) ?: return ImageSpread(index)
        return ImageSpread(index, index + 1, own / (own + next))
    }

    suspend fun resolve(index: Int): ImageSpread {
        require(index in 0 until count)
        cached(index)?.let { return it }
        val spread = simulatePair(index) ?: ImageSpread(index)
        currentCoroutineContext().ensureActive()
        confirmed[spread.first] = spread
        confirmed[spread.last] = spread
        return spread
    }

    /** 向前预测相邻组合，仅缓存宽高比而不锁定 confirmed。 */
    suspend fun predictForward(index: Int, simulatedLower: Int = index): ImageSpread? {
        if (index !in 0 until count) return null
        cached(index)?.takeIf { it.first >= simulatedLower }?.let { return it }
        return simulatePair(index, simulatedLower = simulatedLower) ?: ImageSpread(index)
    }

    /** 向后预测相邻组合，仅缓存宽高比而不锁定 confirmed。 */
    suspend fun predictBackward(index: Int, simulatedUpper: Int = index + 1): ImageSpread? {
        if (index !in 0 until count) return null
        cached(index)?.takeIf { it.last < simulatedUpper }?.let { return it }
        return simulatePair(index, simulatedUpper = simulatedUpper) ?: ImageSpread(index)
    }

    suspend fun preload(index: Int) {
        if (index in start until count) portrait(index)
    }

    private fun lowerBound(index: Int, simulatedLower: Int = 0): Int =
        maxOf(start, if (pairFrom <= index) pairFrom else 0, (confirmed.lowerKey(index) ?: -1) + 1, simulatedLower)

    private fun upperBound(index: Int, simulatedUpper: Int = count): Int =
        minOf(count, if (pairFrom > index) pairFrom else count, confirmed.higherKey(index) ?: count, simulatedUpper)

    private fun portraitIfCached(index: Int): Float? =
        ratios[index]?.takeIf(::isPortraitRatio)

    private fun isPortraitRatio(ratio: Float): Boolean = ratio > 0f && ratio < 1f

    private suspend fun portrait(index: Int): Float? {
        if (!ratios.containsKey(index)) {
            val ratio = aspectRatio(index)
            currentCoroutineContext().ensureActive()
            ratios[index] = ratio
        }
        return portraitIfCached(index)
    }

    private suspend fun simulatePair(
        index: Int,
        simulatedLower: Int = 0,
        simulatedUpper: Int = count,
    ): ImageSpread? {
        if (index < start) return null
        val lower = lowerBound(index, simulatedLower)
        val upper = upperBound(index, simulatedUpper)
        if (upper - lower <= 1) return null
        val own = portrait(index) ?: return null
        if ((index - lower) % 2 == 1) {
            val previous = portrait(index - 1)
            if (previous != null) return ImageSpread(index - 1, index, previous / (previous + own))
        }
        if (index + 1 >= upper) return null
        val next = portrait(index + 1) ?: return null
        return ImageSpread(index, index + 1, own / (own + next))
    }
}
