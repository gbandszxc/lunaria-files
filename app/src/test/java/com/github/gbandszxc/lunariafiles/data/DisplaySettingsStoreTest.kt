package com.github.gbandszxc.lunariafiles.data

import kotlin.test.Test
import kotlin.test.assertEquals

class DisplaySettingsTest {
    @Test
    fun new_100_percent_keeps_old_75_percent_size() =
        assertEquals(0.75f, effectiveFontScale(1f), 0.0001f)

    @Test
    fun font_scale_percent_displays_relative_app_scale() {
        assertEquals(80, fontScalePercent(0.8f))
        assertEquals(105, fontScalePercent(1.05f))
        assertEquals(120, fontScalePercent(1.2f))
    }
}
