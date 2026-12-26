package com.github.gbandszxc.lunariafiles.data

import com.hierynomus.mserref.NtStatus
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.protocol.transport.TransportException
import com.hierynomus.smbj.common.SMBRuntimeException
import java.io.EOFException
import java.io.FileNotFoundException
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeoutException

/** SMBJ、异步请求和文件源都可能包装异常。内层取消、权限及路径错误优先于外层传输错误。 */
internal fun isRetryableSmbFailure(error: Throwable): Boolean {
    var transient = false
    for (cause in generateSequence(error) { it.cause }.take(32)) {
        when (cause) {
            is CancellationException, is InterruptedException, is FileNotFoundException, is SecurityException -> return false
            is SocketTimeoutException -> transient = true
            is InterruptedIOException -> return false
            is SMBApiException -> when (cause.status) {
                NtStatus.STATUS_NETWORK_NAME_DELETED,
                NtStatus.STATUS_USER_SESSION_DELETED,
                NtStatus.STATUS_NETWORK_SESSION_EXPIRED,
                NtStatus.STATUS_CONNECTION_DISCONNECTED,
                NtStatus.STATUS_CONNECTION_RESET,
                NtStatus.STATUS_FILE_CLOSED,
                NtStatus.STATUS_TIMEOUT,
                NtStatus.STATUS_IO_TIMEOUT -> transient = true
                else -> return false
            }
            is SocketException, is UnknownHostException, is TimeoutException,
            is TransportException, is EOFException -> transient = true
            // SMBJ 在已被另一读取任务关闭的树连接上发请求时没有底层 socket 异常。
            is SMBRuntimeException -> if (cause.message?.endsWith("has already been closed") == true) transient = true
        }
    }
    return transient
}
