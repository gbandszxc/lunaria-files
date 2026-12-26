package com.github.gbandszxc.lunariafiles.domain

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.github.gbandszxc.lunariafiles.data.RandomAccessReader
import com.github.gbandszxc.lunariafiles.data.isRetryableSmbFailure
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit

/** 仅供播放器加载线程与代理文件描述符使用。不要在 UI 线程或缓存锁内等待重连。 */
internal class SmbPlaybackRecovery(
    private val windowMs: Long = 180_000,
    private val nowMs: () -> Long = { TimeUnit.NANOSECONDS.toMillis(System.nanoTime()) },
) : AutoCloseable {
    private val networkGeneration = MutableStateFlow(0L)
    private val waiting = MutableStateFlow(0)
    val pendingReads = waiting.asStateFlow()
    private var unregister: (() -> Unit)? = null

    // 由播放器在主线程成对调用 watchNetwork / close。局域网不要求能访问互联网。
    fun watchNetwork(context: Context) {
        val manager = context.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = networkAvailable()
        }
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .build()
        try {
            manager.registerNetworkCallback(request, callback)
            unregister = { manager.unregisterNetworkCallback(callback) }
        } catch (_: RuntimeException) {
            // 系统限制网络监听时仍按计时器重试。
        }
    }

    internal fun networkAvailable() {
        networkGeneration.update { if (it == CLOSED) CLOSED else it + 1 }
    }

    fun read(reader: RandomAccessReader, position: Long, target: ByteArray, offset: Int, length: Int): Int {
        val started = nowMs()
        var delayMs = 1_000L
        var recovering = false
        try {
            while (true) {
                val generation = networkGeneration.value
                if (generation == CLOSED || Thread.currentThread().isInterrupted) throw InterruptedIOException()
                try {
                    // 只有读成功后调用者才推进偏移。跨块失败时从原位置覆盖未交付的字节。
                    return reader.readAtBlocking(position, target, offset, length)
                } catch (error: Exception) {
                    if (!isRetryableSmbFailure(error)) throw SmbPlaybackReadException(error)
                    val remaining = windowMs - (nowMs() - started)
                    if (remaining <= 0) throw SmbPlaybackReadException(error, timedOut = true)
                    if (!recovering) {
                        recovering = true
                        waiting.update { it + 1 }
                    }
                    // 记录读取前的代次，避免漏掉正在等待 SMB 响应时到达的网络恢复信号。
                    runBlocking {
                        withTimeoutOrNull(minOf(delayMs, remaining)) {
                            networkGeneration.first { it != generation }
                        }
                    }
                    if (nowMs() - started >= windowMs) throw SmbPlaybackReadException(error, timedOut = true)
                    delayMs = (delayMs * 2).coerceAtMost(8_000L)
                }
            }
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException().apply { initCause(interrupted) }
        } finally {
            if (recovering) waiting.update { it - 1 }
        }
    }

    override fun close() {
        networkGeneration.value = CLOSED
        runCatching { unregister?.invoke() }
        unregister = null
    }

    private companion object {
        const val CLOSED = -1L
    }
}

internal class SmbPlaybackReadException(cause: Throwable, val timedOut: Boolean = false) :
    IOException("SMB 媒体读取失败", cause)

/** 文件源已处理短断线与长退避，不允许 Media3 通过重新打开同一段启动另一轮恢复。 */
@OptIn(UnstableApi::class)
internal object SmbPlaybackLoadPolicy : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
        if (loadErrorInfo.exception is SmbPlaybackReadException) C.TIME_UNSET
        else super.getRetryDelayMsFor(loadErrorInfo)
}
