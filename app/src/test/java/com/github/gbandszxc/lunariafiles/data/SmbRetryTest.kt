package com.github.gbandszxc.lunariafiles.data

import com.hierynomus.mserref.NtStatus
import com.hierynomus.mssmb2.SMB2MessageCommandCode.SMB2_READ
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.protocol.transport.TransportException
import com.hierynomus.smbj.common.SMBRuntimeException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.SocketTimeoutException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SmbRetryTest {
    @Test
    fun wrappedTransportFailureCannotOverrideCancellationOrPermanentServerStatus() {
        fun wrapped(cause: Throwable) = IllegalStateException(SMBRuntimeException(TransportException(cause)))
        fun status(code: NtStatus) = SMBApiException(code.value, SMB2_READ, null)

        assertTrue(isRetryableSmbFailure(wrapped(SocketTimeoutException())))
        assertTrue(isRetryableSmbFailure(wrapped(status(NtStatus.STATUS_NETWORK_SESSION_EXPIRED))))
        assertFalse(isRetryableSmbFailure(wrapped(status(NtStatus.STATUS_LOGON_FAILURE))))
        assertFalse(isRetryableSmbFailure(wrapped(status(NtStatus.STATUS_OBJECT_PATH_NOT_FOUND))))
        assertFalse(isRetryableSmbFailure(wrapped(InterruptedException())))
        assertFalse(isRetryableSmbFailure(wrapped(CancellationException())))
        assertFalse(isRetryableSmbFailure(java.io.IOException("读取器已关闭")))
    }

    @Test
    fun `negotiated SMB range reads are capped at one MiB`() {
        assertEquals(1024 * 1024, smbReadBufferSize(8 * 1024 * 1024))
    }

    @Test
    fun `chunked copy reports written bytes and stops reporting on cancellation`() {
        var checks = 0
        val output = ByteArrayOutputStream()
        val progress = mutableListOf<Long>()

        assertFailsWith<CancellationException> {
            copyStreamCancellable(
                input = ByteArrayInputStream(ByteArray(12)),
                output = output,
                bufferSize = 4,
                ensureActive = {
                    if (++checks == 3) throw CancellationException("cancelled")
                },
                onCopied = {
                    assertEquals(output.size().toLong(), it)
                    progress.add(it)
                },
            )
        }

        assertEquals(listOf(4L, 8L), progress)
        assertEquals(8, output.size())
    }

    @Test
    fun `timeout invalidates failed generation before retry acquires replacement`() {
        var created = 0
        val closed = mutableListOf<Int>()
        val generations = mutableListOf<Long>()
        val resources = ReusableResource(
            factory = { ++created },
            usable = { true },
            close = closed::add,
        )

        val result = useResourceWithRetryOnce(resources, retryable = { it is SocketTimeoutException }) { lease ->
            generations += lease.generation
            if (generations.size == 1) throw SocketTimeoutException("timed out")
            lease.value
        }

        assertEquals(2, result)
        assertEquals(listOf(1L, 2L), generations)
        assertEquals(listOf(1), closed)
    }

    @Test
    fun `connection operation retries only once`() {
        var attempts = 0

        assertFails {
            retryConnectionOnce(retryable = { true }) {
                attempts++
                error("offline")
            }
        }

        assertEquals(2, attempts)
    }

    @Test
    fun `two failed sessions are discarded before the next operation`() {
        var created = 0
        val closed = mutableListOf<Int>()
        val resources = ReusableResource({ ++created }, { true }, closed::add)

        assertFailsWith<SMBApiException> {
            useResourceWithRetryOnce(resources, ::isRetryableSmbFailure) {
                throw SMBApiException(NtStatus.STATUS_USER_SESSION_DELETED.value, SMB2_READ, null)
            }
        }

        assertEquals(listOf(1, 2), closed)
        assertEquals(3, resources.acquire().value)
    }

    @Test
    fun `missing file or access denial keeps the shared session valid`() {
        var created = 0
        val resources = ReusableResource({ ++created }, { true }, {})
        val existing = resources.acquire()

        for (status in listOf(NtStatus.STATUS_OBJECT_NAME_NOT_FOUND, NtStatus.STATUS_ACCESS_DENIED)) {
            assertFailsWith<SMBApiException> {
                useResourceWithRetryOnce(resources, ::isRetryableSmbFailure) {
                    throw SMBApiException(status.value, SMB2_READ, null)
                }
            }
        }

        assertEquals(existing, resources.acquire())
        assertEquals(1, created)
    }

    @Test
    fun `non retryable operation is not repeated`() {
        var attempts = 0

        assertFails {
            retryConnectionOnce(retryable = { false }) {
                attempts++
                error("denied")
            }
        }

        assertEquals(1, attempts)
    }

    @Test
    fun `SMB cancellation is propagated unchanged`() {
        assertFailsWith<CancellationException> {
            throwSmbFailure(CancellationException("left screen"))
        }
    }

    @Test
    fun `short SMB reads continue until requested range is full`() {
        var calls = 0

        val bytes = readRangeFully(maxBytes = 100, chunkSize = 64) { buffer, start, requested ->
            calls++
            val count = minOf(7, requested)
            repeat(count) { buffer[start + it] = 1 }
            count
        }

        assertEquals(100, bytes.size)
        assertTrue(calls > 2)
    }

    @Test
    fun `blank SMB credentials use anonymous authentication`() {
        val anonymous = smbAuthenticationContext(
            SmbConnectionInfo("anonymous", "Anonymous", "nas.local", share = "media", username = "", password = ""),
        )
        val passwordlessUser = smbAuthenticationContext(
            SmbConnectionInfo("guest", "Guest", "nas.local", share = "media", username = "guest", password = ""),
        )

        assertTrue(anonymous.isAnonymous)
        assertFalse(passwordlessUser.isAnonymous)
    }

    @Test
    fun `anonymous credentials drive legacy dialect negotiation`() {
        val anonymous = SmbConnectionInfo("id", "NAS", "nas.local", share = "", username = "", password = "")
        val credentialed = SmbConnectionInfo("id", "NAS", "nas.local", share = "", username = "zxc", password = "pw")

        assertTrue(anonymous.isAnonymousCredentials)
        assertTrue(smbAnonymousDialects().none { it.isSmb3x })
        assertFalse(credentialed.isAnonymousCredentials)
    }

    @Test
    fun `permanently closed source cannot reconnect`() {
        val source = SmbFileSource(
            SmbConnectionInfo("id", "test", "unreachable.invalid", share = "share", username = "", password = ""),
        )
        source.close()

        val error = assertFailsWith<IllegalStateException> { runBlocking { source.list("") } }

        assertTrue(error.message.orEmpty().contains("已关闭"))
    }

    @Test
    fun `hybrid security provider supports JCE accelerated and BC fallback algorithms`() {
        for (digest in listOf("SHA-256", "SHA256", "SHA-512", "MD5", "MD4")) {
            val md = HybridSecurityProvider.getDigest(digest)
            md.update("lunaria".encodeToByteArray())
            assertTrue(md.digest().isNotEmpty(), "digest $digest failed")
        }
        for (macName in listOf("HMACSHA256", "HMACMD5", "HMACT64", "AESCMAC")) {
            val mac = HybridSecurityProvider.getMac(macName)
            mac.init(ByteArray(16) { 1 })
            mac.update("lunaria".encodeToByteArray())
            assertTrue(mac.doFinal().isNotEmpty(), "mac $macName failed")
        }
        for (cipherName in listOf("DES/ECB/NoPadding", "RC4")) {
            HybridSecurityProvider.getCipher(cipherName)
        }
        for (aeadName in listOf("AES/GCM/NoPadding", "AES/CCM/NoPadding")) {
            HybridSecurityProvider.getAEADBlockCipher(aeadName)
        }
        HybridSecurityProvider.getDerivationFunction("KDF/Counter/HMACSHA256")
    }
}
