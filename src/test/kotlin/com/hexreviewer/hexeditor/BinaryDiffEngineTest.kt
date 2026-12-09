package com.hexreviewer.hexeditor

import com.hexreviewer.hexeditor.diff.BinaryDiffEngine
import com.hexreviewer.hexeditor.diff.CellDiffKind
import org.junit.Assert.*
import org.junit.Test

class BinaryDiffEngineTest {

    @Test
    fun `same size replacements keep canonical 16 byte rows`() {
        val left = ByteArray(32) { it.toByte() }
        val right = left.copyOf()
        right[5] = 0xAA.toByte()
        right[20] = 0xBB.toByte()

        val diff = BinaryDiffEngine.compute(left, right)
        assertEquals(2, diff.modifiedBytes)
        assertEquals(0, diff.insertedBytes)
        assertEquals(0, diff.deletedBytes)
        assertEquals(2, diff.rows.size)
        assertEquals(CellDiffKind.MODIFIED, diff.rows[0].cellKinds[5])
        assertEquals(CellDiffKind.EQUAL, diff.rows[0].cellKinds[4])
        assertEquals(CellDiffKind.MODIFIED, diff.rows[1].cellKinds[4])
    }

    @Test
    fun `single byte insertion aligns remainder without shifting all subsequent bytes`() {
        val left = ByteArray(48) { it.toByte() }
        val right = ByteArray(49)
        System.arraycopy(left, 0, right, 0, 16)
        right[16] = 0x7F // inserted byte
        System.arraycopy(left, 16, right, 17, 32)

        val diff = BinaryDiffEngine.compute(left, right)
        assertEquals(1, diff.insertedBytes)
        assertEquals(0, diff.deletedBytes)
        assertEquals(0, diff.modifiedBytes)
        // Must have an explicit insertion gap row with leftOffset == null
        assertTrue(diff.rows.any { it.leftOffset == null && it.rightOffset == 16L && it.cellKinds[0] == CellDiffKind.INSERTED })
        // Subsequent bytes must align back as EQUAL!
        assertTrue(diff.rows.last().cellKinds[0] == CellDiffKind.EQUAL)
    }

    @Test
    fun `single byte deletion renders deletion gap row`() {
        val left = ByteArray(48) { it.toByte() }
        val right = ByteArray(47)
        System.arraycopy(left, 0, right, 0, 16)
        System.arraycopy(left, 17, right, 16, 31)

        val diff = BinaryDiffEngine.compute(left, right)
        assertEquals(1, diff.deletedBytes)
        assertEquals(0, diff.insertedBytes)
        assertTrue(diff.rows.any { it.rightOffset == null && it.leftOffset == 16L && it.cellKinds[0] == CellDiffKind.DELETED })
    }
}
