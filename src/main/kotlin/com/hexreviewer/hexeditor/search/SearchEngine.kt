package com.hexreviewer.hexeditor.search

import com.hexreviewer.hexeditor.core.BytePatchDocument
import java.util.concurrent.atomic.AtomicBoolean

data class SearchMatch(
    val offset: Long,
    val length: Int
)

/**
 * Streaming chunked binary search engine supporting Boyer-Moore-Horspool for exact patterns,
 * masked wildcard searches, and case-insensitive text searches across multi-GB files.
 */
object SearchEngine {

    private const val CHUNK_SIZE = 2 * 1024 * 1024 // 2 MB streaming buffer
    const val DEFAULT_MAX_MATCHES = 100_000

    fun searchAll(
        document: BytePatchDocument,
        pattern: CompiledPattern,
        cancelled: AtomicBoolean,
        maxMatches: Int = DEFAULT_MAX_MATCHES,
        onBatch: ((matches: List<SearchMatch>, progress: Double) -> Unit)? = null
    ): List<SearchMatch> {
        val totalSize = document.size
        val patLen = pattern.length
        if (patLen <= 0 || totalSize < patLen) {
            onBatch?.invoke(emptyList(), 1.0)
            return emptyList()
        }

        val overlap = (patLen - 1).coerceAtLeast(0)
        val buf = ByteArray(CHUNK_SIZE + overlap)
        val allMatches = ArrayList<SearchMatch>(256)
        val batch = ArrayList<SearchMatch>(64)

        var filePos = 0L
        var carryLen = 0
        var lastReportTime = System.nanoTime()

        while (filePos < totalSize && !cancelled.get()) {
            val readLen = minOf(CHUNK_SIZE.toLong(), totalSize - filePos).toInt()
            val actual = document.read(filePos, buf, carryLen, readLen)
            if (actual <= 0) break

            val validLen = carryLen + actual
            val chunkBaseOffset = filePos - carryLen
            val limit = validLen - patLen

            if (limit >= 0) {
                scanBuffer(pattern, buf, limit, chunkBaseOffset, maxMatches - allMatches.size, batch, allMatches)
            }

            if (allMatches.size >= maxMatches) {
                if (batch.isNotEmpty()) {
                    onBatch?.invoke(ArrayList(batch), 1.0)
                    batch.clear()
                }
                break
            }

            val now = System.nanoTime()
            if (batch.isNotEmpty() || now - lastReportTime > 80_000_000L) {
                val progress = ((filePos + actual).toDouble() / totalSize.toDouble()).coerceIn(0.0, 1.0)
                onBatch?.invoke(ArrayList(batch), progress)
                batch.clear()
                lastReportTime = now
            }

            filePos += actual
            if (filePos < totalSize && overlap > 0 && validLen >= overlap) {
                System.arraycopy(buf, validLen - overlap, buf, 0, overlap)
                carryLen = overlap
            } else {
                carryLen = 0
            }
        }

        if (batch.isNotEmpty()) {
            onBatch?.invoke(ArrayList(batch), 1.0)
        } else if (!cancelled.get()) {
            onBatch?.invoke(emptyList(), 1.0)
        }
        return allMatches
    }

    private fun scanBuffer(
        pattern: CompiledPattern,
        buf: ByteArray,
        maxIndex: Int,
        baseOffset: Long,
        remainingQuota: Int,
        batch: MutableList<SearchMatch>,
        allMatches: MutableList<SearchMatch>
    ) {
        if (remainingQuota <= 0) return
        val patLen = pattern.length

        when (pattern) {
            is CompiledPattern.ExactBytes -> {
                val shift = pattern.shift
                val patBytes = pattern.bytes
                val last = patLen - 1
                val lastByte = patBytes[last]
                var i = 0
                while (i <= maxIndex) {
                    if (buf[i + last] == lastByte && pattern.matches(buf, i)) {
                        val m = SearchMatch(baseOffset + i, patLen)
                        allMatches.add(m)
                        batch.add(m)
                        if (batch.size >= remainingQuota) return
                        i += patLen
                    } else {
                        i += shift[buf[i + last].toInt() and 0xFF]
                    }
                }
            }
            is CompiledPattern.MaskedBytes -> {
                val anchorIdx = pattern.anchorIndex
                val anchorByte = pattern.anchorByte
                var i = 0
                if (anchorIdx >= 0) {
                    while (i <= maxIndex) {
                        if (buf[i + anchorIdx] == anchorByte && pattern.matches(buf, i)) {
                            val m = SearchMatch(baseOffset + i, patLen)
                            allMatches.add(m)
                            batch.add(m)
                            if (batch.size >= remainingQuota) return
                            i += patLen
                        } else {
                            i++
                        }
                    }
                } else {
                    while (i <= maxIndex) {
                        if (pattern.matches(buf, i)) {
                            val m = SearchMatch(baseOffset + i, patLen)
                            allMatches.add(m)
                            batch.add(m)
                            if (batch.size >= remainingQuota) return
                            i += patLen
                        } else {
                            i++
                        }
                    }
                }
            }
            is CompiledPattern.CaseInsensitiveText -> {
                var i = 0
                while (i <= maxIndex) {
                    if (pattern.matches(buf, i)) {
                        val m = SearchMatch(baseOffset + i, patLen)
                        allMatches.add(m)
                        batch.add(m)
                        if (batch.size >= remainingQuota) return
                        i += patLen
                    } else {
                        i++
                    }
                }
            }
        }
    }
}
