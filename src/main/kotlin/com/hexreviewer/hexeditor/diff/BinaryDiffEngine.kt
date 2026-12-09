package com.hexreviewer.hexeditor.diff

import kotlin.math.min

enum class CellDiffKind {
    EQUAL,
    MODIFIED,
    INSERTED,
    DELETED,
    EMPTY
}

data class AlignedDiffRow(
    val leftOffset: Long?,
    val rightOffset: Long?,
    val leftBytes: ByteArray,
    val rightBytes: ByteArray,
    val cellKinds: Array<CellDiffKind>,
    val hasDiff: Boolean
)

data class BinaryDiffResult(
    val rows: List<AlignedDiffRow>,
    val diffRowIndices: List<Int>,
    val modifiedBytes: Int,
    val insertedBytes: Int,
    val deletedBytes: Int,
    val truncated: Boolean
)

/**
 * Computes aligned 16-byte binary diff rows with insertion/deletion gap alignment
 * and canonical same-size replacement rows.
 */
object BinaryDiffEngine {

    const val BYTES_PER_ROW = 16
    private const val MAX_DIRECT_DIFF_BYTES = 2 * 1024 * 1024 // 2 MB bounded window for interactive Myers/LCS
    private const val MAX_DP_SPAN = 8192

    private enum class Op { EQUAL, MODIFY, INSERT, DELETE }

    private data class DiffRun(
        val op: Op,
        val leftStart: Int,
        val rightStart: Int,
        val leftLen: Int,
        val rightLen: Int
    )

    fun compute(left: ByteArray, right: ByteArray): BinaryDiffResult {
        val truncated = left.size > MAX_DIRECT_DIFF_BYTES || right.size > MAX_DIRECT_DIFF_BYTES
        val l = if (left.size > MAX_DIRECT_DIFF_BYTES) left.copyOf(MAX_DIRECT_DIFF_BYTES) else left
        val r = if (right.size > MAX_DIRECT_DIFF_BYTES) right.copyOf(MAX_DIRECT_DIFF_BYTES) else right

        // Trim common row-aligned prefix and suffix so identical parts remain canonical 16-byte rows
        var prefix = 0
        val minLen = min(l.size, r.size)
        while (prefix + BYTES_PER_ROW <= minLen) {
            var same = true
            for (k in 0 until BYTES_PER_ROW) {
                if (l[prefix + k] != r[prefix + k]) {
                    same = false
                    break
                }
            }
            if (!same) break
            prefix += BYTES_PER_ROW
        }

        var suffix = 0
        while (prefix + suffix < minLen && l[l.size - 1 - suffix] == r[r.size - 1 - suffix]) {
            suffix++
        }
        // Align suffix to row boundary if needed? Not necessary, runs handle any length cleanly!

        val runs = ArrayList<DiffRun>()
        if (prefix > 0) {
            runs.add(DiffRun(Op.EQUAL, 0, 0, prefix, prefix))
        }

        val lMidLen = l.size - prefix - suffix
        val rMidLen = r.size - prefix - suffix
        if (lMidLen > 0 || rMidLen > 0) {
            if (lMidLen == rMidLen) {
                runs.add(DiffRun(Op.MODIFY, prefix, prefix, lMidLen, rMidLen))
            } else if (lMidLen.toLong() * rMidLen.toLong() <= (MAX_DP_SPAN.toLong() * 256L) &&
                lMidLen <= MAX_DP_SPAN && rMidLen <= MAX_DP_SPAN
            ) {
                runs.addAll(alignByteRegionLcs(l, prefix, lMidLen, r, prefix, rMidLen))
            } else {
                runs.addAll(alignLargeRegionByBlocks(l, prefix, lMidLen, r, prefix, rMidLen))
            }
        }

        if (suffix > 0) {
            runs.add(DiffRun(Op.EQUAL, l.size - suffix, r.size - suffix, suffix, suffix))
        }

        return materializeRows(l, r, coalesceRuns(runs), truncated)
    }

