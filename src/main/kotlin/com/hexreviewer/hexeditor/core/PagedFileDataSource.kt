package com.hexreviewer.hexeditor.core

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * 64-bit random-access [BinaryDataSource] backed by [FileChannel] and an [AdaptiveChunkCache].
 * Uses FileChannel positioned reads rather than long-lived memory mappings to avoid Windows file locking
 * and JVM InternalError crashes when files are externally truncated or replaced.
 */
class PagedFileDataSource(
    private val path: Path,
    private val cache: AdaptiveChunkCache = AdaptiveChunkCache()
) : BinaryDataSource {

    private val lock = ReentrantLock()
    private var channel: FileChannel? = null
    private var cachedSize: Long = 0L
    private var cachedModStamp: Long = 0L
    private var cachedReadOnly: Boolean = false
    private var cachedReadOnlyReason: String? = null

    init {
        openChannelLocked()
    }

    override val size: Long
        get() = lock.withLock { cachedSize }

    override val isReadOnly: Boolean
        get() = lock.withLock { cachedReadOnly }

    override val readOnlyReason: String?
        get() = lock.withLock { cachedReadOnlyReason }

    override val modificationStamp: Long
        get() = lock.withLock { cachedModStamp }

    override val sourcePath: Path
        get() = path

    override fun read(offset: Long, dest: ByteArray, destOffset: Int, length: Int): Int {
        if (offset < 0L || length <= 0 || destOffset < 0 || destOffset + length > dest.size) return 0
        val fileSize = size
        if (offset >= fileSize) return 0

        val toRead = minOf(length.toLong(), fileSize - offset).toInt()
        var remaining = toRead
        var currentOffset = offset
        var currentDest = destOffset

        while (remaining > 0) {
            val chunkIdx = currentOffset / cache.chunkSize
            val inChunkOffset = (currentOffset % cache.chunkSize).toInt()
            val chunkData = getOrLoadChunk(chunkIdx) ?: break
            val available = (chunkData.size - inChunkOffset).coerceAtLeast(0)
            if (available == 0) break
            val copyLen = minOf(remaining, available)
            System.arraycopy(chunkData, inChunkOffset, dest, currentDest, copyLen)
            currentOffset += copyLen
            currentDest += copyLen
            remaining -= copyLen
        }
        return toRead - remaining
    }

    override fun readUncached(offset: Long, dest: ByteArray, destOffset: Int, length: Int): Int {
        if (offset < 0L || length <= 0 || destOffset < 0 || destOffset + length > dest.size) return 0
        return lock.withLock {
            val ch = ensureChannelLocked() ?: return@withLock 0
            if (offset >= cachedSize) return@withLock 0
            val toRead = minOf(length.toLong(), cachedSize - offset).toInt()
            val buf = ByteBuffer.wrap(dest, destOffset, toRead)
            var pos = offset
            var total = 0
            try {
                while (buf.hasRemaining()) {
                    val n = ch.read(buf, pos)
                    if (n <= 0) break
                    pos += n
                    total += n
                }
            } catch (_: IOException) {
                // External truncation or transient read failure; return bytes read so far cleanly.
            }
            total
        }
    }

    override fun prefetchAround(offset: Long, direction: Int) {
        val fileSize = size
        if (offset < 0L || offset >= fileSize) return
        val baseChunk = offset / cache.chunkSize
        val count = cache.prefetchCount()
        val dir = if (direction < 0) -1 else 1
        for (step in 1..count) {
            val targetChunk = baseChunk + step * dir
            val targetOffset = targetChunk * cache.chunkSize
            if (targetOffset < 0L || targetOffset >= fileSize) break
            if (!cache.contains(targetChunk)) {
                getOrLoadChunk(targetChunk)
            }
        }
    }

    override fun releaseHandles() {
        lock.withLock {
            closeChannelLocked()
        }
    }

    override fun reload() {
        lock.withLock {
            closeChannelLocked()
            cache.clear()
            openChannelLocked()
        }
    }

    override fun hasExternalModification(): Boolean {
        return try {
            if (!Files.exists(path)) return true
            val currentSize = Files.size(path)
            val currentMtime = Files.getLastModifiedTime(path).toMillis()
            lock.withLock {
                currentSize != cachedSize || currentMtime != cachedModStamp
            }
        } catch (_: IOException) {
            false
        }
    }

    override fun trimCaches() {
        cache.shrinkForMemoryPressure()
    }

    override fun close() {
        lock.withLock {
            closeChannelLocked()
            cache.clear()
        }
    }

    private fun getOrLoadChunk(chunkIndex: Long): ByteArray? {
        cache.get(chunkIndex)?.let { return it }
        val loaded = loadChunkFromChannel(chunkIndex) ?: return null
        cache.put(chunkIndex, loaded)
        return loaded
    }

    private fun loadChunkFromChannel(chunkIndex: Long): ByteArray? = lock.withLock {
        val ch = ensureChannelLocked() ?: return@withLock null
        val startOffset = chunkIndex * cache.chunkSize
        if (startOffset >= cachedSize || startOffset < 0L) return@withLock null
        val len = minOf(cache.chunkSize.toLong(), cachedSize - startOffset).toInt()
        val data = ByteArray(len)
        val buf = ByteBuffer.wrap(data)
        var pos = startOffset
        var total = 0
        try {
            while (buf.hasRemaining()) {
                val n = ch.read(buf, pos)
                if (n <= 0) break
                pos += n
                total += n
            }
        } catch (_: IOException) {
            // File may have been truncated externally; surface whatever bytes were read.
        }
        if (total == len) data else data.copyOf(total)
    }

    private fun ensureChannelLocked(): FileChannel? {
        val existing = channel
        if (existing != null && existing.isOpen) return existing
        return try {
            val ch = FileChannel.open(path, StandardOpenOption.READ)
            channel = ch
            ch
        } catch (e: IOException) {
            cachedReadOnly = true
            cachedReadOnlyReason = e.message ?: "Unable to open file channel"
            null
        }
    }

    private fun openChannelLocked() {
        try {
            val ch = FileChannel.open(path, StandardOpenOption.READ)
            channel = ch
            cachedSize = ch.size()
            cachedModStamp = Files.getLastModifiedTime(path).toMillis()
            val writable = try {
                Files.isWritable(path)
            } catch (_: Exception) {
                false
            }
            cachedReadOnly = !writable
            cachedReadOnlyReason = if (writable) null else "File is read-only or protected by OS permissions"
            cache.adaptToFileSizeAndHeap(cachedSize)
        } catch (e: SecurityException) {
            cachedReadOnly = true
            cachedReadOnlyReason = e.message ?: "Access denied"
            cachedSize = runCatching { Files.size(path) }.getOrDefault(0L)
        } catch (e: IOException) {
            cachedReadOnly = true
            cachedReadOnlyReason = e.message ?: "Cannot open file for reading"
            cachedSize = runCatching { Files.size(path) }.getOrDefault(0L)
        }
    }

    private fun closeChannelLocked() {
        try {
            channel?.close()
        } catch (_: IOException) {
        } finally {
            channel = null
        }
    }
}
