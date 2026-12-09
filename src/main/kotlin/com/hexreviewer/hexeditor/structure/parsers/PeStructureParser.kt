package com.hexreviewer.hexeditor.structure.parsers

import com.hexreviewer.hexeditor.structure.*

class PeStructureParser : BinaryStructureParser {
    override val formatName: String = "PE / COFF Executable"

    override fun supports(reader: BinaryReader, fileName: String): Boolean {
        if (reader.size < 64L || reader.u16LE(0L) != 0x5A4D) return false
        val peOff = reader.u32LE(0x3CL)
        return peOff in 64L..(reader.size - 24L) && reader.u32LE(peOff) == 0x00004550L
    }

    override fun parse(reader: BinaryReader, fileName: String): StructureNode? {
        if (!supports(reader, fileName)) return null
        val peOff = reader.u32LE(0x3CL)
        val root = StructureNode("PE Executable", "${reader.size} bytes", 0L, reader.size, StructureColorCategory.HEADER)

        val dosNode = StructureNode("DOS Header (MZ)", "e_lfanew = 0x${peOff.toString(16).uppercase()}", 0L, 64L, StructureColorCategory.HEADER)
        dosNode.children.add(StructureNode("e_magic", "MZ (0x5A4D)", 0L, 2L, StructureColorCategory.HEADER))
        dosNode.children.add(StructureNode("e_lfanew", "0x${peOff.toString(16).uppercase()}", 0x3CL, 4L, StructureColorCategory.METADATA))
        root.children.add(dosNode)

        if (peOff > 64L) {
            root.children.add(StructureNode("DOS Stub", "${peOff - 64L} bytes", 64L, peOff - 64L, StructureColorCategory.METADATA))
        }

        val coffOff = peOff + 4L
        val machine = reader.u16LE(coffOff)
        val numSections = reader.u16LE(coffOff + 2)
        val timeStamp = reader.u32LE(coffOff + 4)
        val optHdrSize = reader.u16LE(coffOff + 16)
        val characteristics = reader.u16LE(coffOff + 18)

        val coffNode = StructureNode(
            "PE / COFF Header",
            "${machineName(machine)}, $numSections sections",
            peOff,
            24L,
            StructureColorCategory.HEADER
        )
        coffNode.children.add(StructureNode("PE Signature", "PE\\0\\0", peOff, 4L, StructureColorCategory.HEADER))
        coffNode.children.add(StructureNode("Machine", "0x${machine.toString(16).uppercase()} (${machineName(machine)})", coffOff, 2L, StructureColorCategory.METADATA))
        coffNode.children.add(StructureNode("NumberOfSections", "$numSections", coffOff + 2, 2L, StructureColorCategory.METADATA))
        coffNode.children.add(StructureNode("TimeDateStamp", "0x${timeStamp.toString(16).uppercase()}", coffOff + 4, 4L, StructureColorCategory.METADATA))
        coffNode.children.add(StructureNode("SizeOfOptionalHeader", "$optHdrSize bytes", coffOff + 16, 2L, StructureColorCategory.METADATA))
        coffNode.children.add(StructureNode("Characteristics", "0x${characteristics.toString(16).uppercase()}", coffOff + 18, 2L, StructureColorCategory.METADATA))
        root.children.add(coffNode)

        val optOff = coffOff + 20L
        if (optHdrSize >= 24 && optOff + optHdrSize <= reader.size) {
            val magic = reader.u16LE(optOff)
            val isPe32Plus = magic == 0x20B
            val entryRva = reader.u32LE(optOff + 16)
            val imageBase = if (isPe32Plus) reader.u64LE(optOff + 24) else reader.u32LE(optOff + 28)
            val subsystemOff = optOff + 68
            val subsystem = if (optHdrSize >= 70) reader.u16LE(subsystemOff) else -1

            val optNode = StructureNode(
                "Optional Header (${if (isPe32Plus) "PE32+" else "PE32"})",
                "Entry RVA=0x${entryRva.toString(16).uppercase()}, ImageBase=0x${java.lang.Long.toHexString(imageBase).uppercase()}",
                optOff,
                optHdrSize.toLong(),
                StructureColorCategory.METADATA
            )
            optNode.children.add(StructureNode("Magic", "0x${magic.toString(16).uppercase()}", optOff, 2L, StructureColorCategory.METADATA))
            optNode.children.add(StructureNode("AddressOfEntryPoint", "0x${entryRva.toString(16).uppercase()}", optOff + 16, 4L, StructureColorCategory.METADATA))
            optNode.children.add(StructureNode("ImageBase", "0x${java.lang.Long.toHexString(imageBase).uppercase()}", if (isPe32Plus) optOff + 24 else optOff + 28, if (isPe32Plus) 8L else 4L, StructureColorCategory.METADATA))
            if (subsystem >= 0) {
                optNode.children.add(StructureNode("Subsystem", "$subsystem", subsystemOff, 2L, StructureColorCategory.METADATA))
            }

            // Data Directories
            val ddStart = optOff + (if (isPe32Plus) 112L else 96L)
            val ddCountOff = optOff + (if (isPe32Plus) 108L else 92L)
            if (ddStart <= optOff + optHdrSize) {
                val rvaCount = reader.u32LE(ddCountOff).coerceIn(0L, 16L).toInt()
                val ddNode = StructureNode("Data Directories", "$rvaCount directories", ddStart, (rvaCount * 8L).coerceAtMost(optOff + optHdrSize - ddStart), StructureColorCategory.TABLE)
                val names = listOf("Export", "Import", "Resource", "Exception", "Security", "BaseReloc", "Debug", "Architecture", "GlobalPtr", "TLS", "LoadConfig", "BoundImport", "IAT", "DelayImport", "CLR", "Reserved")
                for (i in 0 until rvaCount) {
                    val dOff = ddStart + i * 8L
                    if (dOff + 8L > optOff + optHdrSize) break
                    val rva = reader.u32LE(dOff)
                    val sz = reader.u32LE(dOff + 4)
                    if (rva != 0L || sz != 0L) {
                        ddNode.children.add(StructureNode(names.getOrElse(i) { "Dir[$i]" }, "RVA=0x${rva.toString(16).uppercase()}, Size=$sz", dOff, 8L, StructureColorCategory.TABLE))
                    }
                }
                optNode.children.add(ddNode)
            }
            root.children.add(optNode)
        }

        val secTableOff = optOff + optHdrSize
        val secTableLen = numSections * 40L
        if (numSections > 0 && secTableOff + 40L <= reader.size) {
            val secTableNode = StructureNode("Section Headers", "$numSections sections", secTableOff, minOf(secTableLen, reader.size - secTableOff), StructureColorCategory.TABLE)
            val sectionsNode = StructureNode("Section Payloads", "", 0L, 0L, StructureColorCategory.PAYLOAD)
            var minRaw = Long.MAX_VALUE
            var maxRawEnd = 0L

            for (i in 0 until minOf(numSections, 128)) {
                val sOff = secTableOff + i * 40L
                if (sOff + 40L > reader.size || !reader.canAddNode()) break
                val name = reader.readAscii(sOff, 8)
                val vSize = reader.u32LE(sOff + 8)
                val vAddr = reader.u32LE(sOff + 12)
                val rawSize = reader.u32LE(sOff + 16)
                val rawPtr = reader.u32LE(sOff + 20)
                val chars = reader.u32LE(sOff + 36)

                val shNode = StructureNode(name.ifEmpty { "Section $i" }, "VA=0x${vAddr.toString(16).uppercase()}, Raw=0x${rawPtr.toString(16).uppercase()} ($rawSize B)", sOff, 40L, StructureColorCategory.TABLE)
                shNode.children.add(StructureNode("VirtualSize", "0x${vSize.toString(16).uppercase()}", sOff + 8, 4L, StructureColorCategory.METADATA))
                shNode.children.add(StructureNode("VirtualAddress", "0x${vAddr.toString(16).uppercase()}", sOff + 12, 4L, StructureColorCategory.METADATA))
                shNode.children.add(StructureNode("SizeOfRawData", "$rawSize bytes", sOff + 16, 4L, StructureColorCategory.METADATA))
                shNode.children.add(StructureNode("PointerToRawData", "0x${rawPtr.toString(16).uppercase()}", sOff + 20, 4L, StructureColorCategory.METADATA))
                shNode.children.add(StructureNode("Characteristics", "0x${chars.toString(16).uppercase()}", sOff + 36, 4L, StructureColorCategory.METADATA))
                secTableNode.children.add(shNode)

                if (rawSize > 0L && rawPtr in 1L until reader.size) {
                    val clamped = minOf(rawSize, reader.size - rawPtr)
                    minRaw = minOf(minRaw, rawPtr)
                    maxRawEnd = maxOf(maxRawEnd, rawPtr + clamped)
                    sectionsNode.children.add(StructureNode("Section $name", "$clamped bytes", rawPtr, clamped, StructureColorCategory.PAYLOAD))
                }
            }
            root.children.add(secTableNode)
            if (sectionsNode.children.isNotEmpty()) {
                root.children.add(sectionsNode.copy(detail = "${sectionsNode.children.size} sections", offset = minRaw, length = maxRawEnd - minRaw))
            }
        }

        return root
    }

    private fun machineName(m: Int): String = when (m) {
        0x014C -> "x86 (i386)"
        0x8664 -> "x64 (AMD64)"
        0xAA64 -> "ARM64"
        0x01C0 -> "ARM"
        0x0200 -> "IA64"
        else -> "Unknown"
    }
}
