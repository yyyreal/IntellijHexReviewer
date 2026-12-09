package com.hexreviewer.hexeditor.structure.parsers

import com.hexreviewer.hexeditor.structure.*

class MachOStructureParser : BinaryStructureParser {
    override val formatName: String = "Mach-O Binary"

    override fun supports(reader: BinaryReader, fileName: String): Boolean {
        if (reader.size < 28L) return false
        val m = reader.u32BE(0L)
        return m == 0xFEEDFACEL || m == 0xFEEDFACFL ||
            m == 0xCEFAEDFEL || m == 0xCFFAEDFEL ||
            m == 0xCAFEBABEL && isFatBinaryNotJavaClass(reader)
    }

    private fun isFatBinaryNotJavaClass(reader: BinaryReader): Boolean {
        // Fat Mach-O has nfat_arch at offset 4 (typically 1..16), whereas Java .class has minor/major versions (major >= 45)
        val nfat = reader.u32BE(4L)
        return nfat in 1L..16L && reader.size >= 8L + nfat * 20L
    }

    override fun parse(reader: BinaryReader, fileName: String): StructureNode? {
        if (!supports(reader, fileName)) return null
        val magicBE = reader.u32BE(0L)
        if (magicBE == 0xCAFEBABEL) {
            return parseFatBinary(reader)
        }
        return parseSingleMachO(reader, 0L, reader.size)
    }

    private fun parseFatBinary(reader: BinaryReader): StructureNode {
        val nfat = reader.u32BE(4L).toInt().coerceAtMost(16)
        val root = StructureNode("Universal (Fat) Mach-O", "$nfat architectures", 0L, reader.size, StructureColorCategory.HEADER)
        val fatHdr = StructureNode("Fat Header", "$nfat slices", 0L, 8L + nfat * 20L, StructureColorCategory.HEADER)
        for (i in 0 until nfat) {
            val aOff = 8L + i * 20L
            val cpuType = reader.u32BE(aOff)
            val sliceOff = reader.u32BE(aOff + 8)
            val sliceSize = reader.u32BE(aOff + 12)
            fatHdr.children.add(StructureNode("Arch[$i]: ${cpuName(cpuType)}", "Offset=0x${sliceOff.toString(16).uppercase()}, Size=$sliceSize", aOff, 20L, StructureColorCategory.TABLE))
            if (sliceOff > 0L && sliceOff + 28L <= reader.size && reader.canAddNode()) {
                val slice = parseSingleMachO(reader, sliceOff, minOf(sliceSize, reader.size - sliceOff))
                if (slice != null) root.children.add(slice)
            }
        }
        root.children.add(0, fatHdr)
        return root
    }

