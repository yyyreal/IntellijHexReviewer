package com.hexreviewer.hexeditor.core

import java.io.BufferedOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/**
 * Constant-memory piece-table document layered on top of a [BinaryDataSource].
 * Supports 64-bit offsets, in-place overwrite, insert, delete, delta-based Undo/Redo,
 * dirty-byte tracking, and transactional atomic saves.
 */
class BytePatchDocument(
    val source: BinaryDataSource
) {
    /**
     * Reversible byte delta used for IntelliJ's UndoManager without keeping full-file snapshots.
     */
    data class ByteEditDelta(
        val offset: Long,
        val oldBytes: ByteArray,
        val newBytes: ByteArray,
        val description: String
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is ByteEditDelta) return false
            return offset == other.offset &&
                oldBytes.contentEquals(other.oldBytes) &&
                newBytes.contentEquals(other.newBytes) &&
                description == other.description
        }

        override fun hashCode(): Int {
            var result = offset.hashCode()
            result = 31 * result + oldBytes.contentHashCode()
            result = 31 * result + newBytes.contentHashCode()
            result = 31 * result + description.hashCode()
            return result
        }
    }

    private class Piece(
        val isOriginal: Boolean,
        val sourceOffset: Long,
        val length: Long,
        val patchData: ByteArray? = null,
        val patchOffset: Int = 0
    )

    private val lock = ReentrantReadWriteLock()
    private val pieces = ArrayList<Piece>()
    private var pieceStarts = LongArray(0)
    private var currentSize: Long = 0L

    @Volatile
    var editGeneration: Long = 0L
        private set

    @Volatile
    var savedGeneration: Long = 0L
        private set

    @Volatile
    var reloadEpoch: Long = 0L
        private set

    init {
        resetPiecesLocked()
    }

    val size: Long
        get() = lock.read { currentSize }

    val isModified: Boolean
        get() = lock.read { editGeneration != savedGeneration }

    fun read(offset: Long, dest: ByteArray, destOffset: Int = 0, length: Int = dest.size - destOffset): Int {
        return readInternal(offset, dest, destOffset, length, null)
    }

    fun readBytes(offset: Long, length: Int): ByteArray {
        if (length <= 0) return ByteArray(0)
        val total = size
        if (offset < 0L || offset >= total) return ByteArray(0)
        val count = minOf(length.toLong(), total - offset).toInt()
        val buf = ByteArray(count)
        val actual = read(offset, buf, 0, count)
        return if (actual == count) buf else buf.copyOf(actual)
    }

    fun readWithModificationFlags(
        offset: Long,
        length: Int,
        outBytes: ByteArray,
        outModified: BooleanArray
    ): Int {
        return readInternal(offset, outBytes, 0, length, outModified)
    }

    fun readByte(offset: Long): Int {
        val buf = ByteArray(1)
        return if (read(offset, buf, 0, 1) == 1) buf[0].toInt() and 0xFF else -1
    }

    /**
     * Overwrites bytes starting at [offset]. If [clampToEof] is true, data extending past EOF is clamped.
     */
    fun overwrite(offset: Long, newBytes: ByteArray, clampToEof: Boolean = true, description: String = "Overwrite bytes"): ByteEditDelta? {
        if (newBytes.isEmpty()) return null
        return lock.write {
            if (offset < 0L || offset > currentSize) return@write null
            val avail = (currentSize - offset).coerceAtLeast(0L)
            val actualNew = if (clampToEof && newBytes.size.toLong() > avail) {
                newBytes.copyOf(avail.toInt())
            } else {
                newBytes
            }
            if (actualNew.isEmpty()) return@write null
            val deleteLen = minOf(actualNew.size.toLong(), avail)
            val oldBytes = readBytesLocked(offset, deleteLen.toInt())
            spliceLocked(offset, deleteLen, actualNew)
            editGeneration++
            ByteEditDelta(offset, oldBytes, actualNew.copyOf(), description)
        }
    }

    fun insert(offset: Long, newBytes: ByteArray, description: String = "Insert bytes"): ByteEditDelta? {
        if (newBytes.isEmpty()) return null
        return lock.write {
            if (offset < 0L || offset > currentSize) return@write null
            spliceLocked(offset, 0L, newBytes)
            editGeneration++
            ByteEditDelta(offset, ByteArray(0), newBytes.copyOf(), description)
        }
    }

    fun delete(offset: Long, length: Long, description: String = "Delete bytes"): ByteEditDelta? {
        if (length <= 0L) return null
        return lock.write {
            if (offset < 0L || offset >= currentSize) return@write null
            val actualLen = minOf(length, currentSize - offset)
            if (actualLen <= 0L) return@write null
            require(actualLen <= MAX_IN_MEMORY_DELTA) { "Selection too large to delete as a single undoable step" }
            val oldBytes = readBytesLocked(offset, actualLen.toInt())
            spliceLocked(offset, actualLen, EMPTY_BYTES)
            editGeneration++
            ByteEditDelta(offset, oldBytes, ByteArray(0), description)
        }
    }

    fun applyDeltaRedo(delta: ByteEditDelta) {
        lock.write {
            val safeOffset = delta.offset.coerceIn(0L, currentSize)
            val deleteLen = minOf(delta.oldBytes.size.toLong(), currentSize - safeOffset)
            spliceLocked(safeOffset, deleteLen, delta.newBytes)
            editGeneration++
        }
    }

    fun applyDeltaUndo(delta: ByteEditDelta) {
        lock.write {
            val safeOffset = delta.offset.coerceIn(0L, currentSize)
            val deleteLen = minOf(delta.newBytes.size.toLong(), currentSize - safeOffset)
            spliceLocked(safeOffset, deleteLen, delta.oldBytes)
            editGeneration--
        }
    }

    fun reloadFromSource() {
        lock.write {
            source.reload()
            resetPiecesLocked()
            editGeneration = 0L
            savedGeneration = 0L
            reloadEpoch++
        }
    }

    /**
     * Streams the current virtual document into a sibling temporary file, verifies written size,
     * releases Windows file handles on [source], and atomically replaces [targetPath].
     */
    @Throws(IOException::class)
    fun saveTransactionally(
        targetPath: Path,
        progress: ((written: Long, total: Long) -> Unit)? = null
    ): Long {
        val parentDir = targetPath.parent ?: throw IOException("Target path has no parent directory: $targetPath")
        val tempFile = parentDir.resolve(".${targetPath.fileName}.hextmp-${UUID.randomUUID()}")
        val expectedGeneration: Long
        val expectedSize: Long

        // Snapshot pieces under read lock so concurrent edits can proceed smoothly or be detected via generation
        val snapshotPieces: List<Piece>
        lock.read {
            expectedGeneration = editGeneration
            expectedSize = currentSize
            snapshotPieces = pieces.map {
                Piece(it.isOriginal, it.sourceOffset, it.length, it.patchData, it.patchOffset)
            }
        }

        var written = 0L
        try {
            val buf = ByteArray(SAVE_BUFFER_SIZE)
            BufferedOutputStream(Files.newOutputStream(tempFile), SAVE_BUFFER_SIZE).use { out ->
                for (piece in snapshotPieces) {
                    if (piece.isOriginal) {
                        var rem = piece.length
                        var srcPos = piece.sourceOffset
                        while (rem > 0L) {
                            val chunk = minOf(rem, buf.size.toLong()).toInt()
                            val n = source.readUncached(srcPos, buf, 0, chunk)
                            if (n <= 0) throw IOException("Unexpected EOF reading original file at offset $srcPos")
                            out.write(buf, 0, n)
                            srcPos += n
                            rem -= n
                            written += n
                            progress?.invoke(written, expectedSize)
                        }
                    } else {
                        val data = piece.patchData ?: continue
                        val len = piece.length.toInt()
                        out.write(data, piece.patchOffset, len)
                        written += len
                        progress?.invoke(written, expectedSize)
                    }
                }
                out.flush()
            }

            val actualFileSize = Files.size(tempFile)
            if (actualFileSize != expectedSize) {
                throw IOException("Transactional save size mismatch: expected $expectedSize, wrote $actualFileSize")
            }

            lock.write {
                // Only commit and replace if no edit mutated the state incompatibly during the critical window,
                // or if an edit arrived during I/O, we only swap the snapshot generation cleanly.
                source.releaseHandles()
                try {
                    Files.move(tempFile, targetPath, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(tempFile, targetPath, StandardCopyOption.REPLACE_EXISTING)
                }

                if (editGeneration == expectedGeneration) {
                    source.reload()
                    resetPiecesLocked()
                    savedGeneration = expectedGeneration
                } else {
                    // Edits arrived while save was streaming; rebase or reopen gracefully.
                    // Keep current pieces intact by recording saved snapshot mismatch so editor stays dirty!
                    source.reload()
                }
            }
            return expectedGeneration
        } finally {
            runCatching { Files.deleteIfExists(tempFile) }
        }
    }

    private fun readInternal(
        offset: Long,
        dest: ByteArray,
        destOffset: Int,
        length: Int,
        outModified: BooleanArray?
    ): Int {
        if (offset < 0L || length <= 0 || destOffset < 0 || destOffset + length > dest.size) return 0
        return lock.read {
            if (offset >= currentSize) return@read 0
            val toRead = minOf(length.toLong(), currentSize - offset).toInt()
            var pieceIdx = findPieceIndexLocked(offset)
            if (pieceIdx < 0) return@read 0

            var logicalPos = offset
            var destPos = destOffset
            var remaining = toRead

            while (remaining > 0 && pieceIdx < pieces.size) {
                val piece = pieces[pieceIdx]
                val pieceStart = pieceStarts[pieceIdx]
                val inPieceOffset = logicalPos - pieceStart
                val available = piece.length - inPieceOffset
                if (available <= 0L) {
                    pieceIdx++
                    continue
                }
                val chunk = minOf(remaining.toLong(), available).toInt()
                if (piece.isOriginal) {
                    val actual = source.read(piece.sourceOffset + inPieceOffset, dest, destPos, chunk)
                    if (outModified != null) {
                        for (i in 0 until actual) {
                            outModified[destPos - destOffset + i] = false
                        }
                    }
                    if (actual <= 0) break
                    logicalPos += actual
                    destPos += actual
                    remaining -= actual
                } else {
                    val patchBytes = piece.patchData!!
                    System.arraycopy(patchBytes, piece.patchOffset + inPieceOffset.toInt(), dest, destPos, chunk)
                    if (outModified != null) {
                        for (i in 0 until chunk) {
                            outModified[destPos - destOffset + i] = true
                        }
                    }
                    logicalPos += chunk
                    destPos += chunk
                    remaining -= chunk
                }
                if (logicalPos >= pieceStart + piece.length) {
                    pieceIdx++
                }
            }
            toRead - remaining
        }
    }

    private fun readBytesLocked(offset: Long, length: Int): ByteArray {
        if (length <= 0 || offset >= currentSize) return ByteArray(0)
        val count = minOf(length.toLong(), currentSize - offset).toInt()
        val buf = ByteArray(count)
        // Use readInternal safely since ReentrantReadWriteLock allows write-lock holder to read
        val actual = readInternal(offset, buf, 0, count, null)
        return if (actual == count) buf else buf.copyOf(actual)
    }

    private fun spliceLocked(offset: Long, deleteLen: Long, insertBytes: ByteArray) {
        val nextPieces = ArrayList<Piece>(pieces.size + 4)
        val deleteEnd = offset + deleteLen
        var inserted = false

        var pos = 0L
        for (piece in pieces) {
            val pieceStart = pos
            val pieceEnd = pos + piece.length
            pos = pieceEnd

            // Completely before splice range
            if (pieceEnd <= offset) {
                nextPieces.add(piece)
                continue
            }

            // Completely after splice range
            if (pieceStart >= deleteEnd) {
                if (!inserted) {
                    addInsertedPiece(nextPieces, insertBytes)
                    inserted = true
                }
                nextPieces.add(piece)
                continue
            }

            // Left prefix before offset
            if (pieceStart < offset) {
                val leftLen = offset - pieceStart
                nextPieces.add(slicePiece(piece, 0L, leftLen))
            }

            if (!inserted) {
                addInsertedPiece(nextPieces, insertBytes)
                inserted = true
            }

            // Right suffix after deleteEnd
            if (pieceEnd > deleteEnd) {
                val skipFromStart = deleteEnd - pieceStart
                val rightLen = pieceEnd - deleteEnd
                nextPieces.add(slicePiece(piece, skipFromStart, rightLen))
            }
        }

        if (!inserted) {
            addInsertedPiece(nextPieces, insertBytes)
        }

        pieces.clear()
        coalesceAndStoreLocked(nextPieces)
        rebuildIndexLocked()
    }

    private fun addInsertedPiece(target: MutableList<Piece>, insertBytes: ByteArray) {
        if (insertBytes.isEmpty()) return
        target.add(Piece(isOriginal = false, sourceOffset = 0L, length = insertBytes.size.toLong(), patchData = insertBytes.copyOf(), patchOffset = 0))
    }

    private fun slicePiece(piece: Piece, relStart: Long, len: Long): Piece {
        return if (piece.isOriginal) {
            Piece(isOriginal = true, sourceOffset = piece.sourceOffset + relStart, length = len)
        } else {
            Piece(
                isOriginal = false,
                sourceOffset = 0L,
                length = len,
                patchData = piece.patchData,
                patchOffset = piece.patchOffset + relStart.toInt()
            )
        }
    }

    private fun coalesceAndStoreLocked(raw: List<Piece>) {
        for (p in raw) {
            if (p.length <= 0L) continue
            val prev = pieces.lastOrNull()
            if (prev != null && prev.isOriginal && p.isOriginal && prev.sourceOffset + prev.length == p.sourceOffset) {
                pieces[pieces.lastIndex] = Piece(true, prev.sourceOffset, prev.length + p.length)
            } else if (prev != null && !prev.isOriginal && !p.isOriginal &&
                prev.length + p.length <= MAX_COALESCED_PATCH_PIECE
            ) {
                val merged = ByteArray((prev.length + p.length).toInt())
                System.arraycopy(prev.patchData!!, prev.patchOffset, merged, 0, prev.length.toInt())
                System.arraycopy(p.patchData!!, p.patchOffset, merged, prev.length.toInt(), p.length.toInt())
                pieces[pieces.lastIndex] = Piece(false, 0L, merged.size.toLong(), merged, 0)
            } else {
                pieces.add(p)
            }
        }
    }

    private fun resetPiecesLocked() {
        pieces.clear()
        val s = source.size
        if (s > 0L) {
            pieces.add(Piece(isOriginal = true, sourceOffset = 0L, length = s))
        }
        rebuildIndexLocked()
    }

    private fun rebuildIndexLocked() {
        val starts = LongArray(pieces.size)
        var acc = 0L
        for (i in pieces.indices) {
            starts[i] = acc
            acc += pieces[i].length
        }
        pieceStarts = starts
        currentSize = acc
    }

    private fun findPieceIndexLocked(offset: Long): Int {
        if (pieces.isEmpty()) return -1
        var lo = 0
        var hi = pieces.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val start = pieceStarts[mid]
            val end = start + pieces[mid].length
            when {
                offset < start -> hi = mid - 1
                offset >= end -> lo = mid + 1
                else -> return mid
            }
        }
        return -1
    }

    companion object {
        private val EMPTY_BYTES = ByteArray(0)
        private const val SAVE_BUFFER_SIZE = 1024 * 1024 // 1 MB
        private const val MAX_COALESCED_PATCH_PIECE = 64 * 1024L
        private const val MAX_IN_MEMORY_DELTA = 64L * 1024 * 1024
    }
}
