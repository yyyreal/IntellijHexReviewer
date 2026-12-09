package com.hexreviewer.hexeditor.structure.parsers

import com.hexreviewer.hexeditor.structure.*

class WasmStructureParser : BinaryStructureParser {
    override val formatName: String = "WebAssembly Module"

    override fun supports(reader: BinaryReader, fileName: String): Boolean {
        return reader.size >= 8L && reader.matchBytes(0L, WASM_MAGIC)
    }

    override fun parse(reader: BinaryReader, fileName: String): StructureNode? {
        if (!supports(reader, fileName)) return null
        val version = reader.u32LE(4L)
        val root = StructureNode("WebAssembly Module", "Version $version, ${reader.size} bytes", 0L, reader.size, StructureColorCategory.HEADER)

        val hdr = StructureNode("WASM Header", "Magic \\0asm, v$version", 0L, 8L, StructureColorCategory.HEADER)
        hdr.children.add(StructureNode("Magic", "\\0asm (0x0061736D)", 0L, 4L, StructureColorCategory.HEADER))
        hdr.children.add(StructureNode("Version", "$version", 4L, 4L, StructureColorCategory.METADATA))
        root.children.add(hdr)

        var pos = 8L
        while (pos < reader.size && reader.canAddNode()) {
            val secStart = pos
            val secId = reader.u8(pos)
            if (secId < 0) break
            pos++
            val (secLen, lebLen) = reader.readUleb128(pos)
            if (lebLen <= 0 || secLen < 0L || pos + lebLen + secLen > reader.size) break
            val payloadStart = pos + lebLen
            val totalLen = 1L + lebLen + secLen

            val cat = when (secId) {
                0 -> StructureColorCategory.STRING_OR_RESOURCE
                1, 2, 3, 4, 5, 6, 7 -> StructureColorCategory.TABLE
                10 -> StructureColorCategory.PAYLOAD
                else -> StructureColorCategory.METADATA
            }
            val secNode = StructureNode(
                name = "Section $secId: ${sectionName(secId)}",
                detail = "$secLen bytes",
                offset = secStart,
                length = totalLen,
                category = cat
            )
            secNode.children.add(StructureNode("Section ID", "$secId (${sectionName(secId)})", secStart, 1L, StructureColorCategory.METADATA))
            secNode.children.add(StructureNode("Payload Length", "$secLen bytes", secStart + 1, lebLen.toLong(), StructureColorCategory.METADATA))

            if (secId == 0 && secLen > 0L) {
                val (nameLen, nameLeb) = reader.readUleb128(payloadStart)
                if (nameLeb > 0 && nameLen in 1..256 && payloadStart + nameLeb + nameLen <= payloadStart + secLen) {
                    val customName = reader.readUtf8(payloadStart + nameLeb, nameLen.toInt())
                    secNode.children.add(StructureNode("Custom Name", customName, payloadStart, nameLeb + nameLen, StructureColorCategory.STRING_OR_RESOURCE))
                }
            } else if (secId in 1..12 && secId != 8 && secLen > 0L) {
                val (count, countLeb) = reader.readUleb128(payloadStart)
                if (countLeb > 0) {
                    secNode.children.add(StructureNode("Entry Count", "$count entries", payloadStart, countLeb.toLong(), StructureColorCategory.TABLE))
                }
            } else if (secId == 8 && secLen > 0L) {
                val (funcIdx, fLeb) = reader.readUleb128(payloadStart)
                if (fLeb > 0) {
                    secNode.children.add(StructureNode("Start Function Index", "$funcIdx", payloadStart, fLeb.toLong(), StructureColorCategory.METADATA))
                }
            }

            root.children.add(secNode)
            pos = payloadStart + secLen
        }
        return root
    }

    private fun sectionName(id: Int): String = when (id) {
        0 -> "Custom"
        1 -> "Type"
        2 -> "Import"
        3 -> "Function"
        4 -> "Table"
        5 -> "Memory"
        6 -> "Global"
        7 -> "Export"
        8 -> "Start"
        9 -> "Element"
        10 -> "Code"
        11 -> "Data"
        12 -> "DataCount"
        else -> "Unknown($id)"
    }

    companion object {
        private val WASM_MAGIC = byteArrayOf(0x00, 'a'.code.toByte(), 's'.code.toByte(), 'm'.code.toByte())
    }
}
