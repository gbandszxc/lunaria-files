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
    private val cache = object : LinkedHashMap<Long, ByteArray>(maxCachedBlocks + 2, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?): Boolean =
            size > maxCachedBlocks
    }
    private val inFlight = HashMap<Long, PendingBlock>()
    private val asyncReader = reader as? AsyncChunkReader
    private var lastReadBlock = -1L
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
            val blockData = getBlockBlocking(blockIndex, blockStart)
            val inBlockOffset = (cursor - blockStart).toInt()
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

    private fun getBlockBlocking(blockIndex: Long, blockStart: Long): ByteArray {
        asyncReader?.ensurePrepared()
        var pending: PendingBlock?
        var shouldFetch = false
        synchronized(lock) {
            if (closed) throw IOException("读取器已关闭")
            cache[blockIndex]?.let { cached ->
                val isSequential = blockIndex == lastReadBlock || blockIndex == lastReadBlock + 1L
                lastReadBlock = blockIndex
                if (isSequential) schedulePrefetchLocked(blockIndex)
                return cached
            }

            val isJump = lastReadBlock >= 0L && (blockIndex < lastReadBlock || blockIndex > lastReadBlock + prefetchBlocks + 1L)
            lastReadBlock = blockIndex
            if (isJump) cancelStalePrefetchLocked(blockIndex)

            val existing = inFlight[blockIndex]
            if (existing != null) {
                pending = existing
                shouldFetch = existing.claimed.compareAndSet(false, true)
                schedulePrefetchLocked(blockIndex)
            } else {
                val future = asyncReader?.readChunkAsync(blockStart, requestSizeFor(blockStart))
                val created = PendingBlock(future)
                created.claimed.set(true)
                inFlight[blockIndex] = created
                pending = created
                shouldFetch = true
                schedulePrefetchLocked(blockIndex)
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
            synchronized(lock) {
                if (inFlight[blockIndex] === targetPending) inFlight.remove(blockIndex)
                if (!closed) cache[blockIndex] = data
            }
            targetPending.complete(data)
            data
        } catch (error: Throwable) {
            synchronized(lock) {
                if (inFlight[blockIndex] === targetPending) inFlight.remove(blockIndex)
            }
            targetPending.fail(error)
            throw error
        }
    }

    private fun schedulePrefetchLocked(currentBlock: Long) {
        val reader = asyncReader ?: return
        if (closed || prefetchBlocks <= 0) return
        val maxLookahead = maxCachedBlocks - 1
        val count = minOf(prefetchBlocks, maxLookahead)
        for (step in 1..count) {
            val nextIndex = currentBlock + step
            val nextStart = nextIndex * blockSize
            if (knownSize != null && nextStart >= knownSize) break
            if (cache.containsKey(nextIndex) || inFlight.containsKey(nextIndex)) continue
            val future = reader.readChunkAsync(nextStart, requestSizeFor(nextStart)) ?: break
            inFlight[nextIndex] = PendingBlock(future)
        }
    }

    private fun cancelStalePrefetchLocked(targetBlock: Long) {
        val keepRange = targetBlock..(targetBlock + prefetchBlocks)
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
        }
        pendingToCancel.forEach { block ->
            runCatching { block.future?.cancel() }
            block.fail(IOException("读取器已关闭"))
        }
        runCatching { reader.close() }
    }

    companion object {
        const val STREAMING_BLOCK_BYTES = 512 * 1024
        const val STREAMING_CACHED_BLOCKS = 8
        const val STREAMING_PREFETCH_BLOCKS = 4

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
