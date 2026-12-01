package com.github.gbandszxc.lunariafiles.plugins

import android.content.Context
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class PluginFileProviderTest {
    @Test fun openedFileHasNameSizeReadOnlyContentsAndExpiresOnRelease() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val file = File.createTempFile("plugin-file-", ".txt", context.cacheDir)
        val resolver = context.contentResolver
        try {
            file.writeText("本次选择的文本")
            val source = LocalFileSource(context.cacheDir)
            val media = StreamingMedia(source, source.list("").single { it.name == file.name })
            val uri = PluginFileProvider.grant(context, media)
            try {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)!!.use {
                    assertTrue(it.moveToFirst())
                    assertEquals(file.name, it.getString(0))
                    assertEquals(file.length(), it.getLong(1))
                }
                assertEquals(file.readText(), resolver.openInputStream(uri)!!.bufferedReader().use { it.readText() })
                assertTrue(runCatching { resolver.openFileDescriptor(uri, "rw")?.close() }.isFailure)
            } finally { PluginFileProvider.release(uri) }
            assertTrue(runCatching { resolver.openFileDescriptor(uri, "r")?.close() }.isFailure)
        } finally { file.delete() }
    }
}
