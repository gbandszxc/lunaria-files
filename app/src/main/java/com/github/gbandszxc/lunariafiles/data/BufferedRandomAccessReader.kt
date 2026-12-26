package com.github.gbandszxc.lunariafiles.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean

internal interface ChunkFuture {
    fun await(): ByteArray
    fun cancel()
}

internal interface AsyncChunkReader : RandomAccessReader {
    fun ensurePrepared() {}
    fun readChunkAsync(offset: Long, maxBytes: Int): ChunkFuture?
}

/**
 * 面向随机读取场景的定长分块 LRU 缓存 + 顺序流水线预读器：
 * - 将短小的随机/探测读取合并为对齐的块请求，并在单一持久句柄上复用头/尾块（如 MP4 moov、MKV Cues）。
 * - 底层支持 [AsyncChunkReader] 时，沿当前读取方向异步流水线预取后续块；发生跳转时立即取消过期在途预取。
 * - 不锁存永久 EOF，支持播完后回到偏移 0 重播或跨文件尾重读。
 */
internal class BufferedRandomAccessReader(
    private val reader: RandomAccessReader,
    val blockSize: Int,
    private val maxCachedBlocks: Int,
    private val prefetchBlocks: Int,
    private val knownSize: Long? = null,
    private val adaptivePrefetch: Boolean = false,
) : RandomAccessReader {
    init {
        require(blockSize > 0)
        require(maxCachedBlocks > 0)
        require(prefetchBlocks >= 0)
    }

    private class PendingBlock(val future: ChunkFuture?) {
        val claimed = AtomicBoolean(future == null)
        val latch = CountDownLatch(1)
        @Volatile var bytes: ByteArray? = null
        @Volatile var error: Throwable? = null

        fun complete(data: ByteArray) {
            bytes = data
            latch.countDown()
        }

        fun fail(throwable: Throwable) {
            error = throwable
            latch.countDown()
        }
    }

    private val lock = Any()
    private val tailBlockIndex: Long? = knownSize?.takeIf { it > 0L }?.let { (it - 1L) / blockSize }
    private val pinnedBlocks = HashMap<Long, ByteArray>(2)
    private val cache = object : LinkedHashMap<Long, ByteArray>(maxCachedBlocks + 2, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?): Boolean =
            size > maxCachedBlocks
    }
    private val inFlight = HashMap<Long, PendingBlock>()
    private val asyncReader = reader as? AsyncChunkReader
    private var lastReadBlock = -1L
    private var sequentialStreak = 0
    @Volatile private var closed = false

    override fun readAtBlocking(offset: Long, target: ByteArray, targetOffset: Int, maxBytes: Int): Int {
        if (offset < 0L || maxBytes <= 0) return 0
        if (targetOffset < 0 || maxBytes > target.size - targetOffset) throw IndexOutOfBoundsException()
        knownSize?.let { if (offset >= it) return 0 }

        var total = 0
        var cursor = offset
        while (total < maxBytes) {
            knownSize?.let { if (cursor >= it) return total }
            val blockIndex = cursor / blockSize
            val blockStart = blockIndex * blockSize
            val inBlockOffset = (cursor - blockStart).toInt()
            val expectedEnd = minOf(blockSize, inBlockOffset + (maxBytes - total))
            val blockData = getBlockBlocking(blockIndex, blockStart, expectedEnd)
            if (inBlockOffset >= blockData.size) break
            val copyCount = minOf(maxBytes - total, blockData.size - inBlockOffset)
            blockData.copyInto(
                destination = target,
                destinationOffset = targetOffset + total,
                startIndex = inBlockOffset,
                endIndex = inBlockOffset + copyCount,
            )
            total += copyCount
            cursor += copyCount
            // 未读满一个完整块说明已触及当前文件尾。
            if (blockData.size < blockSize) break
        }
        return total
    }

    override suspend fun readAt(offset: Long, maxBytes: Int): ByteArray = withContext(Dispatchers.IO) {
        if (offset < 0L || maxBytes <= 0) return@withContext ByteArray(0)
        val buffer = ByteArray(maxBytes)
        val read = readAtBlocking(offset, buffer, 0, maxBytes)
        if (read <= 0) ByteArray(0) else if (read == maxBytes) buffer else buffer.copyOf(read)
    }

    private fun getBlockBlocking(blockIndex: Long, blockStart: Long, inBlockEnd: Int): ByteArray {
        // 即使服务器暂时离线，也可以消费已缓存的块。建立连接时不能持有缓存锁。
        if (asyncReader != null && synchronized(lock) {
                !closed && blockIndex !in cache && blockIndex !in pinnedBlocks && blockIndex !in inFlight
            }
        ) asyncReader.ensurePrepared()
        var pending: PendingBlock?
        var shouldFetch = false
        synchronized(lock) {
            if (closed) throw IOException("读取器已关闭")
            val sameBlock = blockIndex == lastReadBlock
            val nextBlock = lastReadBlock >= 0L && blockIndex == lastReadBlock + 1L
            val isJump = if (adaptivePrefetch) {
                lastReadBlock >= 0L && !sameBlock && !nextBlock
            } else {
                lastReadBlock >= 0L && (blockIndex < lastReadBlock || blockIndex > lastReadBlock + prefetchBlocks + 1L)
            }
            if (lastReadBlock < 0L || isJump) {
                sequentialStreak = 0
            } else if (nextBlock) {
                sequentialStreak++
            }
            val prefetchCount = effectivePrefetchCountLocked(
                coldStart = lastReadBlock < 0L,
                sameBlock = sameBlock,
                isJump = isJump,
                inBlockEnd = inBlockEnd,
            )

            (cache[blockIndex] ?: pinnedBlocks[blockIndex])?.let { cached ->
                val isSequential = sameBlock || nextBlock
                lastReadBlock = blockIndex
                if (isJump) cancelStalePrefetchLocked(blockIndex, prefetchCount)
                if (isSequential) schedulePrefetchLocked(blockIndex, prefetchCount)
                return cached
            }

            lastReadBlock = blockIndex
            if (isJump) cancelStalePrefetchLocked(blockIndex, prefetchCount)

            val existing = inFlight[blockIndex]
            if (existing != null) {
                pending = existing
                shouldFetch = existing.claimed.compareAndSet(false, true)
                schedulePrefetchLocked(blockIndex, prefetchCount)
            } else {
                val future = asyncReader?.readChunkAsync(blockStart, requestSizeFor(blockStart))
                val created = PendingBlock(future)
                created.claimed.set(true)
                inFlight[blockIndex] = created
                pending = created
                shouldFetch = true
                schedulePrefetchLocked(blockIndex, prefetchCount)
            }
        }

        val targetPending = checkNotNull(pending)
        if (!shouldFetch) {
            while (true) {
                try {
                    targetPending.latch.await()
                    break
                } catch (interrupted: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw IOException("读取被中断", interrupted)
                }
            }
            targetPending.error?.let { throw it }
            return targetPending.bytes ?: ByteArray(0)
        }

        return try {
            val data = targetPending.future?.await() ?: fetchSyncBlock(blockStart)
            if (adaptivePrefetch && knownSize != null && data.size < requestSizeFor(blockStart)) {
                // 有明确长度的媒体不能把提前返回的 EOF 缓存为正常片尾并触发连播。
                throw IOException("媒体文件长度已变化")
            }
            synchronized(lock) {
                if (inFlight[blockIndex] === targetPending) inFlight.remove(blockIndex)
                if (!closed) {
                    if (blockIndex == 0L || blockIndex == tailBlockIndex) {
                        pinnedBlocks[blockIndex] = data
                    }
                    cache[blockIndex] = data
                }
            }
            targetPending.complete(data)
            data
        } catch (error: Throwable) {
            synchronized(lock) {
                if (inFlight[blockIndex] === targetPending) inFlight.remove(blockIndex)
                cancelStalePrefetchLocked(LongRange.EMPTY)
                lastReadBlock = -1L
                sequentialStreak = 0
            }
            targetPending.fail(error)
            throw error
        }
    }

    private fun effectivePrefetchCountLocked(
        coldStart: Boolean,
        sameBlock: Boolean,
        isJump: Boolean,
        inBlockEnd: Int,
    ): Int {
        if (!adaptivePrefetch) return prefetchBlocks
        if (coldStart || isJump) return 0
        val target = when {
            sequentialStreak == 0 -> if (sameBlock && inBlockEnd >= blockSize / 2) 1 else 0
            sequentialStreak == 1 -> 1
            sequentialStreak == 2 -> 2
            sequentialStreak == 3 -> 4
            else -> prefetchBlocks
        }
        return minOf(target, prefetchBlocks)
    }

    private fun schedulePrefetchLocked(currentBlock: Long, countLimit: Int) {
        val reader = asyncReader ?: return
        if (closed || countLimit <= 0) return
        val maxLookahead = maxCachedBlocks - 1
        val count = minOf(countLimit, maxLookahead)
        for (step in 1..count) {
            val nextIndex = currentBlock + step
            val nextStart = nextIndex * blockSize
            if (knownSize != null && nextStart >= knownSize) break
            if (cache.containsKey(nextIndex) || pinnedBlocks.containsKey(nextIndex) || inFlight.containsKey(nextIndex)) continue
            val future = reader.readChunkAsync(nextStart, requestSizeFor(nextStart)) ?: break
            inFlight[nextIndex] = PendingBlock(future)
        }
    }

    private fun cancelStalePrefetchLocked(targetBlock: Long, keepDepth: Int) =
        cancelStalePrefetchLocked(targetBlock..(targetBlock + keepDepth))

    private fun cancelStalePrefetchLocked(keepRange: LongRange) {
        val iterator = inFlight.entries.iterator()
        while (iterator.hasNext()) {
            val (index, block) = iterator.next()
            if (index !in keepRange && block.claimed.compareAndSet(false, true)) {
                iterator.remove()
                runCatching { block.future?.cancel() }
                block.fail(IOException("预读已取消"))
            }
        }
    }

    private fun requestSizeFor(blockStart: Long): Int =
        knownSize?.let { minOf(blockSize.toLong(), (it - blockStart).coerceAtLeast(1L)).toInt() } ?: blockSize

    private fun fetchSyncBlock(blockStart: Long): ByteArray {
        val requested = requestSizeFor(blockStart)
        val buffer = ByteArray(requested)
        var total = 0
        while (total < requested) {
            val read = reader.readAtBlocking(blockStart + total, buffer, total, requested - total)
            if (read <= 0) break
            total += read
        }
        return if (total == requested) buffer else buffer.copyOf(total)
    }

    override fun close() {
        val pendingToCancel: List<PendingBlock>
        synchronized(lock) {
            if (closed) return
            closed = true
            pendingToCancel = inFlight.values.toList()
            inFlight.clear()
            cache.clear()
            pinnedBlocks.clear()
        }
        pendingToCancel.forEach { block ->
            runCatching { block.future?.cancel() }
            block.fail(IOException("读取器已关闭"))
        }
        runCatching { reader.close() }
    }

    companion object {
        const val STREAMING_BLOCK_BYTES = 512 * 1024
        const val STREAMING_CACHED_BLOCKS = 16
        const val STREAMING_PREFETCH_BLOCKS = 6

        const val METADATA_BLOCK_BYTES = 64 * 1024
        const val METADATA_CACHED_BLOCKS = 12
        const val METADATA_PREFETCH_BLOCKS = 1

        fun forStreaming(reader: RandomAccessReader, knownSize: Long? = null): BufferedRandomAccessReader =
            BufferedRandomAccessReader(
                reader = reader,
                blockSize = STREAMING_BLOCK_BYTES,
                maxCachedBlocks = STREAMING_CACHED_BLOCKS,
                prefetchBlocks = STREAMING_PREFETCH_BLOCKS,
                knownSize = knownSize,
                adaptivePrefetch = true,
            )

        fun forMetadata(reader: RandomAccessReader, knownSize: Long? = null): BufferedRandomAccessReader =
            BufferedRandomAccessReader(
                reader = reader,
                blockSize = METADATA_BLOCK_BYTES,
                maxCachedBlocks = METADATA_CACHED_BLOCKS,
                prefetchBlocks = METADATA_PREFETCH_BLOCKS,
                knownSize = knownSize,
            )
    }
}