    private fun alignByteRegionLcs(
        l: ByteArray, lStart: Int, lLen: Int,
        r: ByteArray, rStart: Int, rLen: Int
    ): List<DiffRun> {
        if (lLen == 0) return listOf(DiffRun(Op.INSERT, lStart, rStart, 0, rLen))
        if (rLen == 0) return listOf(DiffRun(Op.DELETE, lStart, rStart, lLen, 0))

        // Hirschberg / banded or compact DP when sizes allow
        val dp = Array(lLen + 1) { IntArray(rLen + 1) }
        for (i in lLen - 1 downTo 0) {
            val lb = l[lStart + i]
            for (j in rLen - 1 downTo 0) {
                dp[i][j] = if (lb == r[rStart + j]) {
                    1 + dp[i + 1][j + 1]
                } else {
                    maxOf(dp[i + 1][j], dp[i][j + 1])
                }
            }
        }

        val runs = ArrayList<DiffRun>()
        var i = 0
        var j = 0
        while (i < lLen && j < rLen) {
            if (l[lStart + i] == r[rStart + j]) {
                val sI = i; val sJ = j
                while (i < lLen && j < rLen && l[lStart + i] == r[rStart + j]) {
                    i++; j++
                }
                runs.add(DiffRun(Op.EQUAL, lStart + sI, rStart + sJ, i - sI, j - sJ))
            } else if (dp[i + 1][j] >= dp[i][j + 1]) {
                val sI = i
                while (i < lLen && (j >= rLen || (l[lStart + i] != r[rStart + j] && dp[i + 1][j] >= dp[i][j + 1]))) {
                    i++
                }
                runs.add(DiffRun(Op.DELETE, lStart + sI, rStart + j, i - sI, 0))
            } else {
                val sJ = j
                while (j < rLen && (i >= lLen || (l[lStart + i] != r[rStart + j] && dp[i][j + 1] > dp[i + 1][j]))) {
                    j++
                }
                runs.add(DiffRun(Op.INSERT, lStart + i, rStart + sJ, 0, j - sJ))
            }
        }
        if (i < lLen) runs.add(DiffRun(Op.DELETE, lStart + i, rStart + j, lLen - i, 0))
        if (j < rLen) runs.add(DiffRun(Op.INSERT, lStart + i, rStart + j, 0, rLen - j))
        return runs
    }

    private fun alignLargeRegionByBlocks(
        l: ByteArray, lStart: Int, lLen: Int,
        r: ByteArray, rStart: Int, rLen: Int
    ): List<DiffRun> {
        val blockSize = 16
        val rIndex = HashMap<Long, Int>()
        var pos = 0
        while (pos + blockSize <= rLen) {
            val h = hashBlock(r, rStart + pos, blockSize)
            rIndex.putIfAbsent(h, pos)
            pos += blockSize
        }

        val runs = ArrayList<DiffRun>()
        var li = 0
        var ri = 0
        while (li + blockSize <= lLen) {
            val h = hashBlock(l, lStart + li, blockSize)
            val matchR = rIndex[h]
            if (matchR != null && matchR >= ri && matchR - ri <= 4096 &&
                blocksEqual(l, lStart + li, r, rStart + matchR, blockSize)
            ) {
                if (li > 0 || matchR > ri) {
                    emitDiffChunk(runs, lStart, li, rStart + ri, matchR - ri)
                }
                runs.add(DiffRun(Op.EQUAL, lStart + li, rStart + matchR, blockSize, blockSize))
                // Advance past this anchor cleanly
                val nextLStart = lStart + li + blockSize
                val nextRStart = rStart + matchR + blockSize
                val remL = lLen - (li + blockSize)
                val remR = rLen - (matchR + blockSize)
                if (remL > 0 || remR > 0) {
                    val common = min(remL, remR)
                    if (remL == remR) {
                        runs.add(DiffRun(Op.MODIFY, nextLStart, nextRStart, remL, remR))
                    } else {
                        if (common > 0) runs.add(DiffRun(Op.MODIFY, nextLStart, nextRStart, common, common))
                        if (remL > common) runs.add(DiffRun(Op.DELETE, nextLStart + common, nextRStart + common, remL - common, 0))
                        if (remR > common) runs.add(DiffRun(Op.INSERT, nextLStart + common, nextRStart + common, 0, remR - common))
                    }
                }
                return runs
            }
            li += blockSize
        }

        val common = min(lLen, rLen)
        if (common > 0) runs.add(DiffRun(Op.MODIFY, lStart, rStart, common, common))
        if (lLen > common) runs.add(DiffRun(Op.DELETE, lStart + common, rStart + common, lLen - common, 0))
        if (rLen > common) runs.add(DiffRun(Op.INSERT, lStart + common, rStart + common, 0, rLen - common))
        return runs
    }

