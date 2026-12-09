package com.github.gbandszxc.lunariafiles.domain

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import com.github.gbandszxc.lunariafiles.R
import com.github.gbandszxc.lunariafiles.data.FileSource
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.data.SmbFileSource
import com.github.gbandszxc.lunariafiles.data.WritableFileSource
import com.github.gbandszxc.lunariafiles.data.childPath
import com.github.gbandszxc.lunariafiles.data.persistence.ScreenshotDirectory
import com.github.gbandszxc.lunariafiles.data.persistence.ScreenshotFormat
import com.github.gbandszxc.lunariafiles.data.persistence.SmbConnectionRepository
import com.github.gbandszxc.lunariafiles.data.stagedOutput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

internal data class SavedVideoScreenshot(val fileName: String, val locationLabel: String)

internal fun defaultScreenshotPath(context: Context): String =
    childPath(Environment.DIRECTORY_DOWNLOADS, context.getString(R.string.app_name))

internal suspend fun saveVideoScreenshot(
    context: Context,
    bitmap: Bitmap,
    directory: ScreenshotDirectory?,
    format: ScreenshotFormat,
    activeSource: FileSource? = null,
): SavedVideoScreenshot = withContext(Dispatchers.IO) {
    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
    val name = "Screenshot-$stamp-${UUID.randomUUID().toString().take(8)}.${format.extension}"
    val write: (OutputStream) -> Unit = { output ->
        val compressed = when (format) {
            ScreenshotFormat.Jpg -> bitmap.compress(Bitmap.CompressFormat.JPEG, 90, output)
            ScreenshotFormat.Png -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
        }
        check(compressed)
    }
    val locationLabel = when {
        directory == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
            saveToDownloads(context, name, format.mimeType, write)
            defaultScreenshotPath(context)
        }
        directory == null || directory.sourceKey == "local" -> {
            val source = LocalFileSource()
            val path = directory?.path ?: defaultScreenshotPath(context)
            if (directory == null) {
                val folder = source.mutationFile(path)
                check(folder.isDirectory || folder.mkdirs() || folder.isDirectory)
            }
            val file = saveToSource(source, path, name, write)
            MediaScannerConnection.scanFile(context, arrayOf(source.resolveExistingFile(file).path), null, null)
            when {
                directory == null -> defaultScreenshotPath(context)
                path.isEmpty() -> "本机"
                else -> "本机 / $path"
            }
        }
        else -> {
            val id = directory.sourceKey.removePrefix("smb:")
            val connection = checkNotNull(SmbConnectionRepository(context).all.first().firstOrNull { it.id == id })
            val reusable = (activeSource as? WritableFileSource)?.takeIf { it.key == directory.sourceKey }
            if (reusable != null) {
                saveToSource(reusable, directory.path, name, write)
            } else {
                SmbFileSource(connection).use { saveToSource(it, directory.path, name, write) }
            }
            if (directory.path.isEmpty()) connection.name else "${connection.name} / ${directory.path}"
        }
    }
    SavedVideoScreenshot(fileName = name, locationLabel = locationLabel)
}

private suspend fun saveToSource(
    source: WritableFileSource, directory: String, name: String, write: (OutputStream) -> Unit,
): String {
    val path = childPath(directory, name)
    stagedOutput(source, directory, path, directory = false) { stage ->
        source.writeNew(stage) { write(it) }
    }
    return path
}

@RequiresApi(Build.VERSION_CODES.Q)
private fun saveToDownloads(context: Context, name: String, mimeType: String, write: (OutputStream) -> Unit) {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
        put(MediaStore.MediaColumns.RELATIVE_PATH, defaultScreenshotPath(context))
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
    var committed = false
    try {
        checkNotNull(resolver.openOutputStream(uri)).use(write)
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        check(resolver.update(uri, values, null, null) == 1)
        committed = true
    } finally {
        if (!committed) runCatching { resolver.delete(uri, null, null) }
    }
}
