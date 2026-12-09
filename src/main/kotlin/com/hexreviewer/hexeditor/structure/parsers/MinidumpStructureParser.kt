package com.hexreviewer.hexeditor.structure.parsers

import com.hexreviewer.hexeditor.structure.*

class MinidumpStructureParser : BinaryStructureParser {
    override val formatName: String = "Windows Minidump"

    override fun supports(reader: BinaryReader, fileName: String): Boolean {
        return reader.size >= 32L && reader.readAscii(0L, 4) == "MDMP"
    }

    override fun parse(reader: BinaryReader, fileName: String): StructureNode? {
        if (!supports(reader, fileName)) return null
        val version = reader.u32LE(4L)
        val numStreams = reader.u32LE(8L).toInt().coerceIn(0, 256)
        val streamDirRva = reader.u32LE(12L)
        val checkSum = reader.u32LE(16L)
        val timestamp = reader.u32LE(20L)
        val flags = reader.u64LE(24L)

        val root = StructureNode(
            "Windows Minidump (MDMP)",
            "$numStreams streams, ${reader.size} bytes",
            0L,
            reader.size,
            StructureColorCategory.HEADER
        )

        val hdrNode = StructureNode("MINIDUMP_HEADER", "Version=0x${version.toString(16).uppercase()}", 0L, 32L, StructureColorCategory.HEADER)
        hdrNode.children.add(StructureNode("Signature", "MDMP", 0L, 4L, StructureColorCategory.HEADER))
        hdrNode.children.add(StructureNode("Version", "0x${version.toString(16).uppercase()}", 4L, 4L, StructureColorCategory.METADATA))
        hdrNode.children.add(StructureNode("NumberOfStreams", "$numStreams", 8L, 4L, StructureColorCategory.METADATA))
        hdrNode.children.add(StructureNode("StreamDirectoryRva", "0x${streamDirRva.toString(16).uppercase()}", 12L, 4L, StructureColorCategory.METADATA))
        hdrNode.children.add(StructureNode("CheckSum", "0x${checkSum.toString(16).uppercase()}", 16L, 4L, StructureColorCategory.METADATA))
        hdrNode.children.add(StructureNode("TimeDateStamp", "0x${timestamp.toString(16).uppercase()}", 20L, 4L, StructureColorCategory.METADATA))
        hdrNode.children.add(StructureNode("Flags", "0x${java.lang.Long.toHexString(flags).uppercase()}", 24L, 8L, StructureColorCategory.METADATA))
        root.children.add(hdrNode)

        if (streamDirRva > 0L && numStreams > 0 && streamDirRva + 12L <= reader.size) {
            val dirLen = minOf(numStreams * 12L, reader.size - streamDirRva)
            val dirNode = StructureNode("Stream Directory", "$numStreams entries", streamDirRva, dirLen, StructureColorCategory.TABLE)
            val streamsNode = StructureNode("Streams Data", "", 0L, 0L, StructureColorCategory.PAYLOAD)
            var minStream = Long.MAX_VALUE
            var maxStreamEnd = 0L

            for (i in 0 until numStreams) {
                val eOff = streamDirRva + i * 12L
                if (eOff + 12L > reader.size || !reader.canAddNode()) break
                val sType = reader.u32LE(eOff)
                val dataSize = reader.u32LE(eOff + 4)
                val rva = reader.u32LE(eOff + 8)
                val name = streamTypeName(sType)

                val entryNode = StructureNode(name, "RVA=0x${rva.toString(16).uppercase()}, Size=$dataSize B", eOff, 12L, StructureColorCategory.TABLE)
                dirNode.children.add(entryNode)

                if (dataSize > 0L && rva > 0L && rva < reader.size) {
                    val clamped = minOf(dataSize, reader.size - rva)
                    minStream = minOf(minStream, rva)
                    maxStreamEnd = maxOf(maxStreamEnd, rva + clamped)
                    val sDataNode = StructureNode(name, "$clamped bytes", rva, clamped, StructureColorCategory.PAYLOAD)
                    if (sType == 7L && clamped >= 56L) { // SystemInfoStream
                        val arch = reader.u16LE(rva)
                        val procs = reader.u8(rva + 6)
                        val major = reader.u32LE(rva + 8)
                        val minor = reader.u32LE(rva + 12)
                        val build = reader.u32LE(rva + 16)
                        sDataNode.children.add(StructureNode("ProcessorArchitecture", "$arch (${archName(arch)})", rva, 2L, StructureColorCategory.METADATA))
                        sDataNode.children.add(StructureNode("NumberOfProcessors", "$procs", rva + 6, 1L, StructureColorCategory.METADATA))
                        sDataNode.children.add(StructureNode("OS Version", "$major.$minor (Build $build)", rva + 8, 12L, StructureColorCategory.METADATA))
                    } else if (sType == 3L && clamped >= 4L) { // ThreadListStream
                        val count = reader.u32LE(rva)
                        sDataNode.children.add(StructureNode("NumberOfThreads", "$count", rva, 4L, StructureColorCategory.METADATA))
                    } else if (sType == 4L && clamped >= 4L) { // ModuleListStream
                        val count = reader.u32LE(rva)
                        sDataNode.children.add(StructureNode("NumberOfModules", "$count", rva, 4L, StructureColorCategory.METADATA))
                    }
                    streamsNode.children.add(sDataNode)
                }
            }
            root.children.add(dirNode)
            if (streamsNode.children.isNotEmpty()) {
                root.children.add(streamsNode.copy(detail = "${streamsNode.children.size} streams", offset = minStream, length = maxStreamEnd - minStream))
            }
        }
        return root
    }

    private fun streamTypeName(t: Long): String = when (t) {
        3L -> "ThreadListStream"
        4L -> "ModuleListStream"
        5L -> "MemoryListStream"
        6L -> "ExceptionStream"
        7L -> "SystemInfoStream"
        8L -> "ThreadExListStream"
        9L -> "Memory64ListStream"
        10L -> "CommentStreamA"
        11L -> "CommentStreamW"
        12L -> "HandleDataStream"
        13L -> "FunctionTableStream"
        14L -> "UnloadedModuleListStream"
        15L -> "MiscInfoStream"
        16L -> "MemoryInfoListStream"
        17L -> "ThreadInfoListStream"
        else -> "Stream($t)"
    }

    private fun archName(a: Int): String = when (a) {
        0 -> "x86"
        5 -> "ARM"
        9 -> "x64 (AMD64)"
        12 -> "ARM64"
        else -> "Unknown"
    }
}
