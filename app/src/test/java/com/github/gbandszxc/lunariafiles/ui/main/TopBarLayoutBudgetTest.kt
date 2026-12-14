package com.github.gbandszxc.lunariafiles.ui.main

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TopBarLayoutBudgetTest {
    private val allGlobalActions = listOf(
        TopBarActionId.Connections,
        TopBarActionId.Music,
        TopBarActionId.History,
        TopBarActionId.Browser,
        TopBarActionId.Extensions,
    )

    @Test
    fun `top bar enables focus labels when budget covers all icons and focus expansion`() {
        // 6 icons * 40 + 5 gaps * 8 + 80 label = 360dp
        val plan = planTopBarLayout(availableRightWidthDp = 420f, actions = allGlobalActions)
        assertEquals(allGlobalActions, plan.visibleActions)
        assertTrue(plan.overflowActions.isEmpty())
        assertTrue(plan.allowFocusLabels)
    }

    @Test
    fun `top bar suppresses focus labels before folding icons`() {
        // 6 icons exact = 240 + 40 = 280dp (< 360dp with focus labels, >= 280dp exact circles)
        val plan = planTopBarLayout(availableRightWidthDp = 310f, actions = allGlobalActions)
        assertEquals(allGlobalActions, plan.visibleActions)
        assertTrue(plan.overflowActions.isEmpty())
        assertFalse(plan.allowFocusLabels)
    }

    @Test
    fun `top bar folds browser before other actions when extensions dock is present`() {
        // Reserve [More] + [Settings] = 88dp; 240dp budget -> floor((240-88)/48) = 3 visible + More + Settings
        val plan = planTopBarLayout(availableRightWidthDp = 240f, actions = allGlobalActions)
        assertFalse(plan.allowFocusLabels)
        assertTrue(TopBarActionId.Browser in plan.overflowActions)
        assertTrue(TopBarActionId.Connections in plan.overflowActions)
        assertEquals(
            listOf(TopBarActionId.Music, TopBarActionId.History, TopBarActionId.Extensions),
            plan.visibleActions,
        )
        assertEquals(
            listOf(TopBarActionId.Connections, TopBarActionId.Browser),
            plan.overflowActions,
        )
    }

    @Test
    fun `top bar keeps settings when budget is minimal`() {
        val plan = planTopBarLayout(availableRightWidthDp = 90f, actions = allGlobalActions)
        assertTrue(plan.visibleActions.isEmpty())
        assertEquals(allGlobalActions, plan.overflowActions)
        assertFalse(plan.allowFocusLabels)
    }

    @Test
    fun `directory toolbar keeps all actions and ideal search width on 100 percent scale`() {
        val actions = listOf(
            DirectoryActionId.Sort,
            DirectoryActionId.View,
            DirectoryActionId.Refresh,
            DirectoryActionId.Clipboard,
        )
        // 1080p full width minus 40dp outer margins = 920dp
        val plan = planDirectoryToolbarLayout(totalWidthDp = 920f, actions = actions)
        assertEquals(actions, plan.visibleActions)
        assertTrue(plan.overflowActions.isEmpty())
        assertEquals(200f, plan.searchExpandedWidthDp, 0.01f)
    }

    @Test
    fun `directory toolbar shrinks search within floor before overflowing actions`() {
        val actions = listOf(
            DirectoryActionId.Sort,
            DirectoryActionId.View,
            DirectoryActionId.Refresh,
        )
        // actionBudget = 590 - 264 = 326; fixed = 3*(8+32)=120 -> search = 206 -> capped 200
        val ample = planDirectoryToolbarLayout(totalWidthDp = 590f, actions = actions)
        assertEquals(200f, ample.searchExpandedWidthDp, 0.01f)
        assertTrue(ample.overflowActions.isEmpty())

        // actionBudget = 540 - 264 = 276; fixed = 120 -> search = 156 (between 136 and 200)
        val tightened = planDirectoryToolbarLayout(totalWidthDp = 540f, actions = actions)
        assertEquals(156f, tightened.searchExpandedWidthDp, 0.01f)
        assertTrue(tightened.overflowActions.isEmpty())
    }

    @Test
    fun `directory toolbar folds refresh before view and sort when narrow`() {
        val actions = listOf(
            DirectoryActionId.Sort,
            DirectoryActionId.View,
            DirectoryActionId.Refresh,
            DirectoryActionId.Clipboard,
        )
        // actionBudget = 520 - 264 = 256; fullFixed = (8+32)*3 + (8+56) = 184; 256-184 = 72 < 136 -> folds Refresh & View
        val plan = planDirectoryToolbarLayout(totalWidthDp = 520f, actions = actions)
        assertTrue(DirectoryActionId.Refresh in plan.overflowActions)
        assertTrue(plan.searchExpandedWidthDp >= 120f)
    }
}
