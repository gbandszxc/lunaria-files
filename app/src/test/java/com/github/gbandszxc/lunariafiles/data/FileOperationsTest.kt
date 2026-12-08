package com.github.gbandszxc.lunariafiles.data

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.EOFException
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FileOperationsTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun copiesDirectoriesWithoutOverwritingAndMovesWithinVolume() = runBlocking {
        val root = temp.newFolder()
        val source = LocalFileSource(root)
        val original = File(root, "original").apply { mkdir() }
        File(original, "内容.txt").writeText("内容")
        val destination = File(root, "destination").apply { mkdir() }
        File(destination, "original").apply { mkdir() }.resolve("内容.txt").writeText("已存在")
        val item = source.list("").first { it.name == "original" }
        val operations = FileOperations()

        assertFailsWith<IllegalArgumentException> { operations.paste(source, item, source, "original", cut = false) }
        operations.paste(source, item, source, "destination", cut = false)
        assertEquals("已存在", File(destination, "original/内容.txt").readText())
        assertEquals("内容", File(destination, "original (2)/内容.txt").readText())
        assertTrue(original.isDirectory)

        operations.paste(source, item, source, "destination", cut = true)
        assertFalse(original.exists())
        assertEquals("内容", File(destination, "original (3)/内容.txt").readText())
    }

    @Test
    fun interruptedCopyLeavesNoOutputAndRetainsTheSource() = runBlocking {
        val origin = temp.newFolder()
        val target = temp.newFolder()
        val original = File(origin, "video.mp4").apply { writeText("完整数据") }
        val source = LocalFileSource(origin)
        val staleItem = source.list("").single().copy(size = 1000)
        val destination = LocalFileSource(target)

        assertFailsWith<EOFException> { FileOperations().paste(source, staleItem, destination, "", cut = true) }
        assertEquals("完整数据", original.readText())
        assertTrue(target.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun createsDirectoryTrimsNameAndRejectsDuplicatesAndInvalidNames() = runBlocking {
        val root = temp.newFolder()
        val source = LocalFileSource(root)
        val operations = FileOperations()

        assertFalse(isValidDirectoryName("   "))
        assertFalse(isValidDirectoryName("."))
        assertFalse(isValidDirectoryName(".."))
        assertFalse(isValidDirectoryName("a/b"))
        assertFalse(isValidDirectoryName("a:b"))
        assertTrue(isValidDirectoryName("  电影截图  "))

        val created = operations.createDirectory(source, "", "  电影截图  ")
        assertEquals("电影截图", created)
        assertTrue(File(root, "电影截图").isDirectory)

        val nested = operations.createDirectory(source, created, "2026")
        assertEquals("电影截图/2026", nested)
        assertTrue(File(root, "电影截图/2026").isDirectory)

        assertFailsWith<IllegalArgumentException> {
            operations.createDirectory(source, "", "电影截图")
        }
        assertFailsWith<IllegalArgumentException> {
            operations.createDirectory(source, "", "bad\\name")
        }
        Unit
    }
}
