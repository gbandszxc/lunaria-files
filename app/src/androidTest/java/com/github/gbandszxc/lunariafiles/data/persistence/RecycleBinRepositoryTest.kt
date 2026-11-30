package com.github.gbandszxc.lunariafiles.data.persistence

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class RecycleBinRepositoryTest {
    @Test
    fun restoresWithoutOverwritingAndPurgesExpiredPayloads() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "recycle-test-${System.nanoTime()}").apply { mkdir() }
        val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val local = LocalFileSource(root)
            val bin = RecycleBinRepository(database, local) { true }
            assertEquals(RecycleSettings(enabled = true, days = 15), bin.settings.first())
            val original = File(root, "notes.txt").apply { writeText("original") }
            bin.recycle(local.list("").single())
            assertFalse(original.exists())
            val entry = bin.entries().single()

            original.writeText("current")
            assertEquals("notes (2).txt", bin.restore(entry.id))
            assertEquals("current", original.readText())
            assertEquals("original", File(root, "notes (2).txt").readText())
            assertTrue(bin.entries().isEmpty())

            bin.recycle(local.list("").first { it.name == original.name })
            val until = System.currentTimeMillis() + TimeUnit.DAYS.toMillis(16)
            assertTrue(bin.entries(now = until).isEmpty())
            assertTrue(local.recycleDirectory.listFiles().orEmpty().isEmpty())
            assertTrue(bin.entries().isEmpty())

            bin.save(RecycleSettings(enabled = false, days = 90))
            assertEquals(RecycleSettings(enabled = false, days = 90), bin.settings.first())
        } finally {
            database.close()
            root.deleteRecursively()
        }
    }
}
