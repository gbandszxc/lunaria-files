package com.github.gbandszxc.lunariafiles.plugins

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.domain.openFileDescriptor
import com.github.gbandszxc.lunariafiles.domain.supportsFileDescriptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.FileNotFoundException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class PluginFileProvider : ContentProvider() {
    override fun onCreate() = true

    private fun media(uri: Uri) = openFiles[uri] ?: throw FileNotFoundException("文件授权已结束")

    override fun getType(uri: Uri): String = MimeTypeMap.getSingleton().getMimeTypeFromExtension(
        media(uri).item.name.substringAfterLast('.', "").lowercase(),
    ) ?: "application/octet-stream"

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val file = media(uri).item
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(columns).apply {
            val row = newRow()
            columns.forEach { row.add(when (it) { OpenableColumns.DISPLAY_NAME -> file.name; OpenableColumns.SIZE -> file.size; else -> null }) }
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("扩展只可读取文件")
        val media = media(uri)
        if (media.supportsFileDescriptor()) return media.openFileDescriptor(requireNotNull(context))
        val (reader, writer) = ParcelFileDescriptor.createReliablePipe()
        CoroutineScope(Dispatchers.IO).launch {
            val output = ParcelFileDescriptor.AutoCloseOutputStream(writer)
            try {
                media.source.openStream(media.item.handle.path, media.item.size).use { it.copyTo(output) }
            } catch (_: Exception) {
                writer.closeWithError("无法继续读取当前文件")
            } finally {
                output.close()
            }
        }
        return reader
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()

    internal companion object {
        private val openFiles = ConcurrentHashMap<Uri, StreamingMedia>()
        fun grant(context: Context, media: StreamingMedia): Uri = Uri.Builder().scheme("content")
            .authority(context.packageName + ".plugin-files").appendPath(UUID.randomUUID().toString()).build()
            .also { openFiles[it] = media }
        fun release(uri: Uri) { openFiles.remove(uri) }
    }
}