    private fun emitDiffChunk(runs: MutableList<DiffRun>, lStart: Int, lLen: Int, rStart: Int, rLen: Int) {
        val common = min(lLen, rLen)
        if (common > 0) runs.add(DiffRun(Op.MODIFY, lStart, rStart, common, common))
        if (lLen > common) runs.add(DiffRun(Op.DELETE, lStart + common, rStart + common, lLen - common, 0))
        if (rLen > common) runs.add(DiffRun(Op.INSERT, lStart + common, rStart + common, 0, rLen - common))
    }

    private fun coalesceRuns(raw: List<DiffRun>): List<DiffRun> {
        val out = ArrayList<DiffRun>(raw.size)
        var i = 0
        while (i < raw.size) {
            val cur = raw[i]
            // Collapse adjacent DELETE + INSERT of equal small lengths into canonical MODIFY!
            if (i + 1 < raw.size) {
                val nxt = raw[i + 1]
                if ((cur.op == Op.DELETE && nxt.op == Op.INSERT) || (cur.op == Op.INSERT && nxt.op == Op.DELETE)) {
                    val delRun = if (cur.op == Op.DELETE) cur else nxt
                    val insRun = if (cur.op == Op.INSERT) cur else nxt
                    val common = min(delRun.leftLen, insRun.rightLen)
                    if (common > 0) {
                        out.add(DiffRun(Op.MODIFY, delRun.leftStart, insRun.rightStart, common, common))
                    }
                    if (delRun.leftLen > common) {
                        out.add(DiffRun(Op.DELETE, delRun.leftStart + common, insRun.rightStart + common, delRun.leftLen - common, 0))
                    }
                    if (insRun.rightLen > common) {
                        out.add(DiffRun(Op.INSERT, delRun.leftStart + common, insRun.rightStart + common, 0, insRun.rightLen - common))
                    }
                    i += 2
                    continue
                }
            }
            out.add(cur)
            i++
        }
        return out
    }

