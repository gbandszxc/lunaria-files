package com.github.gbandszxc.lunariafiles.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class ImageSpreadsTest {
    @Test
    fun mixedPagesStayTogetherWhenRetracingAndSelectingPartner() = runBlocking {
        val ratios = listOf(.6f, .5f, .75f, 1.6f, .6f, .6f, .7f, .5f, .6f)
        val reader = ImageSpreads(ratios.size, true) { ratios[it] }
        val expected = listOf(0..0, 1..2, 3..3, 4..5, 6..7, 8..8)
        var index = 0
        for (range in expected) {
            val spread = reader.resolve(index)
            assertEquals(range, spread.first..spread.last)
            assertEquals(spread, reader.resolve(range.last))
            index = spread.target(forward = true)
        }
        assertEquals(ratios.size, index)
        assertEquals(.4f, reader.resolve(2).firstWeight, absoluteTolerance = .0001f)
        index--
        for (range in expected.reversed()) {
            val spread = reader.resolve(index)
            assertEquals(range, spread.first..spread.last)
            index = spread.target(forward = false)
        }
        assertEquals(-1, index)
    }

    @Test
    fun manualPairingNeverConsumesPreviousPageOrCrossesAnUnknownOrSquarePage() = runBlocking {
        val ratios = listOf(.6f, .6f, .6f, .6f, .6f, null, 1f, .6f, .6f)
        val reader = ImageSpreads(ratios.size, true, pairFrom = 2) { ratios[it] }
        val expected = listOf(0..0, 1..1, 2..3, 4..4, 5..5, 6..6, 7..8)
        for (range in expected) {
            val spread = reader.resolve(range.first)
            assertEquals(range, spread.first..spread.last)
        }
        val fromBeginning = ImageSpreads(ratios.size, true, pairFrom = 0) { ratios[it] }
        assertEquals(ImageSpread(0, 1, .5f), fromBeginning.resolve(1))
    }

    @Test
    fun openingNearEndTouchesOnlyNearbyPagesAndLaterJumpsDoNotRearrangeThem() = runBlocking {
        val touched = mutableListOf<Int>()
        val reader = ImageSpreads(20_000, true) {
            touched += it
            if (it == 19_997) 1.5f else .6f
        }
        val current = reader.resolve(19_998)
        assertEquals(ImageSpread(19_998, 19_999, .5f), current)
        assertTrue(touched.all { it in 19_997..19_999 } && touched.size <= 3)
        reader.preload(19_996)
        reader.resolve(19_995)
        assertEquals(current, reader.resolve(19_999))
        assertEquals(ImageSpread(19_997), reader.resolve(19_997))
    }

    @Test
    fun nameOrderHandlesChaptersLeadingZerosAndLongNumbers() {
        val sorted = listOf("卷1-2", "卷1-02", "卷01-3", "卷1-11", "卷2-1", "卷10-2", "卷12345678901234567890-1")
        assertEquals(sorted, sorted.reversed().sortedWith(ComicNameOrder))
    }
}
