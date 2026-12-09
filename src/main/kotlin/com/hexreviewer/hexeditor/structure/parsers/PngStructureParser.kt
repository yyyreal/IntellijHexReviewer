package com.hexreviewer.hexeditor.structure.parsers

import com.hexreviewer.hexeditor.structure.*

class PngStructureParser : BinaryStructureParser {
    override val formatName: String = "PNG Image"

    override fun supports(reader: BinaryReader, fileName: String): Boolean {
        return reader.matchBytes(0L, PNG_SIG)
    }

    override fun parse(reader: BinaryReader, fileName: String): StructureNode? {
        if (!supports(reader, fileName)) return null
        val root = StructureNode("PNG File", "${reader.size} bytes", 0L, reader.size, StructureColorCategory.HEADER)
        root.children.add(StructureNode("PNG Signature", "89 50 4E 47 0D 0A 1A 0A", 0L, 8L, StructureColorCategory.HEADER))

        var pos = 8L
        while (pos + 12L <= reader.size && reader.canAddNode()) {
            val dataLen = reader.u32BE(pos)
            val type = reader.readAscii(pos + 4L, 4)
            if (dataLen < 0L || pos + 12L + dataLen > reader.size) break
            val totalChunkLen = 12L + dataLen

            val cat = when (type) {
                "IHDR" -> StructureColorCategory.HEADER
                "PLTE" -> StructureColorCategory.TABLE
                "IDAT" -> StructureColorCategory.PAYLOAD
                "IEND" -> StructureColorCategory.TRAILER
                "tEXt", "iTXt", "zTXt" -> StructureColorCategory.STRING_OR_RESOURCE
                else -> StructureColorCategory.METADATA
            }

            val chunkNode = StructureNode(
                name = "Chunk: $type",
                detail = "$dataLen bytes @ 0x${pos.toString(16).uppercase()}",
                offset = pos,
                length = totalChunkLen,
                category = cat
            )

            chunkNode.children.add(StructureNode("Length", "$dataLen bytes", pos, 4L, StructureColorCategory.METADATA))
            chunkNode.children.add(StructureNode("Type", type, pos + 4L, 4L, StructureColorCategory.METADATA))

            val dataOffset = pos + 8L
            if (type == "IHDR" && dataLen >= 13L) {
                val w = reader.u32BE(dataOffset)
                val h = reader.u32BE(dataOffset + 4)
                val bitDepth = reader.u8(dataOffset + 8)
                val colorType = reader.u8(dataOffset + 9)
                val comp = reader.u8(dataOffset + 10)
                val filter = reader.u8(dataOffset + 11)
                val interlace = reader.u8(dataOffset + 12)
                chunkNode.children.add(StructureNode("Width", "$w px", dataOffset, 4L, StructureColorCategory.HEADER))
                chunkNode.children.add(StructureNode("Height", "$h px", dataOffset + 4, 4L, StructureColorCategory.HEADER))
                chunkNode.children.add(StructureNode("Bit Depth", "$bitDepth", dataOffset + 8, 1L, StructureColorCategory.METADATA))
                chunkNode.children.add(StructureNode("Color Type", "$colorType (${colorTypeName(colorType)})", dataOffset + 9, 1L, StructureColorCategory.METADATA))
                chunkNode.children.add(StructureNode("Compression", "$comp", dataOffset + 10, 1L, StructureColorCategory.METADATA))
                chunkNode.children.add(StructureNode("Filter", "$filter", dataOffset + 11, 1L, StructureColorCategory.METADATA))
                chunkNode.children.add(StructureNode("Interlace", "$interlace", dataOffset + 12, 1L, StructureColorCategory.METADATA))
            } else if (type == "tEXt" && dataLen > 0L) {
                val preview = reader.readBytes(dataOffset, minOf(dataLen.toInt(), 256))
                val nulIdx = preview.indexOf(0.toByte())
                val detail = if (nulIdx > 0) {
                    val k = String(preview, 0, nulIdx, Charsets.ISO_8859_1)
                    val v = String(preview, nulIdx + 1, preview.size - nulIdx - 1, Charsets.ISO_8859_1)
                    "$k = $v"
                } else {
                    String(preview, Charsets.ISO_8859_1)
                }
                chunkNode.children.add(StructureNode("Text Data", detail, dataOffset, dataLen, StructureColorCategory.STRING_OR_RESOURCE))
            } else if (type == "pHYs" && dataLen == 9L) {
                val ppuX = reader.u32BE(dataOffset)
                val ppuY = reader.u32BE(dataOffset + 4)
                val unit = reader.u8(dataOffset + 8)
                chunkNode.children.add(StructureNode("Pixels/Unit X", "$ppuX", dataOffset, 4L, StructureColorCategory.METADATA))
                chunkNode.children.add(StructureNode("Pixels/Unit Y", "$ppuY", dataOffset + 4, 4L, StructureColorCategory.METADATA))
                chunkNode.children.add(StructureNode("Unit", if (unit == 1) "Meter" else "Unknown ($unit)", dataOffset + 8, 1L, StructureColorCategory.METADATA))
            } else if (dataLen > 0L) {
                chunkNode.children.add(StructureNode("Chunk Data", "$dataLen bytes", dataOffset, dataLen, cat))
            }

            val crc = reader.u32BE(dataOffset + dataLen)
            chunkNode.children.add(StructureNode("CRC32", "0x${crc.toString(16).uppercase().padStart(8, '0')}", dataOffset + dataLen, 4L, StructureColorCategory.TRAILER))

            root.children.add(chunkNode)
            pos += totalChunkLen
            if (type == "IEND") break
        }
        return root
    }

    private fun colorTypeName(t: Int): String = when (t) {
        0 -> "Grayscale"
        2 -> "RGB"
        3 -> "Indexed"
        4 -> "Grayscale + Alpha"
        6 -> "RGBA"
        else -> "Unknown"
    }

    companion object {
        private val PNG_SIG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    }
}