    private fun materializeRows(
        l: ByteArray,
        r: ByteArray,
        runs: List<DiffRun>,
        truncated: Boolean
    ): BinaryDiffResult {
        val rows = ArrayList<AlignedDiffRow>()
        val diffIndices = ArrayList<Int>()
        var modCount = 0
        var insCount = 0
        var delCount = 0

        // Current row accumulators for aligned EQUAL/MODIFY runs
        var curLOff = -1L
        var curROff = -1L
        val curLBytes = ArrayList<Byte>(BYTES_PER_ROW)
        val curRBytes = ArrayList<Byte>(BYTES_PER_ROW)
        val curKinds = ArrayList<CellDiffKind>(BYTES_PER_ROW)

        fun flushPairedRow() {
            if (curLBytes.isEmpty() && curRBytes.isEmpty()) return
            val kinds = Array(BYTES_PER_ROW) { idx ->
                if (idx < curKinds.size) curKinds[idx] else CellDiffKind.EMPTY
            }
            val hasDiff = kinds.any { it == CellDiffKind.MODIFIED }
            val rowIdx = rows.size
            rows.add(
                AlignedDiffRow(
                    leftOffset = if (curLOff >= 0L) curLOff else null,
                    rightOffset = if (curROff >= 0L) curROff else null,
                    leftBytes = curLBytes.toByteArray(),
                    rightBytes = curRBytes.toByteArray(),
                    cellKinds = kinds,
                    hasDiff = hasDiff
                )
            )
            if (hasDiff) diffIndices.add(rowIdx)
            curLOff = -1L
            curROff = -1L
            curLBytes.clear()
            curRBytes.clear()
            curKinds.clear()
        }

        for (run in runs) {
            when (run.op) {
                Op.EQUAL, Op.MODIFY -> {
                    for (k in 0 until run.leftLen) {
                        val li = run.leftStart + k
                        val ri = run.rightStart + k
                        if (curLBytes.isEmpty()) {
                            curLOff = li.toLong()
                            curROff = ri.toLong()
                        }
                        val lb = l[li]
                        val rb = r[ri]
                        curLBytes.add(lb)
                        curRBytes.add(rb)
                        val isDiff = lb != rb
                        if (isDiff) {
                            modCount++
                            curKinds.add(CellDiffKind.MODIFIED)
                        } else {
                            curKinds.add(CellDiffKind.EQUAL)
                        }
                        if (curLBytes.size == BYTES_PER_ROW) {
                            flushPairedRow()
                        }
                    }
                }
                Op.INSERT -> {
                    flushPairedRow()
                    var k = 0
                    while (k < run.rightLen) {
                        val chunk = min(BYTES_PER_ROW, run.rightLen - k)
                        val rSlice = r.copyOfRange(run.rightStart + k, run.rightStart + k + chunk)
                        val kinds = Array(BYTES_PER_ROW) { idx ->
                            if (idx < chunk) CellDiffKind.INSERTED else CellDiffKind.EMPTY
                        }
                        diffIndices.add(rows.size)
                        rows.add(
                            AlignedDiffRow(
                                leftOffset = null,
                                rightOffset = (run.rightStart + k).toLong(),
                                leftBytes = ByteArray(0),
                                rightBytes = rSlice,
                                cellKinds = kinds,
                                hasDiff = true
                            )
                        )
                        insCount += chunk
                        k += chunk
                    }
                }
                Op.DELETE -> {
                    flushPairedRow()
                    var k = 0
                    while (k < run.leftLen) {
                        val chunk = min(BYTES_PER_ROW, run.leftLen - k)
                        val lSlice = l.copyOfRange(run.leftStart + k, run.leftStart + k + chunk)
                        val kinds = Array(BYTES_PER_ROW) { idx ->
                            if (idx < chunk) CellDiffKind.DELETED else CellDiffKind.EMPTY
                        }
                        diffIndices.add(rows.size)
                        rows.add(
                            AlignedDiffRow(
                                leftOffset = (run.leftStart + k).toLong(),
                                rightOffset = null,
                                leftBytes = lSlice,
                                rightBytes = ByteArray(0),
                                cellKinds = kinds,
                                hasDiff = true
                            )
                        )
                        delCount += chunk
                        k += chunk
                    }
                }
            }
        }
        flushPairedRow()

        return BinaryDiffResult(
            rows = rows,
            diffRowIndices = diffIndices,
            modifiedBytes = modCount,
            insertedBytes = insCount,
            deletedBytes = delCount,
            truncated = truncated
        )
    }

    private fun hashBlock(arr: ByteArray, offset: Int, len: Int): Long {
        var h = 1125899906842597L
        for (i in 0 until len) {
            h = h * 31L + (arr[offset + i].toInt() and 0xFF)
        }
        return h
    }

    private fun blocksEqual(a: ByteArray, aOff: Int, b: ByteArray, bOff: Int, len: Int): Boolean {
        for (i in 0 until len) {
            if (a[aOff + i] != b[bOff + i]) return false
        }
        return true
    }
}