    private fun parseSingleMachO(reader: BinaryReader, baseOffset: Long, sliceLen: Long): StructureNode? {
        if (baseOffset + 28L > reader.size) return null
        val magicBE = reader.u32BE(baseOffset)
        val isLE: Boolean
        val is64: Boolean
        when (magicBE) {
            0xFEEDFACEL -> { isLE = false; is64 = false }
            0xFEEDFACFL -> { isLE = false; is64 = true }
            0xCEFAEDFEL -> { isLE = true; is64 = false }
            0xCFFAEDFEL -> { isLE = true; is64 = true }
            else -> return null
        }

        fun u32(off: Long): Long = if (isLE) reader.u32LE(off) else reader.u32BE(off)
        fun u64(off: Long): Long = if (isLE) reader.u64LE(off) else reader.u64BE(off)

        val cpuType = u32(baseOffset + 4)
        val fileType = u32(baseOffset + 12)
        val nCmds = u32(baseOffset + 16).toInt().coerceIn(0, 512)
        val sizeOfCmds = u32(baseOffset + 20)
        val flags = u32(baseOffset + 24)
        val hdrSize = if (is64) 32L else 28L

        val root = StructureNode(
            "Mach-O (${if (is64) "64-bit" else "32-bit"} ${if (isLE) "LE" else "BE"})",
            "${cpuName(cpuType)}, ${fileTypeName(fileType)}, $nCmds load commands",
            baseOffset,
            sliceLen,
            StructureColorCategory.HEADER
        )

        val hdrNode = StructureNode("Mach Header", "flags=0x${flags.toString(16).uppercase()}", baseOffset, hdrSize, StructureColorCategory.HEADER)
        hdrNode.children.add(StructureNode("cputype", cpuName(cpuType), baseOffset + 4, 4L, StructureColorCategory.METADATA))
        hdrNode.children.add(StructureNode("filetype", fileTypeName(fileType), baseOffset + 12, 4L, StructureColorCategory.METADATA))
        hdrNode.children.add(StructureNode("ncmds", "$nCmds", baseOffset + 16, 4L, StructureColorCategory.METADATA))
        hdrNode.children.add(StructureNode("sizeofcmds", "$sizeOfCmds bytes", baseOffset + 20, 4L, StructureColorCategory.METADATA))
        root.children.add(hdrNode)

        var pos = baseOffset + hdrSize
        val cmdsNode = StructureNode("Load Commands", "$nCmds commands", pos, minOf(sizeOfCmds, reader.size - pos), StructureColorCategory.TABLE)

        for (i in 0 until nCmds) {
            if (pos + 8L > reader.size || !reader.canAddNode()) break
            val cmd = u32(pos)
            val cmdSize = u32(pos + 4)
            if (cmdSize < 8L || pos + cmdSize > reader.size) break

            val cmdNode = StructureNode(lcName(cmd), "$cmdSize bytes", pos, cmdSize, StructureColorCategory.TABLE)
            if (cmd == 0x19L && cmdSize >= 72L) { // LC_SEGMENT_64
                val segName = reader.readAscii(pos + 8, 16)
                val fileOff = u64(pos + 40)
                val fileSize = u64(pos + 48)
                val nSects = u32(pos + 64).toInt().coerceIn(0, 128)
                val segNode = cmdNode.copy(name = "LC_SEGMENT_64: $segName", detail = "file=0x${fileOff.toString(16).uppercase()} ($fileSize B), $nSects sections")
                var secPos = pos + 72L
                for (s in 0 until nSects) {
                    if (secPos + 80L > pos + cmdSize || !reader.canAddNode()) break
                    val secName = reader.readAscii(secPos, 16)
                    val sSize = u64(secPos + 40)
                    val sOff = u32(secPos + 48)
                    segNode.children.add(StructureNode("Section: $secName", "file@0x${sOff.toString(16).uppercase()}, size=$sSize B", secPos, 80L, StructureColorCategory.PAYLOAD))
                    secPos += 80L
                }
                cmdsNode.children.add(segNode)
            } else if (cmd == 0x01L && cmdSize >= 56L) { // LC_SEGMENT (32-bit)
                val segName = reader.readAscii(pos + 8, 16)
                val fileOff = u32(pos + 32)
                val fileSize = u32(pos + 36)
                cmdsNode.children.add(cmdNode.copy(name = "LC_SEGMENT: $segName", detail = "file=0x${fileOff.toString(16).uppercase()} ($fileSize B)"))
            } else {
                cmdsNode.children.add(cmdNode)
            }
            pos += cmdSize
        }
        root.children.add(cmdsNode)
        return root
    }

    private fun cpuName(c: Long): String = when (c) {
        0x00000007L -> "x86"
        0x01000007L -> "x86_64"
        0x0000000CL -> "ARM"
        0x0100000CL -> "ARM64"
        else -> "CPU(0x${c.toString(16).uppercase()})"
    }

    private fun fileTypeName(t: Long): String = when (t) {
        1L -> "MH_OBJECT"
        2L -> "MH_EXECUTE"
        6L -> "MH_DYLIB"
        8L -> "MH_BUNDLE"
        else -> "Type $t"
    }

    private fun lcName(cmd: Long): String = when (cmd) {
        0x01L -> "LC_SEGMENT"
        0x02L -> "LC_SYMTAB"
        0x0BL -> "LC_DYSYMTAB"
        0x0CL -> "LC_LOAD_DYLIB"
        0x0EL -> "LC_LOAD_DYLINKER"
        0x19L -> "LC_SEGMENT_64"
        0x1BL -> "LC_UUID"
        0x1DL -> "LC_CODE_SIGNATURE"
        0x22L -> "LC_DYLD_INFO"
        0x80000022L -> "LC_DYLD_INFO_ONLY"
        0x80000028L -> "LC_MAIN"
        0x80000033L -> "LC_DYLD_EXPORTS_TRIE"
        0x80000034L -> "LC_DYLD_CHAINED_FIXUPS"
        else -> "LC_0x${cmd.toString(16).uppercase()}"
    }
}
