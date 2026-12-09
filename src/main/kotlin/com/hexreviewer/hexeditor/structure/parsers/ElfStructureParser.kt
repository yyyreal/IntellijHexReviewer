package com.hexreviewer.hexeditor.structure.parsers

import com.hexreviewer.hexeditor.structure.*

class ElfStructureParser : BinaryStructureParser {
    override val formatName: String = "ELF Executable / Object"

    override fun supports(reader: BinaryReader, fileName: String): Boolean {
        return reader.size >= 52L && reader.matchBytes(0L, ELF_MAGIC)
    }

    override fun parse(reader: BinaryReader, fileName: String): StructureNode? {
        if (!supports(reader, fileName)) return null
        val eiClass = reader.u8(4L) // 1 = 32-bit, 2 = 64-bit
        val eiData = reader.u8(5L)  // 1 = LE, 2 = BE
        val is64 = eiClass == 2
        val isLE = eiData == 1

        fun u16(off: Long): Int = if (isLE) reader.u16LE(off) else reader.u16BE(off)
        fun u32(off: Long): Long = if (isLE) reader.u32LE(off) else reader.u32BE(off)
        fun u64(off: Long): Long = if (isLE) reader.u64LE(off) else reader.u64BE(off)

        val eType = u16(16L)
        val eMachine = u16(18L)
        val eEntry = if (is64) u64(24L) else u32(24L)
        val ePhOff = if (is64) u64(32L) else u32(28L)
        val eShOff = if (is64) u64(40L) else u32(32L)
        val eEhSize = if (is64) u16(52L) else u16(40L)
        val ePhEntSize = if (is64) u16(54L) else u16(42L)
        val ePhNum = if (is64) u16(56L) else u16(44L)
        val eShEntSize = if (is64) u16(58L) else u16(46L)
        val eShNum = if (is64) u16(60L) else u16(48L)
        val eShStrNdx = if (is64) u16(62L) else u16(50L)

        val root = StructureNode(
            "ELF Binary (${if (is64) "64-bit" else "32-bit"} ${if (isLE) "LE" else "BE"})",
            "${elfTypeName(eType)}, ${elfMachineName(eMachine)}",
            0L,
            reader.size,
            StructureColorCategory.HEADER
        )

        val hdrLen = eEhSize.toLong().coerceIn(52L, 64L)
        val hdrNode = StructureNode("ELF Header", "Entry=0x${java.lang.Long.toHexString(eEntry).uppercase()}", 0L, hdrLen, StructureColorCategory.HEADER)
        hdrNode.children.add(StructureNode("e_ident", "Magic \\x7FELF, ${if (is64) "ELF64" else "ELF32"}", 0L, 16L, StructureColorCategory.HEADER))
        hdrNode.children.add(StructureNode("e_type", elfTypeName(eType), 16L, 2L, StructureColorCategory.METADATA))
        hdrNode.children.add(StructureNode("e_machine", elfMachineName(eMachine), 18L, 2L, StructureColorCategory.METADATA))
        hdrNode.children.add(StructureNode("e_entry", "0x${java.lang.Long.toHexString(eEntry).uppercase()}", 24L, if (is64) 8L else 4L, StructureColorCategory.METADATA))
        root.children.add(hdrNode)

        // Program Headers
        if (ePhOff > 0L && ePhNum > 0 && ePhEntSize >= 32 && ePhOff < reader.size) {
            val phTableLen = minOf(ePhNum.toLong() * ePhEntSize, reader.size - ePhOff)
            val phNode = StructureNode("Program Headers", "$ePhNum segments", ePhOff, phTableLen, StructureColorCategory.TABLE)
            for (i in 0 until minOf(ePhNum, 256)) {
                val pOff = ePhOff + i.toLong() * ePhEntSize
                if (pOff + ePhEntSize > reader.size || !reader.canAddNode()) break
                val pType = u32(pOff)
                val segOffset = if (is64) u64(pOff + 8) else u32(pOff + 4)
                val segFileSize = if (is64) u64(pOff + 32) else u32(pOff + 16)
                val segVaddr = if (is64) u64(pOff + 16) else u32(pOff + 8)
                val item = StructureNode(phTypeName(pType), "Offset=0x${segOffset.toString(16).uppercase()}, VAddr=0x${segVaddr.toString(16).uppercase()}, Size=$segFileSize", pOff, ePhEntSize.toLong(), StructureColorCategory.TABLE)
                phNode.children.add(item)
            }
            root.children.add(phNode)
        }

        // Resolve .shstrtab for section names
        var shStrTabOff = -1L
        var shStrTabSize = 0L
        if (eShOff > 0L && eShStrNdx in 0 until eShNum && eShEntSize >= 40) {
            val strHdr = eShOff + eShStrNdx.toLong() * eShEntSize
            if (strHdr + eShEntSize <= reader.size) {
                shStrTabOff = if (is64) u64(strHdr + 24) else u32(strHdr + 16)
                shStrTabSize = if (is64) u64(strHdr + 32) else u32(strHdr + 20)
            }
        }
        val strTabBytes = if (shStrTabOff > 0L && shStrTabSize in 1L..2_000_000L) {
            reader.readBytes(shStrTabOff, shStrTabSize.toInt())
        } else {
            ByteArray(0)
        }

        fun resolveSecName(nameOff: Long): String {
            if (nameOff < 0 || nameOff >= strTabBytes.size) return ""
            val idx = nameOff.toInt()
            var end = idx
            while (end < strTabBytes.size && strTabBytes[end] != 0.toByte()) end++
            return String(strTabBytes, idx, end - idx, Charsets.US_ASCII)
        }

        // Section Headers + Payload ranges
        if (eShOff > 0L && eShNum > 0 && eShEntSize >= 40 && eShOff < reader.size) {
            val shTableLen = minOf(eShNum.toLong() * eShEntSize, reader.size - eShOff)
            val shNode = StructureNode("Section Headers", "$eShNum sections", eShOff, shTableLen, StructureColorCategory.TABLE)
            val payloadNode = StructureNode("ELF Sections", "", 0L, 0L, StructureColorCategory.PAYLOAD)
            var minSec = Long.MAX_VALUE
            var maxSecEnd = 0L

            for (i in 0 until minOf(eShNum, 512)) {
                val sOff = eShOff + i.toLong() * eShEntSize
                if (sOff + eShEntSize > reader.size || !reader.canAddNode()) break
                val shNameIdx = u32(sOff)
                val shType = u32(sOff + 4)
                val shAddr = if (is64) u64(sOff + 16) else u32(sOff + 12)
                val secOffset = if (is64) u64(sOff + 24) else u32(sOff + 16)
                val secSize = if (is64) u64(sOff + 32) else u32(sOff + 20)
                val secName = resolveSecName(shNameIdx).ifEmpty { "section[$i]" }

                val hItem = StructureNode(secName, "Type=${shTypeName(shType)}, Off=0x${secOffset.toString(16).uppercase()}, Size=$secSize", sOff, eShEntSize.toLong(), StructureColorCategory.TABLE)
                hItem.children.add(StructureNode("sh_addr", "0x${java.lang.Long.toHexString(shAddr).uppercase()}", sOff + (if (is64) 16 else 12), if (is64) 8L else 4L, StructureColorCategory.METADATA))
                hItem.children.add(StructureNode("sh_offset", "0x${secOffset.toString(16).uppercase()}", sOff + (if (is64) 24 else 16), if (is64) 8L else 4L, StructureColorCategory.METADATA))
                hItem.children.add(StructureNode("sh_size", "$secSize bytes", sOff + (if (is64) 32 else 20), if (is64) 8L else 4L, StructureColorCategory.METADATA))
                shNode.children.add(hItem)

                if (shType != 8L /* SHT_NOBITS */ && secSize > 0L && secOffset in 1L until reader.size) {
                    val clamped = minOf(secSize, reader.size - secOffset)
                    minSec = minOf(minSec, secOffset)
                    maxSecEnd = maxOf(maxSecEnd, secOffset + clamped)
                    val cat = if (secName.contains("str") || secName.contains("rodata")) StructureColorCategory.STRING_OR_RESOURCE else StructureColorCategory.PAYLOAD
                    payloadNode.children.add(StructureNode(secName, "$clamped bytes", secOffset, clamped, cat))
                }
            }
            if (payloadNode.children.isNotEmpty()) {
                root.children.add(payloadNode.copy(detail = "${payloadNode.children.size} sections", offset = minSec, length = maxSecEnd - minSec))
            }
            root.children.add(shNode)
        }

        return root
    }

