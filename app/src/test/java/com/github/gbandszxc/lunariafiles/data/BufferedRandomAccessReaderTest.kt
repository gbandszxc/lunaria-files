package com.github.gbandszxc.lunariafiles.data

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BufferedRandomAccessReaderTest {
    @Test
    fun failedPrefetchDropsStaleRequestsButKeepsCachedBytesReadableOffline() {
        val data = ByteArray(96) { it.toByte() }
        var offline = false
        var fakeFailurePending = true
        val fake = RecordingAsyncReader(data) { offset ->
            if (offset == 16L && fakeFailurePending) {
                offline = true
                throw java.net.SocketTimeoutException()
            }
        }
        val reader = object : AsyncChunkReader by fake {
            override fun ensurePrepared() = check(!offline)
        }
        BufferedRandomAccessReader(reader, 16, 4, 2, data.size.toLong()).use { buffered ->
            val out = ByteArray(16)
            buffered.readAtBlocking(0, out, 0, 16)
            assertFailsWith<java.net.SocketTimeoutException> { buffered.readAtBlocking(16, out, 0, 16) }
            assertTrue(32L in fake.cancelledOffsets)
            buffered.readAtBlocking(0, out, 0, 16)
            assertContentEquals(data.copyOfRange(0, 16), out)
            offline = false
            fakeFailurePending = false
            buffered.readAtBlocking(16, out, 0, 16)
            assertContentEquals(data.copyOfRange(16, 32), out)
        }
    }

    @Test
    fun `sequential reads coalesce small probes and issue bounded async prefetch`() {
        val data = ByteArray(100) { it.toByte() }
        val fake = RecordingAsyncReader(data)
        val buffered = BufferedRandomAccessReader(fake, blockSize = 16, maxCachedBlocks = 4, prefetchBlocks = 2, knownSize = data.size.toLong())

        val first = ByteArray(6)
        assertEquals(6, buffered.readAtBlocking(0, first, 0, 6))
        assertContentEquals(data.copyOfRange(0, 6), first)
        assertEquals(listOf(0L to 16, 16L to 16, 32L to 16), fake.startedRequests)

        val second = ByteArray(10)
        assertEquals(10, buffered.readAtBlocking(6, second, 0, 10))
        assertContentEquals(data.copyOfRange(6, 16), second)
        // 读取仍处于块 0 内，不重复触发块请求。
        assertEquals(3, fake.startedRequests.size)

        // 跨越块 1..2 的边界读取，直接命中已预取块并推进后续预取。
        val span = ByteArray(20)
        assertEquals(20, buffered.readAtBlocking(16, span, 0, 20))
        assertContentEquals(data.copyOfRange(16, 36), span)
        assertTrue(fake.startedRequests.contains(48L to 16))
        buffered.close()
    }

    @Test
    fun `seeking back to zero after hitting EOF replays accurately`() {
        val data = ByteArray(40) { (it + 10).toByte() }
        val fake = RecordingAsyncReader(data)
        val buffered = BufferedRandomAccessReader(fake, blockSize = 16, maxCachedBlocks = 2, prefetchBlocks = 1, knownSize = data.size.toLong())

        val tail = ByteArray(16)
        assertEquals(8, buffered.readAtBlocking(32, tail, 0, 16))
        assertContentEquals(data.copyOfRange(32, 40), tail.copyOf(8))

        val pastEof = ByteArray(16)
        assertEquals(0, buffered.readAtBlocking(40, pastEof, 0, 16))

        // 回退到文件头重读，即使块 0 已从 2 槽 LRU 中淘汰也必须重新读出而非永久返回 EOF。
        val replay = ByteArray(16)
        assertEquals(16, buffered.readAtBlocking(0, replay, 0, 16))
        assertContentEquals(data.copyOfRange(0, 16), replay)
        buffered.close()
    }

    @Test
    fun `jump seek cancels stale unclaimed prefetch futures`() {
        val data = ByteArray(128) { it.toByte() }
        val fake = RecordingAsyncReader(data)
        val buffered = BufferedRandomAccessReader(fake, blockSize = 16, maxCachedBlocks = 4, prefetchBlocks = 2, knownSize = data.size.toLong())

        val head = ByteArray(4)
        assertEquals(4, buffered.readAtBlocking(0, head, 0, 4))
        // 块 1 (16) 和块 2 (32) 处于未认领在途预取状态。
        val jumped = ByteArray(16)
        assertEquals(16, buffered.readAtBlocking(96, jumped, 0, 16))
        assertContentEquals(data.copyOfRange(96, 112), jumped)

        assertTrue(16L in fake.cancelledOffsets)
        assertTrue(32L in fake.cancelledOffsets)
        buffered.close()
    }

    @Test
    fun `concurrent readers requesting the same uncached block coalesce into one fetch`() {
        val data = ByteArray(32) { (it * 3).toByte() }
        val blockGate = CountDownLatch(1)
        val firstFetchEntered = CountDownLatch(1)
        val fake = RecordingAsyncReader(data) { offset ->
            if (offset == 0L) {
                firstFetchEntered.countDown()
                blockGate.await(3, TimeUnit.SECONDS)
            }
        }
        val buffered = BufferedRandomAccessReader(fake, blockSize = 16, maxCachedBlocks = 4, prefetchBlocks = 0, knownSize = data.size.toLong())

        val pool = Executors.newFixedThreadPool(2)
        try {
            val out1 = ByteArray(16)
            val out2 = ByteArray(16)
            val f1 = pool.submit<Int> { buffered.readAtBlocking(0, out1, 0, 16) }
            assertTrue(firstFetchEntered.await(3, TimeUnit.SECONDS))
            val f2 = pool.submit<Int> { buffered.readAtBlocking(0, out2, 0, 16) }
            Thread.sleep(40)
            blockGate.countDown()

            assertEquals(16, f1.get(3, TimeUnit.SECONDS))
            assertEquals(16, f2.get(3, TimeUnit.SECONDS))
            assertContentEquals(data.copyOfRange(0, 16), out1)
            assertContentEquals(data.copyOfRange(0, 16), out2)
            assertEquals(1, fake.startedRequests.count { it.first == 0L })
        } finally {
            pool.shutdownNow()
            buffered.close()
        }
    }

    @Test
    fun `adaptive prefetch avoids cold-start and jump speculation then ramps sequentially`() {
        val data = ByteArray(256) { it.toByte() }
        val fake = RecordingAsyncReader(data)
        val buffered = BufferedRandomAccessReader(
            reader = fake,
            blockSize = 16,
            maxCachedBlocks = 10,
            prefetchBlocks = 6,
            knownSize = data.size.toLong(),
            adaptivePrefetch = true,
        )
        try {
            val probe = ByteArray(4)
            assertEquals(4, buffered.readAtBlocking(0, probe, 0, 4))
            assertEquals(listOf(0L to 16), fake.startedRequests)

            // 跳转到尾块探测索引：同样不做投机预读。
            assertEquals(4, buffered.readAtBlocking(240, probe, 0, 4))
            assertEquals(listOf(0L to 16, 240L to 16), fake.startedRequests)

            // 回到块 0（命中固定槽，且因刚跳转所以仍不触发预读）。
            assertEquals(4, buffered.readAtBlocking(4, probe, 0, 4))
            assertEquals(2, fake.startedRequests.size)

            // 在块 0 内顺序推进到后半块，启动 1 块衔接预读。
            val half = ByteArray(8)
            assertEquals(8, buffered.readAtBlocking(8, half, 0, 8))
            assertEquals(listOf(0L to 16, 240L to 16, 16L to 16), fake.startedRequests)

            // 顺序跨入块 1 (streak=1 -> 1 块预读 -> 块 2)。
            val block = ByteArray(16)
            assertEquals(16, buffered.readAtBlocking(16, block, 0, 16))
            assertTrue(32L to 16 in fake.startedRequests)
            assertEquals(4, fake.startedRequests.size)

            // 顺序跨入块 2 (streak=2 -> 2 块预读 -> 块 3, 4)。
            assertEquals(16, buffered.readAtBlocking(32, block, 0, 16))
            assertTrue(48L to 16 in fake.startedRequests)
            assertTrue(64L to 16 in fake.startedRequests)
            assertEquals(6, fake.startedRequests.size)

            // 顺序跨入块 3 (streak=3 -> 4 块预读 -> 块 5, 6, 7)。
            assertEquals(16, buffered.readAtBlocking(48, block, 0, 16))
            assertTrue(80L to 16 in fake.startedRequests)
            assertTrue(96L to 16 in fake.startedRequests)
            assertTrue(112L to 16 in fake.startedRequests)
            assertEquals(9, fake.startedRequests.size)
        } finally {
            buffered.close()
        }
    }

    @Test
    fun `header and tail blocks stay pinned across LRU eviction`() {
        val data = ByteArray(64) { (it + 1).toByte() }
        val fake = RecordingAsyncReader(data)
        val buffered = BufferedRandomAccessReader(
            reader = fake,
            blockSize = 16,
            maxCachedBlocks = 2,
            prefetchBlocks = 0,
            knownSize = data.size.toLong(),
            adaptivePrefetch = true,
        )
        try {
            val block = ByteArray(16)
            assertEquals(16, buffered.readAtBlocking(0, block, 0, 16))
            assertEquals(16, buffered.readAtBlocking(48, block, 0, 16))
            // 读入两个中间块挤满 maxCachedBlocks = 2 的 LRU 槽位。
            assertEquals(16, buffered.readAtBlocking(16, block, 0, 16))
            assertEquals(16, buffered.readAtBlocking(32, block, 0, 16))
            assertEquals(4, fake.startedRequests.size)

            // 重新读取头块和尾块仍直接命中内存固定槽。
            assertEquals(16, buffered.readAtBlocking(0, block, 0, 16))
            assertContentEquals(data.copyOfRange(0, 16), block)
            assertEquals(16, buffered.readAtBlocking(48, block, 0, 16))
            assertContentEquals(data.copyOfRange(48, 64), block)
            assertEquals(4, fake.startedRequests.size)
        } finally {
            buffered.close()
        }
    }

    private class RecordingAsyncReader(
        private val data: ByteArray,
        private val onAwait: (Long) -> Unit = {},
    ) : AsyncChunkReader {
        val startedRequests = CopyOnWriteArrayList<Pair<Long, Int>>()
        val cancelledOffsets = ConcurrentHashMap.newKeySet<Long>()

        override fun readChunkAsync(offset: Long, maxBytes: Int): ChunkFuture {
            startedRequests += offset to maxBytes
            return object : ChunkFuture {
                override fun await(): ByteArray {
                    onAwait(offset)
                    if (offset >= data.size) return ByteArray(0)
                    val end = minOf(data.size.toLong(), offset + maxBytes).toInt()
                    return data.copyOfRange(offset.toInt(), end)
                }

                override fun cancel() {
                    cancelledOffsets += offset
                }
            }
        }

        override fun readAtBlocking(offset: Long, target: ByteArray, targetOffset: Int, maxBytes: Int): Int {
            if (offset >= data.size) return 0
            val count = minOf(maxBytes, data.size - offset.toInt())
            data.copyInto(target, destinationOffset = targetOffset, startIndex = offset.toInt(), endIndex = offset.toInt() + count)
            return count
        }

        override suspend fun readAt(offset: Long, maxBytes: Int): ByteArray = ByteArray(0)

        override fun close() = Unit
    }
}
