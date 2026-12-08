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
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.data.SmbFileSource
import com.github.gbandszxc.lunariafiles.data.WritableFileSource
import com.github.gbandszxc.lunariafiles.data.childPath
import com.github.gbandszxc.lunariafiles.data.persistence.ScreenshotDirectory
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

internal fun defaultScreenshotPath(context: Context): String =
    childPath(Environment.DIRECTORY_DOWNLOADS, context.getString(R.string.app_name))

internal suspend fun saveVideoScreenshot(
    context: Context,
    bitmap: Bitmap,
    directory: ScreenshotDirectory?,
) = withContext(Dispatchers.IO) {
    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
    val name = "Screenshot-$stamp-${UUID.randomUUID().toString().take(8)}.png"
    when {
        directory == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
            saveToDownloads(context, bitmap, name)
        directory == null || directory.sourceKey == "local" -> {
            val source = LocalFileSource()
            val path = directory?.path ?: defaultScreenshotPath(context)
            if (directory == null) {
                val folder = source.mutationFile(path)
                check(folder.isDirectory || folder.mkdirs() || folder.isDirectory)
            }
            val file = saveToSource(source, path, bitmap, name)
            MediaScannerConnection.scanFile(context, arrayOf(source.resolveExistingFile(file).path), null, null)
        }
        else -> {
            val id = directory.sourceKey.removePrefix("smb:")
            val connection = checkNotNull(SmbConnectionRepository(context).all.first().firstOrNull { it.id == id })
            SmbFileSource(connection).use { saveToSource(it, directory.path, bitmap, name) }
        }
    }
    Unit
}

private suspend fun saveToSource(source: WritableFileSource, directory: String, bitmap: Bitmap, name: String): String {
    val path = childPath(directory, name)
    stagedOutput(source, directory, path, directory = false) { stage ->
        source.writeNew(stage, bitmap::writePng)
    }
    return path
}

@RequiresApi(Build.VERSION_CODES.Q)
private fun saveToDownloads(context: Context, bitmap: Bitmap, name: String) {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
        put(MediaStore.MediaColumns.RELATIVE_PATH, defaultScreenshotPath(context))
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
    var committed = false
    try {
        checkNotNull(resolver.openOutputStream(uri)).use(bitmap::writePng)
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        check(resolver.update(uri, values, null, null) == 1)
        committed = true
    } finally {
        if (!committed) runCatching { resolver.delete(uri, null, null) }
    }
}

private fun Bitmap.writePng(output: OutputStream) {
    check(compress(Bitmap.CompressFormat.PNG, 100, output))
}
