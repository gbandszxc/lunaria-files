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
            assertFalse(repo.installed.first().single().enabled)
            repo.enable(id, true)
            repo.setOption(id, "speed", "150")
            repo.add("ext", "扩展")
            repo.enable("ext", true)
            repo.setOption("ext", "enabledEffect", "yes")
            repo.remove(id)
            val reopened = PluginRepository(db)
            reopened.enable(id, true)
            reopened.setOption(id, "speed", "200")
            assertEquals(listOf("ext"), reopened.installed.first().map { it.id })
            reopened.add(id, "动画弹幕")
            assertFalse(reopened.installed.first().single { it.id == id }.enabled)
            assertTrue(reopened.options(id).first().isEmpty())
            assertEquals("yes", reopened.options("ext").first()["enabledEffect"])
        } finally { db.close() }
    }
}
