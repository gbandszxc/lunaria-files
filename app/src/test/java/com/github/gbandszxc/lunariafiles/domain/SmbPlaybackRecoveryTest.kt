package com.github.gbandszxc.lunariafiles.domain

import com.github.gbandszxc.lunariafiles.data.RandomAccessReader
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.FileNotFoundException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class SmbPlaybackRecoveryTest {
    @Test
    fun networkSignalDuringReadRetriesTheSameRangeAndNextOutageHasItsOwnBudget() {
        var clock = 0L
        val recovery = SmbPlaybackRecovery(windowMs = 100) { clock }
        val positions = mutableListOf<Long>()
        val reader = reader { position, buffer, offset, length ->
            positions += position
            clock += 40
            if (positions.size % 2 != 0) {
                buffer[offset] = 99
                recovery.networkAvailable()
                throw IllegalStateException(SocketTimeoutException())
            }
            repeat(length) { buffer[offset + it] = (position + it).toByte() }
            length
        }
        val out = ByteArray(6)
        assertEquals(2, recovery.read(reader, 10, out, 1, 2))
        assertEquals(2, recovery.read(reader, 12, out, 3, 2))
        assertEquals(listOf(10L, 10L, 12L, 12L), positions)
        assertContentEquals(byteArrayOf(0, 10, 11, 12, 13, 0), out)
        assertEquals(0, recovery.pendingReads.value)
    }

    @Test
    fun timeSpentInFailedReadsCountsAgainstBudgetAndPermanentErrorsStopImmediately() {
        var clock = 0L
        val recovery = SmbPlaybackRecovery(windowMs = 100) { clock }
        val reader = reader { _, _, _, _ ->
            clock += 50
            recovery.networkAvailable()
            throw SocketTimeoutException()
        }
        assertFailsWith<SmbPlaybackReadException> { recovery.read(reader, 0, ByteArray(1), 0, 1) }
        assertEquals(100, clock)
        val missing = reader { _, _, _, _ ->
            clock += 1
            throw FileNotFoundException()
        }
        val error = assertFailsWith<SmbPlaybackReadException> { recovery.read(missing, 0, ByteArray(1), 0, 1) }
        assertIs<FileNotFoundException>(error.cause)
        assertEquals(101, clock)
        assertEquals(0, recovery.pendingReads.value)
    }

    @Test
    fun closingPlaybackWakesAllReadersWithoutIssuingAnotherRequest() {
        val pool = Executors.newFixedThreadPool(2)
        val recovery = SmbPlaybackRecovery()
        try {
            val requests = List(2) {
                pool.submit<Int> {
                    var attempts = 0
                    val source = reader { _, _, _, _ ->
                        check(++attempts == 1)
                        throw SocketTimeoutException()
                    }
                    recovery.read(source, 5, ByteArray(1), 0, 1)
                }
            }
            runBlocking { withTimeout(2_000) { recovery.pendingReads.first { it == 2 } } }
            recovery.close()
            recovery.networkAvailable()
            requests.forEach {
                val failure = assertFailsWith<ExecutionException> { it.get(2, TimeUnit.SECONDS) }
                assertIs<InterruptedIOException>(failure.cause)
            }
            assertEquals(0, recovery.pendingReads.value)
        } finally {
            recovery.close()
            pool.shutdownNow()
        }
    }

    private fun reader(read: (Long, ByteArray, Int, Int) -> Int) = object : RandomAccessReader {
        override fun readAtBlocking(offset: Long, target: ByteArray, targetOffset: Int, maxBytes: Int) =
            read(offset, target, targetOffset, maxBytes)
        override suspend fun readAt(offset: Long, maxBytes: Int): ByteArray = error("unexpected suspend read")
        override fun close() = Unit
    }
}
