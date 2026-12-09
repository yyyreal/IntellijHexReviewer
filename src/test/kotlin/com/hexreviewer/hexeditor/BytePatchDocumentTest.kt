package com.hexreviewer.hexeditor

import com.hexreviewer.hexeditor.core.AdaptiveChunkCache
import com.hexreviewer.hexeditor.core.BytePatchDocument
import com.hexreviewer.hexeditor.core.InMemoryBinaryDataSource
import com.hexreviewer.hexeditor.core.PagedFileDataSource
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files

class BytePatchDocumentTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `overwrite insert delete and undo redo work cleanly`() {
        val initial = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05)
        val doc = BytePatchDocument(InMemoryBinaryDataSource(initial))
        assertEquals(5L, doc.size)
        assertFalse(doc.isModified)

        val d1 = doc.overwrite(1L, byteArrayOf(0xAA.toByte(), 0xBB.toByte()))!!
        assertTrue(doc.isModified)
        assertArrayEquals(byteArrayOf(0x01, 0xAA.toByte(), 0xBB.toByte(), 0x04, 0x05), doc.readBytes(0L, 5))

        val flags = BooleanArray(5)
        val out = ByteArray(5)
        doc.readWithModificationFlags(0L, 5, out, flags)
        assertArrayEquals(booleanArrayOf(false, true, true, false, false), flags)

        val d2 = doc.insert(2L, byteArrayOf(0x99.toByte()))!!
        assertEquals(6L, doc.size)
        assertArrayEquals(byteArrayOf(0x01, 0xAA.toByte(), 0x99.toByte(), 0xBB.toByte(), 0x04, 0x05), doc.readBytes(0L, 6))

        val d3 = doc.delete(4L, 1L)!!
        assertEquals(5L, doc.size)
        assertArrayEquals(byteArrayOf(0x01, 0xAA.toByte(), 0x99.toByte(), 0xBB.toByte(), 0x05), doc.readBytes(0L, 5))

        // Undo in reverse order
        doc.applyDeltaUndo(d3)
        doc.applyDeltaUndo(d2)
        doc.applyDeltaUndo(d1)
        assertFalse(doc.isModified)
        assertArrayEquals(initial, doc.readBytes(0L, 5))

        // Redo forward
        doc.applyDeltaRedo(d1)
        doc.applyDeltaRedo(d2)
        assertArrayEquals(byteArrayOf(0x01, 0xAA.toByte(), 0x99.toByte(), 0xBB.toByte(), 0x04, 0x05), doc.readBytes(0L, 6))
    }

    @Test
    fun `paged file source and transactional atomic save handle windows files safely`() {
        val file = tempFolder.newFile("sample.bin").toPath()
        val payload = ByteArray(200_000) { (it % 251).toByte() }
        Files.write(file, payload)

        val source = PagedFileDataSource(file, AdaptiveChunkCache(chunkSize = 16_384, initialMaxChunks = 16))
        val doc = BytePatchDocument(source)

        doc.overwrite(100L, byteArrayOf(0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte()))
        doc.insert(50_000L, byteArrayOf(0x42, 0x43))
        assertEquals(200_002L, doc.size)

        doc.saveTransactionally(file)
        assertFalse(doc.isModified)
        assertEquals(200_002L, Files.size(file))

        val savedBytes = Files.readAllBytes(file)
        assertEquals(0xDE.toByte(), savedBytes[100])
        assertEquals(0xEF.toByte(), savedBytes[103])
        assertEquals(0x42.toByte(), savedBytes[50_000])
        assertEquals(0x43.toByte(), savedBytes[50_001])

        // Ensure handles can be released and file deleted cleanly on Windows
        doc.source.close()
        assertTrue(Files.deleteIfExists(file))
    }
}
