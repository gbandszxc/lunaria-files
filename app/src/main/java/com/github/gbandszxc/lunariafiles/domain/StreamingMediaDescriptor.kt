package com.github.gbandszxc.lunariafiles.domain

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.system.ErrnoException
import android.system.OsConstants
import com.github.gbandszxc.lunariafiles.data.LocalFileSource

internal fun StreamingMedia.supportsFileDescriptor(): Boolean =
    source is LocalFileSource || item.size != null

internal fun StreamingMedia.openFileDescriptor(
    context: Context,
    sharedReader: SharedMediaReader? = null,
    recovery: SmbPlaybackRecovery? = null,
    onReadFailure: (Exception) -> Unit = {},
): ParcelFileDescriptor {
    val local = source as? LocalFileSource
    if (local != null) return local.openReadOnlyDescriptor(item.handle.path)
    return openProxyFileDescriptor(context, checkNotNull(item.size), sharedReader, recovery, onReadFailure)
}

private fun StreamingMedia.openProxyFileDescriptor(
    context: Context,
    size: Long,
    sharedReader: SharedMediaReader?,
    recovery: SmbPlaybackRecovery?,
    onReadFailure: (Exception) -> Unit,
): ParcelFileDescriptor {
    val thread = HandlerThread("MediaFileDescriptor").apply { start() }
    var opened = false
    val reader = sharedReader?.acquireReader() ?: openPlaybackReader()
    try {
        val storage = context.getSystemService(StorageManager::class.java)
        return storage.openProxyFileDescriptor(
            ParcelFileDescriptor.MODE_READ_ONLY,
            object : ProxyFileDescriptorCallback() {
                override fun onGetSize(): Long = size

                override fun onRead(offset: Long, size: Int, data: ByteArray): Int = try {
                    recovery?.read(reader, offset, data, 0, size)
                        ?: reader.readAtBlocking(offset, data, 0, size)
                } catch (error: Exception) {
                    if (error is SmbPlaybackReadException) onReadFailure(error)
                    throw ErrnoException("read", OsConstants.EIO, error)
                }

                override fun onRelease() {
                    if (sharedReader != null) {
                        sharedReader.releaseSource()
                    } else {
                        runCatching { reader.close() }
                    }
                    thread.quitSafely()
                }
            },
            Handler(thread.looper),
        ).also { opened = true }
    } finally {
        if (!opened) {
            if (sharedReader != null) {
                sharedReader.releaseSource()
            } else {
                runCatching { reader.close() }
            }
            thread.quitSafely()
        }
    }
}
