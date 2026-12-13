package com.github.gbandszxc.lunariafiles.domain

internal data class PreloadWindowBudget(
    val forward: Int,
    val backward: Int,
)

internal data class PlannedPreloadPage(
    val index: Int,
    val weight: Float,
)

/**
 * 按当前翻页方向分配前后预加载张数（主方向约 2/3，反方向约 1/3），并在目录首尾把多余配额溢出给另一侧。
 * 双页模式保持反方向配额为偶数，避免只缓存半组。
 */
internal fun splitImagePreloadBudget(
    preloadCount: Int,
    doublePage: Boolean,
    preferForward: Boolean,
    availableForward: Int,
    availableBackward: Int,
): PreloadWindowBudget {
    if (preloadCount <= 0) return PreloadWindowBudget(0, 0)
    val secondaryBase = if (doublePage) {
        when {
            preloadCount <= 2 -> 0
            preloadCount == 3 -> 1
            else -> ((preloadCount / 3).coerceAtLeast(2) / 2) * 2
        }
    } else {
        if (preloadCount <= 1) 0 else (preloadCount / 3).coerceAtLeast(1)
    }
    val primaryBase = preloadCount - secondaryBase
    val rawForward = if (preferForward) primaryBase else secondaryBase
    val rawBackward = if (preferForward) secondaryBase else primaryBase
    val forwardCap = availableForward.coerceAtLeast(0)
    val backwardCap = availableBackward.coerceAtLeast(0)
    val clampedForward = rawForward.coerceAtMost(forwardCap)
    val clampedBackward = rawBackward.coerceAtMost(backwardCap)
    val finalForward = (clampedForward + (rawBackward - clampedBackward)).coerceAtMost(forwardCap)
    val finalBackward = (clampedBackward + (rawForward - clampedForward)).coerceAtMost(backwardCap)
    return PreloadWindowBudget(forward = finalForward, backward = finalBackward)
}

internal fun keepWindowIndices(
    totalCount: Int,
    current: ImageSpread,
    budget: PreloadWindowBudget,
): IntRange {
    if (totalCount <= 0) return IntRange.EMPTY
    val start = (current.first - budget.backward).coerceAtLeast(0)
    val end = (current.last + budget.forward).coerceAtMost(totalCount - 1)
    return if (start <= end) start..end else IntRange.EMPTY
}

internal fun buildSinglePagePreloadOrder(
    totalCount: Int,
    currentIndex: Int,
    budget: PreloadWindowBudget,
    preferForward: Boolean,
): List<PlannedPreloadPage> {
    if (totalCount <= 0 || (budget.forward <= 0 && budget.backward <= 0)) return emptyList()
    val forwardIndices = (1..budget.forward)
        .map { currentIndex + it }
        .filter { it in 0 until totalCount }
    val backwardIndices = (1..budget.backward)
        .map { currentIndex - it }
        .filter { it in 0 until totalCount }
    val result = ArrayList<PlannedPreloadPage>(forwardIndices.size + backwardIndices.size)
    val maxSteps = maxOf(forwardIndices.size, backwardIndices.size)
    for (step in 0 until maxSteps) {
        if (preferForward) {
            forwardIndices.getOrNull(step)?.let { result += PlannedPreloadPage(it, 1f) }
            backwardIndices.getOrNull(step)?.let { result += PlannedPreloadPage(it, 1f) }
        } else {
            backwardIndices.getOrNull(step)?.let { result += PlannedPreloadPage(it, 1f) }
            forwardIndices.getOrNull(step)?.let { result += PlannedPreloadPage(it, 1f) }
        }
    }
    return result
}

internal suspend fun collectDoublePagePreloadSteps(
    current: ImageSpread,
    pager: ImageSpreads,
    budget: PreloadWindowBudget,
    preferForward: Boolean,
    onPage: suspend (PlannedPreloadPage) -> Boolean,
) {
    var nextForward = current.last + 1
    var nextBackward = current.first - 1
    var remainingForward = budget.forward
    var remainingBackward = budget.backward

    suspend fun stepForward(): Boolean {
        if (remainingForward <= 0) return true
        val spread = pager.predictForward(nextForward, simulatedLower = nextForward) ?: run {
            remainingForward = 0
            return true
        }
        nextForward = spread.last + 1
        for (index in spread.first..spread.last) {
            if (remainingForward <= 0) break
            remainingForward--
            val weight = if (index == spread.first) spread.firstWeight else 1f - spread.firstWeight
            if (!onPage(PlannedPreloadPage(index, weight))) return false
        }
        return true
    }

    suspend fun stepBackward(): Boolean {
        if (remainingBackward <= 0) return true
        val spread = pager.predictBackward(nextBackward, simulatedUpper = nextBackward + 1) ?: run {
            remainingBackward = 0
            return true
        }
        nextBackward = spread.first - 1
        for (index in spread.last downTo spread.first) {
            if (remainingBackward <= 0) break
            remainingBackward--
            val weight = if (index == spread.first) spread.firstWeight else 1f - spread.firstWeight
            if (!onPage(PlannedPreloadPage(index, weight))) return false
        }
        return true
    }

    while (remainingForward > 0 || remainingBackward > 0) {
        if (preferForward) {
            if (!stepForward()) return
            if (!stepBackward()) return
        } else {
            if (!stepBackward()) return
            if (!stepForward()) return
        }
    }
}
