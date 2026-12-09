package com.hexreviewer.hexeditor.core

import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Adaptive LRU chunk cache for large-file viewport reads.
 * Adjusts cache capacity based on file size, detected navigation pattern (sequential vs random),
 * and JVM heap availability.
 */
class AdaptiveChunkCache(
    val chunkSize: Int = DEFAULT_CHUNK_SIZE,
    initialMaxChunks: Int = DEFAULT_MAX_CHUNKS
) {
    enum class AccessPattern { SEQUENTIAL, RANDOM }

    private val lock = ReentrantLock()
    private var maxChunks: Int = initialMaxChunks.coerceAtLeast(8)
    private var lastChunkIndex: Long = -1L
    private var sequentialHits: Int = 0
    private var pattern: AccessPattern = AccessPattern.RANDOM

    private val map = object : LinkedHashMap<Long, ByteArray>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?): Boolean {
            return size > maxChunks
        }
    }

    fun get(chunkIndex: Long): ByteArray? = lock.withLock {
        recordAccess(chunkIndex)
        map[chunkIndex]
    }

    fun put(chunkIndex: Long, data: ByteArray) = lock.withLock {
        map[chunkIndex] = data
    }

    fun contains(chunkIndex: Long): Boolean = lock.withLock {
        map.containsKey(chunkIndex)
    }

    fun currentPattern(): AccessPattern = lock.withLock { pattern }

    fun prefetchCount(): Int = lock.withLock {
        if (pattern == AccessPattern.SEQUENTIAL) 3 else 1
    }

    fun adaptToFileSizeAndHeap(fileSize: Long) = lock.withLock {
        val rt = Runtime.getRuntime()
        val maxMem = rt.maxMemory()
        val usedMem = rt.totalMemory() - rt.freeMemory()
        val freeRatio = 1.0 - (usedMem.toDouble() / maxMem.coerceAtLeast(1L))

        val baseChunks = when {
            fileSize < 16L * 1024 * 1024 -> 64      // 4 MB
            fileSize < 256L * 1024 * 1024 -> 128    // 8 MB
            else -> 256                              // 16 MB
        }
        maxChunks = when {
            freeRatio < 0.15 -> 16
            freeRatio < 0.30 -> (baseChunks / 2).coerceAtLeast(24)
            else -> baseChunks
        }
        trimToMaxLocked()
    }

    fun shrinkForMemoryPressure() = lock.withLock {
        maxChunks = (maxChunks / 4).coerceAtLeast(8)
        trimToMaxLocked()
    }

    fun clear() = lock.withLock {
        map.clear()
        lastChunkIndex = -1L
        sequentialHits = 0
        pattern = AccessPattern.RANDOM
    }

    fun size(): Int = lock.withLock { map.size }

    private fun recordAccess(chunkIndex: Long) {
        if (lastChunkIndex >= 0 && (chunkIndex == lastChunkIndex + 1 || chunkIndex == lastChunkIndex - 1)) {
            sequentialHits = (sequentialHits + 1).coerceAtMost(10)
            if (sequentialHits >= 3) {
                pattern = AccessPattern.SEQUENTIAL
            }
        } else if (chunkIndex != lastChunkIndex) {
            sequentialHits = (sequentialHits - 2).coerceAtLeast(0)
            if (sequentialHits == 0) {
                pattern = AccessPattern.RANDOM
            }
        }
        lastChunkIndex = chunkIndex
    }

    private fun trimToMaxLocked() {
        val it = map.entries.iterator()
        while (map.size > maxChunks && it.hasNext()) {
            it.next()
            it.remove()
        }
    }

    companion object {
        const val DEFAULT_CHUNK_SIZE = 65_536 // 64 KB
        const val DEFAULT_MAX_CHUNKS = 128    // 8 MB
    }
}
