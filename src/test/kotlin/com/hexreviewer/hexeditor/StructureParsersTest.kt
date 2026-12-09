package com.hexreviewer.hexeditor

import com.hexreviewer.hexeditor.core.BytePatchDocument
import com.hexreviewer.hexeditor.core.InMemoryBinaryDataSource
import com.hexreviewer.hexeditor.structure.BinaryStructureParserRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class StructureParsersTest {

    private fun parse(bytes: ByteArray, fileName: String) =
        BinaryStructureParserRegistry.parse(BytePatchDocument(InMemoryBinaryDataSource(bytes)), fileName)

    @Test
    fun `parses png chunks and ihdr dimensions`() {
        val buf = ByteBuffer.allocate(8 + 25 + 12).order(ByteOrder.BIG_ENDIAN)
        buf.put(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        buf.putInt(13)
        buf.put("IHDR".toByteArray(StandardCharsets.US_ASCII))
        buf.putInt(1920).putInt(1080).put(8).put(6).put(0).put(0).put(0)
        buf.putInt(0) // CRC placeholder
        buf.putInt(0)
        buf.put("IEND".toByteArray(StandardCharsets.US_ASCII))
        buf.putInt(0)

        val root = parse(buf.array(), "test.png")!!
        assertEquals("PNG File", root.name)
        val ihdr = root.children.first { it.name == "Chunk: IHDR" }
        assertTrue(ihdr.children.any { it.name == "Width" && it.detail == "1920 px" })
        assertTrue(ihdr.children.any { it.name == "Height" && it.detail == "1080 px" })
    }

    @Test
    fun `parses zip archive local entries and central directory`() {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("hello.txt"))
            zos.write("hello zip".toByteArray())
            zos.closeEntry()
        }
        val root = parse(baos.toByteArray(), "test.zip")!!
        assertEquals("ZIP / JAR Archive", root.name)
        assertTrue(root.children.any { it.name == "Central Directory" })
        assertTrue(root.children.any { it.name.contains("EOCD") })
    }

    @Test
    fun `parses java class header and constant pool`() {
        val buf = ByteBuffer.allocate(32).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(0xCAFEBABE.toInt())
        buf.putShort(0) // minor
        buf.putShort(65) // major (Java 21)
        buf.putShort(2) // cp_count = 2 -> 1 entry
        buf.put(1) // Utf8
        buf.putShort(4)
        buf.put("Test".toByteArray(StandardCharsets.US_ASCII))

        val root = parse(buf.array(), "Test.class")!!
        assertEquals("Java Class File", root.name)
        assertTrue(root.detail.contains("Java 21"))
    }

    @Test
    fun `parses pe coff header and sections`() {
        val data = ByteArray(256)
        val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        b.putShort(0, 0x5A4D) // MZ
        b.putInt(0x3C, 0x80) // e_lfanew
        b.putInt(0x80, 0x00004550) // PE\0\0
        b.putShort(0x84, 0x8664.toShort()) // x64
        b.putShort(0x86, 1) // 1 section
        b.putShort(0x94, 0) // opt hdr size 0 for compact synthetic test
        System.arraycopy(".text".toByteArray(), 0, data, 0x98, 5)

        val root = parse(data, "app.exe")!!
        assertEquals("PE Executable", root.name)
        assertTrue(root.children.any { it.name == "Section Headers" })
    }

    @Test
    fun `parses elf64 header`() {
        val data = ByteArray(64)
        data[0] = 0x7F; data[1] = 'E'.code.toByte(); data[2] = 'L'.code.toByte(); data[3] = 'F'.code.toByte()
        data[4] = 2 // ELF64
        data[5] = 1 // LE
        val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        b.putShort(16, 2) // ET_EXEC
        b.putShort(18, 62) // x86-64
        b.putShort(52, 64)

        val root = parse(data, "prog.elf")!!
        assertTrue(root.name.contains("ELF"))
        assertTrue(root.detail.contains("x86-64"))
    }

    @Test
    fun `parses macho64 header`() {
        val data = ByteArray(48)
        val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(0, 0xFEEDFACF.toInt()) // MH_MAGIC_64 LE -> big-endian bytes CF FA ED FE
        b.putInt(4, 0x0100000C) // ARM64
        b.putInt(12, 2) // MH_EXECUTE

        val root = parse(data, "app.macho")!!
        assertTrue(root.name.contains("Mach-O"))
        assertTrue(root.detail.contains("ARM64"))
    }

    @Test
    fun `parses pdf header objects and eof`() {
        val pdf = "%PDF-1.7\n1 0 obj\n<< /Type /Catalog >>\nendobj\nxref\n0 1\ntrailer\n<< /Size 1 >>\nstartxref\n0\n%%EOF\n"
            .toByteArray(StandardCharsets.US_ASCII)
        val root = parse(pdf, "doc.pdf")!!
        assertEquals("PDF Document", root.name)
        assertTrue(root.children.any { it.name == "Indirect Objects" })
        assertTrue(root.children.any { it.name == "EOF Marker" })
    }

    @Test
    fun `parses wasm module sections`() {
        val wasm = byteArrayOf(
            0x00, 'a'.code.toByte(), 's'.code.toByte(), 'm'.code.toByte(),
            0x01, 0x00, 0x00, 0x00,
            0x01, 0x04, 0x01, 0x60, 0x00, 0x00 // Type section
        )
        val root = parse(wasm, "mod.wasm")!!
        assertEquals("WebAssembly Module", root.name)
        assertTrue(root.children.any { it.name.contains("Type") })
    }

    @Test
    fun `parses iso 9660 primary volume descriptor`() {
        val iso = ByteArray(0x8800)
        "CD001".toByteArray().copyInto(iso, 0x8001)
        iso[0x8000] = 1 // PVD
        "MY_ISO_VOL".toByteArray().copyInto(iso, 0x8028)
        val root = parse(iso, "disk.iso")!!
        assertEquals("ISO 9660 Image", root.name)
        assertTrue(root.children.any { it.name == "Volume Descriptors" })
    }

    @Test
    fun `parses windows minidump mdmp header`() {
        val dmp = ByteArray(64)
        val b = ByteBuffer.wrap(dmp).order(ByteOrder.LITTLE_ENDIAN)
        "MDMP".toByteArray().copyInto(dmp, 0)
        b.putInt(4, 0xA793)
        b.putInt(8, 1) // 1 stream
        b.putInt(12, 32) // StreamDirectoryRva = 32
        b.putInt(32, 7) // SystemInfoStream
        b.putInt(36, 0)
        b.putInt(40, 0)

        val root = parse(dmp, "crash.dmp")!!
        assertTrue(root.name.contains("Minidump"))
        assertTrue(root.children.any { it.name == "Stream Directory" })
    }
}
