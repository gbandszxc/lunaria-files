package com.github.gbandszxc.lunariafiles.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class ArchiveOperationsTest {
    @get:Rule val temp = TemporaryFolder(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)

    @Test
    fun extractsLegacyNamesWithSmartLayoutAndRejectsTraversalBeforePublishing() = runBlocking {
        val root = temp.newFolder()
        val source = LocalFileSource(root)
        val archives = FileArchives(temp.newFolder(), FileOperations())
        fun zip(name: String, entries: Map<String, String>, charset: Charset = Charsets.UTF_8) {
            ZipOutputStream(File(root, name).outputStream(), charset).use { output ->
                entries.forEach { (path, text) ->
                    output.putNextEntry(ZipEntry(path))
                    output.write(text.toByteArray())
                    output.closeEntry()
                }
            }
        }
        zip("旧压缩包.zip", mapOf("中文文件.txt" to "一", "另一个.txt" to "二"), Charset.forName("GBK"))
        zip("结构.zip", mapOf("保留目录/内容.txt" to "目录", "外层.txt" to "外层"))
        zip("越界.zip", linkedMapOf("valid.txt" to "never published", "../outside.txt" to "unsafe"))

        suspend fun extract(name: String) = archives.extract(source, source.list("").first { it.name == name }, source, "", null)
        assertEquals(1, extract("旧压缩包.zip"))
        assertEquals("一", File(root, "旧压缩包/中文文件.txt").readText())
        assertEquals(2, extract("结构.zip"))
        assertEquals("目录", File(root, "保留目录/内容.txt").readText())
        assertEquals("外层", File(root, "外层.txt").readText())
        assertTrue(runCatching { extract("越界.zip") }.exceptionOrNull() is IllegalArgumentException)
        assertFalse(File(root, "valid.txt").exists())
        assertFalse(File(root.parentFile, "outside.txt").exists())

        val input = source.list("").first { it.name == "保留目录" }
        assertEquals("备份.zip", archives.compress(listOf(source to input), source, "", "备份"))
        assertEquals(1, extract("备份.zip"))
        assertEquals("目录", File(root, "保留目录 (2)/内容.txt").readText())
    }

    @Test
    fun encryptedArchivesRequestThePasswordAndPublishOnlyAfterItIsCorrect() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().context
        val root = temp.newFolder()
        val source = LocalFileSource(root)
        val archives = FileArchives(temp.newFolder(), FileOperations())
        val data = File(temp.newFolder(), "secret.txt").apply { writeText("AES ZIP") }
        val fixtures = listOf(
            Triple("encrypted.zip", "zip-fixture", "secret.txt" to "AES ZIP"),
            Triple("encrypted-headers.7z", "fixture-only", "native.txt" to "7z fixture"),
            Triple("encrypted-headers.rar", "password", "encrypted-headers/a.txt" to "This is from a.txt"),
        )
        ZipFile(File(root, fixtures.first().first), fixtures.first().second.toCharArray()).use { zip ->
            zip.addFile(data, ZipParameters().apply {
                isEncryptFiles = true
                encryptionMethod = EncryptionMethod.AES
            })
        }
        for ((name, password, expected) in fixtures) {
            val file = File(root, name)
            if (!file.exists()) context.assets.open("archives/$name").use { input -> file.outputStream().use(input::copyTo) }
            val item = source.list("").first { it.name == name }
            val output = File(root, expected.first)
            val missing = runCatching { archives.extract(source, item, source, "", null) }.exceptionOrNull()
            assertTrue("$name without password: $missing", missing is ArchivePasswordRequired && !missing.incorrect)
            val wrong = runCatching { archives.extract(source, item, source, "", "wrong") }.exceptionOrNull()
            assertTrue("$name with wrong password: $wrong", wrong is ArchivePasswordRequired && wrong.incorrect)
            assertFalse(output.exists())
            archives.extract(source, item, source, "", password)
            assertEquals(expected.second, output.readText())
        }
    }
}