    private fun elfTypeName(t: Int): String = when (t) {
        1 -> "Relocatable (ET_REL)"
        2 -> "Executable (ET_EXEC)"
        3 -> "Shared Object (ET_DYN)"
        4 -> "Core (ET_CORE)"
        else -> "Type $t"
    }

    private fun elfMachineName(m: Int): String = when (m) {
        3 -> "x86"
        40 -> "ARM"
        62 -> "x86-64"
        183 -> "AArch64"
        243 -> "RISC-V"
        else -> "Machine 0x${m.toString(16)}"
    }

    private fun phTypeName(t: Long): String = when (t) {
        0L -> "PT_NULL"
        1L -> "PT_LOAD"
        2L -> "PT_DYNAMIC"
        3L -> "PT_INTERP"
        4L -> "PT_NOTE"
        6L -> "PT_PHDR"
        7L -> "PT_TLS"
        0x6474E550L -> "PT_GNU_EH_FRAME"
        0x6474E551L -> "PT_GNU_STACK"
        0x6474E552L -> "PT_GNU_RELRO"
        else -> "PT_0x${t.toString(16).uppercase()}"
    }

    private fun shTypeName(t: Long): String = when (t) {
        0L -> "NULL"
        1L -> "PROGBITS"
        2L -> "SYMTAB"
        3L -> "STRTAB"
        4L -> "RELA"
        6L -> "DYNAMIC"
        7L -> "NOTE"
        8L -> "NOBITS"
        11L -> "DYNSYM"
        else -> "0x${t.toString(16).uppercase()}"
    }

    companion object {
        private val ELF_MAGIC = byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte())
    }
}
