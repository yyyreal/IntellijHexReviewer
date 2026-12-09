package com.hexreviewer.hexeditor.structure.parsers

import com.hexreviewer.hexeditor.structure.*

class Iso9660StructureParser : BinaryStructureParser {
    override val formatName: String = "ISO 9660 Disk Image"

    override fun supports(reader: BinaryReader, fileName: String): Boolean {
        return reader.size >= 0x8008L && reader.readAscii(0x8001L, 5) == "CD001"
    }

    override fun parse(reader: BinaryReader, fileName: String): StructureNode? {
        if (!supports(reader, fileName)) return null
        val root = StructureNode("ISO 9660 Image", "${reader.size} bytes", 0L, reader.size, StructureColorCategory.HEADER)
        root.children.add(StructureNode("System Area", "Reserved 16 sectors (32 KB)", 0L, 0x8000L, StructureColorCategory.METADATA))

        var sectorOffset = 0x8000L
        val vdList = StructureNode("Volume Descriptors", "", sectorOffset, 0L, StructureColorCategory.HEADER)
        var vdEnd = sectorOffset
        var rootDirLba = -1L
        var rootDirSize = 0L
        var blockSize = 2048L

        while (sectorOffset + 2048L <= reader.size && reader.canAddNode()) {
            val ident = reader.readAscii(sectorOffset + 1L, 5)
            if (ident != "CD001") break
            val vdType = reader.u8(sectorOffset)
            val vdNode = StructureNode(
                name = vdTypeName(vdType),
                detail = "Sector ${sectorOffset / 2048L}",
                offset = sectorOffset,
                length = 2048L,
                category = if (vdType == 255) StructureColorCategory.TRAILER else StructureColorCategory.HEADER
            )

            if (vdType == 1) { // Primary Volume Descriptor
                val sysId = reader.readAscii(sectorOffset + 8L, 32).trim()
                val volId = reader.readAscii(sectorOffset + 40L, 32).trim()
                val volSpace = reader.u32LE(sectorOffset + 80L)
                val blkSz = reader.u16LE(sectorOffset + 128L).toLong()
                if (blkSz > 0L) blockSize = blkSz
                rootDirLba = reader.u32LE(sectorOffset + 156L + 2L)
                rootDirSize = reader.u32LE(sectorOffset + 156L + 10L)

                vdNode.children.add(StructureNode("System ID", sysId, sectorOffset + 8L, 32L, StructureColorCategory.STRING_OR_RESOURCE))
                vdNode.children.add(StructureNode("Volume ID", volId, sectorOffset + 40L, 32L, StructureColorCategory.STRING_OR_RESOURCE))
                vdNode.children.add(StructureNode("Volume Space Size", "$volSpace blocks", sectorOffset + 80L, 8L, StructureColorCategory.METADATA))
                vdNode.children.add(StructureNode("Logical Block Size", "$blockSize bytes", sectorOffset + 128L, 4L, StructureColorCategory.METADATA))
                vdNode.children.add(StructureNode("Root Directory Record", "LBA=$rootDirLba, Size=$rootDirSize B", sectorOffset + 156L, 34L, StructureColorCategory.TABLE))
            }

            vdList.children.add(vdNode)
            sectorOffset += 2048L
            vdEnd = sectorOffset
            if (vdType == 255 || vdList.children.size >= 32) break
        }
        if (vdList.children.isNotEmpty()) {
            root.children.add(vdList.copy(detail = "${vdList.children.size} descriptors", length = vdEnd - 0x8000L))
        }

        // Parse Root Directory Entries
        if (rootDirLba > 0L && rootDirSize > 0L) {
            val dirOff = rootDirLba * blockSize
            if (dirOff < reader.size) {
                val clamped = minOf(rootDirSize, reader.size - dirOff)
                val dirNode = StructureNode("Root Directory", "$clamped bytes @ LBA $rootDirLba", dirOff, clamped, StructureColorCategory.TABLE)
                var pos = dirOff
                val end = dirOff + clamped
                while (pos < end && reader.canAddNode() && dirNode.children.size < 256) {
                    val recLen = reader.u8(pos)
                    if (recLen <= 0) {
                        val nextSector = ((pos / blockSize) + 1) * blockSize
                        if (nextSector >= end) break
                        pos = nextSector
                        continue
                    }
                    if (pos + recLen > end) break
                    val extentLba = reader.u32LE(pos + 2L)
                    val dataLen = reader.u32LE(pos + 10L)
                    val flags = reader.u8(pos + 25L)
                    val idLen = reader.u8(pos + 32L)
                    val rawName = if (idLen == 1 && reader.u8(pos + 33L) == 0) "."
                    else if (idLen == 1 && reader.u8(pos + 33L) == 1) ".."
                    else reader.readAscii(pos + 33L, idLen).substringBefore(';')
                    val isDir = (flags and 0x02) != 0
                    dirNode.children.add(
                        StructureNode(
                            name = if (isDir) "[$rawName]" else rawName,
                            detail = "LBA=$extentLba, Size=$dataLen B",
                            offset = pos,
                            length = recLen.toLong(),
                            category = if (isDir) StructureColorCategory.TABLE else StructureColorCategory.PAYLOAD
                        )
                    )
                    pos += recLen
                }
                root.children.add(dirNode)
            }
        }

        return root
    }

    private fun vdTypeName(t: Int): String = when (t) {
        0 -> "Boot Record"
        1 -> "Primary Volume Descriptor"
        2 -> "Supplementary Volume Descriptor"
        3 -> "Volume Partition Descriptor"
        255 -> "Volume Descriptor Set Terminator"
        else -> "Volume Descriptor ($t)"
    }
}
