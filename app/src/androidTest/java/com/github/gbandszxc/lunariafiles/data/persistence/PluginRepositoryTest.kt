package com.github.gbandszxc.lunariafiles.data.persistence

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PluginRepositoryTest {
    @Test fun removingBuiltinAcrossReopenClearsOnlyItsSettingsAndReinstallStartsDisabled() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        try {
            val repo = PluginRepository(db)
            val id = PluginRepository.DANMAKU_ID
            val initial = repo.installed.first()
            assertEquals(listOf(PluginRepository.builtin, PluginRepository.builtinBrowser), initial)
            assertTrue(initial.none { it.enabled })

            repo.enable(id, true)
            repo.setOption(id, "speed", "150")
            repo.enable(PluginRepository.BROWSER_ID, true)
            repo.setOption(PluginRepository.BROWSER_ID, "nav_mode", "focus")
            repo.add("ext", "扩展")
            repo.enable("ext", true)
            repo.setOption("ext", "enabledEffect", "yes")
            repo.remove(id)

            val reopened = PluginRepository(db)
            reopened.enable(id, true)
            reopened.setOption(id, "speed", "200")
            assertEquals(
                listOf("ext", PluginRepository.BROWSER_ID),
                reopened.installed.first().map { it.id },
            )
            assertTrue(reopened.installed.first().first { it.id == PluginRepository.BROWSER_ID }.enabled)
            assertEquals("focus", reopened.options(PluginRepository.BROWSER_ID).first()["nav_mode"])

            reopened.add(id, "动画弹幕")
            assertFalse(reopened.installed.first().single { it.id == id }.enabled)
            assertTrue(reopened.options(id).first().isEmpty())
            assertEquals("yes", reopened.options("ext").first()["enabledEffect"])
        } finally { db.close() }
    }
}
