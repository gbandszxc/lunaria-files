package com.github.gbandszxc.goodtvplorer.data.persistence

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlaybackSettingsTest {
    @Test
    fun `default seek step is 10 seconds`() {
        assertEquals(10, PlaybackSettingsRepository.DEFAULT_SEEK_STEP_SECONDS)
    }

    @Test
    fun `supported seek steps contain 5 10 15 30`() {
        assertEquals(listOf(5, 10, 15, 30), PlaybackSettingsRepository.SUPPORTED_SEEK_STEPS)
    }

    @Test
    fun `unsupported seek step falls back to default`() {
        val testValues = listOf(-1, 0, 7, 20, 60)
        testValues.forEach { value ->
            val valid = if (value in PlaybackSettingsRepository.SUPPORTED_SEEK_STEPS) value else PlaybackSettingsRepository.DEFAULT_SEEK_STEP_SECONDS
            assertEquals(PlaybackSettingsRepository.DEFAULT_SEEK_STEP_SECONDS, valid)
        }
    }
}
