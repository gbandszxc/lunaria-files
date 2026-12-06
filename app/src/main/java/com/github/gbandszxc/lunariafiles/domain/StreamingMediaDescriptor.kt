package com.github.gbandszxc.lunariafiles.domain

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.system.ErrnoException
import android.system.OsConstants
import androidx.annotation.RequiresApi
import com.github.gbandszxc.lunariafiles.data.BufferedRandomAccessReader
import com.github.gbandszxc.lunariafiles.data.LocalFileSource

internal fun StreamingMedia.supportsFileDescriptor(): Boolean =
    source is LocalFileSource || Build.VERSION.SDK_INT >= 26 && item.size != null

internal fun StreamingMedia.openFileDescriptor(context: Context): ParcelFileDescriptor {
    val local = source as? LocalFileSource
    if (local != null) return local.openReadOnlyDescriptor(item.handle.path)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        return openProxyFileDescriptor(context, checkNotNull(item.size))
    }
    error("此 Android 版本不支持网络文件的随机读取")
}

@RequiresApi(26)
private fun StreamingMedia.openProxyFileDescriptor(context: Context, size: Long): ParcelFileDescriptor {
    val thread = HandlerThread("MediaFileDescriptor").apply { start() }
    var opened = false
    val raw = source.openRandomAccess(item.handle.path, size)
    val reader = if (source is LocalFileSource) raw else BufferedRandomAccessReader.forStreaming(raw, size)
    try {
        val storage = context.getSystemService(StorageManager::class.java)
        return storage.openProxyFileDescriptor(
            ParcelFileDescriptor.MODE_READ_ONLY,
            object : ProxyFileDescriptorCallback() {
                override fun onGetSize(): Long = size

                override fun onRead(offset: Long, size: Int, data: ByteArray): Int = try {
                    reader.readAtBlocking(offset, data, 0, size)
                } catch (error: Exception) {
                    throw ErrnoException("read", OsConstants.EIO, error)
                }

                override fun onRelease() {
                    runCatching { reader.close() }
                    thread.quitSafely()
                }
            },
            Handler(thread.looper),
        ).also { opened = true }
    } finally {
        if (!opened) {
            runCatching { reader.close() }
            thread.quitSafely()
        }
    }
}
