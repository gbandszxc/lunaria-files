package com.github.gbandszxc.lunariafiles.ui.main

import kotlin.math.floor

internal enum class TopBarActionId {
    Connections,
    Music,
    History,
    Browser,
    Extensions,
}

internal enum class DirectoryActionId {
    Sort,
    View,
    Refresh,
    Clipboard,
}

internal data class TopBarLayoutPlan(
    val visibleActions: List<TopBarActionId>,
    val overflowActions: List<TopBarActionId>,
    val allowFocusLabels: Boolean,
)

internal data class DirectoryToolbarLayoutPlan(
    val searchExpandedWidthDp: Float,
    val visibleActions: List<DirectoryActionId>,
    val overflowActions: List<DirectoryActionId>,
)

/**
 * 计算主页第一行（全局顶栏右侧动作区）的防变形布局方案：
 * - 第一梯队：空间充裕时允许 `OnFocus` 展字；
 * - 第二梯队：仅够正圆按钮时关闭展字，防止相邻按钮被挤扁；
 * - 第三梯队：正圆仍放不下时自动将低优先级入口折叠至 `[···]` 更多菜单，并始终固定最右侧「设置」。
 */
internal fun planTopBarLayout(
    availableRightWidthDp: Float,
    actions: List<TopBarActionId>,
    buttonSizeDp: Float = 40f,
    gapDp: Float = 8f,
    maxFocusLabelExtraDp: Float = 80f,
): TopBarLayoutPlan {
    fun totalWidth(countIncludingSettings: Int, extraDp: Float): Float {
        if (countIncludingSettings <= 0) return 0f
        return countIncludingSettings * buttonSizeDp +
            (countIncludingSettings - 1) * gapDp +
            extraDp
    }

    val totalCount = actions.size + 1 // 右侧候选动作 + 常驻固定在末位的「设置」
    if (totalWidth(totalCount, maxFocusLabelExtraDp) <= availableRightWidthDp) {
        return TopBarLayoutPlan(
            visibleActions = actions,
            overflowActions = emptyList(),
            allowFocusLabels = true,
        )
    }
    if (totalWidth(totalCount, 0f) <= availableRightWidthDp) {
        return TopBarLayoutPlan(
            visibleActions = actions,
            overflowActions = emptyList(),
            allowFocusLabels = false,
        )
    }

    // 至少保留 `[···]` 与「设置」两枚定宽正圆按钮及其间隔。
    val fixedMoreAndSettingsDp = 2 * buttonSizeDp + gapDp
    val maxFit = floor((availableRightWidthDp - fixedMoreAndSettingsDp) / (buttonSizeDp + gapDp))
        .toInt()
        .coerceIn(0, actions.size)

    // 当顶栏「浏览器」与「扩展」并存时，优先折叠「浏览器」（仍可在扩展应用坞打开），其余按使用频率逆序折叠。
    val hasExtensions = TopBarActionId.Extensions in actions
    val foldOrder = buildList {
        if (hasExtensions) {
            add(TopBarActionId.Browser)
            add(TopBarActionId.Connections)
            add(TopBarActionId.History)
            add(TopBarActionId.Music)
            add(TopBarActionId.Extensions)
        } else {
            add(TopBarActionId.Browser)
            add(TopBarActionId.Connections)
            add(TopBarActionId.History)
            add(TopBarActionId.Music)
        }
    }

    val foldCount = (actions.size - maxFit).coerceAtLeast(0)
    val overflowSet = linkedSetOf<TopBarActionId>()
    for (candidate in foldOrder) {
        if (overflowSet.size >= foldCount) break
        if (candidate in actions) overflowSet += candidate
    }
    if (overflowSet.size < foldCount) {
        for (candidate in actions.asReversed()) {
            if (overflowSet.size >= foldCount) break
            overflowSet += candidate
        }
    }

    return TopBarLayoutPlan(
        visibleActions = actions.filter { it !in overflowSet },
        overflowActions = actions.filter { it in overflowSet },
        allowFocusLabels = false,
    )
}

/**
 * 计算目录工具栏（第二行）的动态搜索展开宽度与溢出折叠方案：
 * - 为左侧返回键 + 面包屑路径 + 项数预留最小宽度；
 * - 剩余空间充足时按上限展开搜索框（仅向左挤占面包屑弹性留白）；
 * - 极端缩放或狭屏下优先收缩搜索宽度，仍不足时将次要目录按钮折叠至 `[···]`。
 */
internal fun planDirectoryToolbarLayout(
    totalWidthDp: Float,
    actions: List<DirectoryActionId>,
    clipboardWidthDp: Float = 72f,
    compactSizeDp: Float = 32f,
    gapDp: Float = 8f,
    minLeftReserveDp: Float = 264f,
    idealSearchExpandedDp: Float = 200f,
    minSearchExpandedDp: Float = 136f,
): DirectoryToolbarLayoutPlan {
    fun actionWidth(id: DirectoryActionId): Float =
        if (id == DirectoryActionId.Clipboard) clipboardWidthDp else compactSizeDp

    fun fixedClusterWidth(items: List<DirectoryActionId>, hasMore: Boolean): Float {
        var total = 0f
        items.forEach { item ->
            total += gapDp + actionWidth(item)
        }
        if (hasMore) {
            total += gapDp + compactSizeDp
        }
        return total
    }

    val actionBudget = (totalWidthDp - minLeftReserveDp)
        .coerceAtLeast(compactSizeDp + gapDp + minSearchExpandedDp)

    val fullFixedWidth = fixedClusterWidth(actions, hasMore = false)
    val remainingForFull = actionBudget - fullFixedWidth
    if (remainingForFull >= minSearchExpandedDp) {
        return DirectoryToolbarLayoutPlan(
            searchExpandedWidthDp = remainingForFull.coerceIn(minSearchExpandedDp, idealSearchExpandedDp),
            visibleActions = actions,
            overflowActions = emptyList(),
        )
    }

    // 按低优先级从前到后折入 `[···]`：刷新 -> 视图 -> 排序 -> 剪切板。
    val foldOrder = listOf(
        DirectoryActionId.Refresh,
        DirectoryActionId.View,
        DirectoryActionId.Sort,
        DirectoryActionId.Clipboard,
    )
    val overflowSet = linkedSetOf<DirectoryActionId>()
    for (candidate in foldOrder) {
        if (candidate !in actions) continue
        overflowSet += candidate
        val visible = actions.filter { it !in overflowSet }
        val remaining = actionBudget - fixedClusterWidth(visible, hasMore = overflowSet.isNotEmpty())
        if (remaining >= minSearchExpandedDp || visible.isEmpty()) {
            return DirectoryToolbarLayoutPlan(
                searchExpandedWidthDp = remaining.coerceIn(120f, idealSearchExpandedDp),
                visibleActions = visible,
                overflowActions = actions.filter { it in overflowSet },
            )
        }
    }

    val visible = actions.filter { it !in overflowSet }
    val remaining = actionBudget - fixedClusterWidth(visible, hasMore = overflowSet.isNotEmpty())
    return DirectoryToolbarLayoutPlan(
        searchExpandedWidthDp = remaining.coerceIn(120f, idealSearchExpandedDp),
        visibleActions = visible,
        overflowActions = actions.filter { it in overflowSet },
    )
}
