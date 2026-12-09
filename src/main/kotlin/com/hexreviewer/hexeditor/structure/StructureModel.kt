package com.hexreviewer.hexeditor.structure

import com.hexreviewer.hexeditor.core.BytePatchDocument
import java.nio.charset.StandardCharsets

enum class StructureColorCategory {
    HEADER,
    METADATA,
    TABLE,
    PAYLOAD,
    STRING_OR_RESOURCE,
    TRAILER
}

data class StructureNode(
    val name: String,
    val detail: String = "",
    val offset: Long,
    val length: Long,
    val category: StructureColorCategory = StructureColorCategory.METADATA,
    val children: MutableList<StructureNode> = ArrayList()
) {
    val endOffset: Long get() = offset + length
}

interface BinaryStructureParser {
    val formatName: String
    fun supports(reader: BinaryReader, fileName: String): Boolean
    fun parse(reader: BinaryReader, fileName: String): StructureNode?
}

/**
 * Bounded 64-bit reader over [BytePatchDocument] designed for safe structure parsing even on multi-GB or malformed files.
 */
class BinaryReader(
    private val doc: BytePatchDocument,
    private val maxNodes: Int = 8_000
) {
    val size: Long get() = doc.size
    var nodeCount: Int = 0
        private set

    fun canAddNode(): Boolean {
        if (nodeCount >= maxNodes) return false
        nodeCount++
        return true
    }

    fun readBytes(offset: Long, length: Int): ByteArray {
        if (offset < 0L || length <= 0 || offset >= size) return ByteArray(0)
        val clamped = minOf(length.toLong(), size - offset, 16L * 1024 * 1024).toInt()
        return doc.readBytes(offset, clamped)
    }

    fun u8(offset: Long): Int = doc.readByte(offset)

    fun u16LE(offset: Long): Int {
        val b = readBytes(offset, 2)
        if (b.size < 2) return -1
        return (b[0].toInt() and 0xFF) or ((b[1].toInt() and 0xFF) shl 8)
    }

    fun u16BE(offset: Long): Int {
        val b = readBytes(offset, 2)
        if (b.size < 2) return -1
        return ((b[0].toInt() and 0xFF) shl 8) or (b[1].toInt() and 0xFF)
    }

    fun u32LE(offset: Long): Long {
        val b = readBytes(offset, 4)
        if (b.size < 4) return -1L
        return (b[0].toLong() and 0xFF) or
            ((b[1].toLong() and 0xFF) shl 8) or
            ((b[2].toLong() and 0xFF) shl 16) or
            ((b[3].toLong() and 0xFF) shl 24)
    }

    fun u32BE(offset: Long): Long {
        val b = readBytes(offset, 4)
        if (b.size < 4) return -1L
        return ((b[0].toLong() and 0xFF) shl 24) or
            ((b[1].toLong() and 0xFF) shl 16) or
            ((b[2].toLong() and 0xFF) shl 8) or
            (b[3].toLong() and 0xFF)
    }

    fun u64LE(offset: Long): Long {
        val b = readBytes(offset, 8)
        if (b.size < 8) return -1L
        var res = 0L
        for (i in 7 downTo 0) {
            res = (res shl 8) or (b[i].toLong() and 0xFF)
        }
        return res
    }

    fun u64BE(offset: Long): Long {
        val b = readBytes(offset, 8)
        if (b.size < 8) return -1L
        var res = 0L
        for (i in 0..7) {
            res = (res shl 8) or (b[i].toLong() and 0xFF)
        }
        return res
    }

    fun readAscii(offset: Long, length: Int): String {
        val b = readBytes(offset, length)
        val end = b.indexOf(0.toByte()).let { if (it < 0) b.size else it }
        return String(b, 0, end, StandardCharsets.US_ASCII)
    }

    fun readUtf8(offset: Long, length: Int): String {
        val b = readBytes(offset, length)
        return String(b, StandardCharsets.UTF_8)
    }

    fun matchBytes(offset: Long, expected: ByteArray): Boolean {
        if (offset < 0L || offset + expected.size > size) return false
        val actual = readBytes(offset, expected.size)
        return actual.contentEquals(expected)
    }

    /**
     * Reads unsigned LEB128 and returns (value, byteLength), or (-1L, 0) on EOF/overflow.
     */
    fun readUleb128(offset: Long): Pair<Long, Int> {
        var result = 0L
        var shift = 0
        for (i in 0 until 9) {
            val b = u8(offset + i)
            if (b < 0) return -1L to 0
            result = result or ((b and 0x7F).toLong() shl shift)
            if ((b and 0x80) == 0) return result to (i + 1)
            shift += 7
        }
        return -1L to 0
    }
}
