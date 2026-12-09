package com.hexreviewer.hexeditor.structure.parsers

import com.hexreviewer.hexeditor.structure.*
import java.nio.charset.StandardCharsets

class PdfStructureParser : BinaryStructureParser {
    override val formatName: String = "PDF Document"

    override fun supports(reader: BinaryReader, fileName: String): Boolean {
        return reader.size >= 8L && reader.readAscii(0L, 5) == "%PDF-"
    }

    override fun parse(reader: BinaryReader, fileName: String): StructureNode? {
        if (!supports(reader, fileName)) return null
        val headerLineEnd = findLineEnd(reader, 0L, 64)
        val versionStr = reader.readAscii(0L, headerLineEnd).trim()
        val root = StructureNode("PDF Document", versionStr, 0L, reader.size, StructureColorCategory.HEADER)
        root.children.add(StructureNode("PDF Header", versionStr, 0L, headerLineEnd.toLong(), StructureColorCategory.HEADER))

        // Scan up to first 8 MB cleanly in chunks for indirect objects (`N M obj` / `endobj`), `xref`, `trailer`, `startxref`, `%%EOF`
        val scanLimit = minOf(reader.size, 8L * 1024 * 1024).toInt()
        val data = reader.readBytes(0L, scanLimit)
        val text = String(data, StandardCharsets.ISO_8859_1)

        val objectsNode = StructureNode("Indirect Objects", "", 0L, 0L, StructureColorCategory.PAYLOAD)
        val objRegex = Regex("""(\d+)\s+(\d+)\s+obj\b""")
        var firstObj = Long.MAX_VALUE
        var lastObjEnd = 0L

        for (match in objRegex.findAll(text)) {
            if (!reader.canAddNode() || objectsNode.children.size >= 1500) break
            val start = match.range.first.toLong()
            val endIdx = text.indexOf("endobj", match.range.last + 1)
            val end = if (endIdx >= 0) (endIdx + 6).toLong() else minOf(start + 256L, scanLimit.toLong())
            val objId = match.groupValues[1]
            val gen = match.groupValues[2]
            val snippet = text.substring(match.range.last + 1, minOf(match.range.last + 120, end.toInt()))
                .replace(Regex("\\s+"), " ").trim()
            val objNode = StructureNode(
                name = "Object $objId $gen",
                detail = snippet.take(64),
                offset = start,
                length = (end - start).coerceAtLeast(1L),
                category = StructureColorCategory.PAYLOAD
            )
            val streamIdx = text.indexOf("stream", match.range.last + 1)
            val endStreamIdx = if (streamIdx in 0 until end.toInt()) text.indexOf("endstream", streamIdx) else -1
            if (streamIdx >= 0 && endStreamIdx in (streamIdx + 6)..end.toInt()) {
                objNode.children.add(
                    StructureNode("Stream Payload", "${endStreamIdx - streamIdx} bytes", streamIdx.toLong(), (endStreamIdx + 9 - streamIdx).toLong(), StructureColorCategory.STRING_OR_RESOURCE)
                )
            }
            objectsNode.children.add(objNode)
            firstObj = minOf(firstObj, start)
            lastObjEnd = maxOf(lastObjEnd, end)
        }

        if (objectsNode.children.isNotEmpty()) {
            root.children.add(objectsNode.copy(detail = "${objectsNode.children.size} objects", offset = firstObj, length = lastObjEnd - firstObj))
        }

        // Locate tail markers (xref / trailer / startxref / %%EOF) in last 64KB of the file
        val tailStart = (reader.size - 65536L).coerceAtLeast(0L)
        val tailStr = String(reader.readBytes(tailStart, (reader.size - tailStart).toInt()), StandardCharsets.ISO_8859_1)

        val xrefIdx = tailStr.lastIndexOf("\nxref")
        if (xrefIdx >= 0) {
            val trailerIdx = tailStr.indexOf("trailer", xrefIdx)
            val len = if (trailerIdx > xrefIdx) (trailerIdx - xrefIdx).toLong() else 64L
            root.children.add(StructureNode("Cross-Reference Table (xref)", "Offset 0x${(tailStart + xrefIdx + 1).toString(16).uppercase()}", tailStart + xrefIdx + 1, len, StructureColorCategory.TABLE))
        }

        val trailerIdx = tailStr.lastIndexOf("trailer")
        if (trailerIdx >= 0) {
            val startXrefIdx = tailStr.indexOf("startxref", trailerIdx)
            val len = if (startXrefIdx > trailerIdx) (startXrefIdx - trailerIdx).toLong() else (tailStr.length - trailerIdx).toLong()
            root.children.add(StructureNode("Trailer Dictionary", "", tailStart + trailerIdx, len.coerceAtLeast(7L), StructureColorCategory.TRAILER))
        }

        val eofIdx = tailStr.lastIndexOf("%%EOF")
        if (eofIdx >= 0) {
            root.children.add(StructureNode("EOF Marker", "%%EOF", tailStart + eofIdx, minOf(7L, reader.size - (tailStart + eofIdx)), StructureColorCategory.TRAILER))
        }

        return root
    }

    private fun findLineEnd(reader: BinaryReader, start: Long, maxLen: Int): Int {
        val bytes = reader.readBytes(start, maxLen)
        for (i in bytes.indices) {
            if (bytes[i] == '\n'.code.toByte() || bytes[i] == '\r'.code.toByte()) return i
        }
        return bytes.size
    }
}
