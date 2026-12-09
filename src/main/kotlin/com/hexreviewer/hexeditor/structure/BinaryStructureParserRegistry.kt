package com.hexreviewer.hexeditor.structure

import com.hexreviewer.hexeditor.core.BytePatchDocument
import com.hexreviewer.hexeditor.structure.parsers.*

data class StructureHighlightRange(
    val offset: Long,
    val length: Long,
    val category: StructureColorCategory,
    val label: String
)

object BinaryStructureParserRegistry {

    private val parsers: List<BinaryStructureParser> = listOf(
        PngStructureParser(),
        JavaClassStructureParser(),
        MachOStructureParser(),
        ZipStructureParser(),
        PeStructureParser(),
        ElfStructureParser(),
        PdfStructureParser(),
        WasmStructureParser(),
        Iso9660StructureParser(),
        MinidumpStructureParser()
    )

    fun parse(document: BytePatchDocument, fileName: String): StructureNode? {
        val reader = BinaryReader(document)
        for (parser in parsers) {
            if (parser.supports(reader, fileName)) {
                return runCatching { parser.parse(reader, fileName) }.getOrNull()
            }
        }
        return null
    }

    /**
     * Extracts non-overlapping colored structural ranges for rendering directly inside the hex view.
     */
    fun collectHighlightRanges(root: StructureNode?): List<StructureHighlightRange> {
        if (root == null) return emptyList()
        val out = ArrayList<StructureHighlightRange>()
        // Prefer leaf-level or second-level sections (skip the full-file root container)
        fun walk(node: StructureNode, depth: Int) {
            if (depth >= 1 && (node.children.isEmpty() || depth == 1)) {
                if (node.length > 0L && node.length < Long.MAX_VALUE / 2) {
                    if (node.children.isEmpty()) {
                        out.add(StructureHighlightRange(node.offset, node.length, node.category, node.name))
                        return
                    }
                }
            }
            if (node.children.isEmpty() && depth >= 1 && node.length > 0L) {
                out.add(StructureHighlightRange(node.offset, node.length, node.category, node.name))
            } else {
                for (c in node.children) {
                    walk(c, depth + 1)
                }
            }
        }
        walk(root, 0)
        val sorted = out.sortedBy { it.offset }
        val nonOverlapping = ArrayList<StructureHighlightRange>(sorted.size)
        var maxEnd = 0L
        for (r in sorted) {
            if (r.offset >= maxEnd) {
                nonOverlapping.add(r)
                maxEnd = r.offset + r.length
            }
        }
        return nonOverlapping
    }
}
