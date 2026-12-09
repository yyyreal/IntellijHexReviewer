package com.hexreviewer.hexeditor

import com.hexreviewer.hexeditor.core.BytePatchDocument
import com.hexreviewer.hexeditor.core.InMemoryBinaryDataSource
import com.hexreviewer.hexeditor.export.ByteFormatter
import com.hexreviewer.hexeditor.export.CopyFormat
import com.hexreviewer.hexeditor.inspector.DataInspectorDecoder
import com.hexreviewer.hexeditor.search.CompiledPattern
import com.hexreviewer.hexeditor.search.SearchEngine
import com.hexreviewer.hexeditor.search.SearchMode
import com.hexreviewer.hexeditor.strings.StringEncoding
import com.hexreviewer.hexeditor.strings.StringExtractor
import org.junit.Assert.*
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

class SearchAndStringsAndExportTest {

    @Test
    fun `boyer moore hex wildcard and text search find matches across boundaries`() {
        val data = ByteArray(2 * 1024 * 1024 + 512) { 0x11 }
        // Place pattern spanning the 2MB boundary
        val boundaryPos = 2 * 1024 * 1024 - 2
        data[boundaryPos] = 0xFF.toByte()
        data[boundaryPos + 1] = 0x42
        data[boundaryPos + 2] = 0xCD.toByte()

        // Also place text match
        val textBytes = "HelloWorld".toByteArray(StandardCharsets.US_ASCII)
        System.arraycopy(textBytes, 0, data, 128, textBytes.size)

        val doc = BytePatchDocument(InMemoryBinaryDataSource(data))

        val wildcardPat = CompiledPattern.compile("FF ?? CD", SearchMode.HEX, true).getOrThrow()
        val matches = SearchEngine.searchAll(doc, wildcardPat, AtomicBoolean(false))
        assertEquals(1, matches.size)
        assertEquals(boundaryPos.toLong(), matches[0].offset)

        val exactPat = CompiledPattern.compile("FF42CD", SearchMode.HEX, true).getOrThrow()
        val exactMatches = SearchEngine.searchAll(doc, exactPat, AtomicBoolean(false))
        assertEquals(1, exactMatches.size)
        assertEquals(boundaryPos.toLong(), exactMatches[0].offset)

        val textPat = CompiledPattern.compile("helloworld", SearchMode.ASCII, caseSensitive = false).getOrThrow()
        val textMatches = SearchEngine.searchAll(doc, textPat, AtomicBoolean(false))
        assertEquals(1, textMatches.size)
        assertEquals(128L, textMatches[0].offset)
    }

    @Test
    fun `string extractor extracts ascii and utf16le strings`() {
        val ascii = "KernelDriverInit".toByteArray(StandardCharsets.US_ASCII)
        val utf16 = "WinMsg".toByteArray(StandardCharsets.UTF_16LE)
        val data = ByteArray(100)
        System.arraycopy(ascii, 0, data, 4, ascii.size)
        System.arraycopy(utf16, 0, data, 40, utf16.size)

        val doc = BytePatchDocument(InMemoryBinaryDataSource(data))
        val items = StringExtractor.extract(
            doc,
            minLength = 4,
            encodings = setOf(StringEncoding.ASCII, StringEncoding.UTF16_LE),
            cancelled = AtomicBoolean(false)
        )
        assertTrue(items.any { it.encoding == StringEncoding.ASCII && it.text == "KernelDriverInit" && it.offset == 4L })
        assertTrue(items.any { it.encoding == StringEncoding.UTF16_LE && it.text == "WinMsg" && it.offset == 40L })
    }

    @Test
    fun `copy formatter and paste parsers handle all formats and validation`() {
        val sample = byteArrayOf(0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte())
        assertEquals("DE AD BE EF", ByteFormatter.format(sample, CopyFormat.HEX_SPACED))
        assertEquals("DEADBE EF".replace(" ", ""), ByteFormatter.format(sample, CopyFormat.HEX_COMPACT))
        assertTrue(ByteFormatter.format(sample, CopyFormat.C_ARRAY).contains("0xDE, 0xAD, 0xBE, 0xEF"))
        assertTrue(ByteFormatter.format(sample, CopyFormat.JAVA_ARRAY).contains("(byte) 0xDE"))
        assertTrue(ByteFormatter.format(sample, CopyFormat.KOTLIN_ARRAY).contains("0xDE.toByte()"))
        assertEquals("b\"\\xde\\xad\\xbe\\xef\"", ByteFormatter.format(sample, CopyFormat.PYTHON_BYTES))
        assertTrue(ByteFormatter.format(sample, CopyFormat.GO_SLICE).contains("0xde, 0xad, 0xbe, 0xef"))
        assertEquals("3q2+7w==", ByteFormatter.format(sample, CopyFormat.BASE64))

        assertArrayEquals(sample, ByteFormatter.parseHexPaste("DE AD BE EF").getOrThrow())
        assertArrayEquals(sample, ByteFormatter.parseHexPaste("deadbeef").getOrThrow())
        assertTrue(ByteFormatter.parseHexPaste("DE A").isFailure)

        assertArrayEquals("ABC".toByteArray(StandardCharsets.ISO_8859_1), ByteFormatter.parseSingleByteTextPaste("ABC").getOrThrow())
        assertTrue(ByteFormatter.parseSingleByteTextPaste("Hello世界").isFailure)
    }

    @Test
    fun `data inspector decodes and encodes endian values accurately`() {
        val leBytes = byteArrayOf(0x34, 0x12, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00)
        val decodedLE = DataInspectorDecoder.decode(leBytes, bigEndian = false)
        assertEquals("4660", decodedLE.first { it.typeName == "Int16" }.displayValue)
        assertEquals("4660", decodedLE.first { it.typeName == "UInt32" }.displayValue)

        val encodedBE = DataInspectorDecoder.encode("Int16", "4660", bigEndian = true).getOrThrow()
        assertArrayEquals(byteArrayOf(0x12, 0x34), encodedBE)
    }
}
