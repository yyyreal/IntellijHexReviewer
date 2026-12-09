package com.hexreviewer.hexeditor.core

import java.io.Closeable
import java.nio.file.Path

/**
 * Abstraction for random-access and streaming reads over a binary backing store (local file or virtual file).
 * Implementations must safely handle 64-bit offsets for multi-GB files and support deterministic Windows handle release.
 */
interface BinaryDataSource : Closeable {
    val size: Long
    val isReadOnly: Boolean
    val readOnlyReason: String?
    val modificationStamp: Long
    val sourcePath: Path?

    /**
     * Reads up to [length] bytes starting at [offset] into [dest] at [destOffset].
     * Returns number of bytes actually read, or 0 if [offset] >= [size].
     */
    fun read(offset: Long, dest: ByteArray, destOffset: Int, length: Int): Int

    /**
     * Streaming uncached read intended for background search and string scans so viewport LRU cache is not polluted.
     */
    fun readUncached(offset: Long, dest: ByteArray, destOffset: Int, length: Int): Int =
        read(offset, dest, destOffset, length)

    fun readByte(offset: Long): Int {
        if (offset < 0L || offset >= size) return -1
        val buf = ByteArray(1)
        val n = read(offset, buf, 0, 1)
        return if (n == 1) buf[0].toInt() and 0xFF else -1
    }

    /**
     * Releases OS file handles (important on Windows prior to atomic file replacement).
     */
    fun releaseHandles() {}

    /**
     * Reloads metadata and handles after a save or external modification.
     */
    fun reload() {}

    /**
     * Checks whether the underlying disk file changed externally compared to [modificationStamp] / size.
     */
    fun hasExternalModification(): Boolean = false

    /**
     * Hint to prefetch adjacent chunks for smooth sequential scrolling.
     */
    fun prefetchAround(offset: Long, direction: Int = 1) {}

    /**
     * Responds to IDE / JVM memory pressure by trimming caches.
     */
    fun trimCaches() {}
}

/**
 * In-memory [BinaryDataSource] useful for unit tests, empty files, and virtual/non-local VirtualFiles.
 */
class InMemoryBinaryDataSource(
    private var bytes: ByteArray,
    override val isReadOnly: Boolean = false,
    override val readOnlyReason: String? = null
) : BinaryDataSource {
    override val size: Long get() = bytes.size.toLong()
    override val modificationStamp: Long get() = 0L
    override val sourcePath: Path? get() = null

    override fun read(offset: Long, dest: ByteArray, destOffset: Int, length: Int): Int {
        if (offset < 0L || offset >= bytes.size || length <= 0) return 0
        val start = offset.toInt()
        val count = minOf(length, bytes.size - start, dest.size - destOffset)
        if (count <= 0) return 0
        System.arraycopy(bytes, start, dest, destOffset, count)
        return count
    }

    override fun close() {}
}
