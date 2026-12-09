package com.hexreviewer.hexeditor

import com.hexreviewer.hexeditor.core.AdaptiveChunkCache
import com.hexreviewer.hexeditor.core.BytePatchDocument
import com.hexreviewer.hexeditor.core.InMemoryBinaryDataSource
import com.hexreviewer.hexeditor.core.PagedFileDataSource
import com.hexreviewer.hexeditor.search.CompiledPattern
import com.hexreviewer.hexeditor.search.SearchEngine
import com.hexreviewer.hexeditor.search.SearchMode
import com.hexreviewer.hexeditor.structure.BinaryStructureParserRegistry
import com.hexreviewer.hexeditor.structure.StructureColorCategory
import com.hexreviewer.hexeditor.structure.StructureNode
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.util.concurrent.atomic.AtomicBoolean

class LargeFileAndEdgeCaseTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `handles sparse file larger than 2gb with 64bit offsets and constant memory patching`() {
        val sparsePath = tempFolder.newFile("sparse_2_5gb.bin").toPath()
        val targetOffset = 2_500_000_000L // > Int.MAX_VALUE (2.147 GB)

        FileChannel.open(
            sparsePath,
            StandardOpenOption.WRITE,
            StandardOpenOption.CREATE,
            StandardOpenOption.SPARSE
        ).use { ch ->
            ch.write(ByteBuffer.wrap(byteArrayOf(0xCA.toByte(), 0xFE.toByte(), 0xBA.toByte(), 0xBE.toByte())), targetOffset)
        }

        val source = PagedFileDataSource(sparsePath)
        try {
            val doc = BytePatchDocument(source)
            assertTrue("Expected > 2GB size, got ${doc.size}", doc.size > Int.MAX_VALUE.toLong())

            val bytesAt25G = doc.readBytes(targetOffset, 4)
            assertArrayEquals(byteArrayOf(0xCA.toByte(), 0xFE.toByte(), 0xBA.toByte(), 0xBE.toByte()), bytesAt25G)

            // Patch at > 2GB offset and undo cleanly
            val delta = doc.overwrite(targetOffset + 1L, byteArrayOf(0x11, 0x22))!!
            assertArrayEquals(byteArrayOf(0xCA.toByte(), 0x11, 0x22, 0xBE.toByte()), doc.readBytes(targetOffset, 4))

            doc.applyDeltaUndo(delta)
            assertArrayEquals(byteArrayOf(0xCA.toByte(), 0xFE.toByte(), 0xBA.toByte(), 0xBE.toByte()), doc.readBytes(targetOffset, 4))
        } finally {
            source.close()
        }
    }

    @Test
    fun `adaptive chunk cache detects sequential access and shrinks under memory pressure`() {
        val cache = AdaptiveChunkCache(chunkSize = 4096, initialMaxChunks = 64)
        for (i in 0L until 40L) {
            cache.put(i, ByteArray(4096))
        }
        assertEquals(40, cache.size())

        cache.get(1L)
        cache.get(2L)
        cache.get(3L)
        cache.get(4L)
        assertEquals(AdaptiveChunkCache.AccessPattern.SEQUENTIAL, cache.currentPattern())
        assertEquals(3, cache.prefetchCount())

        cache.shrinkForMemoryPressure()
        assertTrue(cache.size() <= 16)
    }

    @Test
    fun `search cancellation stops scan early`() {
        val data = ByteArray(4 * 1024 * 1024)
        val doc = BytePatchDocument(InMemoryBinaryDataSource(data))
        val pat = CompiledPattern.compile("00 00", SearchMode.HEX, true).getOrThrow()
        val cancelled = AtomicBoolean(true)
        val matches = SearchEngine.searchAll(doc, pat, cancelled)
        assertTrue(matches.isEmpty())
    }

    @Test
    fun `structure highlight ranges remain non overlapping and sorted`() {
        val root = StructureNode("Root", "", 0L, 100L, StructureColorCategory.HEADER)
        root.children.add(StructureNode("A", "", 0L, 10L, StructureColorCategory.HEADER))
        root.children.add(StructureNode("B_overlap", "", 5L, 10L, StructureColorCategory.METADATA))
        root.children.add(StructureNode("C", "", 10L, 20L, StructureColorCategory.PAYLOAD))

        val ranges = BinaryStructureParserRegistry.collectHighlightRanges(root)
        assertEquals(2, ranges.size)
        assertEquals(0L, ranges[0].offset)
        assertEquals(10L, ranges[1].offset)
    }
}
