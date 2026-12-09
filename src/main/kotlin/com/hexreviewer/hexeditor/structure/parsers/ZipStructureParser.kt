package com.hexreviewer.hexeditor.structure.parsers

import com.hexreviewer.hexeditor.structure.*

class ZipStructureParser : BinaryStructureParser {
    override val formatName: String = "ZIP / JAR Archive"

    override fun supports(reader: BinaryReader, fileName: String): Boolean {
        if (reader.size < 22L) return false
        return reader.u32LE(0L) == 0x04034B50L || reader.u32LE(0L) == 0x06054B50L
    }

    override fun parse(reader: BinaryReader, fileName: String): StructureNode? {
        if (!supports(reader, fileName)) return null
        val root = StructureNode("ZIP / JAR Archive", "${reader.size} bytes", 0L, reader.size, StructureColorCategory.HEADER)

        // Parse local file headers sequentially when starting at offset 0 (fast bounded walk up to 2000 entries)
        val localFilesNode = StructureNode("Local File Entries", "", 0L, 0L, StructureColorCategory.PAYLOAD)
        var pos = 0L
        var entryCount = 0
        var localEnd = 0L
        while (pos + 30L <= reader.size && reader.u32LE(pos) == 0x04034B50L && entryCount < 2000 && reader.canAddNode()) {
            val ver = reader.u16LE(pos + 4)
            val flags = reader.u16LE(pos + 6)
            val method = reader.u16LE(pos + 8)
            val crc = reader.u32LE(pos + 14)
            val compSize = reader.u32LE(pos + 18)
            val uncompSize = reader.u32LE(pos + 22)
            val nameLen = reader.u16LE(pos + 26)
            val extraLen = reader.u16LE(pos + 28)
            if (nameLen < 0 || extraLen < 0 || pos + 30L + nameLen + extraLen > reader.size) break

            val name = reader.readUtf8(pos + 30L, nameLen)
            val headerLen = 30L + nameLen + extraLen
            val hasDataDesc = (flags and 0x0008) != 0

            // If compressed size is unknown due to data descriptor, stop linear local walk & rely on Central Directory
            if (hasDataDesc && compSize == 0L) {
                val entryNode = StructureNode("Local Header: $name", "Streamed entry (Data Descriptor)", pos, headerLen, StructureColorCategory.HEADER)
                localFilesNode.children.add(entryNode)
                break
            }

            val totalEntryLen = minOf(headerLen + compSize, reader.size - pos)
            val entryNode = StructureNode(
                name = "Entry: $name",
                detail = "${compressionMethod(method)}, comp=$compSize B, raw=$uncompSize B",
                offset = pos,
                length = totalEntryLen,
                category = StructureColorCategory.PAYLOAD
            )
            entryNode.children.add(StructureNode("Local File Header", "$headerLen bytes", pos, headerLen, StructureColorCategory.HEADER).apply {
                children.add(StructureNode("Signature", "PK\\x03\\x04", pos, 4L, StructureColorCategory.HEADER))
                children.add(StructureNode("Version Needed", "$ver", pos + 4, 2L, StructureColorCategory.METADATA))
                children.add(StructureNode("Flags", "0x${flags.toString(16).uppercase().padStart(4, '0')}", pos + 6, 2L, StructureColorCategory.METADATA))
                children.add(StructureNode("Compression", "$method (${compressionMethod(method)})", pos + 8, 2L, StructureColorCategory.METADATA))
                children.add(StructureNode("CRC-32", "0x${crc.toString(16).uppercase().padStart(8, '0')}", pos + 14, 4L, StructureColorCategory.METADATA))
                children.add(StructureNode("Compressed Size", "$compSize bytes", pos + 18, 4L, StructureColorCategory.METADATA))
                children.add(StructureNode("Uncompressed Size", "$uncompSize bytes", pos + 22, 4L, StructureColorCategory.METADATA))
                children.add(StructureNode("File Name", name, pos + 30L, nameLen.toLong(), StructureColorCategory.STRING_OR_RESOURCE))
                if (extraLen > 0) {
                    children.add(StructureNode("Extra Field", "$extraLen bytes", pos + 30L + nameLen, extraLen.toLong(), StructureColorCategory.METADATA))
                }
            })
            if (compSize > 0L && pos + headerLen + compSize <= reader.size) {
                entryNode.children.add(StructureNode("Compressed Payload", "$compSize bytes", pos + headerLen, compSize, StructureColorCategory.PAYLOAD))
            }
            localFilesNode.children.add(entryNode)
            pos += totalEntryLen
            localEnd = pos
            entryCount++
        }
        if (localFilesNode.children.isNotEmpty()) {
            val finalized = localFilesNode.copy(
                detail = "${localFilesNode.children.size} entries",
                length = localEnd.coerceAtLeast(localFilesNode.children.first().length)
            )
            root.children.add(finalized)
        }

        // Scan backwards up to 65KB for End of Central Directory (EOCD 0x06054B50)
        val searchStart = (reader.size - 65_557L).coerceAtLeast(0L)
        val tailLen = (reader.size - searchStart).toInt()
        val tail = reader.readBytes(searchStart, tailLen)
        var eocdPos = -1L
        for (i in tail.size - 22 downTo 0) {
            if (tail[i] == 0x50.toByte() && tail[i + 1] == 0x4B.toByte() &&
                tail[i + 2] == 0x05.toByte() && tail[i + 3] == 0x06.toByte()
            ) {
                val commentLen = (tail[i + 20].toInt() and 0xFF) or ((tail[i + 21].toInt() and 0xFF) shl 8)
                if (i + 22 + commentLen <= tail.size) {
                    eocdPos = searchStart + i
                    break
                }
            }
        }

        if (eocdPos >= 0L) {
            val cdEntries = reader.u16LE(eocdPos + 10)
            val cdSize = reader.u32LE(eocdPos + 12)
            val cdOffset = reader.u32LE(eocdPos + 16)
            val commentLen = reader.u16LE(eocdPos + 20)

            if (cdOffset >= 0L && cdOffset + 46L <= reader.size) {
                val cdNode = StructureNode(
                    name = "Central Directory",
                    detail = "$cdEntries entries, $cdSize bytes",
                    offset = cdOffset,
                    length = minOf(cdSize, reader.size - cdOffset).coerceAtLeast(0L),
                    category = StructureColorCategory.TABLE
                )
                var cPos = cdOffset
                var parsedCd = 0
                while (cPos + 46L <= reader.size && reader.u32LE(cPos) == 0x02014B50L && parsedCd < 2000 && reader.canAddNode()) {
                    val method = reader.u16LE(cPos + 10)
                    val crc = reader.u32LE(cPos + 16)
                    val cSize = reader.u32LE(cPos + 20)
                    val uSize = reader.u32LE(cPos + 24)
                    val fnLen = reader.u16LE(cPos + 28)
                    val exLen = reader.u16LE(cPos + 30)
                    val cmLen = reader.u16LE(cPos + 32)
                    val localHdrOffset = reader.u32LE(cPos + 42)
                    val recLen = 46L + fnLen + exLen + cmLen
                    if (cPos + recLen > reader.size) break
                    val fn = reader.readUtf8(cPos + 46L, fnLen)
                    val recNode = StructureNode(
                        name = fn,
                        detail = "local@0x${localHdrOffset.toString(16).uppercase()}, $cSize -> $uSize B (${compressionMethod(method)})",
                        offset = cPos,
                        length = recLen,
                        category = StructureColorCategory.TABLE
                    )
                    recNode.children.add(StructureNode("CRC-32", "0x${crc.toString(16).uppercase().padStart(8, '0')}", cPos + 16, 4L, StructureColorCategory.METADATA))
                    recNode.children.add(StructureNode("Local Header Offset", "0x${localHdrOffset.toString(16).uppercase()}", cPos + 42, 4L, StructureColorCategory.METADATA))
                    cdNode.children.add(recNode)
                    cPos += recLen
                    parsedCd++
                }
                root.children.add(cdNode)
            }

            val eocdLen = minOf(22L + commentLen, reader.size - eocdPos)
            val eocdNode = StructureNode("End of Central Directory (EOCD)", "$cdEntries entries", eocdPos, eocdLen, StructureColorCategory.TRAILER)
            eocdNode.children.add(StructureNode("Total Entries", "$cdEntries", eocdPos + 10, 2L, StructureColorCategory.METADATA))
            eocdNode.children.add(StructureNode("Central Directory Size", "$cdSize bytes", eocdPos + 12, 4L, StructureColorCategory.METADATA))
            eocdNode.children.add(StructureNode("Central Directory Offset", "0x${cdOffset.toString(16).uppercase()}", eocdPos + 16, 4L, StructureColorCategory.METADATA))
            root.children.add(eocdNode)
        }

        return root
    }

    private fun compressionMethod(m: Int): String = when (m) {
        0 -> "Store"
        8 -> "Deflate"
        9 -> "Deflate64"
        14 -> "LZMA"
        93 -> "Zstd"
        else -> "Method $m"
    }
}
